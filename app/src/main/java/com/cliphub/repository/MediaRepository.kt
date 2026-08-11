package com.cliphub.repository

import android.content.Context
import com.cliphub.data.local.AppDatabase
import com.cliphub.data.local.DownloadEntity
import com.cliphub.data.local.PlaylistEntity
import com.cliphub.data.local.PlaylistItemCrossRef
import com.cliphub.engine.MediaExtractorEngine
import com.cliphub.model.ExtractionResult
import com.cliphub.model.MediaFormatOption
import com.cliphub.service.DownloadForegroundService
import kotlinx.coroutines.flow.Flow
import java.io.File

class MediaRepository(private val context: Context) {

    private val db = AppDatabase.getInstance(context)
    private val dao = db.mediaDao()
    private val extractorEngine = MediaExtractorEngine()

    val allDownloads: Flow<List<DownloadEntity>> = dao.getAllDownloads()
    val activeDownloads: Flow<List<DownloadEntity>> = dao.getActiveDownloads()
    val completedDownloads: Flow<List<DownloadEntity>> = dao.getCompletedDownloads()
    val failedDownloads: Flow<List<DownloadEntity>> = dao.getFailedDownloads()
    val completedVideos: Flow<List<DownloadEntity>> = dao.getCompletedDownloadsByType("VIDEO")
    val completedMusic: Flow<List<DownloadEntity>> = dao.getCompletedDownloadsByType("AUDIO")
    val playlists: Flow<List<PlaylistEntity>> = dao.getAllPlaylists()

    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    fun getAutoCleanupOption(): String {
        return prefs.getString("auto_cleanup_duration", "TWENTY_FOUR_HOURS") ?: "TWENTY_FOUR_HOURS"
    }

    suspend fun setAutoCleanupOption(option: String) {
        prefs.edit().putString("auto_cleanup_duration", option).apply()
        performAutoCleanup()
    }

    suspend fun performAutoCleanup() {
        val option = getAutoCleanupOption()
        val durationMs = when (option) {
            "IMMEDIATE" -> 0L
            "ONE_HOUR" -> 3600_000L
            "TWENTY_FOUR_HOURS" -> 86400_000L
            "SEVEN_DAYS" -> 604800_000L
            else -> -1L // NEVER
        }

        if (durationMs >= 0L) {
            val cutoffTime = System.currentTimeMillis() - durationMs
            dao.deleteOldFailedOrCancelledDownloads(cutoffTime)
        }
    }

    suspend fun extractInfo(url: String): ExtractionResult {
        return extractorEngine.extractMediaInfo(url)
    }

    suspend fun startDownload(
        extractionResult: ExtractionResult,
        selectedFormat: MediaFormatOption
    ): String {
        val mediaType = if (selectedFormat.category == com.cliphub.model.FormatCategory.AUDIO_ONLY) "AUDIO" else "VIDEO"
        val storageDir = context.getExternalFilesDir(if (mediaType == "AUDIO") "Music" else "Movies") ?: context.filesDir
        val safeFileName = extractionResult.title.replace(Regex("[^a-zA-Z0-9.-]"), "_").take(70) +
            "." + selectedFormat.extension
        val targetFile = File(storageDir, safeFileName)

        val downloadEntity = DownloadEntity(
            id = java.util.UUID.randomUUID().toString(),
            title = extractionResult.title,
            url = selectedFormat.directUrl,
            platform = extractionResult.platform,
            mediaType = mediaType,
            formatQuality = selectedFormat.label,
            filePath = targetFile.absolutePath,
            thumbnailUrl = extractionResult.thumbnailUrl,
            durationSeconds = extractionResult.durationSeconds,
            sizeBytes = (selectedFormat.estimatedSizeMB * 1024 * 1024).toLong(),
            downloadedBytes = 0,
            status = "DOWNLOADING",
            progressPercentage = 0,
            audioUrl = selectedFormat.audioUrl,
            isHls = selectedFormat.isHls,
            requestHeaders = selectedFormat.headers
                .entries.joinToString("\n") { "${it.key}: ${it.value}" }
                .ifBlank { null },
            sourceUrl = extractionResult.sourceUrl,
            ytDlpFormatId = selectedFormat.ytDlpFormatId
        )

        dao.insertDownload(downloadEntity)
        DownloadForegroundService.startDownload(context, downloadEntity.id)
        return downloadEntity.id
    }

    fun pauseDownload(downloadId: String) {
        DownloadForegroundService.pauseDownload(context, downloadId)
    }

    fun resumeDownload(downloadId: String) {
        DownloadForegroundService.resumeDownload(context, downloadId)
    }

    fun cancelDownload(downloadId: String) {
        DownloadForegroundService.cancelDownload(context, downloadId)
    }

    suspend fun clearFailedDownloads() {
        dao.clearFailedDownloads()
    }

    suspend fun retryDownload(downloadId: String) {
        val download = dao.getDownloadById(downloadId)
        if (download != null) {
            dao.updateProgress(downloadId, "DOWNLOADING", 0, 0, null)
            DownloadForegroundService.startDownload(context, downloadId)
        }
    }

    /**
     * Las descargas que quedaron a medias porque el proceso murió deben quedar
     * como fallidas, nunca como completadas.
     */
    suspend fun markStaleDownloadsAsFailed() {
        dao.markStaleDownloadsAsFailed()
    }

    /**
     * Borra la entrada del historial. Por defecto NO borra el archivo del
     * almacenamiento del móvil: el usuario puede querer conservar el vídeo
     * aunque lo quite del historial de la app.
     *
     * @param deleteFile true para borrar también el archivo del teléfono.
     */
    suspend fun deleteDownload(downloadId: String, deleteFile: Boolean = false) {
        val download = dao.getDownloadById(downloadId)
        if (download != null) {
            if (deleteFile) {
                val path = download.filePath
                if (path.startsWith("content://")) {
                    runCatching { context.contentResolver.delete(android.net.Uri.parse(path), null, null) }
                } else {
                    val file = File(path)
                    if (file.exists()) file.delete()
                }
            }
            dao.deleteDownload(downloadId)
        }
    }

    suspend fun createPlaylist(name: String) {
        val playlist = PlaylistEntity(
            id = java.util.UUID.randomUUID().toString(),
            name = name
        )
        dao.insertPlaylist(playlist)
    }

    suspend fun deletePlaylist(playlistId: String) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun addToPlaylist(playlistId: String, downloadId: String) {
        dao.insertPlaylistItem(PlaylistItemCrossRef(playlistId, downloadId))
    }

    fun getPlaylistItems(playlistId: String): Flow<List<DownloadEntity>> {
        return dao.getDownloadsForPlaylist(playlistId)
    }
}
