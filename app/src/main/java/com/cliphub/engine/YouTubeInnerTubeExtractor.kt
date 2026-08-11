package com.cliphub.engine

import com.cliphub.model.ExtractionResult
import com.cliphub.model.FormatCategory
import com.cliphub.model.MediaExtractionException
import com.cliphub.model.MediaFormatOption
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.zip.GZIPInputStream

/**
 * Extractor de YouTube que habla directamente con la API interna (InnerTube).
 *
 * Por qué no basta con NewPipeExtractor: desde 2025 YouTube exige un `poToken`
 * generado por los controles de integridad del navegador para los clientes web.
 * Sin ese token, las URLs devueltas responden HTTP 403 y la descarga falla, que
 * es exactamente lo que ocurría en la app. Los clientes ANDROID_VR e IOS siguen
 * devolviendo URLs sin cifrar y sin poToken, así que se usan como vía principal
 * y NewPipeExtractor queda como último recurso.
 *
 * Ventaja adicional: la respuesta incluye `contentLength`, o sea el peso exacto
 * de cada calidad, que es lo que muestra la app en el selector de formatos.
 */
object YouTubeInnerTubeExtractor {

    private const val INNERTUBE_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val PLAYER_URL =
        "https://www.youtube.com/youtubei/v1/player?key=$INNERTUBE_KEY&prettyPrint=false"

    private const val UA_VR =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12; GB) gzip"
    private const val UA_IOS =
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X; US)"

    private data class Client(
        val name: String,
        val userAgent: String,
        val context: JSONObject
    )

    private fun clients(): List<Client> = listOf(
        Client(
            name = "ANDROID_VR",
            userAgent = UA_VR,
            context = JSONObject()
                .put("clientName", "ANDROID_VR")
                .put("clientVersion", "1.60.19")
                .put("deviceMake", "Oculus")
                .put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32)
                .put("osName", "Android")
                .put("osVersion", "12")
                .put("hl", "es")
                .put("gl", "US")
        ),
        Client(
            name = "IOS",
            userAgent = UA_IOS,
            context = JSONObject()
                .put("clientName", "IOS")
                .put("clientVersion", "20.10.4")
                .put("deviceMake", "Apple")
                .put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone")
                .put("osVersion", "18.3.2.22D82")
                .put("hl", "es")
                .put("gl", "US")
        )
    )

    /**
     * Cabeceras que hay que reenviar al CDN de Google al descargar.
     *
     * El User-Agent tiene que ser EXACTAMENTE el del cliente que pidió el enlace:
     * si no coincide, googlevideo responde HTTP 403. Y si la extracción se hizo
     * con sesión iniciada, el enlace queda atado a esa sesión, así que las cookies
     * también deben viajar en la descarga o el CDN devuelve 403.
     */
    private fun cdnHeaders(userAgent: String, useCookies: Boolean): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        put("Origin", "https://www.youtube.com")
        put("Referer", "https://www.youtube.com/")
        if (useCookies) youTubeCookies()?.let { put("Cookie", it) }
    }

    fun extract(videoId: String, sourceUrl: String): ExtractionResult {
        var lastReason: String? = null

        // Primera pasada anónima: los enlaces que devuelve no están atados a
        // ninguna sesión y se pueden descargar sin cookies. Solo si YouTube
        // bloquea la red se repite con la sesión del navegador, porque entonces
        // los enlaces sí exigen esas cookies al descargar.
        val passes = if (youTubeCookies() != null) listOf(false, true) else listOf(false)

        for (useCookies in passes) {
        for (client in clients()) {
            val response = try {
                requestPlayer(client, videoId, useCookies)
            } catch (e: Exception) {
                lastReason = e.message
                continue
            }

            val status = response.optJSONObject("playabilityStatus")
            val statusCode = status?.optString("status")
            if (statusCode != null && statusCode != "OK") {
                lastReason = status.optString("reason").ifBlank {
                    status.optJSONObject("errorScreen")
                        ?.optJSONObject("playerErrorMessageRenderer")
                        ?.optJSONObject("reason")?.optString("simpleText")
                        ?: statusCode
                }
                continue
            }

            val streaming = response.optJSONObject("streamingData") ?: run {
                lastReason = "YouTube no devolvió datos de reproducción"
                null
            } ?: continue

            val result = buildResult(response, streaming, client, videoId, sourceUrl, useCookies)
            if (result != null) return result
            lastReason = "YouTube no devolvió ningún stream utilizable"
        }
        }

        // YouTube marca ciertas redes y exige sesión. El remedio es el mismo que
        // recomienda yt-dlp: aportar las cookies del navegador del usuario.
        val needsSession = listOf("bot", "sign in", "inicia sesi", "log in")
            .any { lastReason?.contains(it, ignoreCase = true) == true }

        throw MediaExtractionException(
            if (needsSession) {
                "YouTube está pidiendo verificar que no eres un bot en esta red. " +
                "Abre la pestaña Explorar, inicia sesión en YouTube y vuelve a " +
                "intentarlo: ClipHub reutilizará esa sesión. Cambiar de Wi-Fi a " +
                "datos móviles también suele resolverlo."
            } else {
                "YouTube no permitió obtener este vídeo" +
                    (lastReason?.let { ": $it" } ?: "") +
                    ". Los vídeos privados, de pago o con restricción de edad no se pueden descargar."
            }
        )
    }

    // ─────────────────────────────────────────────────────────────────────────

    private fun youTubeCookies(): String? = runCatching {
        MediaExtractorEngine.cookieProvider?.invoke("https://www.youtube.com/")
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * Cabecera Authorization que exige la API interna cuando se envian cookies
     * de sesion: SAPISIDHASH epoch_sha1(epoch + " " + SAPISID + " " + origin).
     */
    private fun sapisidHash(cookies: String): String? {
        val sapisid = Regex("(?:^|;\\s*)(?:__Secure-3PAPISID|SAPISID)=([^;]+)")
            .find(cookies)?.groupValues?.get(1) ?: return null
        val epoch = System.currentTimeMillis() / 1000
        val origin = "https://www.youtube.com"
        val digest = java.security.MessageDigest.getInstance("SHA-1")
            .digest("$epoch $sapisid $origin".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${epoch}_$digest"
    }

    private fun requestPlayer(client: Client, videoId: String, useCookies: Boolean): JSONObject {
        val body = JSONObject()
            .put("context", JSONObject().put("client", client.context))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .toString()

        val conn = (URL(PLAYER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", client.userAgent)
            setRequestProperty("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("Origin", "https://www.youtube.com")
            // Si el usuario ha iniciado sesión en YouTube dentro de la pestaña
            // Explorar, se reutiliza esa sesión. Es lo que desbloquea el aviso
            // "Inicia sesión para confirmar que no eres un bot" cuando la red
            // del usuario está marcada por YouTube.
            if (useCookies) youTubeCookies()?.let { cookies ->
                setRequestProperty("Cookie", cookies)
                sapisidHash(cookies)?.let { setRequestProperty("Authorization", it) }
                setRequestProperty("X-Goog-AuthUser", "0")
            }
        }

        try {
            conn.outputStream.bufferedWriter().use { it.write(body) }
            val code = conn.responseCode
            val raw = if (code < 400) conn.inputStream else conn.errorStream
                ?: throw java.io.IOException("HTTP $code")
            val stream = if (conn.contentEncoding?.contains("gzip", true) == true)
                GZIPInputStream(raw) else raw
            val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
            if (code >= 400) throw java.io.IOException("HTTP $code en la API de YouTube")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun buildResult(
        response: JSONObject,
        streaming: JSONObject,
        client: Client,
        videoId: String,
        sourceUrl: String,
        useCookies: Boolean
    ): ExtractionResult? {
        val details = response.optJSONObject("videoDetails")
        val title = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "Vídeo de YouTube"
        val duration = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
        val thumbnail = details?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } }
            ?.maxByOrNull { it.optInt("height") }
            ?.optString("url")
            ?.takeIf { it.isNotBlank() }
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val headers = cdnHeaders(client.userAgent, useCookies)

        val progressive = streaming.optJSONArray("formats").toStreamList()
        val adaptive = streaming.optJSONArray("adaptiveFormats").toStreamList()

        // Mejor pista de audio AAC (m4a) para multiplexar; el MP4 no admite Opus.
        val audioStreams = adaptive
            .filter { it.mimeType.startsWith("audio/") && it.url != null }
            .sortedByDescending { it.bitrate }
        val bestAacAudio = audioStreams.firstOrNull { it.mimeType.contains("mp4a") }
            ?: audioStreams.firstOrNull { it.mimeType.startsWith("audio/mp4") }

        val formats = mutableListOf<MediaFormatOption>()
        val offeredHeights = mutableSetOf<Int>()

        // 1) Progresivos: un solo archivo con vídeo y audio ya mezclados.
        progressive
            .filter { it.url != null && it.mimeType.startsWith("video/") }
            .sortedByDescending { it.height }
            .forEach { stream ->
                if (!offeredHeights.add(stream.height)) return@forEach
                formats.add(
                    MediaFormatOption(
                        id = "yt_prog_${stream.itag}",
                        label = qualityLabel(stream.height, stream.qualityLabel),
                        category = FormatCategory.VIDEO_AUDIO_MIXED,
                        resolutionOrBitrate = "${stream.height}p",
                        extension = if (stream.mimeType.contains("webm")) "webm" else "mp4",
                        estimatedSizeMB = stream.sizeMB(duration),
                        directUrl = stream.url!!,
                        headers = headers,
                        sizeIsExact = stream.contentLength > 0
                    )
                )
            }

        // 2) Solo-vídeo H.264 combinado con la mejor pista AAC: habilita 1080p+.
        if (bestAacAudio?.url != null) {
            adaptive
                .filter { it.url != null && it.mimeType.startsWith("video/") && it.mimeType.contains("avc1") }
                .sortedByDescending { it.height }
                .forEach { stream ->
                    if (!offeredHeights.add(stream.height)) return@forEach
                    val videoSize = stream.sizeMB(duration)
                    val audioSize = bestAacAudio.sizeMB(duration)
                    formats.add(
                        MediaFormatOption(
                            id = "yt_mux_${stream.itag}",
                            label = qualityLabel(stream.height, stream.qualityLabel),
                            category = FormatCategory.VIDEO_AUDIO_MIXED,
                            resolutionOrBitrate = "${stream.height}p",
                            extension = "mp4",
                            estimatedSizeMB = videoSize + audioSize,
                            directUrl = stream.url!!,
                            audioUrl = bestAacAudio.url,
                            headers = headers,
                            sizeIsExact = stream.contentLength > 0 && bestAacAudio.contentLength > 0
                        )
                    )
                }
        }

        // 3) Solo vídeo, sin audio (para quien lo quiera explícitamente).
        adaptive
            .filter { it.url != null && it.mimeType.startsWith("video/") && it.mimeType.contains("avc1") }
            .sortedByDescending { it.height }
            .distinctBy { it.height }
            .forEach { stream ->
                formats.add(
                    MediaFormatOption(
                        id = "yt_vonly_${stream.itag}",
                        label = "${qualityLabel(stream.height, stream.qualityLabel)} · sin audio",
                        category = FormatCategory.VIDEO_ONLY,
                        resolutionOrBitrate = "${stream.height}p",
                        extension = "mp4",
                        estimatedSizeMB = stream.sizeMB(duration),
                        directUrl = stream.url!!,
                        headers = headers,
                        sizeIsExact = stream.contentLength > 0
                    )
                )
            }

        // 4) Solo audio.
        audioStreams
            .distinctBy { it.bitrate / 16 }
            .take(4)
            .forEach { stream ->
                val isAac = stream.mimeType.contains("mp4a") || stream.mimeType.startsWith("audio/mp4")
                val kbps = (stream.bitrate / 1000).coerceAtLeast(1)
                formats.add(
                    MediaFormatOption(
                        id = "yt_audio_${stream.itag}",
                        label = "${if (isAac) "M4A" else "OPUS"} · $kbps kbps" +
                            if (kbps >= 128) " (alta calidad)" else "",
                        category = FormatCategory.AUDIO_ONLY,
                        resolutionOrBitrate = "$kbps kbps",
                        extension = if (isAac) "m4a" else "opus",
                        estimatedSizeMB = stream.sizeMB(duration),
                        directUrl = stream.url!!,
                        headers = headers,
                        sizeIsExact = stream.contentLength > 0
                    )
                )
            }

        if (formats.isEmpty()) return null

        return ExtractionResult(
            id = UUID.randomUUID().toString(),
            title = title,
            sourceUrl = sourceUrl,
            platform = "YouTube",
            thumbnailUrl = thumbnail,
            durationText = formatDuration(duration),
            durationSeconds = duration,
            availableFormats = formats
        )
    }

    // ─────────────────────────────────────────────────────────────────────────

    private data class Stream(
        val itag: Int,
        val url: String?,
        val mimeType: String,
        val qualityLabel: String?,
        val height: Int,
        val bitrate: Int,
        val contentLength: Long
    ) {
        fun sizeMB(durationSeconds: Long): Double = when {
            contentLength > 0 -> contentLength / (1024.0 * 1024.0)
            durationSeconds > 0 && bitrate > 0 ->
                durationSeconds * bitrate / 8.0 / (1024.0 * 1024.0)
            else -> 0.0
        }
    }

    private fun JSONArray?.toStreamList(): List<Stream> {
        if (this == null) return emptyList()
        val list = mutableListOf<Stream>()
        for (i in 0 until length()) {
            val item = optJSONObject(i) ?: continue
            val url = item.optString("url").takeIf { it.isNotBlank() } ?: continue
            val mime = item.optString("mimeType").lowercase()
            val qualityLabel = item.optString("qualityLabel").takeIf { it.isNotBlank() }
            val height = item.optInt("height").takeIf { it > 0 }
                ?: qualityLabel?.let { Regex("(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
                ?: 0
            list.add(
                Stream(
                    itag = item.optInt("itag"),
                    url = url,
                    mimeType = mime,
                    qualityLabel = qualityLabel,
                    height = height,
                    bitrate = item.optInt("bitrate", item.optInt("averageBitrate")),
                    contentLength = item.optString("contentLength").toLongOrNull() ?: 0L
                )
            )
        }
        return list
    }

    /** Etiquetas al estilo ClipHub. */
    private fun qualityLabel(height: Int, rawLabel: String?): String {
        val fps = rawLabel?.let { Regex("(\\d+)p(\\d+)").find(it)?.groupValues?.get(2) }
        val suffix = if (fps != null && fps.toIntOrNull()?.let { it > 30 } == true) " ${fps}fps" else ""
        val name = when {
            height >= 2160 -> "4K Ultra HD"
            height >= 1440 -> "2K QHD"
            height >= 1080 -> "Full HD"
            height >= 720  -> "HD"
            height >= 480  -> "SD"
            height >= 360  -> "Baja"
            else           -> "Mínima"
        }
        return "${height}p $name$suffix"
    }

    private fun formatDuration(seconds: Long): String {
        if (seconds <= 0) return "—"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }
}
