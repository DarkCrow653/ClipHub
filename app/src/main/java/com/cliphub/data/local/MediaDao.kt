package com.cliphub.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {

    @Query("SELECT * FROM downloads ORDER BY downloadDate DESC")
    fun getAllDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE mediaType = :type AND status = 'COMPLETED' ORDER BY downloadDate DESC")
    fun getCompletedDownloadsByType(type: String): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY downloadDate DESC")
    fun getCompletedDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'FAILED' ORDER BY downloadDate DESC")
    fun getFailedDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status IN ('DOWNLOADING', 'PAUSED') ORDER BY downloadDate DESC")
    fun getActiveDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getDownloadById(id: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(download: DownloadEntity)

    @Update
    suspend fun updateDownload(download: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, progressPercentage = :progress, downloadedBytes = :downloadedBytes, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateProgress(id: String, status: String, progress: Int, downloadedBytes: Long, errorMessage: String? = null)

    @Query("UPDATE downloads SET sizeBytes = :sizeBytes WHERE id = :id")
    suspend fun updateTotalSize(id: String, sizeBytes: Long)

    @Query("UPDATE downloads SET filePath = :filePath WHERE id = :id")
    suspend fun updateFilePath(id: String, filePath: String)

    @Query("UPDATE downloads SET status = 'FAILED' WHERE status IN ('DOWNLOADING')")
    suspend fun markStaleDownloadsAsFailed()

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteDownload(id: String)

    @Query("DELETE FROM downloads WHERE status = 'FAILED'")
    suspend fun clearFailedDownloads()

    @Query("DELETE FROM downloads WHERE status IN ('FAILED', 'CANCELLED') AND downloadDate < :cutoffTime")
    suspend fun deleteOldFailedOrCancelledDownloads(cutoffTime: Long)

    // Playlists
    @Query("SELECT * FROM playlists ORDER BY createdDate DESC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylistItem(crossRef: PlaylistItemCrossRef)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND downloadId = :downloadId")
    suspend fun removePlaylistItem(playlistId: String, downloadId: String)

    @Query("""
        SELECT d.* FROM downloads d
        INNER JOIN playlist_items pi ON d.id = pi.downloadId
        WHERE pi.playlistId = :playlistId
    """)
    fun getDownloadsForPlaylist(playlistId: String): Flow<List<DownloadEntity>>
}
