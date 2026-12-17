package dev.coda.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全局偏好：音质策略 + 下载相关开关。
 *
 * 音质用插件契约里的 `Quality` 词表（standard/higher/exhigh/lossless/hires），
 * "自动择优"指首选档位拿不到时沿梯度往下降，直到能取到流为止。
 */
class CodaSettings(context: Context) {

    private val prefs = context.getSharedPreferences("coda_settings", Context.MODE_PRIVATE)

    private val _playQuality = MutableStateFlow(prefs.getString(KEY_PLAY, "exhigh") ?: "exhigh")
    val playQuality: StateFlow<String> = _playQuality.asStateFlow()

    private val _downloadQuality = MutableStateFlow(prefs.getString(KEY_DOWNLOAD, "exhigh") ?: "exhigh")
    val downloadQuality: StateFlow<String> = _downloadQuality.asStateFlow()

    private val _autoDowngrade = MutableStateFlow(prefs.getBoolean(KEY_AUTO, true))
    val autoDowngrade: StateFlow<Boolean> = _autoDowngrade.asStateFlow()

    private val _statusLyric = MutableStateFlow(prefs.getBoolean(KEY_STATUS_LYRIC, true))
    val statusLyric: StateFlow<Boolean> = _statusLyric.asStateFlow()

    private val _islandLyric = MutableStateFlow(prefs.getBoolean(KEY_ISLAND_LYRIC, false))
    val islandLyric: StateFlow<Boolean> = _islandLyric.asStateFlow()

    private val _splitFolders = MutableStateFlow(prefs.getBoolean(KEY_SPLIT, false))
    val splitFolders: StateFlow<Boolean> = _splitFolders.asStateFlow()

    private val _saveSidecars = MutableStateFlow(prefs.getBoolean(KEY_SIDECARS, true))
    val saveSidecars: StateFlow<Boolean> = _saveSidecars.asStateFlow()

    /** 玻璃质感：frosted 磨砂 / clear 通透 / solid 实色。 */
    private val _glassMode = MutableStateFlow(prefs.getString(KEY_GLASS_MODE, "frosted") ?: "frosted")
    val glassMode: StateFlow<String> = _glassMode.asStateFlow()

    /** 玻璃不透明度（30–100 的百分比整数）。 */
    private val _glassAlpha = MutableStateFlow(prefs.getInt(KEY_GLASS_ALPHA, 62))
    val glassAlpha: StateFlow<Int> = _glassAlpha.asStateFlow()

    /** 实时背景模糊半径（dp），0 表示不模糊。 */
    private val _glassBlur = MutableStateFlow(prefs.getInt(KEY_GLASS_BLUR, 26))
    val glassBlur: StateFlow<Int> = _glassBlur.asStateFlow()

    fun setPlayQuality(q: String) {
        prefs.edit().putString(KEY_PLAY, q).apply()
        _playQuality.value = q
    }

    fun setDownloadQuality(q: String) {
        prefs.edit().putString(KEY_DOWNLOAD, q).apply()
        _downloadQuality.value = q
    }

    fun setAutoDowngrade(on: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO, on).apply()
        _autoDowngrade.value = on
    }

    /** 通知栏里显示当前歌词行。 */
    fun setStatusLyric(on: Boolean) {
        prefs.edit().putBoolean(KEY_STATUS_LYRIC, on).apply()
        _statusLyric.value = on
    }

    /** 状态栏下方悬浮胶囊歌词（需悬浮窗权限）。 */
    fun setIslandLyric(on: Boolean) {
        prefs.edit().putBoolean(KEY_ISLAND_LYRIC, on).apply()
        _islandLyric.value = on
    }

    /** 歌曲 / 歌词 / 封面 各自建子文件夹，而不是全铺在一层。 */
    fun setSplitFolders(on: Boolean) {
        prefs.edit().putBoolean(KEY_SPLIT, on).apply()
        _splitFolders.value = on
    }

    fun setSaveSidecars(on: Boolean) {
        prefs.edit().putBoolean(KEY_SIDECARS, on).apply()
        _saveSidecars.value = on
    }

    fun setGlassMode(mode: String) {
        prefs.edit().putString(KEY_GLASS_MODE, mode).apply()
        _glassMode.value = mode
    }

    fun setGlassAlpha(percent: Int) {
        val v = percent.coerceIn(30, 100)
        prefs.edit().putInt(KEY_GLASS_ALPHA, v).apply()
        _glassAlpha.value = v
    }

    fun setGlassBlur(dp: Int) {
        val v = dp.coerceIn(0, 60)
        prefs.edit().putInt(KEY_GLASS_BLUR, v).apply()
        _glassBlur.value = v
    }

    /** 是否已经引导过选择下载目录（只弹一次，不骚扰）。 */
    var folderAsked: Boolean
        get() = prefs.getBoolean(KEY_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED, value).apply()

    companion object {
        private const val KEY_PLAY = "quality_play"
        private const val KEY_DOWNLOAD = "quality_download"
        private const val KEY_AUTO = "quality_auto"
        private const val KEY_SIDECARS = "download_sidecars"
        private const val KEY_SPLIT = "download_split_folders"
        private const val KEY_STATUS_LYRIC = "lyric_status_bar"
        private const val KEY_ISLAND_LYRIC = "lyric_island"

        const val DIR_SONGS = "歌曲"
        const val DIR_LYRICS = "歌词"
        const val DIR_COVERS = "封面"
        private const val KEY_ASKED = "download_folder_asked"
        private const val KEY_GLASS_MODE = "glass_mode"
        private const val KEY_GLASS_ALPHA = "glass_alpha"
        private const val KEY_GLASS_BLUR = "glass_blur"

        /** 界面上的档位（顺序即梯度，从高到低）。 */
        val options: List<Pair<String, String>> = listOf(
            "hires" to "Hi-Res",
            "lossless" to "无损",
            "exhigh" to "极高",
            "higher" to "较高",
            "standard" to "标准",
        )

        fun label(q: String): String = options.firstOrNull { it.first == q }?.second ?: q

        /** 从 preferred 开始往下降的尝试序列。 */
        fun ladder(preferred: String, downgrade: Boolean): List<String> {
            val all = options.map { it.first }
            val idx = all.indexOf(preferred).coerceAtLeast(0)
            return if (downgrade) all.drop(idx) + all.take(idx) else listOf(preferred)
        }
    }
}
