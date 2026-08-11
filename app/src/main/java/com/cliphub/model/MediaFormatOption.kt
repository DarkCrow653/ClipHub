package com.cliphub.model

enum class FormatCategory {
    VIDEO_AUDIO_MIXED, // Video + Audio
    VIDEO_ONLY,        // Solo Video
    AUDIO_ONLY         // Solo Audio
}

data class MediaFormatOption(
    val id: String,
    val label: String,                // e.g. "1080p Full HD", "320kbps MP3"
    val category: FormatCategory,
    val resolutionOrBitrate: String,  // "1080p", "720p", "320k", "192k"
    val extension: String,            // "mp4", "mp3", "m4a", "webm"
    val estimatedSizeMB: Double,
    val directUrl: String,
    /**
     * Pista de audio separada. Cuando no es nula, [directUrl] es un stream
     * solo-video y hay que multiplexar ambas pistas en un MP4 tras descargar.
     * Es el mecanismo que permite ofrecer 1080p/1440p/4K en YouTube.
     */
    val audioUrl: String? = null,
    /** true si [directUrl] apunta a un manifiesto HLS (.m3u8) y no a un archivo. */
    val isHls: Boolean = false,
    /** Cabeceras obligatorias para que el CDN acepte la descarga (Referer, UA...). */
    val headers: Map<String, String> = emptyMap(),
    /**
     * true cuando [estimatedSizeMB] proviene del `contentLength` real del
     * servidor y no de un cálculo por bitrate. La interfaz lo usa para no
     * mostrar un peso aproximado como si fuera exacto.
     */
    val sizeIsExact: Boolean = false,
    /**
     * Selector de formato de yt-dlp (por ejemplo "137+140"). Cuando no es nulo,
     * la descarga la realiza yt-dlp y [directUrl] va vacío a propósito: el
     * enlace se resuelve en el momento de descargar, así que no puede caducar.
     */
    val ytDlpFormatId: String? = null,
    /** true si yt-dlp tendrá que unir pista de vídeo y de audio con ffmpeg. */
    val needsMerge: Boolean = false
) {
    val usesYtDlp: Boolean get() = !ytDlpFormatId.isNullOrBlank()

    val needsMuxing: Boolean get() = !audioUrl.isNullOrBlank() || needsMerge

    /** Texto de peso listo para la interfaz: "45.2 MB", "~120 MB" o "Desconocido". */
    val sizeText: String
        get() = when {
            estimatedSizeMB <= 0.0 -> "Tamaño desconocido"
            estimatedSizeMB >= 1024 -> {
                val gb = estimatedSizeMB / 1024.0
                (if (sizeIsExact) "" else "~") + String.format("%.2f GB", gb)
            }
            estimatedSizeMB >= 100 ->
                (if (sizeIsExact) "" else "~") + String.format("%.0f MB", estimatedSizeMB)
            else ->
                (if (sizeIsExact) "" else "~") + String.format("%.1f MB", estimatedSizeMB)
        }
}

data class ExtractionResult(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val platform: String,            // YouTube, TikTok, Instagram, Facebook, Twitter, WhatsApp, Pinterest, Vimeo, Dailymotion
    val thumbnailUrl: String,
    val durationText: String,
    val durationSeconds: Long,
    val availableFormats: List<MediaFormatOption>
)

/**
 * Error de extracción con mensaje legible para el usuario.
 * Sustituye a los antiguos "resultados de relleno" que devolvían la URL de la
 * página web y provocaban que se descargara HTML renombrado como .mp4.
 */
class MediaExtractionException(message: String) : Exception(message)
