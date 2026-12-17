package dev.coda.android.plugin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 登录网页会话（`coda.ui.openWebSession`）。
 *
 * Coda 在 macOS 上是开一个独立的 WKWebView 让用户走官方登录页，结束后把
 * 该站 cookie 交回插件。安卓这边同样必须是真的 WebView：二维码页、短信验证、
 * 滑块都依赖真实浏览器环境，脱机伪造一律失败。
 */
/** 登录页渲染用的 UA 与"是不是被导到下载页"的判断。 */
object WebUa {
    /**
     * 桌面 Safari UA，和 macOS 上的 Coda 一致。
     * 平台二维码页在 Android WebView UA 下往往直接跳"下载 App"，桌面 UA 才会老实显示二维码。
     */
    const val DESKTOP =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/17.4 Safari/605.1.15"

    private val downloadHosts = listOf(
        "itunes.apple.com", "apps.apple.com", "sj.qq.com", "a.app.qq.com",
        "app.mi.com", "appgallery.huawei.com", "m.app.so.com", "shouji.baidu.com",
        "dl.stream.qqmusic.qq.com", "download.kugou.com", "download.kuwo.cn",
        "music.163.com/download", "app.migu.cn", "www.kugou.com/download",
    )

    fun isDownloadPage(url: String): Boolean {
        val low = url.lowercase()
        if (low.endsWith(".apk") || low.contains(".apk?")) return true
        return downloadHosts.any { low.contains(it) }
    }
}

object WebSession {

    private val pending = ConcurrentHashMap<String, (JSONObject) -> Unit>()

    fun start(
        context: Context,
        callId: String,
        url: String,
        title: String,
        userAgent: String,
        button: String,
        cookieNames: List<String>,
        onDone: (JSONObject) -> Unit,
    ) {
        pending[callId] = onDone
        val intent = Intent(context, WebSessionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("callId", callId)
            putExtra("url", url)
            putExtra("title", title)
            putExtra("userAgent", userAgent)
            putExtra("button", button)
            putStringArrayListExtra("cookieNames", ArrayList(cookieNames))
        }
        runCatching { context.startActivity(intent) }.onFailure {
            pending.remove(callId)?.invoke(JSONObject().put("error", "无法打开登录页：" + it.message))
        }
    }

    /** 结果没找到接收者（插件 WebView 被回收/重建）时先存着，下次同 id 取。 */
    private val orphan = ConcurrentHashMap<String, JSONObject>()

    fun deliver(callId: String, payload: JSONObject) {
        val sink = pending.remove(callId)
        if (sink == null) orphan[callId] = payload else sink(payload)
    }

    fun takeOrphan(callId: String): JSONObject? = orphan.remove(callId)
}

/** 一个最小可用的登录 WebView：顶部标题 + 完成，底部提示，其余全是网页。 */
class WebSessionActivity : Activity() {

    private var callId: String = ""
    private var cookieNames: List<String> = emptyList()
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        callId = intent.getStringExtra("callId") ?: ""
        cookieNames = intent.getStringArrayListExtra("cookieNames") ?: emptyList()
        val title = intent.getStringExtra("title").orEmpty().ifEmpty { "登录" }
        val button = intent.getStringExtra("button").orEmpty().ifEmpty { "完成登录" }
        val startUrl = intent.getStringExtra("url").orEmpty()

        val bg = Color.parseColor("#0E0E12")
        val card = Color.parseColor("#1A1A20")
        val text = Color.parseColor("#F2F2F5")
        val secondary = Color.parseColor("#9A9AA5")
        val accent = Color.parseColor("#7C6CFF")

        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 36, 36, 24)
        }
        header.addView(
            TextView(this).apply {
                this.text = title
                setTextColor(text)
                textSize = 17f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        header.addView(
            Button(this).apply {
                this.text = button
                setTextColor(Color.WHITE)
                textSize = 14f
                setBackgroundColor(accent)
                setPadding(36, 8, 36, 8)
                setOnClickListener { finishSession() }
            }
        )
        root.addView(header)

        web = WebView(this).apply {
            setBackgroundColor(card)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mediaPlaybackRequiresUserGesture = false
            // 平台的扫码页是给桌面浏览器写的 980px 版面，不缩放只会看到顶部推广条
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            val ua = intent.getStringExtra("userAgent").orEmpty()
            settings.userAgentString = ua.ifEmpty { WebUa.DESKTOP }
            // 官方登录页常跳 kugou:// / qqmusic:// 这类深链，不能让它把页面换成错误页
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                ): Boolean {
                    val target = request?.url ?: return true
                    val scheme = target.scheme ?: return true
                    if (scheme != "http" && scheme != "https") return true
                    // 平台的深链/下载页拦下来，页面留在二维码上
                    if (WebUa.isDownloadPage(target.toString())) return true
                    return false
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    // 二维码常埋在推广页中间，自动滚到它，用户不用自己找
                    view?.evaluateJavascript(
                        "(function(){" +
                            "var best=null;" +
                            "document.querySelectorAll('img,canvas,svg').forEach(function(n){" +
                            "  var r=n.getBoundingClientRect();" +
                            "  var src=(n.src||'')+' '+(n.id||'')+' '+(n.className||'');" +
                            "  var looks=/qr|code|erweima|login/i.test(src);" +
                            "  var square=r.width>60&&Math.abs(r.width-r.height)<Math.max(8,r.width*0.2);" +
                            "  if(looks||square){ if(!best||r.width>best.getBoundingClientRect().width) best=n; }" +
                            "});" +
                            "if(best){ best.scrollIntoView({block:'center',inline:'center'}); }" +
                        "})();",
                        null,
                    )
                }
            }
        }
        root.addView(web)

        root.addView(
            TextView(this).apply {
                this.text = "登录完成后点右上角「$button」，登录态会回传到 Coda"
                setTextColor(secondary)
                textSize = 12f
                setPadding(36, 20, 36, 36)
            }
        )

        setContentView(root)
        if (startUrl.isNotEmpty()) web.loadUrl(startUrl)
    }

    private fun finishSession() {
        val url = web.url.orEmpty()
        val cm = CookieManager.getInstance()
        // 刚登录完的 cookie 可能还在内存里，先刷盘再读
        runCatching { cm.flush() }

        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty()
        val domains = linkedSetOf<String>()
        if (host.isNotEmpty()) {
            domains += host
            val parts = host.split('.')
            // passport.music.163.com → music.163.com → 163.com，登录态常挂在父域
            if (parts.size >= 3) domains += parts.drop(1).joinToString(".")
            if (parts.size >= 4) domains += parts.takeLast(2).joinToString(".")
        }

        val pairs = linkedMapOf<String, String>()
        fun absorb(blob: String?) {
            blob ?: return
            blob.split(';').forEach { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@forEach
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isNotEmpty()) pairs[name] = value
            }
        }

        runCatching { cm.getCookie(url) }.getOrNull()?.let(::absorb)
        domains.forEach { d ->
            runCatching { cm.getCookie("https://$d/") }.getOrNull()?.let(::absorb)
        }

        // 插件点名要的 cookie 优先保留；一个都没命中就把全量给它（插件自己挑认识的）
        val wanted = if (cookieNames.isEmpty()) emptyMap()
        else pairs.filterKeys { k -> cookieNames.any { it == k } }
        val chosen = if (wanted.isNotEmpty()) wanted else pairs

        val arr = JSONArray()
        chosen.forEach { (name, value) ->
            arr.put(
                JSONObject()
                    .put("name", name)
                    .put("value", value)
                    .put("domain", host)
                    .put("path", "/")
            )
        }

        val payload = JSONObject().put("url", url).put("cookies", arr)
        if (arr.length() == 0) {
            payload.put("error", "没拿到登录 cookie：请确认网页里已经登录成功，再点一次完成")
        }
        WebSession.deliver(callId, payload)
        // 回到 App：插件 WebView 在前台才不会被冻结，登录结果才能立刻交回去
        runCatching {
            startActivity(
                Intent(this, dev.coda.android.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        finish()
    }

    override fun onDestroy() {
        runCatching {
            web.stopLoading()
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}
