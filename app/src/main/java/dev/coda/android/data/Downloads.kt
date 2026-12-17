package dev.coda.android.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 已下载曲目（下载管理页的数据来源）。
 * `trackKey` 与收藏/歌单同口径（"source:id"），这样同一首歌不会重复记录。
 */
@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val trackKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?,
    val source: String,
    val fileName: String,
    val savedTo: String,
    val bytes: Long,
    val savedAt: Long,
    val quality: String = "",
) {
    val sizeLabel: String
        get() = when {
            bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
            bytes >= 1024 -> "%.0f KB".format(bytes / 1024f)
            else -> "$bytes B"
        }
}

fun trackKeyOf(source: String, id: Long): String = "$source:$id"
