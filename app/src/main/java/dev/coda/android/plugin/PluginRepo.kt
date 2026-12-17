package dev.coda.android.plugin

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 插件源索引里的一条记录（对应 index.json 的 `plugins[]`）。 */
data class RepoEntry(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val url: String,
    val sha256: String,
    /** 源里可选的登录方式标注：qr / sms / web。没有就留给运行时探测。 */
    val login: List<String> = emptyList(),
)

/**
 * 插件源客户端。
 *
 * 源格式（和 Coda 官方插件源一致）：
 * `{ "name": "...", "plugins": [{ id, name, version, description, url, sha256 }] }`
 * 包是 `.codaplugin`，本质是 zip（plugin.json + index.js）。
 */
class PluginRepo(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {

    fun index(repoUrl: String): Pair<String, List<RepoEntry>> {
        // 国内直连 raw.githubusercontent.com 常年被墙，先把地址换成可达镜像再逐个重试。
        val candidates = mirrors(repoUrl)
        val errors = mutableListOf<String>()
        for (url in candidates) {
            val text = try {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    resp.body?.string() ?: error("空响应")
                }
            } catch (e: Exception) {
                errors += "${host(url)}: ${e.message ?: e::class.java.simpleName}"
                continue
            }
            val root = try {
                JSONObject(text)
            } catch (e: Exception) {
                errors += "${host(url)}: 不是合法 JSON"
                continue
            }
            val plugins = root.optJSONArray("plugins")
            if (plugins == null) {
                errors += "${host(url)}: 缺少 plugins 字段"
                continue
            }
            val out = mutableListOf<RepoEntry>()
            for (i in 0 until plugins.length()) {
                val o = plugins.optJSONObject(i) ?: continue
                val pkg = o.optString("url").ifEmpty { o.optString("package") }
                if (pkg.isEmpty()) continue
                out += RepoEntry(
                    id = o.optString("id").ifEmpty { pkg.substringAfterLast('/').removeSuffix(".codaplugin") },
                    name = localized(o.opt("name")),
                    version = o.optString("version"),
                    description = localized(o.opt("description")),
                    url = pkg,
                    sha256 = o.optString("sha256"),
                    login = o.optJSONArray("login")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                    }.orEmpty(),
                )
            }
            return localized(root.opt("name")).ifEmpty { "插件源" } to out
        }
        error("所有镜像都失败了：" + errors.joinToString("；"))
    }

    /** raw.githubusercontent.com/OWNER/REPO/BRANCH/PATH → 若干条可尝试的镜像地址。 */
    private fun mirrors(raw: String): List<String> {
        val out = mutableListOf<String>()
        val gh = Regex("^https?://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$")
            .find(raw)?.groupValues
        if (gh != null) {
            val (_, owner, repo, branch, path) = gh
            out += "https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$path"
            out += "https://fastly.jsdelivr.net/gh/$owner/$repo@$branch/$path"
            out += "https://gcore.jsdelivr.net/gh/$owner/$repo@$branch/$path"
        }
        out += raw
        out += "https://ghfast.top/$raw"
        out += "https://gh-proxy.com/$raw"
        return out.distinct()
    }

    private fun host(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url.take(24)

    /** 下载并校验 sha256（源里给了就必须对上，防中间人替换包）。 */
    fun download(entry: RepoEntry, dir: File): File {
        dir.mkdirs()
        val target = File(dir, "${entry.id}-${entry.sha256.take(8).ifEmpty { "latest" }}.codaplugin")
        http.newCall(Request.Builder().url(entry.url).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("下载失败 HTTP ${resp.code}")
            val body = resp.body ?: error("下载失败：空响应")
            target.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
        if (entry.sha256.isNotEmpty()) {
            val actual = sha256(target)
            if (!actual.equals(entry.sha256, ignoreCase = true)) {
                target.delete()
                error("校验失败：期望 ${entry.sha256.take(12)}… 实际 ${actual.take(12)}…")
            }
        }
        return target
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun localized(value: Any?): String = when (value) {
        is String -> value
        is JSONObject -> value.optString("zh-Hans").ifEmpty { value.optString("en") }.ifEmpty {
            value.keys().asSequence().firstOrNull()?.let { value.optString(it) }.orEmpty()
        }
        else -> ""
    }
}
