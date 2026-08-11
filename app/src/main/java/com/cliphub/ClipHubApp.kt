package com.cliphub

import android.app.Application
import android.webkit.CookieManager
import org.schabi.newpipe.extractor.NewPipe
import com.cliphub.engine.OkHttpDownloader
import com.cliphub.engine.YtDlpEngine
import com.cliphub.engine.MediaExtractorEngine

/**
 * Application class de ClipHub.
 * Inicializa NewPipeExtractor con el downloader OkHttp para que esté listo
 * antes de cualquier extracción de medios.
 */
class ClipHubApp : Application() {

    override fun onCreate() {
        super.onCreate()
        initializeNewPipe()
        initializeYtDlp()
        initializeCookieProvider()
    }

    /**
     * Comparte las cookies del WebView globalmente con los motores de extracción.
     *
     * Antes, las cookies solo estaban disponibles cuando la pestaña Explorar
     * estaba abierta. Si el usuario pegaba un enlace de Instagram o Facebook
     * directamente en Inicio, la extracción no tenía acceso a la sesión y fallaba.
     * Ahora las cookies se leen del CookieManager global, que las conserva
     * aunque la pestaña Explorar se haya cerrado.
     */
    private fun initializeCookieProvider() {
        val provider: (String) -> String? = { url ->
            runCatching { CookieManager.getInstance().getCookie(url) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
        MediaExtractorEngine.cookieProvider = provider
        YtDlpEngine.cookieProvider = provider
    }

    /**
     * yt-dlp descomprime Python la primera vez, así que se hace en segundo plano
     * para no retrasar el arranque. Hasta que termine, la app usa su motor propio.
     */
    private fun initializeYtDlp() {
        Thread {
            YtDlpEngine.initialize(this)
            maybeUpdateYtDlp()
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /**
     * Comprueba una vez cada tres dias si hay una version nueva del binario de
     * yt-dlp. Es lo que mantiene las descargas funcionando cuando YouTube o
     * Instagram cambian algo, sin necesidad de publicar una app nueva.
     */
    private fun maybeUpdateYtDlp() {
        if (!YtDlpEngine.isReady) return
        val prefs = getSharedPreferences("cliphub_engine", MODE_PRIVATE)
        val last = prefs.getLong("last_update_check", 0L)
        val threeDays = 3L * 24 * 60 * 60 * 1000
        if (System.currentTimeMillis() - last < threeDays) return
        try {
            YtDlpEngine.updateBlocking(this)
            prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun initializeNewPipe() {
        try {
            NewPipe.init(OkHttpDownloader.getInstance())
        } catch (e: Exception) {
            // Si falla la inicialización, el extractor de YouTube reportará error
            // pero el resto de la app seguirá funcionando normalmente
            e.printStackTrace()
        }
    }
}
