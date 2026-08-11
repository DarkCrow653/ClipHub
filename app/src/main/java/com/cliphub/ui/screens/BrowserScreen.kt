package com.cliphub.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cliphub.engine.MediaExtractorEngine
import com.cliphub.ui.components.SocialAppIcon
import com.cliphub.ui.theme.*
import com.cliphub.ui.viewmodel.MainViewModel

data class WebBookmark(val name: String, val url: String, val iconColor: Color)

/** User-Agent de Chrome móvil: hace que las webs sirvan su versión ligera. */
private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
    "Chrome/122.0.6261.119 Mobile Safari/537.36"

private val MEDIA_PATTERNS = listOf(
    ".mp4", ".m4a", ".webm", ".m3u8", ".mpd",
    "googlevideo.com/videoplayback", "tiktokcdn", "fbcdn.net",
    "cdninstagram.com", "vimeocdn.com", "video.twimg.com"
)

private fun looksLikeMediaResource(url: String): Boolean {
    val lower = url.lowercase()
    if (lower.contains("/thumbnail") || lower.contains(".jpg") || lower.contains(".png")) return false
    return MEDIA_PATTERNS.any { lower.contains(it) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val startUrl = "https://m.youtube.com/"

    var currentUrl by remember { mutableStateOf(startUrl) }
    var inputUrl by remember { mutableStateOf(startUrl) }
    var isLoading by remember { mutableStateOf(true) }
    var firstPaintDone by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var detectedPageUrl by remember { mutableStateOf<String?>(null) }
    var sniffedMediaUrl by remember { mutableStateOf<String?>(null) }
    var isOverlayDismissed by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }

    val downloadTarget = detectedPageUrl ?: sniffedMediaUrl

    // Las cookies del navegador se gestionan globalmente desde ClipHubApp,
    // así que están disponibles aunque el usuario pegue el enlace en Inicio
    // sin tener la pestaña Explorar abierta. Aquí solo nos aseguramos de que
    // el CookieManager sincronice antes de leer.
    DisposableEffect(Unit) {
        runCatching { CookieManager.getInstance().flush() }
        onDispose { }
    }

    // La WebView se crea UNA sola vez y se conserva entre recomposiciones y
    // cambios de pestaña: antes se recreaba y había que recargar YouTube desde
    // cero cada vez, de ahí la pantalla en blanco tan larga.
    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.parseColor("#0A0A0F"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                mediaPlaybackRequiresUserGesture = false
                javaScriptCanOpenWindowsAutomatically = true
                userAgentString = MOBILE_UA
                cacheMode = WebSettings.LOAD_DEFAULT
                blockNetworkImage = false
                loadsImagesAutomatically = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                setSupportMultipleWindows(false)
                textZoom = 100
            }
            runCatching {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            }
            isVerticalScrollBarEnabled = false
            overScrollMode = WebView.OVER_SCROLL_NEVER

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress = newProgress
                    if (newProgress >= 35) firstPaintDone = true
                    isLoading = newProgress < 100
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    isLoading = true
                    isOverlayDismissed = false
                    sniffedMediaUrl = null
                    url?.let {
                        inputUrl = it
                        currentUrl = it
                        detectedPageUrl = if (MediaExtractorEngine.looksLikeSupportedLink(it)) it else null
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    isLoading = false
                    firstPaintDone = true
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    url?.let {
                        inputUrl = it
                        currentUrl = it
                        if (MediaExtractorEngine.looksLikeSupportedLink(it)) detectedPageUrl = it
                    }
                }

                override fun onLoadResource(view: WebView?, url: String?) {
                    super.onLoadResource(view, url)
                    val resUrl = url ?: return
                    if (looksLikeMediaResource(resUrl)) sniffedMediaUrl = resUrl
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        isLoading = false
                        firstPaintDone = true
                    }
                }
            }

            setDownloadListener { url, _, _, _, _ ->
                // Si la web dispara una descarga directa, se envía al motor.
                viewModel.extractFromUrl(url)
            }

            loadUrl(startUrl)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // Se pausa el contenido al salir para no gastar batería, pero la
            // instancia se conserva mientras viva la pantalla.
            runCatching { webView.onPause() }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
    ) {
        Surface(color = DarkBackground, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { if (webView.canGoBack()) webView.goBack() }, enabled = canGoBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Atrás",
                            tint = if (canGoBack) TextPrimary else TextSubtext.copy(alpha = 0.4f)
                        )
                    }

                    IconButton(onClick = { if (webView.canGoForward()) webView.goForward() }, enabled = canGoForward) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Adelante",
                            tint = if (canGoForward) TextPrimary else TextSubtext.copy(alpha = 0.4f)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(SurfaceCard)
                            .border(1.dp, GlassBorder, RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Language,
                            contentDescription = "URL",
                            tint = PrimaryGradientEnd,
                            modifier = Modifier.size(16.dp)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        TextField(
                            value = inputUrl,
                            onValueChange = { inputUrl = it },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input")
                        )

                        IconButton(
                            onClick = {
                                val typed = inputUrl.trim()
                                val formatted = when {
                                    typed.startsWith("http://") || typed.startsWith("https://") -> typed
                                    typed.contains(".") && !typed.contains(" ") -> "https://$typed"
                                    else -> "https://m.youtube.com/results?search_query=" +
                                        java.net.URLEncoder.encode(typed, "UTF-8")
                                }
                                currentUrl = formatted
                                webView.loadUrl(formatted)
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = "Navegar",
                                tint = TextSubtext,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = { downloadTarget?.let { viewModel.extractFromUrl(it) } },
                        enabled = downloadTarget != null
                    ) {
                        BadgedBox(
                            badge = { if (downloadTarget != null) Badge(containerColor = ActionRed) }
                        ) {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = "Descargar el vídeo de esta página",
                                tint = if (downloadTarget != null) ActionRed else TextSubtext.copy(alpha = 0.4f)
                            )
                        }
                    }

                    IconButton(onClick = { webView.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Recargar", tint = TextSubtext)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(POPULAR_SITES) { site ->
                        Surface(
                            onClick = {
                                inputUrl = site.url
                                currentUrl = site.url
                                webView.loadUrl(site.url)
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = GlassSurface,
                            border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SocialAppIcon(
                                    platform = site.name,
                                    tint = site.iconColor,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = site.name,
                                    color = TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isLoading) {
            LinearProgressIndicator(
                progress = { (progress.coerceIn(0, 100)) / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = ActionRed,
                trackColor = SurfaceCard
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f)
        ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize()
            )

            // Marcador de carga: evita el rectángulo negro vacío del arranque.
            if (!firstPaintDone) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(DarkBackground),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = ActionRed, strokeWidth = 3.dp)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Abriendo el navegador…",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Reproduce un vídeo y aparecerá el botón de descarga",
                        color = TextSubtext,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 40.dp)
                    )
                }
            }

            if (downloadTarget != null && !isOverlayDismissed) {
                Surface(
                    onClick = { viewModel.extractFromUrl(downloadTarget) },
                    shape = RoundedCornerShape(24.dp),
                    color = ActionRed,
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 16.dp, end = 16.dp)
                        .testTag("intercept_download_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Download,
                            contentDescription = "Descargar video",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Descargar",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.2f))
                                .clickable { isOverlayDismissed = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Cerrar",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private val POPULAR_SITES = listOf(
    WebBookmark("YouTube", "https://m.youtube.com/", Color(0xFFFF0000)),
    WebBookmark("TikTok", "https://www.tiktok.com/", Color(0xFF25F4EE)),
    WebBookmark("Instagram", "https://www.instagram.com/", Color(0xFFE1306C)),
    WebBookmark("Facebook", "https://m.facebook.com/", Color(0xFF1877F2)),
    WebBookmark("Twitter/X", "https://x.com/", Color(0xFFFFFFFF)),
    WebBookmark("Vimeo", "https://vimeo.com/", Color(0xFF1AB7EA))
)
