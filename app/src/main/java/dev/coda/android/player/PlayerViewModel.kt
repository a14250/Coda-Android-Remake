package dev.coda.android.player

import android.app.Application
import android.content.ComponentName
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import dev.coda.android.CodaApplication
import dev.coda.android.data.LibraryRepository
import dev.coda.android.lyrics.LyricsParser
import dev.coda.android.lyrics.LyricsSource
import dev.coda.android.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 播放状态中枢，对应 Coda `Core/Player/PlayerService.swift` 暴露给界面的那一层。
 *
 * 队列与播放器状态自己持有（Media3 只负责解码与输出），因为音源地址要按需向插件换取——
 * 这和 Coda 的 `PlaybackSourceResolver` + `ScriptAudioSource` 是一致的时序。
 */
class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    data class UiState(
        val queue: List<Track> = emptyList(),
        val index: Int = -1,
        val isPlaying: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val lyrics: List<LyricsParser.Line> = emptyList(),
        val loaded: Boolean = false,
        val error: String? = null,
        val notice: String? = null,
        val downloading: Boolean = false,
        val isFavorite: Boolean = false,
        /** 队列来自哪个歌单/列表；换源时整队替换，界面据此显示标题。 */
        val queueTitle: String? = null,
        /** 正在为这一首取流：界面显示加载态，音频保持静音。 */
        val loading: Boolean = false,
    ) {
        val current: Track? get() = queue.getOrNull(index)
        val activeLyricIndex: Int get() = LyricsParser.activeIndex(lyrics, positionMs)
    }

    private val coda = app as CodaApplication
    private val library = LibraryRepository(app)
    private val lyricsSource = LyricsSource(coda.plugins)

    init {
        PlaybackService.control = object : PlaybackService.Control {
            override fun next() = this@PlayerViewModel.next()
            override fun previous() = this@PlayerViewModel.previous()
            override fun toggle() = this@PlayerViewModel.toggle()
            override fun close() {
                controller?.pause()
                Lines()
            }

            private fun Lines() {
                _state.value = _state.value.copy(queue = emptyList(), index = -1)
                LyricsHud.clear(coda.applicationContext)
                PlaybackService.refreshNotification()
            }
        }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var pendingPlay: Int? = null

    init {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            runCatching { future.get() }.onSuccess { c ->
                controller = c
                c.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.value = _state.value.copy(isPlaying = isPlaying)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED) next(auto = true)
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        // 取流失败（403 / 明文被拦 / 格式不支持）不该静默，也不该崩
                        _state.value = _state.value.copy(
                            error = "播放失败：" + (error.errorCodeName) + " " +
                                (error.cause?.message ?: error.message ?: "")
                        )
                    }
                })
                _state.value = _state.value.copy(loaded = true)
                pendingPlay?.let { playAt(it); pendingPlay = null }
            }
        }, MoreExecutors.directExecutor())

        // 进度轮询：200ms，够歌词逐行跟手，也不至于耗电
        viewModelScope.launch {
            while (true) {
                controller?.let { c ->
                    val pos = c.currentPosition.coerceAtLeast(0)
                    val dur = c.duration.coerceAtLeast(0)
                    if (pos != _state.value.positionMs || dur != _state.value.durationMs) {
                        _state.value = _state.value.copy(positionMs = pos, durationMs = dur)
                        val now = _state.value
                        val line = now.lyrics.getOrNull(now.activeLyricIndex)?.text
                        LyricsHud.update(
                            getApplication(),
                            now.current,
                            line,
                            coda.settings,
                        )
                        if (coda.settings.statusLyric.value) PlaybackService.refreshNotification()
                    }
                }
                delay(200)
            }
        }
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, title: String? = null) {
        // 换列表即整队替换：旧队列不残留，序号从新列表重算
        _state.value = _state.value.copy(queue = tracks, index = -1, queueTitle = title)
        if (controller == null) pendingPlay = startIndex else playAt(startIndex)
    }

    /** 点歌单/列表里的任意一首 → 整个列表进队列，并从那首开始播。 */
    fun playPlaylist(title: String, tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        playQueue(tracks, startIndex.coerceIn(0, tracks.lastIndex), title)
        _state.value = _state.value.copy(
            notice = "已载入《$title》共 ${tracks.size} 首",
        )
    }

    fun removeFromQueue(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices) return
        val next = s.queue.toMutableList().apply { removeAt(index) }
        val newIndex = when {
            next.isEmpty() -> -1
            index < s.index -> s.index - 1
            index == s.index -> s.index.coerceAtMost(next.lastIndex)
            else -> s.index
        }
        _state.value = s.copy(queue = next, index = newIndex)
        if (next.isEmpty()) {
            controller?.stop()
            _state.value = _state.value.copy(isPlaying = false)
        }
    }

    fun clearQueue() {
        controller?.stop()
        _state.value = _state.value.copy(queue = emptyList(), index = -1, isPlaying = false, queueTitle = null)
        LyricsHud.clear(getApplication())
    }

    fun playAt(index: Int) {
        val track = _state.value.queue.getOrNull(index) ?: return
        _state.value = _state.value.copy(
            index = index, lyrics = emptyList(), error = null, positionMs = 0, isFavorite = false
        )
        viewModelScope.launch {
            val fav = withContext(Dispatchers.IO) { runCatching { library.isFavorite(track) }.getOrDefault(false) }
            if (_state.value.current?.key == track.key) _state.value = _state.value.copy(isFavorite = fav)
        }
        val c = controller ?: run { pendingPlay = index; return }
        // 切歌即时静音：上一首不能在等下一首地址的时候还继续响
        runCatching {
            c.pause()
            c.stop()
            c.clearMediaItems()
        }
        _state.value = _state.value.copy(
            isPlaying = false, positionMs = 0, durationMs = 0, loading = true,
        )

        viewModelScope.launch {
            val preferred = coda.settings.playQuality.value
            val resolved = withContext(Dispatchers.IO) {
                runCatching {
                    val pick = coda.plugins.resolveAudio(track, preferred, coda.settings.autoDowngrade.value)
                    val lrc = lyricsSource.load(track)
                    pick to lrc
                }
            }
            val (pick, lrc) = resolved.getOrElse { e ->
                _state.value = _state.value.copy(error = "取流异常：" + (e.message ?: e::class.java.simpleName), loading = false)
                return@launch
            }
            if (pick == null || pick.url.isBlank()) {
                _state.value = _state.value.copy(error = "取流失败：插件未返回可播放地址（可能要登录或该档位无版权）", loading = false)
                return@launch
            }
            val url = pick.url
            _state.value = _state.value.copy(
                lyrics = lrc,
                error = null,
                loading = false,
                notice = if (pick.quality != preferred) {
                    "已自动切到${dev.coda.android.data.CodaSettings.label(pick.quality)}音质"
                } else null,
            )
            runCatching {
                val meta = androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(track.name.ifBlank { "未知曲目" })
                    .setArtist(track.artistNames)
                    .setAlbumTitle(track.album.name)
                    // 直链流常常推不出总时长，锁屏/通知会显示 0:00 或直接满格；用列表里的时长兜底
                    .apply { if (track.durationMs > 0) setDurationMs(track.durationMs) }
                    .apply { track.album.coverUrl?.takeIf { it.isNotBlank() }?.let { setArtworkUri(android.net.Uri.parse(it)) } }
                    .build()
                c.setMediaItem(
                    MediaItem.Builder()
                        .setUri(url)
                        .setMediaId(track.key)
                        .setMediaMetadata(meta)
                        .build()
                )
                c.prepare()
                c.play()
            }.onFailure { e ->
                _state.value = _state.value.copy(error = "播放启动失败：" + (e.message ?: e::class.java.simpleName), loading = false)
            }
            withContext(Dispatchers.IO) { runCatching { library.recordPlay(track) } }
        }
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next(auto: Boolean = false) {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val next = if (s.index + 1 < s.queue.size) s.index + 1 else if (auto) -1 else 0
        if (next < 0) {
            controller?.pause()
            return
        }
        playAt(next)
    }

    fun previous() {
        val s = _state.value
        if (s.positionMs > 3_000) {
            controller?.seekTo(0)
            return
        }
        playAt(if (s.index > 0) s.index - 1 else 0)
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms.coerceAtLeast(0))
        _state.value = _state.value.copy(positionMs = ms)
    }

    /** 单曲下载：转交给下载中心，与多选下载共用同一队列与台账。 */
    fun downloadCurrent(quality: String? = null) {
        val track = _state.value.current ?: return
        coda.downloads.enqueue(listOf(track), quality)
        val q = quality ?: coda.settings.downloadQuality.value
        _state.value = _state.value.copy(
            notice = "已加入下载队列（${dev.coda.android.data.CodaSettings.label(q)}，失败自动降档）",
        )
    }

    fun clearNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    /** 收藏/取消收藏：先翻转界面状态给即时反馈，再落库。 */
    fun toggleFavorite() {
        val track = _state.value.current ?: return
        val next = !_state.value.isFavorite
        _state.value = _state.value.copy(isFavorite = next, notice = if (next) "已收藏" else "已取消收藏")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { library.toggleFavorite(track) }.onFailure {
                // 落库失败要回滚，别让界面骗人
                _state.value = _state.value.copy(isFavorite = !next, notice = "收藏失败")
            }
        }
    }

    override fun onCleared() {
        controller?.release()
        controller = null
        super.onCleared()
    }
}
