package dev.coda.android.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import dev.coda.android.model.Track
import kotlinx.coroutines.flow.Flow

/** 收藏。`trackKey` = "source:id"，跨平台唯一（与 Coda 用 `Track` 归一化 id 的思路一致）。 */
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val trackKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?,
    val source: String,
    val addedAt: Long,
)

/** 播放历史，按曲目聚合播放次数。 */
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val trackKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?,
    val source: String,
    val playedAt: Long,
    val playCount: Int,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

@Entity(tableName = "playlist_tracks", primaryKeys = ["playlistId", "trackKey"])
data class PlaylistTrackEntity(
    val playlistId: Long,
    val trackKey: String,
    val position: Int,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val source: String,
)

@Dao
interface LibraryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavorite(item: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE trackKey = :trackKey")
    suspend fun removeFavorite(trackKey: String)

    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    fun favorites(): Flow<List<FavoriteEntity>>

    @Query("SELECT COUNT(*) FROM favorites WHERE trackKey = :trackKey")
    suspend fun isFavorite(trackKey: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(item: HistoryEntity)

    @Query("SELECT playCount FROM history WHERE trackKey = :trackKey")
    suspend fun playCount(trackKey: String): Int?

    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT :limit")
    fun recent(limit: Int = 100): Flow<List<HistoryEntity>>

    @Insert
    suspend fun createPlaylist(playlist: PlaylistEntity): Long

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun playlists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position")
    fun playlistTracks(playlistId: Long): Flow<List<PlaylistTrackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addToPlaylist(item: PlaylistTrackEntity)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackKey = :trackKey")
    suspend fun removeFromPlaylist(playlistId: Long, trackKey: String)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylist(playlistId: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("UPDATE playlists SET name = :name WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, name: String)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun lastPosition(playlistId: Long): Int

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun countInPlaylist(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDownload(item: DownloadEntity)

    @Query("SELECT * FROM downloads ORDER BY savedAt DESC")
    fun downloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE trackKey = :trackKey LIMIT 1")
    suspend fun download(trackKey: String): DownloadEntity?

    @Query("DELETE FROM downloads WHERE trackKey = :trackKey")
    suspend fun deleteDownload(trackKey: String)

    @Query("DELETE FROM downloads")
    suspend fun clearDownloads()
}

@Database(
    entities = [
        FavoriteEntity::class,
        HistoryEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        DownloadEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class CodaDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    companion object {
        @Volatile
        private var instance: CodaDatabase? = null

        fun get(context: Context): CodaDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context, CodaDatabase::class.java, "coda.db")
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
    }
}

/** 资料库仓库：把界面里的 [Track] 与 Room 行互相转换。 */
class LibraryRepository(context: Context) {

    private val dao = CodaDatabase.get(context).library()

    val favorites: Flow<List<FavoriteEntity>> = dao.favorites()
    val recent: Flow<List<HistoryEntity>> = dao.recent()

    suspend fun toggleFavorite(track: Track) {
        val key = key(track)
        if (dao.isFavorite(key) > 0) dao.removeFavorite(key) else dao.addFavorite(track.toFavorite())
    }

    suspend fun isFavorite(track: Track): Boolean = dao.isFavorite(key(track)) > 0

    /** 一次播放结束记一次：历史按曲目聚合，和 Coda 的 ListeningReport 统计口径一致。 */
    suspend fun recordPlay(track: Track) {
        val key = key(track)
        val count = (dao.playCount(key) ?: 0) + 1
        dao.upsertHistory(
            HistoryEntity(
                trackKey = key,
                title = track.name,
                artist = track.artistNames,
                album = track.album.name,
                coverUrl = track.album.coverUrl,
                source = track.source,
                playedAt = System.currentTimeMillis(),
                playCount = count,
            )
        )
    }

    // ---------- 歌单 ----------

    val playlists: Flow<List<PlaylistEntity>> = dao.playlists()

    fun playlistTracks(playlistId: Long) = dao.playlistTracks(playlistId)

    suspend fun createPlaylist(name: String): Long =
        dao.createPlaylist(PlaylistEntity(name = name.trim().ifBlank { "新建歌单" }, createdAt = System.currentTimeMillis()))

    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, name.trim().ifBlank { "歌单" })

    suspend fun deletePlaylist(id: Long) {
        dao.clearPlaylist(id)
        dao.deletePlaylist(id)
    }

    /** 加入歌单：已在里面就跳过，返回是否新增。 */
    suspend fun addToPlaylist(playlistId: Long, track: Track): Boolean {
        val key = key(track)
        val position = dao.lastPosition(playlistId) + 1
        dao.addToPlaylist(
            PlaylistTrackEntity(
                playlistId = playlistId,
                trackKey = key,
                position = position,
                title = track.name,
                artist = track.artistNames,
                coverUrl = track.album.coverUrl,
                source = track.source,
            )
        )
        return true
    }

    suspend fun removeFromPlaylist(playlistId: Long, trackKey: String) =
        dao.removeFromPlaylist(playlistId, trackKey)

    // ---------- 下载记录 ----------

    val downloads: Flow<List<DownloadEntity>> = dao.downloads()

    suspend fun recordDownload(
        track: Track,
        fileName: String,
        savedTo: String,
        bytes: Long,
        quality: String = "",
    ) {
        dao.saveDownload(
            DownloadEntity(
                trackKey = key(track),
                title = track.name,
                artist = track.artistNames,
                album = track.album.name,
                coverUrl = track.album.coverUrl,
                source = track.source,
                fileName = fileName,
                savedTo = savedTo,
                bytes = bytes,
                savedAt = System.currentTimeMillis(),
                quality = quality,
            )
        )
    }

    suspend fun deleteDownload(trackKey: String) = dao.deleteDownload(trackKey)

    suspend fun clearDownloads() = dao.clearDownloads()

    suspend fun isDownloaded(track: Track): Boolean = dao.download(trackKey = key(track)) != null

    private fun key(track: Track) = track.key

    private fun Track.toFavorite() = FavoriteEntity(
        trackKey = key(this),
        title = name,
        artist = artistNames,
        album = album.name,
        coverUrl = album.coverUrl,
        source = source,
        addedAt = System.currentTimeMillis(),
    )
}
