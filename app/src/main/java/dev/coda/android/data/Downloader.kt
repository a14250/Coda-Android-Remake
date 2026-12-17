package dev.coda.android.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 下载：把插件给出的音频地址存到本地。
 *
 * 目录策略：
 *  - 用户没选过 → 应用私有外部目录 `Android/data/dev.coda.android/files/Music/Coda`（免权限）
 *  - 用户选了目录 → 通过 SAF（ACTION_OPEN_DOCUMENT_TREE）拿到 tree Uri，持久化授权后写进去
 *
 * 之所以用 SAF 而不是存储权限：Android 11+ 分区存储下请求 `WRITE_EXTERNAL_STORAGE` 基本无效，
 * SAF 才是"自定义文件夹"的正解，而且不需要任何运行时权限。
 */
class Downloader(private val context: Context) {

    private val prefs = context.getSharedPreferences("coda_downloads", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    var treeUri: Uri?
        get() = prefs.getString("tree_uri", null)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        private set(value) {
            prefs.edit().putString("tree_uri", value?.toString()).apply()
        }

    fun setFolder(uri: Uri) {
        // 持久化授权，重启后仍可写
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        treeUri = uri
    }

    fun clearFolder() {
        treeUri = null
    }

    /** 给界面看的当前位置描述。 */
    fun folderLabel(): String {
        val uri = treeUri ?: return "应用目录 · Music/Coda"
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return uri.toString()
        val path = id.substringAfter(':', id)
        return path.ifEmpty { "所选文件夹" }
    }

    fun defaultDir(): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "Coda")
            .apply { mkdirs() }

    /**
     * 下载一个地址。返回可展示的结果文案。
     * @param onProgress 0f..1f，拿不到总长度时按已下载字节数回调 -1
     */
    /** 最近一次下载的文件名与字节数，供调用方写台账。 */
    var lastFileName: String = ""
        private set
    var lastBytes: Long = 0
        private set

    fun download(
        url: String,
        baseName: String,
        subdir: String = "",
        onProgress: (Float) -> Unit = {},
    ): String {
        val name = sanitize(baseName) + extensionOf(url)
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("空响应")
            val total = body.contentLength()

            lastFileName = name
            var counted = 0L
            val sink = openSink(name, "audio/*", subdir)
            sink.use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        counted += n
                        if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                    }
                    lastBytes = counted
                    if (total <= 0) onProgress(1f)
                }
            }
            return "已保存到 ${folderLabel()}/${if (subdir.isEmpty()) "" else "$subdir/"}$name"
        }
    }

    /** 写伴生文件（歌词 .lrc、封面 .jpg）。失败不抛，下载本身不该被它拖死。 */
    fun saveCompanion(baseName: String, ext: String, bytes: ByteArray, subdir: String = ""): String? = runCatching {
        val name = sanitize(baseName) + ext
        val mime = when (ext) {
            ".lrc" -> "text/plain"
            ".jpg", ".png" -> "image/*"
            else -> "application/octet-stream"
        }
        openSink(name, mime, subdir).use { it.write(bytes) }
        name
    }.getOrNull()

    /** 在 SAF 目录里找同名子文件夹，没有就建一个。 */
    private fun childDir(tree: Uri, parentDocUri: Uri, name: String): Uri? {
        val resolver = context.contentResolver
        val parentId = runCatching { DocumentsContract.getDocumentId(parentDocUri) }.getOrNull() ?: return null
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        runCatching {
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == name) {
                        return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    }
                }
            }
        }
        return runCatching {
            DocumentsContract.createDocument(
                resolver, parentDocUri, DocumentsContract.Document.MIME_TYPE_DIR, name,
            )
        }.getOrNull()
    }

    private fun openSink(
        name: String,
        mime: String = "audio/*",
        subdir: String = "",
    ): java.io.OutputStream {
        val tree = treeUri
        if (tree != null) {
            val resolver = context.contentResolver
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
            if (treeDocId != null) {
                var parent = DocumentsContract.buildDocumentUriUsingTree(tree, treeDocId)
                if (subdir.isNotEmpty()) {
                    parent = childDir(tree, parent, subdir) ?: parent
                }
                val created = runCatching {
                    DocumentsContract.createDocument(resolver, parent, mime, name)
                }.getOrNull()
                if (created != null) {
                    resolver.openOutputStream(created)?.let { return it }
                }
            }
        }
        // 兜底 / 默认：应用私有外部目录
        val dir = if (subdir.isEmpty()) defaultDir() else File(defaultDir(), subdir).apply { mkdirs() }
        return File(dir, name).outputStream()
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(80).ifEmpty { "coda-track" }

    private fun extensionOf(url: String): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".flac") -> ".flac"
            path.endsWith(".mp3") -> ".mp3"
            path.endsWith(".m4a") -> ".m4a"
            path.endsWith(".aac") -> ".aac"
            path.endsWith(".ogg") -> ".ogg"
            path.endsWith(".wav") -> ".wav"
            else -> ".m4a"
        }
    }
}
