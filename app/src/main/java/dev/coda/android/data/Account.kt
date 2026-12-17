package dev.coda.android.data

import android.content.Context
import dev.coda.android.model.Track
import dev.coda.android.plugin.InstalledPlugin
import dev.coda.android.plugin.PluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 凭据仓库：按插件隔离，一个插件一份。
 * 内容完全是插件自己定义的对象（token / userid / dfid 之类），宿主只负责存和原样回传。
 */
class AccountStore(context: Context) {

    private val prefs = context.getSharedPreferences("coda_accounts", Context.MODE_PRIVATE)

    fun credentials(pluginId: String): Map<String, String>? {
        val raw = prefs.getString("creds_$pluginId", null) ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val out = mutableMapOf<String, String>()
        obj.keys().forEach { k -> out[k] = obj.optString(k) }
        return out.ifEmpty { null }
    }

    fun nickname(pluginId: String): String? = prefs.getString("nick_$pluginId", null)

    fun save(pluginId: String, credentials: Map<String, String>, nickname: String?) {
        val obj = JSONObject()
        credentials.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit()
            .putString("creds_$pluginId", obj.toString())
            .putString("nick_$pluginId", nickname)
            .apply()
    }

    fun clear(pluginId: String) {
        prefs.edit().remove("creds_$pluginId").remove("nick_$pluginId").apply()
    }

    fun allLoggedIn(): List<String> =
        prefs.all.keys.filter { it.startsWith("creds_") }.map { it.removePrefix("creds_") }
}

/**
 * 账号中心：多平台、多账号并存。
 *
 * 每个已装插件一条账号视图（未登录也占一行，避免"装了但不知道能不能登"）。
 * 所有能力调用都定点到具体插件（`plugins.plugin(id)`），不受"当前音源"影响。
 */
class AccountCenter(
    private val plugins: PluginManager,
    private val store: AccountStore,
) {

    data class PlatformPlaylist(
        val id: String,
        val title: String,
        val coverUrl: String?,
        val trackCount: Int,
        val isLiked: Boolean,
        val raw: String,
    )

    data class AccountView(
        val pluginId: String,
        val name: String,
        val loggedIn: Boolean = false,
        val nickname: String? = null,
        val avatarUrl: String? = null,
        val userId: String? = null,
        val membershipName: String? = null,
        val isMember: Boolean = false,
        val playlists: List<PlatformPlaylist> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val supportsQr: Boolean = true,
        val supportsSms: Boolean = false,
    )

    data class State(
        val accounts: List<AccountView> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
    )

    /** 插件到底实现了哪几种登录方式（按能力自述，不再靠猜）。 */
    data class LoginOptions(
        val qr: Boolean,
        val sms: Boolean,
        val web: Boolean,
        val note: String? = null,
        /** 插件没实现 webLogin 时，宿主自己兜底要打开的登录页。 */
        val webPage: String? = null,
    )

    data class QrTicket(val key: String, val url: String?, val imageBase64: String?, val prompt: String?)
    data class QrResult(val status: String, val nickname: String?, val message: String?)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun bind(pluginId: String): Pair<InstalledPlugin, String>? {
        val plugin = plugins.plugin(pluginId) ?: return null
        val source = plugin.manifest.sources.firstOrNull() ?: return null
        return plugin to source.id
    }

    /** 刷新所有已装插件的账号状态（未登录的只占位，不发请求）。 */
    suspend fun refreshAll() = withContext(Dispatchers.IO) {
        val views = plugins.installed().mapNotNull { dir ->
            val id = dir.name
            if (!plugins.isEnabled(id)) return@mapNotNull null
            val manifest = runCatching {
                org.json.JSONObject(java.io.File(dir, "plugin.json").readText())
            }.getOrNull()
            val name = manifest?.opt("name")?.let { raw ->
                if (raw is JSONObject) raw.optString("zh-Hans").ifEmpty { raw.optString("en") } else raw.toString()
            } ?: id
            val creds = store.credentials(id)
            val base = AccountView(pluginId = id, name = name, loggedIn = creds != null)
            if (creds == null) base else loadOne(id, base)
        }
        _state.value = State(accounts = views)
    }

    suspend fun refreshOne(pluginId: String) = withContext(Dispatchers.IO) {
        val current = _state.value.accounts.firstOrNull { it.pluginId == pluginId }
        val base = current ?: AccountView(pluginId = pluginId, name = pluginId)
        val updated = loadOne(pluginId, base.copy(loading = true))
        val list = _state.value.accounts.map { if (it.pluginId == pluginId) updated else it }
        _state.value = _state.value.copy(accounts = if (list.any { it.pluginId == pluginId }) list else list + updated)
    }

    private fun loadOne(pluginId: String, base: AccountView): AccountView {
        val (plugin, sourceId) = bind(pluginId) ?: return base.copy(loading = false, error = "插件不可用")
        val runtime = plugin.runtime ?: return base.copy(loading = false, error = "运行时未启动")
        val creds = store.credentials(pluginId)
            ?: return base.copy(loggedIn = false, loading = false, playlists = emptyList())

        val credsArg = JSONArray().put(JSONObject(creds)).toString()
        runCatching { runtime.call(sourceId, "auth@1", "restoreSession", credsArg) }

        val profileObj = runCatching { JSONObject(runtime.call(sourceId, "auth@1", "getProfile", credsArg)) }
            .getOrNull()
        if (profileObj == null) {
            store.clear(pluginId)
            return base.copy(loggedIn = false, loading = false, error = "登录已失效，请重新登录")
        }

        val memberObj = runCatching { JSONObject(runtime.call(sourceId, "auth@1", "getMembership", credsArg)) }
            .getOrNull()

        val lists = mutableListOf<PlatformPlaylist>()
        val listsRaw = runCatching { runtime.call(sourceId, "library@1", "getUserPlaylists", "[]") }.getOrNull()
        runCatching { JSONArray(listsRaw ?: "[]") }.getOrNull()?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.opt("id")?.toString().orEmpty()
                if (id.isEmpty()) continue
                lists += PlatformPlaylist(
                    id = id,
                    title = o.optString("title").ifEmpty { o.optString("name") },
                    coverUrl = o.optString("coverUrl").ifEmpty { null },
                    trackCount = o.optInt("trackCount"),
                    isLiked = o.optBoolean("isLiked"),
                    raw = o.toString(),
                )
            }
        }

        return base.copy(
            loggedIn = true,
            loading = false,
            nickname = profileObj.optString("nickname").ifEmpty { store.nickname(pluginId) },
            avatarUrl = profileObj.optString("avatarUrl").ifEmpty { null },
            userId = profileObj.optString("userId").ifEmpty { null },
            membershipName = memberObj?.optString("name")?.ifEmpty { null },
            isMember = memberObj?.optBoolean("isMember") ?: false,
            playlists = lists,
            error = null,
        )
    }

    // ---------- 登录 ----------

    /** 读插件自述：qr=createQr，sms=sendSmsCode+smsLogin，web=webLogin。 */
    suspend fun loginOptions(pluginId: String): LoginOptions = withContext(Dispatchers.IO) {
        val (plugin, _) = bind(pluginId) ?: return@withContext LoginOptions(false, false, false)
        val members = runCatching { plugin.runtime?.describe()?.get("auth@1") }.getOrNull().orEmpty()
        // 汽水的扫码/验证码内部一律走 ui.openPage（后台网页 + React 指纹 + 同域 fetch），
        // 安卓这边没有对应能力，露出来只会在点下去后报错，干脆不提供并说明原因。
        if (pluginId == "qishui") {
            return@withContext LoginOptions(
                qr = false, sms = false, web = false,
                webPage = WebLoginPages.of(pluginId),
                note = "汽水音乐的登录要开后台上网页面（React 页面 + 同域请求），安卓复刻版还没实现。" +
                    "不登录也能搜歌试听，但会员音质拿不到。",
            )
        }
        LoginOptions(
            qr = "createQr" in members,
            sms = "sendSmsCode" in members && "smsLogin" in members,
            web = "webLogin" in members,
            webPage = WebLoginPages.of(pluginId),
        )
    }

    /** 平台自己的网页登录（插件内部会调 ui.openWebSession）。 */
    suspend fun webLogin(pluginId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: error("插件不可用")
            val obj = JSONObject(
                plugin.runtime?.call(sourceId, "auth@1", "webLogin", "[]") ?: error("运行时未启动")
            )
            val creds = obj.optJSONObject("credentials") ?: error("平台没返回凭据")
            applyLogin(pluginId, sourceId, creds, obj.optString("nickname").ifEmpty { null })
        }
    }

    /** `a=1; b=2` → map。浏览器 DevTools 里直接复制的那串就长这样。 */
    private fun parseCookieHeader(text: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        text.split(";", "\n").forEach { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@forEach
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
        }
        return out
    }

    /**
     * 通用网页登录：宿主自己开平台的网页版登录页，登录完把 cookie 全部抓回来。
     *
     * 插件实现了 `webLogin` 时优先用插件（它知道哪些 cookie 才是登录态，还会顺手做校验）；
     * 没实现的平台就走这条兜底：cookie 原样交给 `restoreSession`，能拉到资料才算完全成功，
     * 拉不到也先把凭据存下来，至少下次启动还能试。
     */
    suspend fun applyWebCookies(pluginId: String, cookies: Map<String, String>): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookies.isEmpty()) error("网页里没有拿到任何 cookie，请确认已经登录成功再点完成")
                val (plugin, sourceId) = bind(pluginId) ?: error("插件不可用")
                val runtime = plugin.runtime ?: error("运行时未启动")
                val creds = JSONObject()
                cookies.forEach { (k, v) -> creds.put(k, v) }
                val members = runCatching { runtime.describe()["auth@1"] }.getOrNull().orEmpty()
                if ("restoreSession" in members) {
                    runCatching {
                        runtime.call(sourceId, "auth@1", "restoreSession", JSONArray().put(JSONObject(cookies)).toString())
                    }
                }
                val nick = runCatching {
                    if ("getProfile" !in members) null else {
                        val p = JSONObject(runtime.call(sourceId, "auth@1", "getProfile", JSONArray().put(JSONObject(cookies)).toString()))
                        p.optString("nickname").ifEmpty { null }
                    }
                }.getOrNull()
                applyLogin(pluginId, sourceId, creds, nick, lenient = true)
            }
        }

    /**
     * 手动导入凭据：用户在电脑浏览器登录后，把 cookie 存成 JSON 粘进来（或给一个 JSON 网址）。
     * 支持三种形态：裸凭据 `{...}`、`{"credentials":{...}}`、`{"data":{...}}`。
     */
    suspend fun importCredentials(pluginId: String, raw: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val text = raw.trim()
            if (text.isEmpty()) error("内容为空")
            val body = if (text.startsWith("http://") || text.startsWith("https://")) {
                fetchText(text)
            } else text
            // 直接粘浏览器请求头里的 Cookie 串（a=1; b=2）也要能用
            if (!body.trimStart().startsWith("{")) {
                val jar = parseCookieHeader(body)
                if (jar.isEmpty()) error("既不是 JSON，也不像 Cookie（形如 MUSIC_U=xxx; __csrf=yyy）")
                return@runCatching applyWebCookies(pluginId, jar).getOrThrow()
            }
            var obj = JSONObject(body)
            obj.optJSONObject("credentials")?.let { obj = it } ?: run {
                obj.optJSONObject("data")?.let { if (it.has("userid") || it.has("uin") || it.has("MUSIC_U") || it.has("cookie")) obj = it }
            }
            if (obj.length() == 0) error("JSON 里没有可用字段")
            val (_, sourceId) = bind(pluginId) ?: error("插件不可用")
            applyLogin(pluginId, sourceId, obj, obj.optString("nickname").ifEmpty { null })
        }
    }

    private fun fetchText(url: String): String {
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        val req = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", "Coda/0.9.3 (Android)")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("拉取失败：HTTP ${resp.code}")
            return resp.body?.string() ?: error("响应为空")
        }
    }

    suspend fun cancelQr(pluginId: String, key: String) = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: return@runCatching
            plugin.runtime?.call(sourceId, "auth@1", "cancelQr", JSONArray().put(key).toString())
        }
    }

    suspend fun cancelLogin(pluginId: String) = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: return@runCatching
            plugin.runtime?.call(sourceId, "auth@1", "cancelLogin", "[]")
        }
    }

    suspend fun createQr(pluginId: String): Result<QrTicket> = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: error("插件不可用")
            val runtime = plugin.runtime ?: error("运行时未启动")
            val obj = JSONObject(runtime.call(sourceId, "auth@1", "createQr", "[]"))
            val key = obj.optString("key")
            if (key.isEmpty()) error("插件没返回二维码 key")
            QrTicket(
                key = key,
                url = obj.optString("url").ifEmpty { null },
                imageBase64 = obj.optString("imageBase64").ifEmpty { null },
                prompt = obj.optString("prompt").ifEmpty { null },
            )
        }
    }

    suspend fun checkQr(pluginId: String, key: String): QrResult = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: error("插件不可用")
            val obj = JSONObject(
                plugin.runtime?.call(sourceId, "auth@1", "checkLogin", JSONArray().put(key).toString())
                    ?: error("运行时未启动")
            )
            if (obj.optString("status") == "confirmed") {
                val creds = obj.optJSONObject("credentials") ?: error("平台没返回凭据")
                applyLogin(pluginId, sourceId, creds, obj.optString("nickname").ifEmpty { null })
            }
            QrResult(
                status = obj.optString("status", "waiting"),
                nickname = obj.optString("nickname").ifEmpty { null },
                message = obj.optString("message").ifEmpty { null },
            )
        }.getOrElse { QrResult("error", null, it.message ?: it::class.java.simpleName) }
    }

    suspend fun sendSms(pluginId: String, phone: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: error("插件不可用")
            val args = JSONArray().put(JSONObject().put("phone", phone).put("countryCode", "86")).toString()
            val raw = plugin.runtime?.call(sourceId, "auth@1", "sendSmsCode", args) ?: error("运行时未启动")
            // 契约允许返回 void，此时按 60 秒冷却
            if (raw.isBlank() || raw == "null") 60
            else runCatching { JSONObject(raw).optInt("resendSeconds", 60) }.getOrDefault(60)
        }
    }

    suspend fun loginSms(pluginId: String, phone: String, code: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: error("插件不可用")
            val args = JSONArray().put(
                JSONObject().put("phone", phone).put("countryCode", "86").put("code", code)
            ).toString()
            val obj = JSONObject(plugin.runtime?.call(sourceId, "auth@1", "smsLogin", args) ?: error("运行时未启动"))
            val creds = obj.optJSONObject("credentials") ?: error("平台没返回凭据")
            applyLogin(pluginId, sourceId, creds, obj.optString("nickname").ifEmpty { null })
        }
    }

    /**
     * 落地一次登录。
     *
     * 契约要求：`credentials` 只含字符串、必须带 `userid`，且与 `getProfile().userId` 一致；
     * getProfile 抛错就等于登录没成功。这里照做，避免"显示已登录、其实一次请求都带不上身份"。
     */
    private fun applyLogin(
        pluginId: String,
        sourceId: String,
        creds: JSONObject,
        nickname: String?,
        lenient: Boolean = false,
    ): String {
        val (plugin, _) = bind(pluginId) ?: error("插件不可用")
        val runtime = plugin.runtime ?: error("运行时未启动")

        val map = linkedMapOf<String, String>()
        creds.keys().forEach { k -> map[k] = creds.optString(k) }
        if (map["userid"].isNullOrBlank()) {
            // 各平台对"用户 id"的叫法不一样，统一收口到 userid
            listOf("userId", "uid", "uin", "mid", "user_id")
                .firstOrNull { !map[it].isNullOrBlank() }
                ?.let { map["userid"] = map.getValue(it) }
        }

        // getProfile 是可选能力：实现了才校验，没实现就用插件给的昵称/凭据直接落地
        val members = runCatching { runtime.describe()["auth@1"] }.getOrNull().orEmpty()
        val profileObj = if ("getProfile" in members) {
            val profile = runCatching {
                runtime.call(sourceId, "auth@1", "getProfile", JSONArray().put(JSONObject(map)).toString())
            }.getOrElse { e ->
                if (lenient) return@getOrElse null
                throw IllegalStateException("平台没确认这个账号：" + (e.message ?: "getProfile 失败"))
            }
            runCatching { JSONObject(profile) }.getOrNull()
        } else null
        val profileUserId = profileObj?.optString("userId").orEmpty()

        // 个别插件只回 cookie、不给 id：仍允许登录，只是不能做跨设备一致性校验
        if (profileUserId.isNotBlank() && map["userid"].isNullOrBlank()) map["userid"] = profileUserId
        if (profileUserId.isNotBlank() && map["userid"] != profileUserId) {
            error("凭据与账号不一致（${map["userid"]} ≠ $profileUserId）")
        }

        val nick = profileObj?.optString("nickname").orEmpty()
            .ifEmpty { nickname ?: "" }
            .ifEmpty { null }

        store.save(pluginId, map, nick)
        runCatching {
            runtime.call(sourceId, "auth@1", "restoreSession", JSONArray().put(JSONObject(map)).toString())
        }
        val updated = loadOne(pluginId, AccountView(pluginId = pluginId, name = pluginId))
        val list = _state.value.accounts.map { if (it.pluginId == pluginId) updated else it }
        _state.value = _state.value.copy(accounts = if (list.any { it.pluginId == pluginId }) list else list + updated)
        return nick ?: "登录成功"
    }

    suspend fun logout(pluginId: String) = withContext(Dispatchers.IO) {
        bind(pluginId)?.let { (plugin, sourceId) ->
            runCatching { plugin.runtime?.call(sourceId, "auth@1", "logout", "[]") }
        }
        store.clear(pluginId)
        _state.value = _state.value.copy(
            accounts = _state.value.accounts.map {
                if (it.pluginId == pluginId) AccountView(pluginId = it.pluginId, name = it.name) else it
            }
        )
    }

    /** 平台歌单曲目（定点到该账号所属插件）。 */
    suspend fun playlistSongs(pluginId: String, rawPlaylist: String): List<Track> = withContext(Dispatchers.IO) {
        runCatching {
            val (plugin, sourceId) = bind(pluginId) ?: return@runCatching emptyList()
            val raw = plugin.runtime?.call(
                sourceId, "catalog@1", "getPlaylistDetail",
                JSONArray().put(JSONObject(rawPlaylist)).toString(),
            ) ?: return@runCatching emptyList()
            plugins.tracksFromPlaylistDetail(raw, sourceId)
        }.getOrElse { emptyList() }
    }
}

/**
 * 各平台网页版登录入口。插件实现了 `webLogin` 时用不到它；
 * 没实现的平台（酷狗、波点等）靠宿主开这个页面走通用网页登录。
 */
object WebLoginPages {
    private val pages = mapOf(
        "kugou" to "https://www.kugou.com/",
        "bodian" to "https://www.kuwo.cn/",
        "kuwo" to "https://www.kuwo.cn/",
        "netease" to "https://music.163.com/#/login",
        "qq" to "https://y.qq.com/",
        "migu" to "https://music.migu.cn/v3",
        "bilibili" to "https://passport.bilibili.com/login",
        "qishui" to "https://music.douyin.com/",
        "applemusic" to "https://music.apple.com/",
        "spotify" to "https://accounts.spotify.com/login",
        "youtube-music" to "https://accounts.google.com/",
    )

    fun of(pluginId: String): String? = pages[pluginId]
}
