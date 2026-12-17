package dev.coda.android.data

import android.content.Context
import dev.coda.android.model.Track
import dev.coda.android.plugin.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 下载中心：多选批量下载的调度层。
 *
 * 单条串行执行（并发取流容易被平台限速，也会把插件 WebView 的调用超时打满），
 * 队列与进度在内存里以 StateFlow 暴露给界面，成功后落一条 [DownloadEntity] 记录。
 */
class DownloadCenter(
    private val context: Context,
    private val plugins: PluginManager,
    private val library: LibraryRepository,
    private val downloader: Downloader,
    private val settings: CodaSettings,
    private val lyrics: dev.coda.android.lyrics.LyricsSource,
) {

    enum class State { PENDING, RUNNING, DONE, FAILED }

    data class Task(
        val trackKey: String,
        val title: String,
        val artist: String,
        val coverUrl: String?,
        val track: Track,
        val state: State = State.PENDING,
        val progress: Float = 0f,
        val message: String? = null,
        val quality: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ConcurrentLinkedQueue<Track>()

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    val activeCount: Int get() = _tasks.value.count { it.state == State.PENDING || it.state == State.RUNNING }

    fun enqueue(tracks: List<Track>, quality: String? = null) {
        val want = quality ?: settings.downloadQuality.value
        if (tracks.isEmpty()) return
        val existing = _tasks.value.map { it.trackKey }.toMutableSet()
        val fresh = tracks.filter { t ->
            val key = keyOf(t)
            val isNew = existing.add(key)
            isNew
        }
        if (fresh.isEmpty()) return
        _tasks.value = _tasks.value + fresh.map {
            Task(
                trackKey = keyOf(it),
                title = it.name.ifBlank { "(未命名)" },
                artist = it.artistNames,
                coverUrl = it.album.coverUrl,
                track = it,
                quality = want,
            )
        }
        fresh.forEach { queue.add(it) }
        scope.launch { drain() }
    }

    fun retry(trackKey: String) {
        val task = _tasks.value.firstOrNull { it.trackKey == trackKey } ?: return
        if (task.state != State.FAILED) return
        update(trackKey) { it.copy(state = State.PENDING, progress = 0f, message = null) }
        queue.add(task.track)
        scope.launch { drain() }
    }

    fun remove(trackKey: String) {
        _tasks.value = _tasks.value.filterNot { it.trackKey == trackKey }
        queue.removeAll { keyOf(it) == trackKey }
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filter { it.state == State.PENDING || it.state == State.RUNNING }
    }

    /** 串行消费队列；重入只会有一个协程在跑。 */
    private suspend fun drain() {
        if (!mutex.tryLock()) return
        try {
            while (true) {
                val track = queue.poll() ?: break
                runOne(track)
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun runOne(track: Track) {
        val key = keyOf(track)
        update(key) { it.copy(state = State.RUNNING, progress = 0f) }
        runCatching {
            val want = _tasks.value.firstOrNull { it.trackKey == key }?.quality
                ?: settings.downloadQuality.value
            val pick = plugins.resolveAudio(track, want, settings.autoDowngrade.value)
                ?: error("拿不到音频地址（该曲目可能需要会员）")

            val base = buildString {
                append(track.artistNames.ifBlank { "未知歌手" })
                append(" - ")
                append(track.name.ifBlank { "未命名" })
            }
            val split = settings.splitFolders.value
            val songDir = if (split) CodaSettings.DIR_SONGS else ""
            val lrcDir = if (split) CodaSettings.DIR_LYRICS else ""
            val coverDir = if (split) CodaSettings.DIR_COVERS else ""
            downloader.download(pick.url, base, songDir) { p ->
                update(key) { it.copy(progress = p) }
            }

            // 封面 + 歌词：和音频同名同目录，随文件一起搬走才不丢
            var sidecars = ""
            if (settings.saveSidecars.value) {
                runCatching {
                    lyrics.loadRaw(track)?.let { text ->
                        downloader.saveCompanion(base, ".lrc", text.toByteArray(), lrcDir)
                    }
                }
                val cover = track.album.coverUrl
                if (!cover.isNullOrBlank()) {
                    runCatching {
                        // CDN 对默认 UA 常回 403，带浏览器 UA 才拿得到封面
                        val req = Request.Builder().url(cover).header("User-Agent", UA).build()
                        http.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.bytes()?.let { b ->
                                downloader.saveCompanion(base, ".jpg", b, coverDir)
                            }
                        }
                    }
                }
                sidecars = "（含封面/歌词）"
            }

            val folder = downloader.folderLabel()
            library.recordDownload(
                track,
                downloader.lastFileName,
                folder,
                downloader.lastBytes,
                pick.quality,
            )
            update(key) {
                it.copy(
                    state = State.DONE,
                    progress = 1f,
                    quality = pick.quality,
                    message = "已保存 ${CodaSettings.label(pick.quality)} $sidecars 到 $folder",
                )
            }
        }.onFailure { e ->
            update(key) {
                it.copy(
                    state = State.FAILED,
                    message = "失败：" + (e.message ?: e::class.java.simpleName),
                )
            }
        }
    }

    private fun update(key: String, block: (Task) -> Task) {
        _tasks.value = _tasks.value.map { if (it.trackKey == key) block(it) else it }
    }

    private fun keyOf(track: Track) = track.key

    private val mutex = kotlinx.coroutines.sync.Mutex()

    private companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126 Mobile Safari/537.36"
        val http by lazy { OkHttpClient() }
    }
}
