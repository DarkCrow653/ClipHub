package com.cliphub.engine

import com.cliphub.model.ExtractionResult
import com.cliphub.model.FormatCategory
import com.cliphub.model.MediaExtractionException
import com.cliphub.model.MediaFormatOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.zip.GZIPInputStream

/**
 * Motor de extracción de ClipHub.
 *
 * Regla fundamental: este motor NUNCA devuelve una URL de página web disfrazada
 * de archivo descargable. Si no consigue un stream real, lanza
 * [MediaExtractionException] con un mensaje explicando el motivo. Esto evita el
 * bug donde la app "descargaba" un archivo que en realidad era HTML o un vídeo
 * de relleno.
 */
class MediaExtractorEngine {

    companion object {
        const val UA_DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
        const val UA_ANDROID =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
        const val UA_IOS_INSTAGRAM =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Mobile/15E148 Instagram 302.0.0.23.113"
        const val UA_BOT =
            "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"
        const val IG_APP_ID = "936619743392459"

        /**
         * Saca la primera URL de un texto arbitrario. Es imprescindible porque
         * al compartir desde TikTok, Instagram o YouTube el portapapeles llega
         * con frases alrededor del enlace, y antes eso hacía que la app dijera
         * que no detectaba el enlace copiado.
         */
        fun extractFirstUrl(input: String): String? = UrlTools.extractFirstUrl(input)

        /** true si el texto contiene un enlace de una plataforma soportada. */
        fun looksLikeSupportedLink(input: String): Boolean = UrlTools.looksLikeSupportedLink(input)

        /**
         * Proveedor de cookies del navegador integrado. La app lo rellena con
         * las cookies del WebView, de modo que si el usuario ha iniciado sesión
         * en Instagram o Facebook dentro de la pestaña Explorar, la extracción
         * usa esa sesión. Es la misma técnica que emplean los descargadores
         * comerciales para el contenido que exige login.
         */
        @Volatile
        var cookieProvider: ((String) -> String?)? = null

        private fun cookiesFor(url: String): String? =
            runCatching { cookieProvider?.invoke(url) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** Ultimo motivo por el que yt-dlp no pudo con un enlace (para diagnostico). */
    @Volatile
    var lastYtDlpError: String? = null
        private set

    suspend fun extractMediaInfo(url: String): ExtractionResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeUrl(url)
        val platform = detectPlatform(cleanUrl)

        // 1. URL directa de archivo multimedia
        if (isDirectMediaUrl(cleanUrl)) {
            return@withContext extractDirectMediaStream(cleanUrl, platform)
        }

        // 2. yt-dlp primero: es el motor que se mantiene al dia con los cambios
        // de cada plataforma. Si no esta listo o no reconoce el enlace, se
        // recurre a los extractores propios de ClipHub.
        if (YtDlpEngine.isReady) {
            try {
                return@withContext YtDlpEngine.extract(cleanUrl)
            } catch (e: Exception) {
                lastYtDlpError = e.message
            }
        }

        // 3. Extractores propios por plataforma
        return@withContext when (platform) {
            "YouTube"     -> extractYouTubeMedia(cleanUrl)
            "TikTok"      -> extractTikTokMedia(cleanUrl)
            "Instagram"   -> extractInstagramMedia(cleanUrl)
            "Twitter/X"   -> extractTwitterMedia(cleanUrl)
            "Facebook"    -> extractFacebookMedia(cleanUrl)
            "Vimeo"       -> extractVimeoMedia(cleanUrl)
            "Dailymotion" -> extractDailymotionMedia(cleanUrl)
            "Pinterest"   -> extractPinterestMedia(cleanUrl)
            else          -> extractUniversalWebMedia(cleanUrl, platform)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // YOUTUBE — NewPipeExtractor
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractYouTubeMedia(youtubeUrl: String): ExtractionResult {
        val videoId = extractYouTubeVideoId(youtubeUrl)
        if (videoId.isBlank()) {
            throw MediaExtractionException(
                "No se reconoció el identificador del vídeo en ese enlace de YouTube."
            )
        }

        // Vía principal: API interna de YouTube (clientes ANDROID_VR / IOS).
        // Devuelve URLs sin firmar, sin poToken y con el peso exacto de cada calidad.
        val innerTubeError = try {
            return YouTubeInnerTubeExtractor.extract(videoId, youtubeUrl)
        } catch (e: Exception) {
            e.message
        }

        // Último recurso: NewPipeExtractor.
        return extractYouTubeWithNewPipe(youtubeUrl, innerTubeError)
    }

    private fun extractYouTubeWithNewPipe(
        youtubeUrl: String,
        previousError: String?
    ): ExtractionResult {
        val info: StreamInfo = try {
            StreamInfo.getInfo(ServiceList.YouTube, youtubeUrl)
        } catch (e: Exception) {
            throw MediaExtractionException(
                previousError ?: "YouTube rechazó la petición: ${e.message ?: e.javaClass.simpleName}. " +
                "Si el vídeo es privado, de pago o tiene restricción de edad no se puede descargar."
            )
        }

        val title = info.name?.takeIf { it.isNotBlank() } ?: "Vídeo de YouTube"
        val thumbnail = info.thumbnails.maxByOrNull { it.height }?.url
            ?: "https://i.ytimg.com/vi/${extractYouTubeVideoId(youtubeUrl)}/hqdefault.jpg"
        val duration = info.duration

        val formats = mutableListOf<MediaFormatOption>()

        // Mejor pista de audio: se reutiliza para multiplexar con los streams solo-vídeo
        val audioStreams: List<AudioStream> = info.audioStreams
            .filter { !it.url.isNullOrBlank() }
            .sortedByDescending { it.averageBitrate }
        val bestM4aAudio = audioStreams.firstOrNull { it.format?.suffix == "m4a" }
            ?: audioStreams.firstOrNull()

        // 1) Streams progresivos: vídeo + audio ya mezclados (no requieren muxing)
        info.videoStreams
            .filter { !it.url.isNullOrBlank() }
            .sortedByDescending { parseResolutionHeight(it.resolution) }
            .distinctBy { normalizeResolution(it.resolution) }
            .forEach { stream: VideoStream ->
                val res = normalizeResolution(stream.resolution)
                val ext = stream.format?.suffix ?: "mp4"
                val height = parseResolutionHeight(res)
                formats.add(
                    MediaFormatOption(
                        id = "yt_prog_$res",
                        label = "$res ${ext.uppercase()} · vídeo + audio",
                        category = FormatCategory.VIDEO_AUDIO_MIXED,
                        resolutionOrBitrate = res,
                        extension = ext,
                        estimatedSizeMB = estimateSizeMB(duration, height),
                        directUrl = stream.url!!
                    )
                )
            }

        // 2) Streams solo-vídeo (1080p, 1440p, 4K) combinados con la mejor pista de audio
        if (bestM4aAudio != null && !bestM4aAudio.url.isNullOrBlank()) {
            val alreadyOffered = formats.map { it.resolutionOrBitrate }.toMutableSet()
            info.videoOnlyStreams
                .filter { !it.url.isNullOrBlank() && it.format?.suffix == "mp4" }
                .sortedByDescending { parseResolutionHeight(it.resolution) }
                .distinctBy { normalizeResolution(it.resolution) }
                .forEach { stream ->
                    val res = normalizeResolution(stream.resolution)
                    if (res in alreadyOffered) return@forEach
                    alreadyOffered.add(res)
                    val height = parseResolutionHeight(res)
                    formats.add(
                        MediaFormatOption(
                            id = "yt_mux_$res",
                            label = "$res MP4 · vídeo + audio (alta calidad)",
                            category = FormatCategory.VIDEO_AUDIO_MIXED,
                            resolutionOrBitrate = res,
                            extension = "mp4",
                            estimatedSizeMB = estimateSizeMB(duration, height),
                            directUrl = stream.url!!,
                            audioUrl = bestM4aAudio.url
                        )
                    )
                }
        }

        // 3) Solo audio
        audioStreams.take(3).forEachIndexed { idx, stream ->
            val bitrate = stream.averageBitrate
            val ext = stream.format?.suffix ?: "m4a"
            val sizeMB = if (duration > 0 && bitrate > 0)
                duration * bitrate / 8.0 / 1024.0 else 8.0
            formats.add(
                MediaFormatOption(
                    id = "yt_audio_${bitrate}_$idx",
                    label = "Audio ${ext.uppercase()} · ${bitrate} kbps",
                    category = FormatCategory.AUDIO_ONLY,
                    resolutionOrBitrate = "$bitrate kbps",
                    extension = ext,
                    estimatedSizeMB = sizeMB,
                    directUrl = stream.url!!
                )
            )
        }

        if (formats.isEmpty()) {
            throw MediaExtractionException(
                "YouTube no devolvió ningún stream descargable para este vídeo."
            )
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(),
            title = title,
            sourceUrl = youtubeUrl,
            platform = "YouTube",
            thumbnailUrl = thumbnail,
            durationText = formatDuration(duration),
            durationSeconds = duration,
            availableFormats = formats.sortedWith(
                compareBy({ it.category != FormatCategory.VIDEO_AUDIO_MIXED },
                          { -parseResolutionHeight(it.resolutionOrBitrate) })
            )
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TIKTOK — TikWM API
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractTikTokMedia(tiktokUrl: String): ExtractionResult {
        val apiUrl = "https://www.tikwm.com/api/?hd=1&url=${URLEncoder.encode(tiktokUrl, "UTF-8")}"
        val json = try {
            JSONObject(httpGet(apiUrl, mapOf("User-Agent" to UA_DESKTOP)))
        } catch (e: Exception) {
            throw MediaExtractionException("No se pudo contactar con el servicio de TikTok: ${e.message}")
        }

        if (json.optInt("code", -1) != 0 || !json.has("data")) {
            throw MediaExtractionException(
                "TikTok: ${json.optString("msg", "el vídeo no está disponible o es privado")}."
            )
        }

        val data = json.getJSONObject("data")
        val title = data.optString("title").ifBlank { "Vídeo de TikTok" }
        val cover = data.optString("cover").ifBlank { data.optString("origin_cover") }
        val duration = data.optLong("duration", 0L)

        val hdPlay = data.optString("hdplay")
        val play = data.optString("play")
        val wmPlay = data.optString("wmplay")
        val music = data.optString("music")

        val headers = mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://www.tikwm.com/")
        val formats = mutableListOf<MediaFormatOption>()

        if (hdPlay.isNotBlank()) {
            formats.add(MediaFormatOption(
                id = "tt_hd", label = "MP4 HD · sin marca de agua",
                category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "1080p",
                extension = "mp4", estimatedSizeMB = estimateSizeMB(duration, 1080),
                directUrl = hdPlay, headers = headers
            ))
        }
        if (play.isNotBlank() && play != hdPlay) {
            formats.add(MediaFormatOption(
                id = "tt_sd", label = "MP4 SD · sin marca de agua",
                category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "720p",
                extension = "mp4", estimatedSizeMB = estimateSizeMB(duration, 720),
                directUrl = play, headers = headers
            ))
        }
        if (wmPlay.isNotBlank()) {
            formats.add(MediaFormatOption(
                id = "tt_wm", label = "MP4 · con marca de agua",
                category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "720p",
                extension = "mp4", estimatedSizeMB = estimateSizeMB(duration, 720),
                directUrl = wmPlay, headers = headers
            ))
        }
        if (music.isNotBlank()) {
            formats.add(MediaFormatOption(
                id = "tt_audio", label = "Audio original M4A",
                category = FormatCategory.AUDIO_ONLY, resolutionOrBitrate = "128 kbps",
                extension = "m4a", estimatedSizeMB = if (duration > 0) duration * 0.016 else 3.0,
                directUrl = music, headers = headers
            ))
        }

        if (formats.isEmpty()) {
            throw MediaExtractionException("TikTok no devolvió ningún enlace de vídeo válido.")
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = tiktokUrl,
            platform = "TikTok", thumbnailUrl = cover,
            durationText = formatDuration(duration), durationSeconds = duration,
            availableFormats = formats
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // INSTAGRAM — API interna del móvil + JSON embebido + og:video
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractInstagramMedia(igUrl: String): ExtractionResult {
        val shortcode = extractInstagramShortcode(igUrl)
            ?: throw MediaExtractionException(
                "No se reconoce el enlace de Instagram. Usa un enlace de post, reel o IGTV."
            )

        val cookies = cookiesFor("https://www.instagram.com/")
        val headers = buildMap {
            put("User-Agent", UA_IOS_INSTAGRAM)
            put("x-ig-app-id", IG_APP_ID)
            put("Accept", "*/*")
            put("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            put("X-Requested-With", "XMLHttpRequest")
            if (cookies != null) {
                put("Cookie", cookies)
                Regex("csrftoken=([^;]+)").find(cookies)?.groupValues?.get(1)
                    ?.let { put("X-CSRFToken", it) }
            }
        }

        var title = "Publicación de Instagram"
        var thumbnail = ""
        var videoUrl: String? = null
        var duration = 0L

        // Intento 1: endpoint GraphQL público usado por el propio web player
        try {
            val gqlBody = "variables=" + URLEncoder.encode(
                JSONObject().put("shortcode", shortcode).toString(), "UTF-8"
            ) + "&doc_id=10015901848480474"
            val resp = httpRequest(
                "https://www.instagram.com/graphql/query",
                headers + mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                method = "POST", body = gqlBody
            )
            val media = JSONObject(resp)
                .optJSONObject("data")
                ?.optJSONObject("xdt_shortcode_media")
            if (media != null) {
                videoUrl = media.optString("video_url").takeIf { it.isNotBlank() }
                thumbnail = media.optString("display_url")
                duration = media.optDouble("video_duration", 0.0).toLong()
                media.optJSONObject("edge_media_to_caption")
                    ?.optJSONArray("edges")?.optJSONObject(0)
                    ?.optJSONObject("node")?.optString("text")
                    ?.takeIf { it.isNotBlank() }?.let { title = it.take(90) }
            }
        } catch (_: Exception) {}

        // Intento 2: JSON embebido en el HTML de la página
        if (videoUrl.isNullOrBlank()) {
            try {
                val html = httpGet("https://www.instagram.com/p/$shortcode/", headers)
                videoUrl = Regex("\"video_url\":\"(.*?)\"").find(html)
                    ?.groupValues?.get(1)?.let { unescapeJson(it) }
                    ?: Regex("\"playback_url\":\"(.*?)\"").find(html)
                        ?.groupValues?.get(1)?.let { unescapeJson(it) }
                if (thumbnail.isBlank()) {
                    thumbnail = extractMetaProperty(html, "og:image") ?: ""
                }
                extractMetaProperty(html, "og:title")?.let { if (it.isNotBlank()) title = it }
            } catch (_: Exception) {}
        }

        // Intento 3: API móvil interna por media_id (el shortcode es base64url)
        if (videoUrl.isNullOrBlank()) {
            try {
                val mediaId = shortcodeToMediaId(shortcode)
                if (mediaId != null) {
                    val resp = httpGet("https://i.instagram.com/api/v1/media/$mediaId/info/", headers)
                    val item = JSONObject(resp).optJSONArray("items")?.optJSONObject(0)
                    if (item != null) {
                        videoUrl = item.optJSONArray("video_versions")
                            ?.let { versions ->
                                (0 until versions.length()).mapNotNull { versions.optJSONObject(it) }
                                    .maxByOrNull { it.optInt("height") }
                                    ?.optString("url")
                            }?.takeIf { it.isNotBlank() }
                        duration = item.optDouble("video_duration", 0.0).toLong()
                        if (thumbnail.isBlank()) {
                            thumbnail = item.optJSONObject("image_versions2")
                                ?.optJSONArray("candidates")?.optJSONObject(0)
                                ?.optString("url") ?: ""
                        }
                        item.optJSONObject("caption")?.optString("text")
                            ?.takeIf { it.isNotBlank() }?.let { title = it.take(90) }
                    }
                }
            } catch (_: Exception) {}
        }

        // Intento 4: página de inserción pública (no exige sesión)
        if (videoUrl.isNullOrBlank()) {
            try {
                val html = httpGet(
                    "https://www.instagram.com/reel/$shortcode/embed/captioned/",
                    mapOf("User-Agent" to UA_DESKTOP)
                )
                videoUrl = Regex("\"video_url\":\"(.*?)\"").find(html)
                    ?.groupValues?.get(1)?.let { unescapeJson(it) }
                    ?: Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                        .find(html)?.groupValues?.get(1)?.let { unescapeJson(it) }
                if (thumbnail.isBlank()) {
                    thumbnail = Regex("\"display_url\":\"(.*?)\"").find(html)
                        ?.groupValues?.get(1)?.let { unescapeJson(it) } ?: ""
                }
            } catch (_: Exception) {}
        }

        // Intento 5: og:video con user-agent de rastreador
        if (videoUrl.isNullOrBlank()) {
            try {
                val html = httpGet("https://www.instagram.com/p/$shortcode/", mapOf("User-Agent" to UA_BOT))
                videoUrl = extractMetaProperty(html, "og:video")
                    ?: extractMetaProperty(html, "og:video:url")
                if (thumbnail.isBlank()) thumbnail = extractMetaProperty(html, "og:image") ?: ""
            } catch (_: Exception) {}
        }

        if (videoUrl.isNullOrBlank()) {
            throw MediaExtractionException(
                "Instagram no expuso el vídeo. Abre la pestaña Explorar, inicia sesión en " +
                "Instagram y reproduce el reel: ClipHub detectará el vídeo directamente desde " +
                "el reproductor. Las cuentas privadas nunca se pueden descargar."
            )
        }

        val cdnHeaders = mapOf("User-Agent" to UA_IOS_INSTAGRAM, "Referer" to "https://www.instagram.com/")
        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = igUrl,
            platform = "Instagram", thumbnailUrl = thumbnail,
            durationText = formatDuration(duration), durationSeconds = duration,
            availableFormats = listOf(
                MediaFormatOption(
                    id = "ig_video", label = "MP4 · calidad original",
                    category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "Original",
                    extension = "mp4", estimatedSizeMB = estimateSizeMB(duration, 1080),
                    directUrl = videoUrl, headers = cdnHeaders
                )
            )
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TWITTER / X — endpoint de sindicación (embeds oficiales, sin login)
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractTwitterMedia(twitterUrl: String): ExtractionResult {
        val tweetId = extractTwitterTweetId(twitterUrl)
            ?: throw MediaExtractionException(
                "No se encontró el identificador del tweet. Usa un enlace del tipo x.com/usuario/status/123..."
            )

        val token = syndicationToken(tweetId)
        val apiUrl = "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&token=$token&lang=es"

        val root = try {
            JSONObject(httpGet(apiUrl, mapOf(
                "User-Agent" to UA_DESKTOP,
                "Accept" to "application/json",
                "Referer" to "https://platform.twitter.com/"
            )))
        } catch (e: Exception) {
            throw MediaExtractionException(
                "X/Twitter no devolvió datos para este tweet. Puede estar borrado, ser privado o requerir edad verificada."
            )
        }

        if (root.optString("__typename") == "TweetTombstone") {
            throw MediaExtractionException("Este tweet no está disponible públicamente.")
        }

        val text = root.optString("text").ifBlank { "Vídeo de X" }
        val mediaDetails: JSONArray = root.optJSONArray("mediaDetails")
            ?: throw MediaExtractionException("Este tweet no contiene vídeo, solo texto o imágenes.")

        val formats = mutableListOf<MediaFormatOption>()
        var thumbnail = ""
        var duration = 0L
        val headers = mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://x.com/")

        for (i in 0 until mediaDetails.length()) {
            val media = mediaDetails.getJSONObject(i)
            if (media.optString("type") !in listOf("video", "animated_gif")) continue
            if (thumbnail.isBlank()) thumbnail = media.optString("media_url_https")

            val videoInfo = media.optJSONObject("video_info") ?: continue
            duration = maxOf(duration, videoInfo.optLong("duration_millis", 0L) / 1000)
            val variants = videoInfo.optJSONArray("variants") ?: continue

            for (v in 0 until variants.length()) {
                val variant = variants.getJSONObject(v)
                val vUrl = variant.optString("url")
                if (variant.optString("content_type") != "video/mp4" || vUrl.isBlank()) continue
                val bitrate = variant.optInt("bitrate", 0)
                val res = Regex("/(\\d+)x(\\d+)/").find(vUrl)?.groupValues?.get(2)?.let { "${it}p" }
                    ?: when {
                        bitrate >= 2_000_000 -> "1080p"
                        bitrate >= 832_000   -> "720p"
                        bitrate >= 432_000   -> "480p"
                        else                 -> "360p"
                    }
                formats.add(MediaFormatOption(
                    id = "tw_$bitrate", label = "$res MP4",
                    category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = res,
                    extension = "mp4",
                    estimatedSizeMB = if (duration > 0 && bitrate > 0)
                        duration * bitrate / 8.0 / 1024.0 / 1024.0
                    else estimateSizeMB(duration, parseResolutionHeight(res)),
                    directUrl = vUrl, headers = headers
                ))
            }
        }

        if (formats.isEmpty()) {
            throw MediaExtractionException("Este tweet no contiene ningún vídeo descargable.")
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = text.take(90), sourceUrl = twitterUrl,
            platform = "Twitter/X", thumbnailUrl = thumbnail,
            durationText = formatDuration(duration), durationSeconds = duration,
            availableFormats = formats
                .distinctBy { it.resolutionOrBitrate }
                .sortedByDescending { parseResolutionHeight(it.resolutionOrBitrate) }
        )
    }

    /** Token que exige el endpoint de sindicación: ((id / 1e6) * PI) en base 36 sin ceros ni punto. */
    private fun syndicationToken(tweetId: String): String {
        return try {
            val value = BigDecimal(tweetId)
                .divide(BigDecimal(1_000_000), MathContext.DECIMAL64)
                .multiply(BigDecimal(Math.PI), MathContext.DECIMAL64)
            val digits = "0123456789abcdefghijklmnopqrstuvwxyz"
            var integer = value.toBigInteger()
            var fraction = value.subtract(BigDecimal(integer))
            val sb = StringBuilder()
            if (integer.signum() == 0) sb.append('0')
            while (integer.signum() > 0) {
                sb.insert(0, digits[integer.mod(java.math.BigInteger.valueOf(36)).toInt()])
                integer = integer.divide(java.math.BigInteger.valueOf(36))
            }
            val frac = StringBuilder()
            repeat(20) {
                fraction = fraction.multiply(BigDecimal(36))
                val digit = fraction.toInt()
                frac.append(digits[digit.coerceIn(0, 35)])
                fraction = fraction.subtract(BigDecimal(digit))
            }
            (sb.toString() + frac.toString()).replace(Regex("(0+|\\.)"), "")
        } catch (_: Exception) {
            "a"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FACEBOOK — hd_src / sd_src del HTML + og:video
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractFacebookMedia(fbUrl: String): ExtractionResult {
        val candidates = listOf(
            fbUrl.replace("//www.facebook.com", "//m.facebook.com"),
            fbUrl.replace("//m.facebook.com", "//www.facebook.com"),
            fbUrl
        ).distinct()

        var hd: String? = null
        var sd: String? = null
        var title = "Vídeo de Facebook"
        var thumbnail = ""

        for (candidate in candidates) {
            val html = try {
                httpGet(candidate, buildMap {
                    put("User-Agent", UA_ANDROID)
                    put("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                    put("sec-fetch-mode", "navigate")
                    cookiesFor("https://www.facebook.com/")?.let { put("Cookie", it) }
                })
            } catch (_: Exception) { continue }

            hd = hd ?: findFirstJsonString(html, listOf("hd_src_no_ratelimit", "hd_src", "browser_native_hd_url"))
            sd = sd ?: findFirstJsonString(html, listOf("sd_src_no_ratelimit", "sd_src", "browser_native_sd_url"))
            if (thumbnail.isBlank()) thumbnail = extractMetaProperty(html, "og:image") ?: ""
            extractMetaProperty(html, "og:title")?.let { if (it.isNotBlank()) title = it }
            if (sd == null && hd == null) {
                extractMetaProperty(html, "og:video")?.let { sd = it }
            }
            if (hd != null || sd != null) break
        }

        val headers = mapOf("User-Agent" to UA_ANDROID, "Referer" to "https://www.facebook.com/")
        val formats = mutableListOf<MediaFormatOption>()
        hd?.let {
            formats.add(MediaFormatOption(
                id = "fb_hd", label = "MP4 HD", category = FormatCategory.VIDEO_AUDIO_MIXED,
                resolutionOrBitrate = "720p", extension = "mp4",
                estimatedSizeMB = 0.0, directUrl = it, headers = headers
            ))
        }
        sd?.let {
            formats.add(MediaFormatOption(
                id = "fb_sd", label = "MP4 SD", category = FormatCategory.VIDEO_AUDIO_MIXED,
                resolutionOrBitrate = "360p", extension = "mp4",
                estimatedSizeMB = 0.0, directUrl = it, headers = headers
            ))
        }

        if (formats.isEmpty()) {
            throw MediaExtractionException(
                "Facebook no expuso el vídeo. Los vídeos de grupos privados o que exigen sesión " +
                "no se pueden descargar sin iniciar sesión."
            )
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = fbUrl,
            platform = "Facebook", thumbnailUrl = thumbnail,
            durationText = "—", durationSeconds = 0L, availableFormats = formats
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // VIMEO — config del reproductor (streams progresivos reales)
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractVimeoMedia(vimeoUrl: String): ExtractionResult {
        val videoId = Regex("vimeo\\.com/(?:video/)?(\\d+)").find(vimeoUrl)?.groupValues?.get(1)
            ?: throw MediaExtractionException("No se reconoce el identificador del vídeo de Vimeo.")

        val config = try {
            JSONObject(httpGet(
                "https://player.vimeo.com/video/$videoId/config",
                mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://vimeo.com/")
            ))
        } catch (e: Exception) {
            throw MediaExtractionException(
                "Vimeo bloqueó la petición. El vídeo puede ser privado o tener restricción de dominio."
            )
        }

        val videoMeta = config.optJSONObject("video")
        val title = videoMeta?.optString("title")?.ifBlank { null } ?: "Vídeo de Vimeo"
        val duration = videoMeta?.optLong("duration", 0L) ?: 0L
        val thumbnail = videoMeta?.optJSONObject("thumbs")?.let { thumbs ->
            thumbs.optString("base").ifBlank { thumbs.optString("640") }
        } ?: ""

        val files = config.optJSONObject("request")?.optJSONObject("files")
        val progressive = files?.optJSONArray("progressive")
        val headers = mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://vimeo.com/")
        val formats = mutableListOf<MediaFormatOption>()

        if (progressive != null) {
            for (i in 0 until progressive.length()) {
                val item = progressive.getJSONObject(i)
                val fileUrl = item.optString("url")
                if (fileUrl.isBlank()) continue
                val quality = item.optString("quality").ifBlank { "${item.optInt("height")}p" }
                formats.add(MediaFormatOption(
                    id = "vimeo_$quality", label = "$quality MP4",
                    category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = quality,
                    extension = "mp4",
                    estimatedSizeMB = estimateSizeMB(duration, parseResolutionHeight(quality)),
                    directUrl = fileUrl, headers = headers
                ))
            }
        }

        // Sin progresivos disponibles: usar el manifiesto HLS
        if (formats.isEmpty()) {
            val hlsUrl = files?.optJSONObject("hls")?.let { hls ->
                val defaultCdn = hls.optString("default_cdn")
                hls.optJSONObject("cdns")?.optJSONObject(defaultCdn)?.optString("url")
            }
            if (!hlsUrl.isNullOrBlank()) {
                formats.add(MediaFormatOption(
                    id = "vimeo_hls", label = "MP4 · máxima calidad (HLS)",
                    category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "Auto",
                    extension = "mp4", estimatedSizeMB = estimateSizeMB(duration, 720),
                    directUrl = hlsUrl, isHls = true, headers = headers
                ))
            }
        }

        if (formats.isEmpty()) {
            throw MediaExtractionException("Vimeo no ofrece descargas para este vídeo.")
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = vimeoUrl,
            platform = "Vimeo", thumbnailUrl = thumbnail,
            durationText = formatDuration(duration), durationSeconds = duration,
            availableFormats = formats.sortedByDescending { parseResolutionHeight(it.resolutionOrBitrate) }
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DAILYMOTION — metadata del reproductor (la API REST exige OAuth)
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractDailymotionMedia(dmUrl: String): ExtractionResult {
        val videoId = Regex("dailymotion\\.com/(?:video|embed/video)/([a-zA-Z0-9]+)")
            .find(dmUrl)?.groupValues?.get(1)
            ?: Regex("dai\\.ly/([a-zA-Z0-9]+)").find(dmUrl)?.groupValues?.get(1)
            ?: throw MediaExtractionException("No se reconoce el identificador del vídeo de Dailymotion.")

        val meta = try {
            JSONObject(httpGet(
                "https://www.dailymotion.com/player/metadata/video/$videoId",
                mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://www.dailymotion.com/")
            ))
        } catch (e: Exception) {
            throw MediaExtractionException("Dailymotion no respondió: ${e.message}")
        }

        if (meta.has("error")) {
            throw MediaExtractionException(
                "Dailymotion: ${meta.optJSONObject("error")?.optString("title") ?: "vídeo no disponible"}."
            )
        }

        val title = meta.optString("title").ifBlank { "Vídeo de Dailymotion" }
        val duration = meta.optLong("duration", 0L)
        val thumbnail = meta.optJSONObject("posters")?.let { posters ->
            posters.keys().asSequence().maxByOrNull { it.toIntOrNull() ?: 0 }?.let { posters.optString(it) }
        } ?: ""

        val qualities = meta.optJSONObject("qualities")
            ?: throw MediaExtractionException("Dailymotion no devolvió pistas de vídeo.")

        val headers = mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://www.dailymotion.com/")
        val formats = mutableListOf<MediaFormatOption>()

        qualities.keys().forEach { key ->
            val arr = qualities.optJSONArray(key) ?: return@forEach
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val streamUrl = item.optString("url")
                if (streamUrl.isBlank()) continue
                val isHls = item.optString("type").contains("mpegURL", ignoreCase = true) ||
                            streamUrl.contains(".m3u8")
                val label = if (key == "auto") "Máxima calidad automática" else "${key}p"
                formats.add(MediaFormatOption(
                    id = "dm_$key", label = "$label MP4",
                    category = FormatCategory.VIDEO_AUDIO_MIXED,
                    resolutionOrBitrate = if (key == "auto") "Auto" else "${key}p",
                    extension = "mp4",
                    estimatedSizeMB = estimateSizeMB(duration, key.toIntOrNull() ?: 720),
                    directUrl = streamUrl, isHls = isHls, headers = headers
                ))
                break
            }
        }

        if (formats.isEmpty()) {
            throw MediaExtractionException("Dailymotion no ofrece pistas descargables para este vídeo.")
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = dmUrl,
            platform = "Dailymotion", thumbnailUrl = thumbnail,
            durationText = formatDuration(duration), durationSeconds = duration,
            availableFormats = formats.sortedByDescending { parseResolutionHeight(it.resolutionOrBitrate) }
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PINTEREST — JSON embebido + og:video
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractPinterestMedia(pinterestUrl: String): ExtractionResult {
        val html = try {
            httpGet(pinterestUrl, mapOf("User-Agent" to UA_DESKTOP))
        } catch (e: Exception) {
            throw MediaExtractionException("Pinterest no respondió: ${e.message}")
        }

        val title = extractMetaProperty(html, "og:title") ?: "Pin de Pinterest"
        val thumbnail = extractMetaProperty(html, "og:image") ?: ""

        val videoUrl = Regex("\"url\":\"(https:[^\"]+?\\.mp4)\"").find(html)
            ?.groupValues?.get(1)?.let { unescapeJson(it) }
            ?: Regex("\"v_720p\".*?\"url\":\"(.*?)\"").find(html)
                ?.groupValues?.get(1)?.let { unescapeJson(it) }
            ?: extractMetaProperty(html, "og:video")
            ?: extractMetaProperty(html, "og:video:url")

        if (videoUrl.isNullOrBlank()) {
            // Muchos pines son imágenes: ofrecer la imagen en lugar de fallar
            if (thumbnail.isNotBlank()) {
                return ExtractionResult(
                    id = UUID.randomUUID().toString(), title = title, sourceUrl = pinterestUrl,
                    platform = "Pinterest", thumbnailUrl = thumbnail,
                    durationText = "—", durationSeconds = 0L,
                    availableFormats = listOf(MediaFormatOption(
                        id = "pin_img", label = "Imagen JPG · original",
                        category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "Original",
                        extension = "jpg", estimatedSizeMB = 0.0, directUrl = thumbnail,
                        headers = mapOf("User-Agent" to UA_DESKTOP)
                    ))
                )
            }
            throw MediaExtractionException("Este pin no contiene vídeo ni imagen descargable.")
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = pinterestUrl,
            platform = "Pinterest", thumbnailUrl = thumbnail,
            durationText = "—", durationSeconds = 0L,
            availableFormats = listOf(MediaFormatOption(
                id = "pin_video", label = "MP4 · vídeo del pin",
                category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "720p",
                extension = "mp4", estimatedSizeMB = 0.0, directUrl = videoUrl,
                isHls = videoUrl.contains(".m3u8"),
                headers = mapOf("User-Agent" to UA_DESKTOP, "Referer" to "https://www.pinterest.com/")
            ))
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // URL DIRECTA
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractDirectMediaStream(mediaUrl: String, platform: String): ExtractionResult {
        var sizeBytes = 0L
        var contentType = ""
        val cookies = cookiesFor(mediaUrl)
        val requestHeaders = buildMap {
            put("User-Agent", UA_ANDROID)
            if (cookies != null) put("Cookie", cookies)
            refererForHost(mediaUrl)?.let { put("Referer", it) }
        }

        try {
            val conn = (URL(mediaUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 10000
                readTimeout = 10000
                instanceFollowRedirects = true
                requestHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode in 200..399) {
                if (conn.contentLengthLong > 0) sizeBytes = conn.contentLengthLong
                contentType = conn.contentType ?: ""
            }
            conn.disconnect()
        } catch (_: Exception) {}

        val lower = mediaUrl.lowercase().substringBefore('?')
        val isHls = lower.endsWith(".m3u8")
        val isAudio = contentType.contains("audio") ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".aac")
        val sizeMB = sizeBytes / (1024.0 * 1024.0)
        val fileName = lower.substringAfterLast('/').ifBlank { "archivo" }

        val format = if (isAudio) {
            MediaFormatOption(
                id = "direct_audio", label = "Audio · archivo original",
                category = FormatCategory.AUDIO_ONLY, resolutionOrBitrate = "Original",
                extension = lower.substringAfterLast('.', "m4a"),
                estimatedSizeMB = sizeMB, directUrl = mediaUrl,
                headers = requestHeaders, sizeIsExact = sizeBytes > 0
            )
        } else {
            MediaFormatOption(
                id = "direct_video", label = "Vídeo · archivo original",
                category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "Original",
                extension = if (isHls) "mp4" else lower.substringAfterLast('.', "mp4"),
                estimatedSizeMB = sizeMB, directUrl = mediaUrl, isHls = isHls,
                headers = requestHeaders, sizeIsExact = sizeBytes > 0
            )
        }

        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = fileName, sourceUrl = mediaUrl,
            platform = platform, thumbnailUrl = "", durationText = "—", durationSeconds = 0L,
            availableFormats = listOf(format)
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // UNIVERSAL — og:video, <video src> y <source src>
    // ─────────────────────────────────────────────────────────────────────────

    private fun extractUniversalWebMedia(webUrl: String, platform: String): ExtractionResult {
        val html = try {
            httpGet(webUrl, mapOf("User-Agent" to UA_DESKTOP))
        } catch (e: Exception) {
            throw MediaExtractionException("No se pudo abrir la página: ${e.message}")
        }

        val title = extractMetaProperty(html, "og:title")
            ?: Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: "Vídeo web"
        val thumbnail = extractMetaProperty(html, "og:image") ?: ""

        val videoUrl = extractMetaProperty(html, "og:video:secure_url")
            ?: extractMetaProperty(html, "og:video")
            ?: extractMetaProperty(html, "og:video:url")
            ?: Regex("<video[^>]+src=[\"']([^\"']+\\.(?:mp4|webm|m3u8)[^\"']*)[\"']", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
            ?: Regex("<source[^>]+src=[\"']([^\"']+\\.(?:mp4|webm|m3u8)[^\"']*)[\"']", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
            ?: throw MediaExtractionException(
                "No se encontró ningún vídeo en esta página. ClipHub soporta YouTube, TikTok, " +
                "Instagram, Facebook, X, Vimeo, Dailymotion, Pinterest y enlaces directos a archivos."
            )

        val absolute = resolveUrl(webUrl, videoUrl)
        return ExtractionResult(
            id = UUID.randomUUID().toString(), title = title, sourceUrl = webUrl,
            platform = platform, thumbnailUrl = thumbnail,
            durationText = "—", durationSeconds = 0L,
            availableFormats = listOf(MediaFormatOption(
                id = "web_video", label = "MP4 · vídeo de la página",
                category = FormatCategory.VIDEO_AUDIO_MIXED, resolutionOrBitrate = "Original",
                extension = "mp4", estimatedSizeMB = 0.0, directUrl = absolute,
                isHls = absolute.contains(".m3u8"),
                headers = mapOf("User-Agent" to UA_DESKTOP, "Referer" to webUrl)
            ))
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    private fun normalizeUrl(url: String): String = UrlTools.extractFirstUrl(url)
        ?: throw MediaExtractionException(
            "No se encontró ningún enlace válido en el texto. Copia la dirección " +
            "completa del vídeo (debe empezar por http o contener un dominio)."
        )

    private object UrlTools {
        /**
         * Saca la primera URL de un texto arbitrario. Es imprescindible porque
         * al compartir desde TikTok, Instagram o YouTube el portapapeles llega
         * con frases alrededor del enlace, y antes eso hacía que la app dijera
         * que no detectaba el enlace copiado.
         */
        fun extractFirstUrl(input: String): String? {
            val text = input.trim()
            if (text.isBlank()) return null

            val withScheme = Regex("https?://[^\\s\"'<>()\\[\\]]+", RegexOption.IGNORE_CASE)
                .find(text)?.value
            val candidate = withScheme ?: Regex(
                "(?:www\\.)?[A-Za-z0-9-]+\\.(?:com|net|org|be|ly|tv|it|co|me|app|io|gl|to|watch)" +
                "(?:/[^\\s\"'<>()\\[\\]]*)?",
                RegexOption.IGNORE_CASE
            ).find(text)?.value

            var clean = (candidate ?: return null).trimEnd('.', ',', ';', ':', ')', ']', '"', '\'', '!', '?')
            if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
                clean = "https://$clean"
            }
            return clean
        }

        /** true si el texto contiene un enlace de una plataforma soportada. */
        fun looksLikeSupportedLink(input: String): Boolean {
            val url = extractFirstUrl(input)?.lowercase() ?: return false
            return listOf(
                "youtube.com", "youtu.be", "tiktok.com", "instagram.com", "facebook.com",
                "fb.watch", "fb.com", "twitter.com", "x.com", "t.co/", "pinterest.", "pin.it",
                "vimeo.com", "dailymotion.com", "dai.ly", ".mp4", ".m3u8", ".mp3", ".m4a", ".webm"
            ).any { url.contains(it) }
        }
    }

    private fun isDirectMediaUrl(url: String): Boolean {
        val path = url.lowercase().substringBefore('?')
        return path.endsWith(".mp4") || path.endsWith(".mp3") || path.endsWith(".m4a") ||
               path.endsWith(".webm") || path.endsWith(".m3u8") || path.endsWith(".mkv") ||
               path.endsWith(".aac") || path.endsWith(".mov") ||
               url.contains("googlevideo.com/videoplayback")
    }

    private fun httpGet(urlString: String, headers: Map<String, String> = emptyMap()): String =
        httpRequest(urlString, headers)

    private fun httpRequest(
        urlString: String,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: String? = null
    ): String {
        var current = urlString
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 20000
                readTimeout = 20000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA_DESKTOP)
                setRequestProperty("Accept-Encoding", "gzip")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (method == "POST" && body != null) {
                conn.doOutput = true
                conn.outputStream.bufferedWriter().use { writer -> writer.write(body) }
            }

            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw java.io.IOException("Redirección sin destino (HTTP $code)")
                current = resolveUrl(current, location)
                return@repeat
            }

            val rawStream = if (code < 400) conn.inputStream else conn.errorStream
                ?: throw java.io.IOException("HTTP $code")
            val stream = if (conn.contentEncoding?.contains("gzip", true) == true)
                GZIPInputStream(rawStream) else rawStream
            val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
            conn.disconnect()
            if (code >= 400) throw java.io.IOException("HTTP $code")
            return text
        }
        throw java.io.IOException("Demasiadas redirecciones")
    }

    /** Referer que espera cada CDN cuando el enlace se captó en el navegador. */
    private fun refererForHost(url: String): String? {
        val lower = url.lowercase()
        return when {
            lower.contains("cdninstagram") || lower.contains("instagram") -> "https://www.instagram.com/"
            lower.contains("fbcdn") || lower.contains("facebook")        -> "https://www.facebook.com/"
            lower.contains("tiktokcdn") || lower.contains("tiktok")      -> "https://www.tiktok.com/"
            lower.contains("googlevideo") || lower.contains("youtube")   -> "https://www.youtube.com/"
            lower.contains("vimeocdn") || lower.contains("vimeo")        -> "https://vimeo.com/"
            lower.contains("twimg") || lower.contains("twitter")         -> "https://x.com/"
            else -> null
        }
    }

    private fun resolveUrl(base: String, maybeRelative: String): String = try {
        URL(URL(base), maybeRelative).toString()
    } catch (_: Exception) { maybeRelative }

    private fun extractMetaProperty(html: String, property: String): String? {
        val escaped = Regex.escape(property)
        val patterns = listOf(
            Regex("""<meta[^>]+property=["']$escaped["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']$escaped["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+name=["']$escaped["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        )
        patterns.forEach { regex ->
            regex.find(html)?.groupValues?.getOrNull(1)?.let { return unescapeHtml(it) }
        }
        return null
    }

    private fun findFirstJsonString(html: String, keys: List<String>): String? {
        keys.forEach { key ->
            Regex("\"$key\"\\s*:\\s*\"(.*?)\"").find(html)?.groupValues?.getOrNull(1)?.let {
                if (it.isNotBlank() && it != "null") return unescapeJson(it)
            }
        }
        return null
    }

    private fun unescapeJson(value: String): String {
        var result = value.replace("\\/", "/").replace("\\\"", "\"").replace("\\\\", "\\")
        Regex("\\\\u([0-9a-fA-F]{4})").findAll(result).toList().reversed().forEach { match ->
            result = result.replace(match.value, match.groupValues[1].toInt(16).toChar().toString())
        }
        return result
    }

    private fun unescapeHtml(value: String): String = value
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#039;", "'").replace("&lt;", "<").replace("&gt;", ">")

    private fun detectPlatform(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be")     -> "YouTube"
            lower.contains("tiktok.com")                                    -> "TikTok"
            lower.contains("instagram.com")                                 -> "Instagram"
            lower.contains("facebook.com") || lower.contains("fb.watch") ||
                lower.contains("fb.com")                                    -> "Facebook"
            lower.contains("twitter.com") || lower.contains("//x.com") ||
                lower.contains(".x.com") || lower.contains("t.co/")         -> "Twitter/X"
            lower.contains("pinterest.") || lower.contains("pin.it")        -> "Pinterest"
            lower.contains("vimeo.com")                                     -> "Vimeo"
            lower.contains("dailymotion.com") || lower.contains("dai.ly")   -> "Dailymotion"
            else                                                            -> "Web Universal"
        }
    }

    private fun extractYouTubeVideoId(url: String): String {
        val patterns = listOf(
            "[?&]v=([A-Za-z0-9_-]{11})",
            "youtu\\.be/([A-Za-z0-9_-]{11})",
            "/shorts/([A-Za-z0-9_-]{11})",
            "/live/([A-Za-z0-9_-]{11})",
            "/embed/([A-Za-z0-9_-]{11})",
            "/v/([A-Za-z0-9_-]{11})"
        )
        patterns.forEach { pattern ->
            Regex(pattern).find(url)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return ""
    }

    /**
     * El shortcode de Instagram es el media id codificado en base64url. Al
     * decodificarlo se obtiene el id numérico que acepta la API móvil.
     */
    private fun shortcodeToMediaId(shortcode: String): String? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        var result = BigInteger.ZERO
        val base = BigInteger.valueOf(64L)
        shortcode.forEach { char ->
            val index = alphabet.indexOf(char)
            if (index < 0) return null
            result = result.multiply(base).add(BigInteger.valueOf(index.toLong()))
        }
        return result.toString()
    }

    private fun extractInstagramShortcode(url: String): String? =
        Regex("instagram\\.com/(?:[A-Za-z0-9_.]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)")
            .find(url)?.groupValues?.getOrNull(1)

    private fun extractTwitterTweetId(url: String): String? =
        Regex("/(?:status|statuses)/(\\d+)").find(url.substringBefore("?"))?.groupValues?.getOrNull(1)

    private fun normalizeResolution(resolution: String?): String {
        if (resolution.isNullOrBlank()) return "SD"
        return Regex("(\\d+p\\d*)").find(resolution)?.groupValues?.get(1) ?: resolution
    }

    private fun parseResolutionHeight(resolution: String?): Int {
        if (resolution.isNullOrBlank()) return 0
        return Regex("(\\d+)").find(resolution)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun estimateSizeMB(durationSecs: Long, heightPx: Int): Double {
        if (durationSecs <= 0) return 0.0
        val bitrateKbps = when {
            heightPx >= 2160 -> 16000
            heightPx >= 1440 -> 9000
            heightPx >= 1080 -> 4500
            heightPx >= 720  -> 2500
            heightPx >= 480  -> 1200
            heightPx >= 360  -> 700
            else             -> 500
        }
        return durationSecs * bitrateKbps / 8.0 / 1024.0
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
