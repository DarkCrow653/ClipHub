package com.cliphub.engine

import android.content.Context
import android.util.Log
import com.cliphub.model.ExtractionResult
import com.cliphub.model.FormatCategory
import com.cliphub.model.MediaExtractionException
import com.cliphub.model.MediaFormatOption
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.UUID

/**
 * Motor de extracción y descarga basado en yt-dlp.
 *
 * yt-dlp es la herramienta de referencia para descargar de más de mil sitios y
 * se mantiene al día con los cambios de YouTube, Instagram y compañía. El motor
 * propio de ClipHub habla con las APIs internas directamente, y eso se rompe
 * cada vez que una plataforma cambia algo: es la causa de los HTTP 403 y de los
 * enlaces caducados. Aquí yt-dlp se ejecuta como binario nativo, resuelve las
 * firmas de YouTube con su propio intérprete de JavaScript y además puede
 * actualizarse solo, sin publicar una versión nueva de la app.
 *
 * Ventaja añadida: yt-dlp descarga el archivo él mismo, así que no hay enlaces
 * de CDN guardados que puedan caducar entre la extracción y la descarga.
 */
object YtDlpEngine {

    private const val TAG = "YtDlpEngine"

    @Volatile
    var isReady: Boolean = false
        private set

    @Volatile
    private var initError: String? = null

    /** Proveedor de cookies del navegador integrado, para contenido con sesión. */
    @Volatile
    var cookieProvider: ((String) -> String?)? = null

    private var appContext: Context? = null

    // ─────────────────────────────────────────────────────────────────────────
    // ARRANQUE
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Descomprime Python y yt-dlp la primera vez. Tarda unos segundos, así que
     * debe llamarse en segundo plano al abrir la app. Si falla, [isReady] queda
     * en false y ClipHub sigue usando su motor propio.
     */
    fun initialize(context: Context) {
        if (isReady) return
        appContext = context.applicationContext
        try {
            YoutubeDL.getInstance().init(context)
            runCatching { com.yausername.ffmpeg.FFmpeg.getInstance().init(context) }
                .onFailure { Log.w(TAG, "ffmpeg no disponible: ${it.message}") }
            isReady = true
            initError = null
            Log.i(TAG, "yt-dlp listo: ${runCatching { YoutubeDL.getInstance().version(context) }.getOrNull()}")
        } catch (e: Throwable) {
            initError = e.message
            isReady = false
            Log.e(TAG, "no se pudo inicializar yt-dlp", e)
        }
    }

    /** Version bloqueante de [update], para llamar desde un hilo de fondo. */
    fun updateBlocking(context: Context): String {
        if (!isReady) return "El motor no esta listo"
        return try {
            val status = YoutubeDL.getInstance()
                .updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            "Motor de descargas: ${status?.name ?: "sin cambios"} (${version(context)})"
        } catch (e: Exception) {
            "No se pudo actualizar el motor: ${e.message}"
        }
    }

    /** Actualiza el binario de yt-dlp desde internet. Devuelve un texto legible. */
    suspend fun update(context: Context): String = withContext(Dispatchers.IO) {
        try {
            val status = YoutubeDL.getInstance()
                .updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            when (status?.name) {
                "DONE" -> "Motor de descargas actualizado a ${version(context)}"
                "ALREADY_UP_TO_DATE" -> "El motor ya está actualizado (${version(context)})"
                else -> "No se pudo comprobar la actualización"
            }
        } catch (e: Exception) {
            "No se pudo actualizar el motor: ${e.message}"
        }
    }

    fun version(context: Context): String =
        runCatching { YoutubeDL.getInstance().version(context) ?: "desconocida" }
            .getOrDefault("desconocida")

    // ─────────────────────────────────────────────────────────────────────────
    // EXTRACCIÓN
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun extract(url: String): ExtractionResult = withContext(Dispatchers.IO) {
        if (!isReady) {
            throw MediaExtractionException(
                "El motor de descargas todavía se está preparando. Espera unos " +
                "segundos y vuelve a intentarlo."
            )
        }

        val request = YoutubeDLRequest(url).apply {
            addOption("--no-warnings")
            addOption("--no-playlist")
            // Cliente móvil: evita gran parte de las comprobaciones anti-bot.
            addOption("--extractor-args", "youtube:player_client=default,android_vr")
            addOption("--socket-timeout", "20")
            addOption("--retries", "3")
            cookiesFile(url)?.let { addOption("--cookies", it.absolutePath) }
        }

        val info: VideoInfo = try {
            YoutubeDL.getInstance().getInfo(request)
        } catch (e: Exception) {
            throw MediaExtractionException(readableError(e, url))
        }

        val formats = mapFormats(info)
        if (formats.isEmpty()) {
            throw MediaExtractionException(
                "No se encontró ningún vídeo descargable en ese enlace."
            )
        }

        val seconds = info.duration.toLong().coerceAtLeast(0)
        ExtractionResult(
            id = info.id ?: UUID.randomUUID().toString(),
            title = (info.fulltitle ?: info.title ?: "Vídeo").trim(),
            sourceUrl = info.webpageUrl ?: url,
            platform = platformOf(info, url),
            thumbnailUrl = info.thumbnail ?: "",
            durationText = formatDuration(seconds),
            durationSeconds = seconds,
            availableFormats = formats
        )
    }

    /**
     * Convierte los formatos de yt-dlp al modelo de ClipHub.
     *
     * No se guarda ninguna URL de CDN: se guarda el identificador de formato y
     * yt-dlp lo resuelve otra vez en el momento de descargar. Así el enlace no
     * puede caducar mientras el usuario elige la calidad.
     */
    private fun mapFormats(info: VideoInfo): List<MediaFormatOption> {
        val all = info.formats.orEmpty().filter { !it.formatId.isNullOrBlank() }
        val result = mutableListOf<MediaFormatOption>()

        fun hasVideo(f: VideoFormat) = !f.vcodec.isNullOrBlank() && f.vcodec != "none"
        fun hasAudio(f: VideoFormat) = !f.acodec.isNullOrBlank() && f.acodec != "none"
        fun sizeOf(f: VideoFormat): Pair<Double, Boolean> {
            val exact = f.fileSize
            if (exact > 0) return exact / 1048576.0 to true
            val approx = f.fileSizeApproximate
            if (approx > 0) return approx / 1048576.0 to false
            val secs = info.duration
            if (secs > 0 && f.tbr > 0) return (f.tbr * 125.0 * secs) / 1048576.0 to false
            return 0.0 to false
        }

        // Mejor pista de audio para acompañar a los formatos solo-vídeo.
        val audioOnly = all.filter { !hasVideo(it) && hasAudio(it) }
        val bestAudio = audioOnly.filter { it.ext == "m4a" }.maxByOrNull { it.abr }
            ?: audioOnly.maxByOrNull { it.abr }

        // 1. Vídeo + audio en el mismo archivo (no necesita mezcla).
        all.filter { hasVideo(it) && hasAudio(it) && it.height > 0 }
            .groupBy { it.height }
            .forEach { (height, group) ->
                val best = group.maxByOrNull { it.tbr } ?: return@forEach
                val (mb, exact) = sizeOf(best)
                result += MediaFormatOption(
                    id = best.formatId!!,
                    label = qualityLabel(height, best.fps),
                    category = FormatCategory.VIDEO_AUDIO_MIXED,
                    resolutionOrBitrate = "${height}p",
                    extension = best.ext ?: "mp4",
                    estimatedSizeMB = mb,
                    directUrl = "",
                    // Selector por resolución: no depende de IDs que puedan no existir
                    // en otros vídeos. Incluye fallback a "best".
                    ytDlpFormatId = "best[height<=${height}]/best",
                    sizeIsExact = exact
                )
            }

        // 2. Solo vídeo, que yt-dlp unirá con la mejor pista de audio.
        all.filter { hasVideo(it) && !hasAudio(it) && it.height > 0 }
            .groupBy { it.height }
            .forEach { (height, group) ->
                // Se prefiere H.264 por compatibilidad con el reproductor del sistema.
                val best = group.filter { it.vcodec?.startsWith("avc") == true }
                    .maxByOrNull { it.tbr }
                    ?: group.maxByOrNull { it.tbr }
                    ?: return@forEach
                if (result.any { it.resolutionOrBitrate == "${height}p" &&
                        it.category == FormatCategory.VIDEO_AUDIO_MIXED }) return@forEach

                val (vmb, vexact) = sizeOf(best)
                val (amb, aexact) = bestAudio?.let { sizeOf(it) } ?: (0.0 to false)
                // Selector por resolución con fallback: si la resolución exacta no
                // está disponible, yt-dlp elige la mejor posible.
                val selector = if (bestAudio != null)
                    "bestvideo[height<=${height}]+bestaudio/best[height<=${height}]/best"
                else "best[height<=${height}]/best"
                result += MediaFormatOption(
                    id = "v_${height}",
                    label = qualityLabel(height, best.fps),
                    category = FormatCategory.VIDEO_AUDIO_MIXED,
                    resolutionOrBitrate = "${height}p",
                    extension = "mp4",
                    estimatedSizeMB = vmb + amb,
                    directUrl = "",
                    ytDlpFormatId = selector,
                    needsMerge = bestAudio != null,
                    sizeIsExact = vexact && aexact
                )
            }

        // 3. Solo audio.
        audioOnly.sortedByDescending { it.abr }
            .distinctBy { it.abr / 32 }
            .take(4)
            .forEach { f ->
                val (mb, exact) = sizeOf(f)
                val kbps = if (f.abr > 0) f.abr else f.tbr
                result += MediaFormatOption(
                    id = f.formatId!!,
                    label = audioLabel(f.acodec, kbps),
                    category = FormatCategory.AUDIO_ONLY,
                    resolutionOrBitrate = "${kbps}k",
                    extension = f.ext ?: "m4a",
                    estimatedSizeMB = mb,
                    directUrl = "",
                    ytDlpFormatId = "${f.formatId}/bestaudio",
                    sizeIsExact = exact
                )
            }

        // Si el sitio no expone formatos separados (muchos reels y vídeos cortos),
        // se ofrece la mejor combinación que decida yt-dlp.
        if (result.isEmpty()) {
            result += MediaFormatOption(
                id = "best",
                label = "Mejor calidad disponible",
                category = FormatCategory.VIDEO_AUDIO_MIXED,
                resolutionOrBitrate = info.resolution ?: "",
                extension = "mp4",
                estimatedSizeMB = if (info.fileSize > 0) info.fileSize / 1048576.0 else 0.0,
                directUrl = "",
                ytDlpFormatId = "best",
                sizeIsExact = info.fileSize > 0
            )
        }

        return result.sortedWith(
            compareBy({ it.category.ordinal }, { -resolutionRank(it.resolutionOrBitrate) })
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DESCARGA
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Descarga con yt-dlp directamente al directorio indicado. yt-dlp resuelve
     * el enlace en este momento, une vídeo y audio con ffmpeg si hace falta y
     * devuelve el archivo resultante.
     *
     * @param onProgress porcentaje 0..100 y segundos restantes estimados.
     */
    suspend fun download(
        sourceUrl: String,
        formatSelector: String,
        audioOnly: Boolean,
        targetDir: File,
        processId: String,
        onProgress: (Int, Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (!isReady) throw MediaExtractionException("El motor de descargas no está listo.")

        // Limpiar cualquier proceso stale con el mismo ID (pasa cuando se pausa
        // y se reanuda: el proceso de yt-dlp anterior no se destruyó).
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }

        targetDir.mkdirs()
        targetDir.listFiles()?.forEach { it.delete() }

        val request = YoutubeDLRequest(sourceUrl).apply {
            addOption("--no-warnings")
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--newline")
            addOption("--socket-timeout", "20")
            addOption("--retries", "5")
            addOption("--fragment-retries", "10")
            addOption("--extractor-args", "youtube:player_client=default,android_vr")
            addOption("-o", File(targetDir, "%(title).120B.%(ext)s").absolutePath)
            cookiesFile(sourceUrl)?.let { addOption("--cookies", it.absolutePath) }

            if (audioOnly) {
                addOption("-f", formatSelector.ifBlank { "bestaudio" })
            } else {
                addOption("-f", formatSelector.ifBlank { "best" })
                // Contenedor final MP4 para que la galería lo reproduzca siempre.
                addOption("--merge-output-format", "mp4")
            }
        }

        try {
            YoutubeDL.getInstance().execute(request, processId) { progress, eta, _ ->
                val pct = progress.toInt().coerceIn(0, 100)
                onProgress(pct, eta)
            }
        } catch (e: YoutubeDL.CanceledException) {
            throw e
        } catch (e: Exception) {
            val msg = (e.message ?: "").lowercase()
            // Si el formato no está disponible, reintentar con "best" como fallback.
            if (msg.contains("requested format is not available") ||
                msg.contains("format is not available")) {
                Log.w(TAG, "Formato no disponible, reintentando con 'best': $formatSelector")
                runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
                val fallbackRequest = YoutubeDLRequest(sourceUrl).apply {
                    addOption("--no-warnings")
                    addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("--newline")
                    addOption("--socket-timeout", "20")
                    addOption("--retries", "5")
                    addOption("--fragment-retries", "10")
                    addOption("--extractor-args", "youtube:player_client=default,android_vr")
                    addOption("-o", File(targetDir, "%(title).120B.%(ext)s").absolutePath)
                    cookiesFile(sourceUrl)?.let { addOption("--cookies", it.absolutePath) }
                    if (audioOnly) {
                        addOption("-f", "bestaudio/best")
                    } else {
                        addOption("-f", "best")
                        addOption("--merge-output-format", "mp4")
                    }
                }
                try {
                    YoutubeDL.getInstance().execute(fallbackRequest, processId) { progress, eta, _ ->
                        val pct = progress.toInt().coerceIn(0, 100)
                        onProgress(pct, eta)
                    }
                } catch (e2: YoutubeDL.CanceledException) {
                    throw e2
                } catch (e2: Exception) {
                    throw MediaExtractionException(readableError(e2, sourceUrl))
                }
            } else {
                throw MediaExtractionException(readableError(e, sourceUrl))
            }
        }

        targetDir.listFiles()
            ?.filter { it.isFile && it.length() > 0 && !it.name.endsWith(".part") }
            ?.maxByOrNull { it.length() }
            ?: throw MediaExtractionException(
                "La descarga terminó pero no se generó ningún archivo."
            )
    }

    fun cancel(processId: String): Boolean =
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
            .getOrDefault(false)

    // ─────────────────────────────────────────────────────────────────────────
    // COOKIES
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Exporta las cookies del navegador integrado al formato Netscape que espera
     * yt-dlp. Es lo que permite descargar reels de Instagram o vídeos de YouTube
     * que exigen sesión iniciada.
     */
    private fun cookiesFile(url: String): File? {
        val ctx = appContext ?: return null
        val raw = runCatching { cookieProvider?.invoke(url) }.getOrNull()
        if (raw.isNullOrBlank()) return null

        val host = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")
            ?: return null

        val file = File(ctx.cacheDir, "cookies_${host.replace('.', '_')}.txt")
        return try {
            buildString {
                appendLine("# Netscape HTTP Cookie File")
                raw.split(';').forEach { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) return@forEach
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isEmpty()) return@forEach
                    // dominio, subdominios, ruta, seguro, caducidad, nombre, valor
                    appendLine(".$host\tTRUE\t/\tTRUE\t0\t$name\t$value")
                }
            }.let { file.writeText(it) }
            file
        } catch (e: Exception) {
            null
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // AYUDANTES
    // ─────────────────────────────────────────────────────────────────────────

    /** Traduce los errores típicos de yt-dlp a algo que el usuario entienda. */
    private fun readableError(e: Exception, url: String): String {
        val raw = (e.message ?: "").lowercase()
        return when {
            raw.contains("sign in to confirm") || raw.contains("not a bot") ->
                "YouTube pide verificar que no eres un bot en esta red. Abre la " +
                "pestaña Explorar, inicia sesión en YouTube y vuelve a intentarlo."
            raw.contains("private video") || raw.contains("private account") ->
                "El contenido es privado y no se puede descargar."
            raw.contains("login required") || raw.contains("empty media response") ||
                raw.contains("requested content is not available") ->
                "Este contenido exige sesión iniciada. Abre la pestaña Explorar, " +
                "inicia sesión y vuelve a intentarlo."
            raw.contains("video unavailable") ->
                "El vídeo no está disponible."
            raw.contains("age") && raw.contains("restrict") ->
                "El vídeo tiene restricción de edad y requiere sesión iniciada."
            raw.contains("unsupported url") || raw.contains("no video formats") ->
                "No se reconoce ese enlace como un vídeo descargable."
            raw.contains("requested format is not available") ||
                raw.contains("format is not available") ->
                "No se encontró el formato de vídeo seleccionado para este enlace. " +
                "Prueba con otra calidad o actualiza el motor de descargas desde los ajustes."
            raw.contains("geo") || raw.contains("not available in your country") ->
                "El vídeo está bloqueado en tu país."
            raw.contains("timed out") || raw.contains("timeout") ->
                "El servidor tardó demasiado en responder. Revisa tu conexión."
            raw.contains("http error 403") ->
                "El servidor rechazó la descarga. Prueba a actualizar el motor de " +
                "descargas desde los ajustes."
            raw.contains("instagram") && (raw.contains("login") || raw.contains("rate")) ->
                "Instagram requiere sesión iniciada. Abre la pestaña Explorar, " +
                "inicia sesión en Instagram y vuelve a intentarlo."
            raw.contains("facebook") && (raw.contains("login") || raw.contains("not available")) ->
                "Facebook requiere sesión iniciada para este contenido. Abre la " +
                "pestaña Explorar, inicia sesión en Facebook y vuelve a intentarlo."
            else -> "No se pudo procesar el enlace. ${e.message?.take(160).orEmpty()}".trim()
        }
    }

    private fun platformOf(info: VideoInfo, url: String): String {
        val key = (info.extractorKey ?: info.extractor ?: "").lowercase()
        val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("").lowercase()
        return when {
            key.contains("youtube") || host.contains("youtu") -> "YouTube"
            key.contains("instagram") || host.contains("instagram") -> "Instagram"
            key.contains("tiktok") || host.contains("tiktok") -> "TikTok"
            key.contains("facebook") || host.contains("facebook") || host.contains("fb.") -> "Facebook"
            key.contains("twitter") || host.contains("twitter") || host.contains("x.com") -> "Twitter"
            key.contains("vimeo") -> "Vimeo"
            key.contains("dailymotion") -> "Dailymotion"
            key.contains("pinterest") -> "Pinterest"
            key.contains("reddit") -> "Reddit"
            key.contains("twitch") -> "Twitch"
            else -> (info.extractorKey ?: "Enlace directo")
        }
    }

    /** Mismas etiquetas que usa ClipHub, para que la lista resulte familiar. */
    private fun qualityLabel(height: Int, fps: Int): String {
        val base = when {
            height >= 2160 -> "2160p 4K Ultra HD"
            height >= 1440 -> "1440p 2K QHD"
            height >= 1080 -> "1080p Full HD"
            height >= 720 -> "720p HD"
            height >= 480 -> "480p SD"
            height >= 360 -> "360p Baja"
            else -> "${height}p Mínima"
        }
        return if (fps > 30) "$base $fps fps" else base
    }

    private fun audioLabel(codec: String?, kbps: Int): String {
        val name = when {
            codec == null -> "Audio"
            codec.startsWith("mp4a") -> "AAC"
            codec.startsWith("opus") -> "OPUS"
            codec.startsWith("mp3") -> "MP3"
            codec.startsWith("vorbis") -> "Vorbis"
            else -> codec.uppercase().take(6)
        }
        val quality = when {
            kbps >= 250 -> " (máxima calidad)"
            kbps >= 128 -> " (alta calidad)"
            kbps >= 90 -> " (calidad media)"
            else -> " (calidad baja)"
        }
        return if (kbps > 0) "$name · $kbps kbps$quality" else name
    }

    private fun resolutionRank(text: String): Int =
        Regex("(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun formatDuration(seconds: Long): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }
}
