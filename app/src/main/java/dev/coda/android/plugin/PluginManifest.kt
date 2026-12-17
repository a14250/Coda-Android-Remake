package dev.coda.android.plugin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

/**
 * 插件清单，字段对齐 Coda `Core/Plugins/PluginManifest.swift`。
 * 格式版本当前为 1；权限集合见 [Permissions]。
 */
@Serializable
data class PluginManifest(
    val coda: Int = 1,
    val id: String,
    val name: String = "",
    val version: String = "1.0.0",
    val main: String = "index.js",
    val hosts: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val sources: List<SourceDecl> = emptyList(),
    val secrets: List<String> = emptyList(),
    val legacy: Map<String, String> = emptyMap(),
) {
    @Serializable
    data class SourceDecl(
        val id: String,
        val name: String = "",
        val capabilities: List<String> = emptyList(),
    )

    fun can(permission: String) = permission in permissions
}

object Permissions {
    const val NET = "net"
    const val STORAGE = "storage"
    const val SECRETS = "secrets"
    const val UI_WEB = "ui.web"
    const val FILES_PICK = "files.pick"
    val all = setOf(NET, STORAGE, SECRETS, UI_WEB, FILES_PICK)
}

/** 能力 id（Coda 生态内的接口契约，P0 先支持前两个）。 */
object Capability {
    const val SEARCH = "search@1"
    const val PLAYBACK_AUDIO = "playback.audio@1"
    const val HOME = "coda.home@1"
    const val BROWSE = "coda.browse@1"
    const val CHARTS = "coda.charts@1"
    const val CLOUD = "coda.cloud@1"
    const val COMMENTS = "coda.comments@1"
    const val STATS = "coda.stats@1"
    const val SETTINGS_SYNC = "coda.settingsSync@1"
    const val CATALOG = "catalog@1"
    const val LYRICS = "lyrics@1"
}

/** 已安装插件：目录内是 plugin.json + index.js（与 .codaplugin 包解包后同构）。 */
class InstalledPlugin(
    val manifest: PluginManifest,
    val dir: File,
) {
    /** 由 PluginManager 在加载后注入；未启动时为 null。 */
    var runtime: PluginRuntime? = null

    val mainScript: String by lazy { File(dir, manifest.main).readText() }
    val sourceIds: List<String> get() = manifest.sources.map { it.id }

    private val storageFile = File(dir, "storage.json")

    /** `coda.storage`：每插件独立、上限 4 MB（与 Coda 一致）。 */
    @Synchronized
    fun storage(): MutableMap<String, String> {
        if (!storageFile.exists()) return mutableMapOf()
        return runCatching {
            val text = storageFile.readText()
            CodaJsonMap.decode(text).toMutableMap()
        }.getOrElse { mutableMapOf() }
    }

    @Synchronized
    fun flushStorage(map: Map<String, String>) {
        val text = CodaJsonMap.encode(map)
        if (text.length > 4 * 1024 * 1024) throw IllegalStateException("storage exceeds 4 MB")
        storageFile.writeText(text)
    }

    private val secretsFile = File(dir, "secrets.json")

    /** `coda.secrets`：登录票据等敏感值。P2 先落盘到插件私有目录（未加密），P3 换 Keystore。 */
    @Synchronized
    fun secrets(): MutableMap<String, String> {
        if (!secretsFile.exists()) return mutableMapOf()
        return runCatching { CodaJsonMap.decode(secretsFile.readText()).toMutableMap() }
            .getOrElse { mutableMapOf() }
    }

    @Synchronized
    fun flushSecrets(map: Map<String, String>) {
        secretsFile.writeText(CodaJsonMap.encode(map))
    }
}

internal object CodaJsonMap {
    fun encode(map: Map<String, String>): String =
        map.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"${k.replace("\\", "\\\\").replace("\"", "\\\"")}\":\"${v.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        }

    fun decode(text: String): Map<String, String> {
        val json = kotlinx.serialization.json.Json.parseToJsonElement(text)
        return (json as? kotlinx.serialization.json.JsonObject)?.mapValues { it.value.toString().trim('"') } ?: emptyMap()
    }
}

/** 插件声明的可访问域名 → 用于 net 白名单校验。 */
@Serializable
data class HostRule(@SerialName("host") val host: String)
