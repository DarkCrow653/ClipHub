package com.cliphub.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val url: String,
    val platform: String,
    val mediaType: String, // "VIDEO" or "AUDIO"
    val formatQuality: String, // e.g., "1080p Full HD", "320kbps MP3"
    val filePath: String,
    val thumbnailUrl: String,
    val durationSeconds: Long = 0,
    val sizeBytes: Long = 0,
    val downloadedBytes: Long = 0,
    val downloadDate: Long = System.currentTimeMillis(),
    val status: String, // "DOWNLOADING", "PAUSED", "COMPLETED", "FAILED"
    val progressPercentage: Int = 0,
    val errorMessage: String? = null,

    /** Pista de audio separada a multiplexar con [url] (YouTube en alta calidad). */
    val audioUrl: String? = null,
    /** true si [url] es un manifiesto HLS que hay que ensamblar por segmentos. */
    val isHls: Boolean = false,
    /** Cabeceras HTTP obligatorias del CDN, serializadas como "clave: valor" por línea. */
    val requestHeaders: String? = null,
    /**
     * Página original (youtube.com/watch?v=…, instagram.com/reel/…). Los enlaces
     * de CDN caducan a las pocas horas y devuelven HTTP 403; guardar el origen
     * permite volver a extraerlos y reintentar sin intervención del usuario.
     */
    val sourceUrl: String? = null,
    /**
     * Selector de formato de yt-dlp. Si está presente, la descarga la ejecuta
     * yt-dlp usando [sourceUrl], no [url].
     */
    val ytDlpFormatId: String? = null
)
