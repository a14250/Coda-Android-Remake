package dev.coda.android.player

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 前台播放服务：Media3 ExoPlayer + MediaSession。
 *
 * 对应 Coda 的 `Core/Player/PlayerService.swift` 中 AVPlayer + AVAudioSession +
 * MPNowPlayingInfoCenter 三者的职责合并：队列、音频焦点、通知与锁屏控制。
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var forwarding: ForwardingPlayer

    private val notificationProvider by lazy {
        CodaNotificationProvider(this, (application as dev.coda.android.CodaApplication).settings)
    }

    /** App 侧的队列导航，由 PlayerViewModel 注册；通知按钮最终都走这里。 */
    interface Control {
        fun next()
        fun previous()
        fun toggle()
        fun close()
    }

    companion object {
        @Volatile
        var instance: PlaybackService? = null
            private set

        @Volatile
        var control: Control? = null

        /** 歌词换行时重画通知（同一 id，不会多出一条）。 */
        fun refreshNotification() {
            instance?.refreshNotificationNow()
        }
    }
    lateinit var player: ExoPlayer
        private set

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.repeatMode = Player.REPEAT_MODE_OFF

        // 队列在 App 侧（每首都要先向插件换一次直链），ExoPlayer 里只有一个 MediaItem，
        // 系统就会认为没有下一首/上一首，通知与锁屏只剩两键。
        // 这里把"下一首/上一首"显式标记为可用，并把 seekToNext/Previous 转给 App 侧队列。
        forwarding = object : ForwardingPlayer(player) {
            private val extra = intArrayOf(
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )

            override fun getAvailableCommands(): Player.Commands {
                val builder = super.getAvailableCommands().buildUpon()
                extra.forEach { builder.add(it) }
                return builder.build()
            }

            override fun isCommandAvailable(command: Int): Boolean =
                command in extra || super.isCommandAvailable(command)

            override fun hasNextMediaItem(): Boolean = true

            override fun hasPreviousMediaItem(): Boolean = true

            override fun seekToNext() { control?.next() }

            override fun seekToNextMediaItem() { control?.next() }

            override fun seekToPrevious() {
                if (player.currentPosition > 3_000) player.seekTo(0) else control?.previous()
            }

            override fun seekToPreviousMediaItem() { control?.previous() }
        }
        mediaSession = MediaSession.Builder(this, forwarding).build()
        setMediaNotificationProvider(notificationProvider)
        instance = this
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val handled = when (intent?.getStringExtra("cmd")) {
            "prev" -> true.also { control?.previous() }
            "toggle" -> true.also { control?.toggle() }
            "next" -> true.also { control?.next() }
            "close" -> true.also {
                control?.close()
                player.pause()
                refreshNotificationNow()
            }
            else -> false
        }
        if (!handled) return super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    private fun refreshNotificationNow() {
        val session = mediaSession ?: return
        runCatching {
            startForeground(
                CodaNotificationProvider.ID,
                notificationProvider.build(session),
            )
        }
    }

    /** 把插件给出的音频地址排进队列并播放。 */
    fun playUrls(urls: List<String>, startIndex: Int = 0, title: String? = null) {
        val items = urls.map { MediaItem.fromUri(it) }
        player.setMediaItems(items, startIndex.coerceIn(0, maxOf(0, items.size - 1)), 0L)
        player.prepare()
        player.play()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (player.playbackState != Player.STATE_IDLE && !player.playWhenReady) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
