package dev.coda.android.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import dev.coda.android.MainActivity
import dev.coda.android.data.CodaSettings

/**
 * 自带四键的媒体通知：上一曲 / 播放暂停 / 下一曲 / 关闭。
 *
 * 为什么不用 media3 的默认通知：默认按钮来自 Player 可用命令，
 * 我们每次只喂一个 MediaItem，`SEEK_TO_NEXT` 不可用，通知里就只剩上一曲和播放。
 * 这里自己画，四个键全部落到 [PlaybackService] 的命令通道上，队列在 App 侧。
 */
class CodaNotificationProvider(
    private val context: Context,
    private val settings: CodaSettings,
) : MediaNotification.Provider {

    companion object {
        const val ID = 4102
        const val CHANNEL = "coda_media"
        const val CMD_PREV = "prev"
        const val CMD_TOGGLE = "toggle"
        const val CMD_NEXT = "next"
        const val CMD_CLOSE = "close"
    }

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtons: com.google.common.collect.ImmutableList<androidx.media3.session.CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        session = mediaSession
        return MediaNotification(ID, build(mediaSession))
    }

    override fun handleCustomCommand(
        mediaSession: MediaSession,
        action: String,
        extras: android.os.Bundle,
    ): Boolean = false

    @Volatile
    private var session: MediaSession? = null

    fun build(mediaSession: MediaSession): Notification {
        val player = mediaSession.player
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString().orEmpty().ifEmpty { "Coda" }
        val artist = metadata.artist?.toString().orEmpty()
        val lyric = LyricsHud.lyricLine
        val text = when {
            settings.statusLyric.value && !lyric.isNullOrBlank() -> lyric
            artist.isNotBlank() -> artist
            else -> "正在播放"
        }
        val playing = player.isPlaying

        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(artist.takeIf { it.isNotBlank() })
            .setContentIntent(open)
            .setDeleteIntent(command(CMD_CLOSE))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(android.R.drawable.ic_media_previous, "上一曲", command(CMD_PREV))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "暂停" else "播放",
                command(CMD_TOGGLE),
            )
            .addAction(android.R.drawable.ic_media_next, "下一曲", command(CMD_NEXT))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭", command(CMD_CLOSE))
            .setStyle(MediaStyleNotificationHelper.MediaStyle(mediaSession).setShowActionsInCompactView(1, 2, 3))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        ensureChannel()
        return builder.build()
    }

    private fun command(cmd: String): PendingIntent {
        val intent = Intent(context, PlaybackService::class.java)
            .setAction("dev.coda.android.NOTIF")
            .putExtra("cmd", cmd)
        return PendingIntent.getService(
            context, cmd.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL, "播放与歌词", NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "播放控制与状态栏歌词"
            setShowBadge(false)
            enableVibration(false)
            enableLights(false)
        }
        manager.createNotificationChannel(channel)
    }
}
