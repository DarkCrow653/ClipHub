package com.cliphub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import com.cliphub.engine.MediaExtractorEngine
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cliphub.ui.components.GlassCard
import com.cliphub.ui.components.SocialAppIcon
import com.cliphub.ui.theme.*
import com.cliphub.ui.viewmodel.MainViewModel
import com.cliphub.ui.viewmodel.TrendingVideo

@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val trendingList by viewModel.trendingVideos.collectAsState()
    val context = LocalContext.current

    val categories = listOf("Todos", "Música", "Tendencias", "Gaming", "Tecnología")

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 100.dp, top = 16.dp)
    ) {
        // App Header Banner
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "ClipHub",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Black,
                        color = TextPrimary
                    )
                    Text(
                        text = "Descargador de audio y video HD",
                        fontSize = 12.sp,
                        color = TextSubtext
                    )
                }

            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        // Quick Link Input Card
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Pega un enlace para descargar",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceCard)
                            .border(1.dp, GlassBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = "Buscar",
                            tint = TextSubtext,
                            modifier = Modifier.size(20.dp)
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        TextField(
                            value = uiState.urlInput,
                            onValueChange = { viewModel.updateUrlInput(it) },
                            placeholder = {
                                Text(
                                    "Pegar enlace de YouTube, TikTok, IG...",
                                    color = TextSubtext.copy(alpha = 0.6f),
                                    fontSize = 13.sp
                                )
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("url_input_field")
                        )

                        IconButton(
                            onClick = {
                                // Se lee el portapapeles del sistema y se extrae el
                                // primer enlace válido aunque venga con texto alrededor
                                // (así llegan los enlaces compartidos de TikTok o IG).
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as? ClipboardManager
                                val raw = runCatching {
                                    clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)?.coerceToText(context)?.toString()
                                }.getOrNull()
                                val link = raw?.let { MediaExtractorEngine.extractFirstUrl(it) }
                                if (link != null) {
                                    viewModel.updateUrlInput(link)
                                    viewModel.extractFromUrl(link)
                                } else {
                                    viewModel.showTransientError(
                                        "No hay ningún enlace en el portapapeles. Copia el enlace del " +
                                        "vídeo desde la app de origen y vuelve a intentarlo."
                                    )
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.ContentPaste,
                                contentDescription = "Pegar",
                                tint = PrimaryGradientEnd,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { viewModel.extractFromUrl(uiState.urlInput) },
                        enabled = uiState.urlInput.isNotBlank() && !uiState.isExtracting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("extract_link_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ActionRed,
                            disabledContainerColor = ActionRed.copy(alpha = 0.4f)
                        ),
                        shape = RoundedCornerShape(23.dp)
                    ) {
                        if (uiState.isExtracting) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Analizando enlace...", color = Color.White, fontSize = 13.sp)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Download,
                                    contentDescription = "Extraer",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "OBTENER ENLACES DE DESCARGA",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    uiState.extractionError?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = err,
                            color = ActionRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }

        // Social Shortcuts Item
        item {
            Text(
                text = "Sitios Populares",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val socialSites = listOf(
                    Pair("YouTube", "https://m.youtube.com"),
                    Pair("TikTok", "https://www.tiktok.com"),
                    Pair("Instagram", "https://www.instagram.com"),
                    Pair("Facebook", "https://m.facebook.com")
                )

                val purpleAccent = Color(0xFFA855F7)

                socialSites.forEach { (name, url) ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                viewModel.updateUrlInput(url)
                                viewModel.updateTab(1) // Navigate to Browser
                            }
                            .padding(vertical = 4.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = purpleAccent.copy(alpha = 0.15f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, purpleAccent.copy(alpha = 0.4f)),
                            modifier = Modifier.size(52.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                SocialAppIcon(
                                    platform = name,
                                    tint = purpleAccent,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = name,
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }

        // Instructions / Guide Card
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "🚀 ¿Cómo descargar con ClipHub?",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    GuideStepItem(number = "1", title = "Copia la URL", description = "Copia el enlace de YouTube, TikTok, IG o Facebook.")
                    Spacer(modifier = Modifier.height(8.dp))
                    GuideStepItem(number = "2", title = "Pégalo o navega", description = "Pega el enlace arriba o navega directamente en 'Explorar'.")
                    Spacer(modifier = Modifier.height(8.dp))
                    GuideStepItem(number = "3", title = "Elige formato", description = "Selecciona MP3/M4A o MP4 HD en el selector y ¡listo!")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }

        // Trending Section Header & Items (Only shown if real items exist)
        if (trendingList.isNotEmpty()) {
            item {
                Text(
                    text = "Resultados y Tendencias",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(12.dp))
            }

            items(trendingList) { video ->
                TrendingVideoCard(
                    video = video,
                    onDownloadClick = {
                        viewModel.updateUrlInput(video.sourceUrl)
                        viewModel.extractFromUrl(video.sourceUrl)
                    }
                )
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun GuideStepItem(number: String, title: String, description: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = CircleShape,
            color = ActionRed,
            modifier = Modifier.size(24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = number,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = description,
                color = TextSubtext,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
fun TrendingVideoCard(
    video: TrendingVideo,
    onDownloadClick: () -> Unit
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
            ) {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = video.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )

                // Gradient Overlay
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))
                            )
                        )
                )

                // Duration Pill
                Surface(
                    color = Color.Black.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = video.duration,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Play Button Center Overlay
                IconButton(
                    onClick = onDownloadClick,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(ActionRed.copy(alpha = 0.9f))
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Reproducir",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = video.title,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "${video.channelName} • ${video.views}",
                        color = TextSubtext,
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                // Direct Download Action Button
                IconButton(
                    onClick = onDownloadClick,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ActionRed)
                        .size(40.dp)
                ) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = "Descargar video",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
