package com.cliphub.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NewPipeRequest
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.util.concurrent.TimeUnit

/**
 * Implementación de [Downloader] para NewPipeExtractor usando OkHttp.
 * Traduce las peticiones de NewPipe al cliente OkHttp ya configurado en el proyecto.
 */
class OkHttpDownloader private constructor(private val client: OkHttpClient) : Downloader() {

    companion object {
        // User-Agent de Android móvil para evitar detección de bots en YouTube
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

        fun getInstance(): OkHttpDownloader {
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            return OkHttpDownloader(client)
        }
    }

    @Throws(Exception::class)
    override fun execute(request: NewPipeRequest): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBuilder = Request.Builder()
            .url(url)
            .addHeader("User-Agent", USER_AGENT)

        // Copiar headers de la petición NewPipe
        headers.forEach { (name, values) ->
            values.forEach { value ->
                requestBuilder.addHeader(name, value)
            }
        }

        // Construir el cuerpo según el método HTTP
        val requestBody = dataToSend?.let {
            it.toRequestBody(null)
        }

        when (httpMethod) {
            "GET"  -> requestBuilder.get()
            "POST" -> requestBuilder.post(requestBody ?: ByteArray(0).toRequestBody(null))
            "HEAD" -> requestBuilder.head()
            else   -> requestBuilder.get()
        }

        val response = client.newCall(requestBuilder.build()).execute()
        val responseBodyText = response.body?.string() ?: ""

        if (response.code == 429) {
            throw ReCaptchaException("Too many requests (rate limited)", url)
        }

        return Response(
            response.code,
            response.message,
            response.headers.toMultimap(),
            responseBodyText,
            response.request.url.toString()
        )
    }
}
