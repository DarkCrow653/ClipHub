package com.cliphub.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.cliphub.MainActivity
import com.cliphub.data.local.AppDatabase
import com.cliphub.engine.MediaExtractorEngine
import com.cliphub.engine.YtDlpEngine
import com.cliphub.data.local.DownloadEntity
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Servicio de descargas de ClipHub.
 *
 * Importante: este servicio **no simula progreso nunca**. Si la descarga falla,
 * el registro queda en estado FAILED con el motivo real y el archivo parcial se
 * borra. Antes, un fallo de red terminaba marcando la descarga como completada
 * dejando en disco un archivo vacío o una página HTML renombrada a .mp4, que es
 * lo que se veía como "vídeo falso".
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val downloadExecutor = Executors.newFixedThreadPool(3)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedDownloads = ConcurrentHashMap.newKeySet<String>()

    private lateinit var database: AppDatabase
    private lateinit var notificationManager: NotificationManager

    companion object {
        const val CHANNEL_ID = "cliphub_download_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_DOWNLOAD = "ACTION_START_DOWNLOAD"
        const val ACTION_PAUSE_DOWNLOAD = "ACTION_PAUSE_DOWNLOAD"
        const val ACTION_RESUME_DOWNLOAD = "ACTION_RESUME_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "ACTION_CANCEL_DOWNLOAD"

        const val EXTRA_DOWNLOAD_ID = "EXTRA_DOWNLOAD_ID"

        private const val CONNECT_TIMEOUT = 20_000
        private const val READ_TIMEOUT = 30_000
        private const val MAX_REDIRECTS = 6

        fun startDownload(context: Context, downloadId: String) = send(context, ACTION_START_DOWNLOAD, downloadId, true)
        fun pauseDownload(context: Context, downloadId: String) = send(context, ACTION_PAUSE_DOWNLOAD, downloadId, false)
        fun resumeDownload(context: Context, downloadId: String) = send(context, ACTION_RESUME_DOWNLOAD, downloadId, true)
        fun cancelDownload(context: Context, downloadId: String) = send(context, ACTION_CANCEL_DOWNLOAD, downloadId, false)

        private fun send(context: Context, action: String, downloadId: String, foreground: Boolean) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                this.action = action
                putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            }
            if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val downloadId = intent?.getStringExtra(EXTRA_DOWNLOAD_ID)

        if (downloadId == null) {
            stopSelfIfIdle()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_START_DOWNLOAD, ACTION_RESUME_DOWNLOAD -> {
                promoteToForeground()
                pausedDownloads.remove(downloadId)
                enqueueDownload(downloadId)
            }
            ACTION_PAUSE_DOWNLOAD -> {
                pausedDownloads.add(downloadId)
                activeJobs.remove(downloadId)?.cancel()
                // Destruir el proceso de yt-dlp si lo hay, si no al reanudar
                // sale "process id already exists".
                YtDlpEngine.cancel(downloadId)
                serviceScope.launch {
                    val entity = database.mediaDao().getDownloadById(downloadId)
                    database.mediaDao().updateProgress(
                        downloadId, "PAUSED",
                        entity?.progressPercentage ?: 0,
                        entity?.downloadedBytes ?: 0L
                    )
                    stopSelfIfIdle()
                }
            }
            ACTION_CANCEL_DOWNLOAD -> {
                activeJobs.remove(downloadId)?.cancel()
                // Si la descarga la estaba haciendo yt-dlp, hay que matar el proceso.
                YtDlpEngine.cancel(downloadId)
                pausedDownloads.remove(downloadId)
                serviceScope.launch {
                    database.mediaDao().getDownloadById(downloadId)?.let { entity ->
                        deleteWorkFiles(entity)
                    }
                    database.mediaDao().deleteDownload(downloadId)
                    stopSelfIfIdle()
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun promoteToForeground() {
        val notification = buildNotification("Preparando descarga…", 0, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun enqueueDownload(downloadId: String) {
        if (activeJobs.containsKey(downloadId)) return

        val job = serviceScope.launch(downloadExecutor.asCoroutineDispatcher()) {
            val entity = database.mediaDao().getDownloadById(downloadId) ?: return@launch
            try {
                try {
                    performDownload(entity)
                } catch (stale: StaleUrlException) {
                    // Un único reintento con enlaces recién extraídos.
                    val refreshed = refreshEntity(entity)
                        ?: throw IOException(
                            "El enlace de descarga caducó y no se pudo renovar. " +
                            "Vuelve a abrir el vídeo y pruébalo otra vez."
                        )
                    updateNotification("Renovando enlace…", entity.progressPercentage)
                    performDownload(refreshed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                failDownload(entity, readableError(e))
            } finally {
                activeJobs.remove(downloadId)
                stopSelfIfIdle()
            }
        }
        activeJobs[downloadId] = job
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DESCARGA
    // ─────────────────────────────────────────────────────────────────────────

    private suspend fun performDownload(entity: DownloadEntity) {
        val headers = parseHeaders(entity.requestHeaders)
        val isAudio = entity.mediaType == "AUDIO"
        val workDir = File(cacheDir, "downloads").apply { mkdirs() }

        database.mediaDao().updateProgress(entity.id, "DOWNLOADING", entity.progressPercentage, entity.downloadedBytes, null)
        updateNotification(entity.title, entity.progressPercentage)

        val finalFileName = sanitizeFileName(entity.title, entity.formatQuality, extensionOf(entity))

        // Caso 0: el formato viene de yt-dlp. Descarga el propio yt-dlp, que
        // resuelve el enlace ahora mismo (no puede caducar) y une las pistas.
        if (!entity.ytDlpFormatId.isNullOrBlank() && !entity.sourceUrl.isNullOrBlank()) {
            val ytDir = File(workDir, entity.id).apply { mkdirs() }
            var lastPct = -1
            val estimatedSize = entity.sizeBytes.takeIf { it > 0 } ?: 0L

            // Monitor de progreso basado en tamaño de archivo: si el callback
            // de yt-dlp no dispara (problema conocido de la librería con
            // ciertas versiones), el usuario sigue viendo progreso real.
            val progressJob = serviceScope.launch {
                var lastSize = 0L
                while (isActive) {
                    delay(2000)
                    if (isPaused(entity.id)) break
                    val currentSize = ytDir.listFiles()?.sumOf { it.length() } ?: 0L
                    if (currentSize > lastSize) {
                        lastSize = currentSize
                        val pct = if (estimatedSize > 0) {
                            ((currentSize.toDouble() / estimatedSize * 97.0).toInt()).coerceIn(0, 96)
                        } else {
                            minOf(96, lastPct + 1)
                        }
                        if (pct > lastPct) {
                            lastPct = pct
                            updateNotification(entity.title, pct)
                            database.mediaDao().updateProgress(
                                entity.id, "DOWNLOADING", pct, currentSize
                            )
                        }
                    }
                }
            }

            try {
                val produced = YtDlpEngine.download(
                    sourceUrl = entity.sourceUrl,
                    formatSelector = entity.ytDlpFormatId,
                    audioOnly = isAudio,
                    targetDir = ytDir,
                    processId = entity.id
                ) { pct, _ ->
                    val safePct = pct.coerceIn(0, 100)
                    val scaled = (safePct * 0.97).toInt()
                    if (scaled > lastPct) {
                        lastPct = scaled
                        val currentSize = ytDir.listFiles()?.sumOf { it.length() } ?: 0L
                        updateNotification(entity.title, scaled)
                        serviceScope.launch {
                            database.mediaDao().updateProgress(
                                entity.id, "DOWNLOADING", scaled, currentSize
                            )
                        }
                    }
                }
                progressJob.cancel()
                if (isPaused(entity.id)) return
                val named = File(produced.parentFile, finalFileName)
                if (produced.renameTo(named)) {
                    finishDownload(entity, named, finalFileName, isAudio)
                } else {
                    finishDownload(entity, produced, finalFileName, isAudio)
                }
            } catch (e: Exception) {
                progressJob.cancel()
                throw e
            }
            return
        }

        when {
            // Caso 1: vídeo y audio separados → descargar ambos y multiplexar
            !entity.audioUrl.isNullOrBlank() -> {
                val videoPart = File(workDir, "${entity.id}_video.part")
                val audioPart = File(workDir, "${entity.id}_audio.part")

                downloadStream(entity, entity.url, headers, videoPart, progressFrom = 0, progressTo = 75)
                if (isPaused(entity.id)) return
                downloadStream(entity, entity.audioUrl, headers, audioPart, progressFrom = 75, progressTo = 92)
                if (isPaused(entity.id)) return

                updateNotification("Uniendo vídeo y audio…", 95)
                database.mediaDao().updateProgress(entity.id, "DOWNLOADING", 95, videoPart.length() + audioPart.length())

                val merged = File(workDir, "${entity.id}_merged.mp4")
                try {
                    MediaMuxerHelper.mux(videoPart, audioPart, merged)
                } catch (e: Exception) {
                    videoPart.delete(); audioPart.delete(); merged.delete()
                    throw IOException(
                        "No se pudieron unir las pistas de vídeo y audio. Elige una calidad de 720p o inferior."
                    )
                }
                videoPart.delete()
                audioPart.delete()
                finishDownload(entity, merged, finalFileName, isAudio)
            }

            // Caso 2: manifiesto HLS → concatenar segmentos
            entity.isHls -> {
                val target = File(workDir, "${entity.id}.part")
                downloadHls(entity, entity.url, headers, target)
                if (isPaused(entity.id)) return
                finishDownload(entity, target, finalFileName, isAudio)
            }

            // Caso 3: archivo único
            else -> {
                val target = File(workDir, "${entity.id}.part")
                downloadStream(entity, entity.url, headers, target, progressFrom = 0, progressTo = 97)
                if (isPaused(entity.id)) return
                finishDownload(entity, target, finalFileName, isAudio)
            }
        }
    }

    private suspend fun downloadStream(
        entity: DownloadEntity,
        rawUrl: String,
        headers: Map<String, String>,
        target: File,
        progressFrom: Int,
        progressTo: Int
    ) {
        val existingLength = if (target.exists()) target.length() else 0L
        var connection: HttpURLConnection? = null

        try {
            connection = openConnection(rawUrl, headers, rangeFrom = existingLength)
            val code = connection.responseCode

            if (code == 416) {
                // El servidor dice que ya está completo
                return
            }
            if (code in setOf(401, 403, 410)) {
                // Enlace de CDN caducado o atado a otra sesión: no es un fallo
                // de red, hay que volver a extraerlo desde la página original.
                throw StaleUrlException("El enlace de descarga caducó (HTTP $code)")
            }
            if (code !in 200..299) {
                throw IOException("El servidor respondió HTTP $code")
            }

            val contentType = connection.contentType.orEmpty().lowercase()
            if (contentType.startsWith("text/html")) {
                throw IOException(
                    "El enlace devolvió una página web en lugar del archivo. " +
                    "El vídeo puede requerir sesión iniciada o el enlace ha caducado."
                )
            }

            val resuming = code == 206 && existingLength > 0
            if (!resuming && existingLength > 0) {
                target.delete()
            }
            val startedAt = if (resuming) existingLength else 0L
            val remoteLength = connection.contentLengthLong
            val totalBytes = if (remoteLength > 0) remoteLength + startedAt else -1L

            if (totalBytes > 0) {
                database.mediaDao().updateTotalSize(entity.id, totalBytes)
            }

            var downloadedBytes = startedAt
            var lastUpdate = 0L

            connection.inputStream.use { input: InputStream ->
                FileOutputStream(target, resuming).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isPaused(entity.id) || !currentCoroutineContext().isActive) return
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = System.currentTimeMillis()
                        if (now - lastUpdate > 500) {
                            lastUpdate = now
                            val fraction = if (totalBytes > 0)
                                downloadedBytes.toDouble() / totalBytes else 0.0
                            val progress = progressFrom + ((progressTo - progressFrom) * fraction).toInt()
                            database.mediaDao().updateProgress(
                                entity.id, "DOWNLOADING", progress.coerceIn(0, 99), downloadedBytes
                            )
                            updateNotification(entity.title, progress.coerceIn(0, 99))
                        }
                    }
                    output.flush()
                }
            }

            if (target.length() == 0L) {
                target.delete()
                throw IOException("El servidor devolvió un archivo vacío.")
            }
        } finally {
            connection?.disconnect()
        }
    }

    /** Descarga un manifiesto HLS eligiendo la mejor variante y concatenando los segmentos. */
    private suspend fun downloadHls(
        entity: DownloadEntity,
        manifestUrl: String,
        headers: Map<String, String>,
        target: File
    ) {
        val manifest = readText(manifestUrl, headers)

        // Si es un manifiesto maestro, elegir la variante de mayor ancho de banda
        val mediaPlaylistUrl = if (manifest.contains("#EXT-X-STREAM-INF")) {
            var bestBandwidth = -1L
            var bestUrl: String? = null
            val lines = manifest.lines()
            lines.forEachIndexed { index, line ->
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val bandwidth = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val next = lines.getOrNull(index + 1)?.trim()
                    if (!next.isNullOrBlank() && !next.startsWith("#") && bandwidth > bestBandwidth) {
                        bestBandwidth = bandwidth
                        bestUrl = resolve(manifestUrl, next)
                    }
                }
            }
            bestUrl ?: throw IOException("El manifiesto HLS no contiene variantes reproducibles.")
        } else manifestUrl

        val mediaPlaylist = if (mediaPlaylistUrl == manifestUrl) manifest
                            else readText(mediaPlaylistUrl, headers)

        if (mediaPlaylist.contains("#EXT-X-KEY") && !mediaPlaylist.contains("METHOD=NONE")) {
            throw IOException("Este vídeo está cifrado con DRM y no se puede descargar.")
        }

        val segments = mediaPlaylist.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { resolve(mediaPlaylistUrl, it) }

        if (segments.isEmpty()) throw IOException("El manifiesto HLS no contiene segmentos.")

        target.delete()
        var downloadedBytes = 0L

        FileOutputStream(target, false).use { output ->
            segments.forEachIndexed { index, segmentUrl ->
                if (isPaused(entity.id) || !currentCoroutineContext().isActive) return
                var connection: HttpURLConnection? = null
                try {
                    connection = openConnection(segmentUrl, headers, rangeFrom = 0)
                    if (connection.responseCode !in 200..299) {
                        throw IOException("Segmento ${index + 1} falló con HTTP ${connection.responseCode}")
                    }
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                        }
                    }
                } finally {
                    connection?.disconnect()
                }

                val progress = ((index + 1) * 97 / segments.size).coerceIn(0, 97)
                database.mediaDao().updateProgress(entity.id, "DOWNLOADING", progress, downloadedBytes)
                updateNotification(entity.title, progress)
            }
            output.flush()
        }

        if (target.length() == 0L) {
            target.delete()
            throw IOException("No se descargó ningún dato del stream HLS.")
        }
        database.mediaDao().updateTotalSize(entity.id, downloadedBytes)
    }

    private suspend fun finishDownload(
        entity: DownloadEntity,
        workFile: File,
        displayName: String,
        isAudio: Boolean
    ) {
        val finalPath = MediaStoreSaver.publish(this, workFile, displayName, isAudio)
        val size = entity.sizeBytes.takeIf { it > 0 } ?: workFile.length()

        database.mediaDao().updateFilePath(entity.id, finalPath)
        database.mediaDao().updateProgress(entity.id, "COMPLETED", 100, size, null)
        showCompletionNotification(entity.title)
    }

    private suspend fun failDownload(entity: DownloadEntity, message: String) {
        deleteWorkFiles(entity)
        database.mediaDao().updateProgress(entity.id, "FAILED", entity.progressPercentage, 0L, message)
        showErrorNotification(entity.title, message)
    }

    private fun deleteWorkFiles(entity: DownloadEntity) {
        val workDir = File(cacheDir, "downloads")
        listOf(
            "${entity.id}.part", "${entity.id}_video.part",
            "${entity.id}_audio.part", "${entity.id}_merged.mp4"
        ).forEach { name -> File(workDir, name).delete() }
        // Limpiar también el directorio de trabajo de yt-dlp
        File(workDir, entity.id).deleteRecursively()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // RED
    // ─────────────────────────────────────────────────────────────────────────

    private class StaleUrlException(message: String) : IOException(message)

    /**
     * Vuelve a extraer la página original y sustituye los enlaces caducados por
     * los nuevos, conservando la calidad que el usuario había elegido. Borra los
     * ficheros parciales, porque reanudar con un enlace distinto corrompe el archivo.
     */
    private suspend fun refreshEntity(entity: DownloadEntity): DownloadEntity? {
        val source = entity.sourceUrl?.takeIf { it.isNotBlank() } ?: return null

        val result = try {
            MediaExtractorEngine().extractMediaInfo(source)
        } catch (e: Exception) {
            return null
        }

        val sameLabel = result.availableFormats.firstOrNull { it.label == entity.formatQuality }
        val sameKind = result.availableFormats.filter {
            val isAudio = it.category == com.cliphub.model.FormatCategory.AUDIO_ONLY
            isAudio == (entity.mediaType == "AUDIO")
        }
        val format = sameLabel
            ?: sameKind.maxByOrNull { it.estimatedSizeMB }
            ?: result.availableFormats.firstOrNull()
            ?: return null

        File(cacheDir, "downloads").listFiles()
            ?.filter { it.name.startsWith(entity.id) }
            ?.forEach { it.delete() }

        val updated = entity.copy(
            url = format.directUrl,
            audioUrl = format.audioUrl,
            isHls = format.isHls,
            formatQuality = format.label,
            downloadedBytes = 0,
            progressPercentage = 0,
            requestHeaders = format.headers
                .entries.joinToString("\n") { "${it.key}: ${it.value}" }
                .ifBlank { null }
        )
        database.mediaDao().insertDownload(updated)
        return updated
    }

    private fun openConnection(
        rawUrl: String,
        headers: Map<String, String>,
        rangeFrom: Long
    ): HttpURLConnection {
        var current = rawUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT
                readTimeout = READ_TIMEOUT
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", headers["User-Agent"] ?: DEFAULT_UA)
                setRequestProperty("Accept", "*/*")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (rangeFrom > 0) setRequestProperty("Range", "bytes=$rangeFrom-")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirección inválida (HTTP $code)")
                current = resolve(current, location)
                return@repeat
            }
            return conn
        }
        throw IOException("Demasiadas redirecciones")
    }

    private fun readText(url: String, headers: Map<String, String>): String {
        val conn = openConnection(url, headers, rangeFrom = 0)
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun resolve(base: String, relative: String): String = try {
        URL(URL(base), relative).toString()
    } catch (_: Exception) { relative }

    // ─────────────────────────────────────────────────────────────────────────
    // UTILIDADES
    // ─────────────────────────────────────────────────────────────────────────

    private fun isPaused(id: String) = pausedDownloads.contains(id)

    private fun parseHeaders(serialized: String?): Map<String, String> {
        if (serialized.isNullOrBlank()) return mapOf("User-Agent" to DEFAULT_UA)
        return serialized.lines()
            .mapNotNull { line ->
                val index = line.indexOf(':')
                if (index <= 0) null
                else line.substring(0, index).trim() to line.substring(index + 1).trim()
            }
            .toMap()
            .let { if (it.containsKey("User-Agent")) it else it + ("User-Agent" to DEFAULT_UA) }
    }

    private fun extensionOf(entity: DownloadEntity): String {
        if (!entity.audioUrl.isNullOrBlank() || entity.isHls) return "mp4"
        val fromPath = entity.filePath.substringAfterLast('.', "")
        return fromPath.ifBlank { if (entity.mediaType == "AUDIO") "m4a" else "mp4" }
    }

    private fun sanitizeFileName(title: String, quality: String, extension: String): String {
        val cleanTitle = title
            .replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(70)
            .ifBlank { "ClipHub" }
        val cleanQuality = Regex("(\\d{3,4}p|\\d+\\s?kbps)").find(quality)?.value?.replace(" ", "")
        val suffix = cleanQuality?.let { "_$it" } ?: ""
        return "$cleanTitle$suffix.$extension"
    }

    private fun readableError(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "Sin conexión a internet."
        is java.net.SocketTimeoutException -> "El servidor tardó demasiado en responder."
        is javax.net.ssl.SSLException -> "Error de conexión segura con el servidor."
        is com.cliphub.model.MediaExtractionException -> e.message ?: "Error de extracción."
        else -> (e.message ?: "Error desconocido durante la descarga.").take(200)
    }

    /**
     * Cierra el servicio y, sobre todo, RETIRA la notificación de progreso.
     *
     * Antes se usaba STOP_FOREGROUND_DETACH, que desvincula la notificación del
     * servicio pero la deja pegada en la barra de estado para siempre: es el
     * aviso "bugueado" que quedaba aunque la descarga hubiese terminado. Ahora
     * se elimina explícitamente y el aviso de "descarga completada" se emite
     * como una notificación aparte que el usuario puede descartar.
     */
    private fun stopSelfIfIdle() {
        if (activeJobs.isEmpty()) {
            runCatching { notificationManager.cancel(NOTIFICATION_ID) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // NOTIFICACIONES
    // ─────────────────────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Descargas de ClipHub", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Progreso de las descargas de vídeo y audio"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(title: String, progress: Int, completed: Boolean): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (completed) "Descarga completada" else title)
            .setContentText(if (completed) title else "$progress%")
            .setSmallIcon(
                if (completed) android.R.drawable.stat_sys_download_done
                else android.R.drawable.stat_sys_download
            )
            .setOngoing(!completed)
            .setAutoCancel(completed)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (!completed) builder.setProgress(100, progress, progress <= 0)
        return builder.build()
    }

    private fun updateNotification(title: String, progress: Int) {
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(title, progress, false))
        }
    }

    private fun showCompletionNotification(title: String) {
        runCatching {
            // Retirar primero el aviso de progreso para que no se quede fijo.
            notificationManager.cancel(NOTIFICATION_ID)
            val id = 2000 + (System.currentTimeMillis() % 10000).toInt()
            notificationManager.notify(id, buildNotification(title, 100, true))
        }
    }

    private fun showErrorNotification(title: String, message: String) {
        runCatching {
            notificationManager.cancel(NOTIFICATION_ID)
            val id = 3000 + (System.currentTimeMillis() % 10000).toInt()
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Descarga fallida")
                .setContentText(title)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentIntent(contentIntent())
                .setAutoCancel(true)
                .build()
            notificationManager.notify(id, notification)
        }
    }

    override fun onDestroy() {
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
        serviceScope.cancel()
        downloadExecutor.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

private const val DEFAULT_UA =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
    "(KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
