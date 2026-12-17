package dev.coda.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 与 Coda `Sources/Coda/Core/Models/Track.swift:40` 同构。
 * 键名兼容 netease 风格（ar/al/dt/alia/tns/mv/no/cd）与统一写法。
 */
@Serializable
data class Track(
    val id: Long,
    val name: String = "",
    @SerialName("ar") val artists: List<ArtistRef> = emptyList(),
    @SerialName("al") val album: AlbumRef = AlbumRef(),
    @SerialName("dt") val durationMs: Long = 0,
    @SerialName("alia") val alias: List<String> = emptyList(),
    @SerialName("tns") val transNames: List<String> = emptyList(),
    val fee: Int = 0,
    @SerialName("mv") val mvId: Long = 0,
    val no: Int = 0,
    val cd: String? = null,
    val noCopyright: Boolean = false,
    val isCloud: Boolean = false,
    /** 插件私有字段，原样回传（Coda 的 `platformSong` 等价物）。 */
    val data: Map<String, String> = emptyMap(),
    val source: String = "",
    /** 插件返回的 Song 原始 JSON；取流时原样送回，保证 `data` 等私有字段不丢。 */
    val raw: String = "",
    /**
     * 插件给的原始 id 文本。酷狗等平台是 16 进制串，转 Long 会被哈希、回传就取不到流，
     * 所以真正用于取流/建键的是这个字段，[id] 只做界面比较用途。
     */
    val idText: String = "",
) {
    val artistNames: String get() = artists.joinToString(" / ") { it.name }

    /** 跨平台唯一键：`source:idText`。 */
    val key: String get() = "$source:" + idText.ifEmpty { id.toString() }
}

@Serializable
data class ArtistRef(val id: Long = 0, val name: String = "")

@Serializable
data class AlbumRef(
    val id: Long = 0,
    val name: String = "",
    @SerialName("picUrl") val coverUrl: String? = null,
)

/** 插件返回的音频源（对应 `playback.audio@1.getAudioSource`）。 */
@Serializable
data class AudioSource(
    val url: String,
    val quality: String = "standard",
    val encryption: Encryption? = null,
) {
    @Serializable
    data class Encryption(val scheme: String, val key: String? = null)
}

object CodaJson {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        isLenient = true
    }
}
