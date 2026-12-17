package dev.coda.android

import android.app.Application
import java.io.File
import dev.coda.android.data.AccountCenter
import dev.coda.android.data.CodaSettings
import dev.coda.android.data.AccountStore
import dev.coda.android.data.DownloadCenter
import dev.coda.android.data.Downloader
import dev.coda.android.data.LibraryRepository
import dev.coda.android.plugin.PluginManager

class CodaApplication : Application() {

    lateinit var plugins: PluginManager
        private set

    /** 依赖单一实例，界面各处共用（避免多个 Downloader 各自维护目录偏好）。 */
    val library: LibraryRepository by lazy { LibraryRepository(this) }
    val downloader: Downloader by lazy { Downloader(this) }
    val settings by lazy { CodaSettings(this) }
    val lyrics by lazy { dev.coda.android.lyrics.LyricsSource(plugins) }
    val downloads: DownloadCenter by lazy {
        DownloadCenter(this, plugins, library, downloader, settings, lyrics)
    }
    val account: AccountCenter by lazy { AccountCenter(plugins, AccountStore(this)) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashHandler()
        plugins = PluginManager(this)
    }

    /**
     * 崩溃落盘：进程死之前把堆栈写进 filesDir/crash/last.txt，下次启动展示。
     * 自用侧载场景没有 logcat，这条通道是唯一能拿到真机崩溃原因的办法。
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val dir = File(filesDir, "crash").apply { mkdirs() }
                val text = buildString {
                    append("thread=").append(thread.name).append('\n')
                    append("time=").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                        .format(java.util.Date())).append('\n')
                    append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                        .append(" / Android ").append(android.os.Build.VERSION.RELEASE).append('\n')
                    append(android.util.Log.getStackTraceString(error))
                }
                File(dir, "last.txt").writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** 上次崩溃的堆栈，读不到就是 null。 */
    fun lastCrash(): String? {
        val f = File(filesDir, "crash/last.txt")
        return if (f.exists()) runCatching { f.readText() }.getOrNull() else null
    }

    fun clearCrash() {
        runCatching { File(filesDir, "crash/last.txt").delete() }
    }

    companion object {
        lateinit var instance: CodaApplication
            private set
    }
}
