package dev.coda.android.plugin

import android.content.Context
import android.util.Log
import dev.coda.android.model.AlbumRef
import dev.coda.android.model.ArtistRef
import dev.coda.android.model.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 插件管理：安装、枚举、启动、调用。
 *
 * 目录结构：filesDir/plugins/<pluginId>/{plugin.json,index.js,...}
 * `.codaplugin` 包就是这段目录的 zip（与 Coda 的包格式一致）。
 *
 * 清单解析刻意不用 kotlinx 反序列化：plugin.json 里的 `name` / `description`
 * 是本地化映射（{"zh-Hans":…,"en":…}），字段还随版本增删，用 JSONObject 取需要的键更稳。
 */
class PluginManager(private val context: Context) {

    private val root = File(context.filesDir, "plugins").apply { mkdirs() }
    private val prelude: String by lazy {
        context.assets.open("prelude.js").bufferedReader().use { it.readText() }
    }
    private val loaded = mutableMapOf<String, InstalledPlugin>()

    /**
     * 插件集合的版本号：装/卸/启停/切当前都 +1。
     * 界面订阅它做实时刷新，不用杀进程重进。
     */
    private val _revision = kotlinx.coroutines.flow.MutableStateFlow(0)
    val revision: kotlinx.coroutines.flow.StateFlow<Int> = _revision

    private fun bump() { _revision.value = _revision.value + 1 }
    val repo = PluginRepo()

    init {
        installBundled()
    }

    /** 首次启动把随包携带的示例插件铺到 filesDir（等价于用户手动装 .codaplugin）。 */
    private fun installBundled() {
        val bundled = runCatching { context.assets.list("plugins")?.toList() ?: emptyList() }
            .getOrDefault(emptyList())
        for (id in bundled) {
            // 缺哪个补哪个（升级时会补进新随包插件），已有目录不覆盖用户已装版本
            if (File(root, "$id/plugin.json").exists()) continue
            val dir = File(root, id).apply { mkdirs() }
            runCatching { copyAssetTree("plugins/$id", dir) }
                .onFailure { Log.e(TAG, "install bundled plugin $id failed", it) }
                .onSuccess { Log.i(TAG, "bundled plugin installed: $id") }
        }
    }

    private fun copyAssetTree(assetPath: String, target: File) {
        val children = context.assets.list(assetPath) ?: return
        if (children.isEmpty()) {
            context.assets.open(assetPath).use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
            return
        }
        target.mkdirs()
        for (child in children) copyAssetTree("$assetPath/$child", File(target, child))
    }

    fun installed(): List<File> = root.listFiles()?.filter { File(it, "plugin.json").exists() } ?: emptyList()

    /** 已停用的插件不参与加载（列表里仍显示，便于重新启用）。 */
    fun isEnabled(id: String): Boolean =
        id !in context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_DISABLED, emptySet())!!.toSet()

    fun setEnabled(id: String, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = prefs.getStringSet(KEY_DISABLED, emptySet())!!.toMutableSet()
        if (enabled) now.remove(id) else now.add(id)
        prefs.edit().putStringSet(KEY_DISABLED, now).apply()
        if (!enabled) loaded.remove(id)
        bump()
    }

    /** 按 id 取某个插件（不看"当前音源"），登录与歌单要多账号并存，必须能定点访问。 */
    fun plugin(id: String): InstalledPlugin? {
        val dir = installed().firstOrNull { it.name == id } ?: return null
        return runCatching { load(dir) }.getOrNull()
    }

    fun loadAll(): List<InstalledPlugin> = installed().filter { isEnabled(it.name) }.mapNotNull { dir ->
        runCatching { load(dir) }.onFailure { Log.e(TAG, "load ${dir.name} failed", it) }.getOrNull()
    }

    fun load(dir: File): InstalledPlugin {
        loaded[dir.name]?.let { return it }
        val manifest = parseManifest(JSONObject(File(dir, "plugin.json").readText()), dir.name)
        val plugin = InstalledPlugin(manifest, dir)
        val runtime = PluginRuntime(plugin, context, prelude)
        plugin.runtime = runtime
        runtime.start()
        loaded[dir.name] = plugin
        return plugin
    }

    private fun parseManifest(o: JSONObject, fallbackId: String): PluginManifest {
        val hosts = mutableListOf<String>()
        o.optJSONArray("hosts")?.let { arr -> for (i in 0 until arr.length()) hosts += arr.optString(i) }
        val perms = mutableListOf<String>()
        o.optJSONArray("permissions")?.let { arr -> for (i in 0 until arr.length()) perms += arr.optString(i) }
        val sources = mutableListOf<PluginManifest.SourceDecl>()
        o.optJSONArray("sources")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val caps = mutableListOf<String>()
                s.optJSONArray("capabilities")?.let { c ->
                    for (j in 0 until c.length()) caps += c.optString(j)
                }
                // 社区插件通常用 requires 声明（本仓库 12 个插件都是），两者都认
                s.optJSONArray("requires")?.let { c ->
                    for (j in 0 until c.length()) caps += c.optString(j)
                }
                sources += PluginManifest.SourceDecl(
                    id = s.optString("id", fallbackId),
                    name = localized(s.opt("name")),
                    capabilities = caps,
                )
            }
        }
        return PluginManifest(
            coda = o.optInt("coda", 1),
            id = o.optString("id", fallbackId),
            name = localized(o.opt("name")),
            version = o.optString("version", "1.0.0"),
            main = o.optString("main", "index.js"),
            hosts = hosts,
            permissions = perms,
            sources = sources,
        )
    }

    /** `name` 可能是字符串，也可能是 {"zh-Hans":…,"en":…}。 */
    private fun localized(value: Any?): String = when (value) {
        is String -> value
        is JSONObject -> value.optString("zh-Hans").ifEmpty { value.optString("en") }.ifEmpty {
            value.keys().asSequence().firstOrNull()?.let { value.optString(it) }.orEmpty()
        }
        else -> ""
    }

    fun installFromZip(zip: File, targetId: String = zip.nameWithoutExtension) {
        val dir = File(root, targetId)
        if (dir.exists()) dir.deleteRecursively()
        dir.mkdirs()
        ZipInputStream(zip.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val out = File(dir, entry.name)
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zis.copyTo(it) }
                }
                entry = zis.nextEntry
            }
        }
        loaded.remove(targetId)
    }

    fun installedIds(): Set<String> = installed().map { it.name }.toSet()

    /** 已装插件列表（含停用项），(目录 id, 显示名, 是否启用, 是否当前)。 */
    fun installedDetailed(): List<PluginRow> = installed().map { dir ->
        val name = runCatching {
            parseManifest(JSONObject(File(dir, "plugin.json").readText()), dir.name).name
        }.getOrNull().orEmpty()
        PluginRow(
            id = dir.name,
            name = name.ifEmpty { dir.name },
            enabled = isEnabled(dir.name),
            current = currentSourceId() == dir.name,
        )
    }

    /** 已安装音源：(目录 id, 显示名)。 */
    fun installedSources(): List<Pair<String, String>> = installed().map { dir ->
        val name = runCatching {
            parseManifest(JSONObject(File(dir, "plugin.json").readText()), dir.name).name
        }.getOrNull().orEmpty()
        dir.name to name.ifEmpty { dir.name }
    }

    /** 从插件源安装（下载 → 校验 sha256 → 解包 → 启动）。 */
    fun installFromRepo(entry: RepoEntry): InstalledPlugin {
        val tmp = File(context.cacheDir, "repo")
        val zip = repo.download(entry, tmp)
        uninstall(entry.id)
        installFromZip(zip, entry.id)
        zip.delete()
        val plugin = load(File(root, entry.id))
        Log.i(TAG, "installed ${entry.id} ${entry.version}")
        bump()
        return plugin
    }

    /**
     * 本地插件包导入。一个 .json 文件可以装一个或多个插件：
     *   {"format":"coda.plugins/1","plugins":[{"id":"kugou","files":{"plugin.json":"...","index.js":"..."}}]}
     * 也接受直接写 {"id":..,"plugin":{...},"code":"..."} 的单插件形式，或一个数组。
     */
    fun importBundleJson(text: String): List<String> {
        val top = runCatching { org.json.JSONTokener(text).nextValue() }.getOrNull()
            ?: throw IllegalArgumentException("不是合法的 JSON")
        val items: List<JSONObject> = when (top) {
            is JSONArray -> (0 until top.length()).mapNotNull { top.optJSONObject(it) }
            is JSONObject -> {
                val inner = top.optJSONArray("plugins")
                when {
                    inner != null -> (0 until inner.length()).mapNotNull { inner.optJSONObject(it) }
                    top.has("files") || top.has("code") -> listOf(top)
                    else -> throw IllegalArgumentException("包里没有 plugins 字段")
                }
            }
            else -> throw IllegalArgumentException("包格式不认识")
        }
        if (items.isEmpty()) throw IllegalArgumentException("包里没有插件")
        val done = mutableListOf<String>()
        for (o in items) {
            val id = o.optString("id").ifEmpty { o.optJSONObject("plugin")?.optString("id").orEmpty() }
            if (id.isBlank() || id.contains("..") || id.contains('/') || id.contains('\\')) continue
            val dir = File(root, id)
            dir.deleteRecursively()
            dir.mkdirs()
            val files = o.optJSONObject("files")
            if (files != null) {
                for (key in files.keys()) {
                    val rel = key.replace('\\', '/')
                    val parts = rel.split("/")
                    if (rel.startsWith("/") || parts.any { it.isEmpty() || it == ".." }) continue
                    val out = File(dir, rel)
                    out.parentFile?.mkdirs()
                    out.writeText(files.optString(key))
                }
            } else {
                val manifest = o.optJSONObject("plugin") ?: JSONObject()
                    .put("id", id)
                    .put("name", o.optString("name").ifEmpty { id })
                    .put("version", o.optString("version").ifEmpty { "1.0.0" })
                    .put("description", o.optString("description"))
                    .put("main", o.optString("main").ifEmpty { "index.js" })
                File(dir, "plugin.json").writeText(manifest.toString(2))
                File(dir, "index.js").writeText(o.optString("code"))
            }
            if (!File(dir, "plugin.json").exists()) {
                dir.deleteRecursively()
                continue
            }
            loaded.remove(id)?.runtime?.stop()
            done.add(id)
        }
        if (done.isEmpty()) throw IllegalArgumentException("包里没有可用的插件")
        bump()
        return done
    }

    /** 把一个插件目录打包成导出用的 JSON 片段（设置页「导出」用）。 */
    fun exportPluginJson(id: String): String? {
        val dir = File(root, id)
        if (!dir.exists()) return null
        val files = JSONObject()
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(dir).path.replace('\\', '/')
            if (rel.startsWith("license", true) || rel.startsWith("readme", true)) return@forEach
            files.put(rel, f.readText())
        }
        return JSONObject().put("id", id).put("files", files).toString()
    }

    fun uninstall(id: String) {
        loaded.remove(id)?.runtime?.stop()
        val dir = File(root, id)
        if (dir.exists()) dir.deleteRecursively()
        bump()
    }

    /** 把某个插件设为当前音源（记忆到 prefs，下次启动仍用它）。 */
    fun prefer(id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SOURCE, id).apply()
        bump()
    }

    private fun preferred(): String? {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SOURCE, null)
        if (saved != null) return saved
        // 没选过：随包的酷狗优先（国内可直接搜、多数曲目免登录可播）
        val ids = installed().map { it.name }
        if ("kugou" in ids) return "kugou"
        return null
    }

    fun savedRepoUrl(): String {
        val v = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_REPO, null).orEmpty().trim()
        // 旧版本把官方源/自建源写进过 prefs，这里直接当作"没填"，不再当内置源用
        val legacy = setOf(
            "https://raw.githubusercontent.com/meizijiu-18/coda-plugins/main/index.json",
            "https://aka.doubaocdn.com/s/rRrSf33eF8",
        )
        return if (v in legacy) "" else v
    }

    fun rememberRepoUrl(url: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_REPO, url).apply()
    }

    fun currentSourceId(): String? = searchSource()?.first?.manifest?.id

    /** 当前音源：优先用户选过的，否则第一个可用插件。 */
    /** 当前音源：第一个可用的插件源（P0 单源，P2 做多源切换）。 */
    fun searchSource(): Pair<InstalledPlugin, String>? {
        val all = loadAll()
        preferred()?.let { want ->
            all.firstOrNull { it.manifest.id == want || it.dir.name == want }?.let { p ->
                val src = p.manifest.sources.firstOrNull { it.capabilities.isEmpty() || Capability.SEARCH in it.capabilities }
                    ?: p.manifest.sources.firstOrNull()
                if (src != null) return p to src.id
            }
        }
        for (p in all) {
            val source = p.manifest.sources.firstOrNull { it.capabilities.isEmpty() || Capability.SEARCH in it.capabilities }
                ?: p.manifest.sources.firstOrNull()
                ?: continue
            return p to source.id
        }
        return null
    }

    fun search(keyword: String, limit: Int = 30): List<Track> {
        val (plugin, sourceId) = searchSource() ?: return emptyList()
        val args = JSONArray().put(keyword).put(limit).put(0).toString()
        val raw = plugin.runtime?.call(sourceId, Capability.SEARCH, "searchSongs", args) ?: return emptyList()
        val items = runCatching {
            JSONObject(raw).optJSONArray("items") ?: JSONArray()
        }.getOrElse { return emptyList() }
        val out = mutableListOf<Track>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            out += songToTrack(o, sourceId)
        }
        return out
    }

    /**
     * 首页内容：`coda.charts@1.getToplists()` 取榜单，再用 `catalog@1.getPlaylistDetail(item)`
     * 展开第一个榜单的歌曲。和 Coda 的首页一样，"打开就有歌"，不依赖用户先搜索。
     */
    fun homeSongs(limit: Int = 40): List<Track> {
        val (plugin, sourceId) = searchSource() ?: throw IllegalStateException("没有装载任何插件")
        val runtime = plugin.runtime ?: throw IllegalStateException("插件运行时未启动")
        val listsRaw = runtime.call(sourceId, Capability.CHARTS, "getToplists", "[]")
        val lists = runCatching { JSONArray(listsRaw) }.getOrElse {
            throw IllegalStateException("插件返回的榜单格式不对：${listsRaw.take(60)}")
        }
        if (lists.length() == 0) return emptyList()
        val first = lists.optJSONObject(0) ?: return emptyList()
        val detailRaw = runtime.call(
            sourceId, Capability.CATALOG, "getPlaylistDetail", JSONArray().put(first).toString()
        )
        val detail = runCatching { JSONObject(detailRaw) }.getOrElse {
            throw IllegalStateException("榜单详情解析失败：${detailRaw.take(60)}")
        }
        val songs = detail.optJSONArray("songs") ?: detail.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(songs.length(), limit)) {
            songs.optJSONObject(i)?.let { out += songToTrack(it, sourceId) }
        }
        return out
    }

    /** 把 `catalog@1.getPlaylistDetail` 的返回展开成 Track 列表。 */
    fun tracksFromPlaylistDetail(raw: String, sourceId: String, limit: Int = 500): List<Track> {
        val detail = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val songs = detail.optJSONArray("songs") ?: detail.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(songs.length(), limit)) {
            songs.optJSONObject(i)?.let { out += songToTrack(it, sourceId) }
        }
        return out
    }

    /** Song（插件契约）→ Track（宿主模型）；原始 JSON 留在 raw 里，回传时原样送回。 */
    private fun songToTrack(o: JSONObject, sourceId: String): Track {        val idText = o.opt("id")?.toString().orEmpty()
        val artists = mutableListOf<ArtistRef>()
        when (val ar = o.opt("artists") ?: o.opt("ar")) {
            is JSONArray -> for (i in 0 until ar.length()) {
                when (val one = ar.opt(i)) {
                    is JSONObject -> artists += ArtistRef(
                        id = one.optString("id").toLongOrNull() ?: 0L,
                        name = one.optString("name"),
                    )
                    is String -> artists += ArtistRef(name = one)
                }
            }
            is String -> artists += ArtistRef(name = ar)
        }
        val albumObj = o.optJSONObject("album") ?: o.optJSONObject("al")
        val album = AlbumRef(
            id = albumObj?.optString("id")?.toLongOrNull() ?: 0L,
            name = albumObj?.optString("name").orEmpty(),
            coverUrl = (albumObj?.optString("coverUrl").orEmpty().ifEmpty { albumObj?.optString("picUrl").orEmpty() })
                .ifEmpty { o.optString("coverUrl") }
                .takeIf { it.isNotEmpty() },
        )
        val duration = when {
            o.has("durationMs") -> o.optLong("durationMs")
            o.has("dt") -> o.optLong("dt")
            else -> 0L
        }
        return Track(
            id = idText.toLongOrNull() ?: idText.hashCode().toLong(),
            name = o.optString("title").ifEmpty { o.optString("name") },
            artists = artists,
            album = album,
            durationMs = duration,
            source = sourceId,
            raw = o.toString(),
            idText = idText,
        )
    }

    data class AudioPick(val url: String, val quality: String)

    /**
     * 按音质梯度取流：首选档位拿不到（版权/会员/接口报错）就自动往下降。
     * 返回实际拿到的档位，界面才能如实显示"这次是极高还是标准"。
     */
    fun resolveAudio(
        track: Track,
        preferred: String,
        downgrade: Boolean = true,
    ): AudioPick? {
        for (q in dev.coda.android.data.CodaSettings.ladder(preferred, downgrade)) {
            val url = runCatching { audioUrl(track, q) }.getOrNull()
            if (!url.isNullOrBlank()) return AudioPick(url, q)
        }
        return null
    }

    fun audioUrl(track: Track, quality: String = "standard"): String? {
        // 取流必须回到"这首歌是从哪个源搜出来的"那个插件：
        // 用当前音源去解别的源的 trackId，参数对不上，只会拿到空地址。
        val owner = track.source.takeIf { it.isNotBlank() }?.let { src ->
            plugin(src)?.let { p ->
                val sid = p.manifest.sources.firstOrNull { it.capabilities.isEmpty() || Capability.PLAYBACK_AUDIO in it.capabilities }
                    ?: p.manifest.sources.firstOrNull()
                if (sid != null) p to sid.id else null
            }
        }
        val (plugin, sourceId) = owner ?: searchSource() ?: return null
        // 优先原样回传插件给的 Song（`data.preview` 之类的私有字段只在这里有用）。
        val item: JSONObject = if (track.raw.isNotEmpty()) {
            runCatching { JSONObject(track.raw) }.getOrElse { minimalSong(track, sourceId) }
        } else {
            minimalSong(track, sourceId)
        }
        val args = JSONArray().put(item).put(quality).toString()
        val raw = plugin.runtime?.call(sourceId, Capability.PLAYBACK_AUDIO, "getAudioSource", args) ?: return null
        return runCatching { JSONObject(raw).optString("url").takeIf { it.isNotEmpty() } }.getOrNull()
    }

    private fun minimalSong(track: Track, sourceId: String) = JSONObject()
        .put("id", track.idText.ifEmpty { track.id.toString() })
        .put("title", track.name)
        .put("artists", JSONArray().put(JSONObject().put("name", track.artistNames)))
        .put("durationMs", track.durationMs)
        .put("source", sourceId)

    companion object {
        private const val TAG = "CodaPluginManager"
        private const val PREFS = "coda_plugins"
        private const val KEY_SOURCE = "source_id"
        private const val KEY_DISABLED = "disabled_ids"
        private const val KEY_REPO = "repo_url"
        /** 出厂不预置任何插件源：地址一律由用户自己填，或从本地 JSON 包导入。 */
        const val DEFAULT_REPO = ""

        /** 自建的全量源：12 个插件重新打包 + sha256 + 登录方式标注（qr/sms/web）。 */
        /** 已废弃的内置源，保留常量仅为兼容旧安装里存下的值。 */
        const val SELF_REPO = ""
    }
}

data class PluginRow(val id: String, val name: String, val enabled: Boolean, val current: Boolean)
