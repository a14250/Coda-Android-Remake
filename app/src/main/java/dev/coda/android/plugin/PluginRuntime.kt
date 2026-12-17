package dev.coda.android.plugin

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 插件宿主运行时。
 *
 * 引擎选择：系统 WebView（Chromium 内核）。
 *
 * 为什么不是 QuickJS：`app.cash.quickjs` 只暴露 evaluate/set(Class)/get，宿主无法向 JS
 * 注入可调用的 Java 对象，插件里的 `coda.net.fetch()` 根本回不到 Kotlin；而 WebView 自带的
 * `addJavascriptInterface` 是同步桥，正好对应 Coda 在 JavaScriptCore 上的 `JSExport` 语义，
 * 引擎本身也是完整 ES2017+（async/await / Promise / 迭代器都可用）。
 *
 * 隔离模型与 Coda 一致：每个插件一个独立 WebView（独立 JS 上下文，无共享全局）。
 * 能力调用串行：经由 [call] 排队，一次只有一个在飞，与 Coda 的串行调用约束一致。
 */
class PluginRuntime(
    private val plugin: InstalledPlugin,
    private val context: Context,
    private val prelude: String,
) {
    /**
     * 每个插件独立 cookie 罐。没有它，几乎所有平台的登录都是假的：
     * 登录接口回包里的 `set-cookie` 没人存，下一次请求就是匿名身份。
     */
    private val cookies = java.util.concurrent.CopyOnWriteArrayList<okhttp3.Cookie>()

    private val cookieJar = object : okhttp3.CookieJar {
        override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> {
            val now = System.currentTimeMillis()
            return cookies.filter { it.matches(url) && it.expiresAt > now }
        }

        override fun saveFromResponse(url: okhttp3.HttpUrl, list: List<okhttp3.Cookie>) {
            val now = System.currentTimeMillis()
            for (c in list) {
                cookies.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
                if (c.expiresAt > now) cookies.add(c)
            }
        }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .cookieJar(cookieJar)
        .build()

    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, CompletableFuture<String>>()
    private val ready = CompletableFuture<String>()
    private val seq = AtomicInteger()
    private var webView: WebView? = null
    private val bridge = NativeBridge(plugin, http, cookieJar)

    @Volatile
    private var started = false

    /** 创建上下文并执行 prelude + 插件脚本，随后调用插件的 activate(coda)。 */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        main.post {
            try {
                val wv = WebView(context.applicationContext)
                val settings = wv.settings
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                wv.setBackgroundColor(0)
                wv.addJavascriptInterface(bridge, NATIVE)
                wv.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.evaluateJavascript("__codaActivate();", null)
                    }
                }
                wv.webChromeClient = android.webkit.WebChromeClient()
                webView = wv
                wv.loadDataWithBaseURL(BASE_URL, pageHtml(), "text/html", "UTF-8", null)
            } catch (t: Throwable) {
                Log.e(TAG, "create webview for ${plugin.manifest.id} failed", t)
                ready.completeExceptionally(t)
            }
        }
    }

    /** 调用某个平台能力的成员；参数与返回值都是 JSON 文本。 */
    fun call(sourceId: String, capability: String, method: String, argsJson: String): String {
        if (!started) start()
        ready.get(ACTIVATE_TIMEOUT_S, TimeUnit.SECONDS)

        val timeout = timeoutFor(method)
        val callId = "c" + seq.incrementAndGet()
        val future = CompletableFuture<String>()
        pending[callId] = future
        val js = "__codaInvoke(${quote(callId)}, ${quote(sourceId)}, ${quote(capability)}, " +
            "${quote(method)}, JSON.parse(${quote(argsJson)}));"
        main.post {
            val wv = webView
            if (wv == null) {
                pending.remove(callId)?.completeExceptionally(IllegalStateException("webview gone"))
            } else {
                wv.evaluateJavascript(js, null)
            }
        }
        val envelope = try {
            future.get(timeout, TimeUnit.SECONDS)
        } catch (e: Exception) {
            pending.remove(callId)
            throw IllegalStateException("plugin call timeout: $capability.$method", e)
        }
        val obj = JSONObject(envelope)
        if (!obj.optBoolean("ok")) error("plugin call failed: ${obj.optString("error")}")
        return obj.optString("value", "null")
    }

    /** 登录类调用要等用户点手机，不能按普通 30 秒砍掉。 */
    private fun timeoutFor(method: String): Long = when (method) {
        "webLogin", "sendSmsCode", "smsLogin", "createQr" -> LOGIN_TIMEOUT_S
        else -> CALL_TIMEOUT_S
    }

    /** 让插件自述实现了哪些能力成员，登录面板据此决定显示扫码/短信/网页登录。 */
    fun describe(): Map<String, List<String>> {
        if (!started) start()
        runCatching { ready.get(ACTIVATE_TIMEOUT_S, TimeUnit.SECONDS) }
        val callId = "d" + seq.incrementAndGet()
        val future = CompletableFuture<String>()
        pending[callId] = future
        main.post {
            val wv = webView
            if (wv == null) {
                pending.remove(callId)?.complete("{}")
            } else {
                wv.evaluateJavascript("window.__codaDescribe ? window.__codaDescribe() : '{}'") { raw ->
                    pending.remove(callId)?.complete(unquoteJson(raw))
                }
            }
        }
        val raw = runCatching { future.get(10, TimeUnit.SECONDS) }.getOrNull() ?: "{}"
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = mutableMapOf<String, List<String>>()
        obj.keys().forEach { cap ->
            val arr = obj.optJSONArray(cap) ?: return@forEach
            out[cap] = (0 until arr.length()).map { arr.optString(it) }
        }
        return out
    }

    /** evaluateJavascript 返回的是 JSON 字符串字面量，去掉外层引号与转义。 */
    private fun unquoteJson(raw: String?): String {
        val text = raw?.trim() ?: return "{}"
        if (text == "null") return "{}"
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            return runCatching { JSONObject("{\"v\":$text}").optString("v") }
                .getOrDefault(text.trim('"'))
        }
        return text
    }

    fun stop() {
        main.post {
            webView?.removeJavascriptInterface(NATIVE)
            webView?.destroy()
            webView = null
        }
        pending.values.forEach { it.completeExceptionally(IllegalStateException("runtime stopped")) }
        pending.clear()
        started = false
    }

    /** 把 prelude、插件脚本拼进一个 HTML 页面，一次加载完成，避免大脚本走 evaluateJavascript。 */
    private fun pageHtml(): String = buildString {
        append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body>")
        append("<script>window.__pluginId=").append(quote(plugin.manifest.id))
        append(";window.__pluginVersion=").append(quote(plugin.manifest.version)).append(";</script>")
        append("<script>").append(escapeScript(prelude)).append("</script>")
        append("<script>var module={exports:{}};var exports=module.exports;</script>")
        append("<script>").append(escapeScript(plugin.mainScript)).append("</script>")
        append("</body></html>")
    }

    private fun escapeScript(code: String) = code.replace("</script", "<\\/script")

    private fun quote(s: String) = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    /** 暴露给 JS 的宿主对象，方法名即 `coda.*` 背后的实现（同步返回，天然串行）。 */
    inner class NativeBridge(
        private val plugin: InstalledPlugin,
        private val http: OkHttpClient,
        private val jar: okhttp3.CookieJar,
    ) {
        private var cache: MutableMap<String, String>? = null

        private fun store(): MutableMap<String, String> =
            cache ?: plugin.storage().also { cache = it }

        /** JS 侧完成一次异步调用后回调这里。 */
        @JavascriptInterface
        fun callDone(callId: String, envelopeJson: String) {
            if (callId == ACTIVATE_ID) {
                val obj = runCatching { JSONObject(envelopeJson) }.getOrNull()
                if (obj != null && obj.optBoolean("ok")) {
                    ready.complete("")
                    Log.i(TAG, "plugin ${plugin.manifest.id} activated")
                } else {
                    val msg = obj?.optString("error")?.takeIf { it.isNotEmpty() } ?: "activate failed"
                    Log.e(TAG, "plugin ${plugin.manifest.id} activate error: $msg")
                    ready.completeExceptionally(IllegalStateException(msg))
                }
                return
            }
            pending.remove(callId)?.complete(envelopeJson)
        }

        /**
         * 域名白名单。规则可能是 `music.163.com`、`*.music.163.com`（含子域），
         * 也允许写成带协议的形式。Coda 的 `plugin.json` 两种写法都有。
         */
        private fun hostAllowed(url: String): Boolean {
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return false
            return plugin.manifest.hosts.any { raw ->
                val rule = raw.trim().lowercase()
                    .removePrefix("https://").removePrefix("http://").trim('/')
                when {
                    rule.isEmpty() -> false
                    rule.startsWith("*.") -> {
                        val base = rule.removePrefix("*.")
                        host == base || host.endsWith(".$base")
                    }
                    rule.startsWith("*") -> host.endsWith(rule.removePrefix("*"))
                    else -> host == rule || host.endsWith(".$rule")
                }
            }
        }

        @JavascriptInterface
        fun appVersion() = APP_VERSION

        @JavascriptInterface
        fun deviceId() = DeviceId.of(plugin.manifest.id)

        @JavascriptInterface
        fun language() = java.util.Locale.getDefault().toLanguageTag()

        /** 同步 HTTP：入参 {method,url,headers,body}，出参含 base64/headers。 */
        @JavascriptInterface
        fun httpFetch(reqJson: String): String {
            val req = JSONObject(reqJson)
            val url = req.getString("url")
            if (!plugin.manifest.can(Permissions.NET)) {
                return JSONObject().put("error", "permission-denied:net").put("url", url).toString()
            }
            if (!hostAllowed(url)) {
                return JSONObject().put("error", "host-not-allowed").put("url", url).toString()
            }
            return try {
                val headers = req.optJSONObject("headers")
                val builder = Request.Builder().url(url)
                headers?.keys()?.forEach { builder.header(it, headers.optString(it)) }
                val method = req.optString("method", "GET").uppercase()
                val bodyText = req.optString("body", "")
                // 注意：JSONObject.optString 缺 key 时返回 ""，不是 null，
                // 直接 toMediaType() 会抛 "No subtype found for: """（网易云发验证码就是这么挂的）
                val contentType = headers?.optString("content-type").orEmpty().trim()
                    .ifBlank { "application/json" }
                val body = if (bodyText.isEmpty()) null else bodyText.toRequestBody(
                    contentType.toMediaTypeOrNull() ?: "application/json".toMediaType()
                )
                builder.method(method, body)
                http.newCall(builder.build()).execute().use { resp ->
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val hs = JSONObject()
                    resp.headers.forEach { (k, v) -> hs.put(k, v) }
                    JSONObject()
                        .put("status", resp.code)
                        .put("statusText", resp.message)
                        .put("ok", resp.isSuccessful)
                        .put("url", resp.request.url.toString())
                        .put("base64", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                        .put("headers", hs)
                        .toString()
                }
            } catch (e: Exception) {
                JSONObject().put("error", "network:" + (e.message ?: e::class.java.simpleName)).toString()
            }
        }

        @JavascriptInterface
        fun hash(algorithm: String, latin1Data: String): String {
            val md = java.security.MessageDigest.getInstance(
                when (algorithm.lowercase()) {
                    "md5" -> "MD5"
                    "sha1" -> "SHA-1"
                    "sha256" -> "SHA-256"
                    "sha384" -> "SHA-384"
                    else -> "SHA-512"
                }
            )
            val out = md.digest(latin1Data.toByteArray(Charsets.ISO_8859_1))
            return out.joinToString("") { "%02x".format(it) }
        }

        @JavascriptInterface
        fun hmac(algorithm: String, latin1Key: String, latin1Data: String): String {
            val alg = "Hmac" + when (algorithm.lowercase()) {
                "md5" -> "MD5"
                "sha1" -> "SHA1"
                "sha256" -> "SHA256"
                "sha384" -> "SHA384"
                else -> "SHA512"
            }
            val mac = javax.crypto.Mac.getInstance(alg)
            mac.init(javax.crypto.spec.SecretKeySpec(latin1Key.toByteArray(Charsets.ISO_8859_1), alg))
            return mac.doFinal(latin1Data.toByteArray(Charsets.ISO_8859_1))
                .joinToString("") { "%02x".format(it) }
        }

        /** AES 解密；ECB 模式不需要 IV。 */
        @JavascriptInterface
        fun aesDecrypt(latin1Data: String, latin1Key: String, mode: String, latin1Iv: String): String {
            val m = mode.uppercase()
            val cipher = javax.crypto.Cipher.getInstance("AES/$m/PKCS5Padding")
            val keySpec = javax.crypto.spec.SecretKeySpec(latin1Key.toByteArray(Charsets.ISO_8859_1), "AES")
            if (m == "ECB") {
                cipher.init(javax.crypto.Cipher.DECRYPT_MODE, keySpec)
            } else {
                cipher.init(
                    javax.crypto.Cipher.DECRYPT_MODE,
                    keySpec,
                    javax.crypto.spec.IvParameterSpec(latin1Iv.toByteArray(Charsets.ISO_8859_1))
                )
            }
            val out = cipher.doFinal(latin1Data.toByteArray(Charsets.ISO_8859_1))
            return String(out, Charsets.ISO_8859_1)
        }

        /** AES 加密：mode=ecb|cbc|ctr，padding 默认 PKCS5/PKCS7，output=bytes|hex|base64。 */
        @JavascriptInterface
        fun aesEncrypt(
            latin1Data: String,
            latin1Key: String,
            mode: String,
            latin1Iv: String,
            padding: Boolean,
            output: String,
        ): String {
            val m = mode.uppercase()
            val transformation = "AES/$m/" + if (padding) "PKCS5Padding" else "NoPadding"
            val cipher = javax.crypto.Cipher.getInstance(transformation)
            val keySpec = javax.crypto.spec.SecretKeySpec(latin1Key.toByteArray(Charsets.ISO_8859_1), "AES")
            if (m == "ECB") {
                cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec)
            } else {
                cipher.init(
                    javax.crypto.Cipher.ENCRYPT_MODE,
                    keySpec,
                    javax.crypto.spec.IvParameterSpec(latin1Iv.toByteArray(Charsets.ISO_8859_1))
                )
            }
            val out = cipher.doFinal(latin1Data.toByteArray(Charsets.ISO_8859_1))
            return when (output.lowercase()) {
                "hex" -> out.joinToString("") { "%02x".format(it) }
                "base64" -> android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP)
                else -> String(out, Charsets.ISO_8859_1)
            }
        }

        /** RSA 公钥加密：插件给 PEM 或裸 base64 DER，padding=pkcs1|oaep|oaep-sha256|none。 */
        @JavascriptInterface
        fun rsaEncrypt(latin1Data: String, publicKey: String, padding: String): String {
            val der = publicKey
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replace("-----BEGIN RSA PUBLIC KEY-----", "")
                .replace("-----END RSA PUBLIC KEY-----", "")
                .replace("\\s".toRegex(), "")
            val bytes = android.util.Base64.decode(der, android.util.Base64.DEFAULT)
            val key = java.security.KeyFactory.getInstance("RSA")
                .generatePublic(java.security.spec.X509EncodedKeySpec(bytes))
            val transformation = when (padding.lowercase()) {
                "oaep" -> "RSA/ECB/OAEPWithSHA-1AndMGF1Padding"
                "oaep-sha256" -> "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
                "none" -> "RSA/ECB/NoPadding"
                else -> "RSA/ECB/PKCS1Padding"
            }
            val cipher = javax.crypto.Cipher.getInstance(transformation)
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
            return String(cipher.doFinal(latin1Data.toByteArray(Charsets.ISO_8859_1)), Charsets.ISO_8859_1)
        }

        @JavascriptInterface
        fun desCrypt(latin1Data: String, latin1Key: String, mode: String, latin1Iv: String,
                     padding: Boolean, encrypt: Boolean, triple: Boolean, output: String): String {
            val alg = if (triple) "DESede" else "DES"
            val m = mode.uppercase()
            val transformation = "$alg/$m/" + if (padding) "PKCS5Padding" else "NoPadding"
            val cipher = javax.crypto.Cipher.getInstance(transformation)
            val keySpec = javax.crypto.spec.SecretKeySpec(
                latin1Key.toByteArray(Charsets.ISO_8859_1),
                if (triple) "DESede" else "DES",
            )
            val dir = if (encrypt) javax.crypto.Cipher.ENCRYPT_MODE else javax.crypto.Cipher.DECRYPT_MODE
            if (m == "ECB") {
                cipher.init(dir, keySpec)
            } else {
                cipher.init(dir, keySpec, javax.crypto.spec.IvParameterSpec(latin1Iv.toByteArray(Charsets.ISO_8859_1)))
            }
            val out = cipher.doFinal(latin1Data.toByteArray(Charsets.ISO_8859_1))
            return when (output.lowercase()) {
                "hex" -> out.joinToString("") { "%02x".format(it) }
                "base64" -> android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP)
                else -> String(out, Charsets.ISO_8859_1)
            }
        }

        @JavascriptInterface
        fun cookiesList(domain: String): String {
            val now = System.currentTimeMillis()
            val arr = org.json.JSONArray()
            cookies.forEach { c ->
                if (c.expiresAt <= now) return@forEach
                if (domain.isNotEmpty() && !c.domain.removePrefix(".").endsWith(domain.removePrefix("."))) return@forEach
                arr.put(cookieJson(c))
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun cookiesGet(name: String, domain: String): String? {
            val now = System.currentTimeMillis()
            val hit = cookies.firstOrNull {
                it.name == name && it.expiresAt > now &&
                    (domain.isEmpty() || it.domain.removePrefix(".").endsWith(domain.removePrefix(".")))
            } ?: return null
            return cookieJson(hit).toString()
        }

        @JavascriptInterface
        fun cookiesSet(json: String) {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return
            val name = o.optString("name")
            if (name.isEmpty()) return
            val domain = o.optString("domain").ifEmpty { "" }
            val builder = okhttp3.Cookie.Builder()
                .name(name)
                .value(o.optString("value"))
            if (domain.isEmpty()) return
            builder.domain(domain.removePrefix("."))
            builder.path(o.optString("path").ifEmpty { "/" })
            builder.expiresAt(
                o.optLong("expiresAt").takeIf { it > 0 } ?: (System.currentTimeMillis() + 30L * 24 * 3600 * 1000)
            )
            val c = runCatching { builder.build() }.getOrNull() ?: return
            cookies.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            cookies.add(c)
        }

        @JavascriptInterface
        fun cookiesRemove(name: String, domain: String) {
            cookies.removeAll {
                (name.isEmpty() || it.name == name) &&
                    (domain.isEmpty() || it.domain.removePrefix(".").endsWith(domain.removePrefix(".")))
            }
        }

        @JavascriptInterface
        fun cookiesClear() {
            cookies.clear()
        }

        /** 导出成 [{name,value,domain,path,expiresAt,secure,httpOnly}] 供 JS 用。 */
        private fun cookieJson(c: okhttp3.Cookie): JSONObject = JSONObject()
            .put("name", c.name)
            .put("value", c.value)
            .put("domain", c.domain)
            .put("path", c.path)
            .put("expiresAt", c.expiresAt)
            .put("secure", c.secure)
            .put("httpOnly", c.httpOnly)

        /**
         * 登录网页会话：真的开一个 WebView 让用户扫码/输密码，
         * 结束（点了「完成」或命中 finish.urlPrefix）时把该站 cookie 交回插件。
         */
        @JavascriptInterface
        fun openWebSession(callId: String, optionsJson: String) {
            val opts = runCatching { JSONObject(optionsJson) }.getOrElse { JSONObject() }
            val url = opts.optString("url")
            if (url.isEmpty()) {
                deliverUi(callId, JSONObject().put("error", "missing url"))
                return
            }
            // 把插件已有的 cookie 先塞进系统 CookieManager，网页才不会是新登录
            val cookieManager = android.webkit.CookieManager.getInstance()
            cookies.forEach { c ->
                runCatching {
                    cookieManager.setCookie(
                        "https://${c.domain.removePrefix(".")}${c.path}",
                        "${c.name}=${c.value}; path=${c.path}",
                    )
                }
            }
            val cookieNames = mutableListOf<String>()
            opts.opt("finish")?.let { f ->
                if (f is JSONObject) {
                    val raw = f.opt("cookie")
                    when (raw) {
                        is String -> cookieNames.add(raw)
                        is org.json.JSONArray -> for (i in 0 until raw.length()) cookieNames.add(raw.optString(i))
                    }
                }
            }
            dev.coda.android.plugin.WebSession.start(
                context = context.applicationContext,
                callId = callId,
                url = url,
                title = opts.optString("title"),
                userAgent = opts.optString("userAgent"),
                button = runCatching {
                    (opts.optJSONObject("finish") ?: JSONObject()).optString("button")
                }.getOrDefault(""),
                cookieNames = cookieNames,
            ) { result ->
                // 网页会话拿到的 cookie 也要进插件的罐，后续 fetch 才带着登录态
                runCatching {
                    val arr = result.optJSONArray("cookies")
                    if (arr != null) {
                        for (i in 0 until arr.length()) cookiesSet(arr.getJSONObject(i).toString())
                    }
                }
                deliverUi(callId, result)
            }
        }

        private fun deliverUi(callId: String, payload: JSONObject) {
            val json = payload.toString()
            main.post {
                webView?.evaluateJavascript(
                    "window.__uiDone && window.__uiDone(" + quote(callId) + "," + quote(json) + ")",
                    null,
                )
            }
        }

        @JavascriptInterface
        fun secretsGet(key: String): String? = plugin.secrets()[key]

        @JavascriptInterface
        fun secretsSet(key: String, value: String) {
            if (!plugin.manifest.can(Permissions.SECRETS)) return
            val s = plugin.secrets()
            s[key] = value
            plugin.flushSecrets(s)
        }

        @JavascriptInterface
        fun secretsRemove(key: String) {
            if (!plugin.manifest.can(Permissions.SECRETS)) return
            val s = plugin.secrets()
            s.remove(key)
            plugin.flushSecrets(s)
        }

        @JavascriptInterface
        fun inflate(base64: String): String {
            val raw = android.util.Base64.decode(base64, android.util.Base64.NO_WRAP)
            val out = java.io.ByteArrayOutputStream()
            java.util.zip.InflaterInputStream(raw.inputStream()).use { it.copyTo(out) }
            return String(out.toByteArray(), Charsets.ISO_8859_1)
        }

        @JavascriptInterface
        fun storageGet(key: String): String? = store()[key]

        @JavascriptInterface
        fun storageSet(key: String, value: String) {
            if (!plugin.manifest.can(Permissions.STORAGE)) return
            val s = store()
            s[key] = value
            plugin.flushStorage(s)
        }

        @JavascriptInterface
        fun storageRemove(key: String) {
            if (!plugin.manifest.can(Permissions.STORAGE)) return
            val s = store()
            s.remove(key)
            plugin.flushStorage(s)
        }

        @JavascriptInterface
        fun storageKeys(): String = store().keys.joinToString(",")

        /** 加密音频与 QRC/KRC 歌词：P0 未实现，P1 按 `Core/Decryption/` 移植。 */
        @JavascriptInterface
        fun decryptLyrics(scheme: String, payload: String): String? {
            Log.w(TAG, "decryptLyrics($scheme) not implemented in P0")
            return null
        }

        @JavascriptInterface
        fun toast(text: String) {
            main.post {
                android.widget.Toast.makeText(
                    context.applicationContext, text, android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }

        @JavascriptInterface
        fun log(level: String, message: String) {
            when (level) {
                "error" -> Log.e(TAG, "[${plugin.manifest.id}] $message")
                "warn" -> Log.w(TAG, "[${plugin.manifest.id}] $message")
                "debug" -> Log.d(TAG, "[${plugin.manifest.id}] $message")
                else -> Log.i(TAG, "[${plugin.manifest.id}] $message")
            }
        }
    }

    companion object {
        private const val TAG = "CodaPlugin"
        private const val NATIVE = "__native"
        private const val ACTIVATE_ID = "activate"
        private const val BASE_URL = "https://plugin.coda.local/"
        private const val APP_VERSION = "0.1.0-p1"
        private const val ACTIVATE_TIMEOUT_S = 15L
        private const val CALL_TIMEOUT_S = 30L
        /** 契约：webLogin / sendSmsCode / smsLogin 允许等用户 10 分钟，其余 20~30 秒。 */
        private const val LOGIN_TIMEOUT_S = 600L
    }
}

/** 每插件每设备固定的 deviceId（与 Coda 的 `coda.device.deviceId` 语义一致）。 */
object DeviceId {
    private const val PREFS = "coda_device_ids"
    fun of(pluginId: String): String {
        val ctx = dev.coda.android.CodaApplication.instance
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(pluginId, null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(pluginId, id).apply()
        return id
    }
}
