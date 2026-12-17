package dev.coda.android.lyrics

import dev.coda.android.model.CodaJson
import dev.coda.android.model.Track
import dev.coda.android.plugin.InstalledPlugin
import dev.coda.android.plugin.PluginManager
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 歌词来源：走插件的 `lyrics@1.getLyrics(song)`，返回结构见 `PluginSDK/coda.d.ts:175`。
 *
 * 优先用 `main`（逐字格式），P1 只消费 `lrc`（逐行）；`translation` 留给 P2 做原文下方双语。
 * 找不到时返回空列表，界面显示「暂无歌词」而不是报错。
 */
class LyricsSource(private val plugins: PluginManager) {

    /** 原始 LRC 文本，供下载时写成同名 `.lrc`。 */
    fun loadRaw(track: Track): String? {
        val plugin = lyricsPlugin(track.source) ?: return null
        val sourceId = track.source.ifBlank { plugin.manifest.sources.first().id }
        val song = org.json.JSONObject()
            .put("id", track.idText.ifEmpty { track.id.toString() })
            .put("title", track.name)
            .put("artists", track.artistNames)
            .put("album", track.album.name)
            .put("durationMs", track.durationMs)
        val raw = runCatching {
            plugin.runtime?.call(sourceId, "lyrics@1", "getLyrics", org.json.JSONArray().put(song).toString())
        }.getOrNull() ?: return null
        val obj = runCatching { CodaJson.json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        return obj["lrc"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    }

    fun load(track: Track): List<LyricsParser.Line> {
        val plugin = lyricsPlugin(track.source) ?: return emptyList()
        val sourceId = track.source.ifBlank { plugin.manifest.sources.first().id }
        val song = org.json.JSONObject()
            .put("id", track.idText.ifEmpty { track.id.toString() })
            .put("title", track.name)
            .put("artists", track.artistNames)
            .put("album", track.album.name)
            .put("durationMs", track.durationMs)
        val raw = runCatching {
            plugin.runtime?.call(sourceId, "lyrics@1", "getLyrics", org.json.JSONArray().put(song).toString())
        }.getOrNull() ?: return emptyList()

        val obj = runCatching { CodaJson.json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        if (obj["instrumental"]?.jsonPrimitive?.content == "true") return emptyList()
        val lrc = obj["lrc"]?.jsonPrimitive?.content
        if (!lrc.isNullOrBlank()) return LyricsParser.parse(lrc)
        // 只有加密/逐字格式时，P1 先返回空，等 P4 接上 decrypt.lyrics
        return emptyList()
    }

    private fun lyricsPlugin(sourceId: String): InstalledPlugin? {
        val all = plugins.loadAll()
        fun hasLyrics(p: InstalledPlugin) =
            p.manifest.sources.any { s -> s.capabilities.any { it == "lyrics@1" } }
        // 优先用同一音源取词：跨源传 songId 大概率取不到
        return all.firstOrNull { p -> hasLyrics(p) && p.manifest.sources.any { it.id == sourceId } }
            ?: all.firstOrNull { p -> hasLyrics(p) }
    }
}
