package dev.coda.android.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import dev.coda.android.MainActivity
import dev.coda.android.data.CodaSettings
import dev.coda.android.model.Track

/**
 * 状态栏 / 顶部胶囊歌词。
 *
 * 安卓没有灵动岛，能贴近这个体验的只有两条路：
 *  1. 常驻低优先级通知，把「当前歌词行」写在通知正文里 —— 状态栏下拉、锁屏、耳机弹窗都能看到，
 *     不需要任何特殊权限，是保底方案。
 *  2. 悬浮窗在状态栏正下方画一颗胶囊，形似灵动岛；需要 `SYSTEM_ALERT_WINDOW`，
 *     用户不给权限就不启用，绝不偷偷申请。
 */
object LyricsHud {

    /** 媒体通知正文要显示的那一行；没歌词就是 null。 */
    @Volatile
    var lyricLine: String? = null
        private set

    private var lastLine: String? = null
    private var lastTitle: String? = null

    private var overlay: TextView? = null
    private var windowManager: WindowManager? = null
    private var attached = false

    fun canDrawOverlay(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.canDrawOverlays(context) else true

    fun overlaySettingsIntent(context: Context): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        android.net.Uri.parse("package:" + context.packageName),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 播放中每帧调用；只有歌词行变了才真去动通知/悬浮窗，避免白刷。 */
    fun update(context: Context, track: Track?, line: String?, settings: CodaSettings) {
        val title = track?.name.orEmpty()
        val line2 = line?.takeIf { it.isNotBlank() }
        if (title == lastTitle && line2 == lastLine) return
        lastTitle = title
        lastLine = line2

        lyricLine = line2

        if (settings.islandLyric.value && canDrawOverlay(context)) {
            showIsland(context, line2)
        } else {
            hideIsland()
        }
    }

    fun clear(context: Context) {
        lastLine = null
        lastTitle = null
        lyricLine = null
        hideIsland()
    }

    private fun showIsland(context: Context, line: String?) {
        val wm = windowManager ?: (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            .also { windowManager = it }
        val text = line ?: lastTitle.orEmpty()
        if (text.isBlank()) {
            hideIsland()
            return
        }
        val view = overlay ?: TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = (context.resources.displayMetrics.widthPixels * 0.72f).toInt()
            setPadding(dp(context, 18), dp(context, 9), dp(context, 18), dp(context, 9))
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 20).toFloat()
                setColor(Color.parseColor("#E61A1A20"))
            }
            setOnClickListener {
                runCatching {
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
            }
        }
        view.text = text

        if (!attached) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = statusBarHeight(context) + dp(context, 6)
            }
            runCatching { wm.addView(view, lp) }.onSuccess {
                overlay = view
                attached = true
            }
        } else {
            overlay?.text = text
        }
    }

    private fun hideIsland() {
        val view = overlay ?: return
        runCatching { windowManager?.removeView(view) }
        overlay = null
        attached = false
    }

    private fun statusBarHeight(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else dp(context, 28)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
