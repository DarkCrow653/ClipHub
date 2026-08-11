package com.cliphub.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.style.TextOverflow
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cliphub.ui.components.ExoPlayerDialog
import com.cliphub.ui.components.FormatSelectionBottomSheet
import com.cliphub.ui.theme.*
import com.cliphub.ui.viewmodel.MainViewModel

@Composable
fun MainScreen(
    viewModel: MainViewModel
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showSplash by remember { mutableStateOf(true) }

    // Al volver a la app se revisa el portapapeles y se ofrece el enlace copiado.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val text = runCatching {
                    clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(context)?.toString()
                }.getOrNull()
                viewModel.checkClipboard(text)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showSplash) {
        SplashScreen(
            onSplashFinished = { showSplash = false }
        )
    } else {
        Scaffold(
        containerColor = DarkBackground,
        bottomBar = {
            GlassBottomNavigation(
                selectedTab = uiState.selectedTab,
                onTabSelected = { viewModel.updateTab(it) }
            )
        },
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when (uiState.selectedTab) {
                0 -> HomeScreen(viewModel = viewModel)
                1 -> BrowserScreen(viewModel = viewModel)
                2 -> DownloadsScreen(viewModel = viewModel)
                3 -> LibraryScreen(viewModel = viewModel)
            }

            // Format Selection Bottom Sheet
            uiState.currentExtraction?.let { extraction ->
                FormatSelectionBottomSheet(
                    extractionResult = extraction,
                    selectedFormat = uiState.selectedFormat,
                    onFormatSelected = { viewModel.selectFormat(it) },
                    onConfirmDownload = { viewModel.startDownloadWithSelectedFormat() },
                    onDismiss = { viewModel.dismissFormatDialog() }
                )
            }

            // Aviso de enlace copiado detectado (estilo ClipHub)
            uiState.clipboardSuggestion?.let { link ->
                ClipboardSuggestionBanner(
                    link = link,
                    onAccept = { viewModel.acceptClipboardSuggestion() },
                    onDismiss = { viewModel.dismissClipboardSuggestion() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }

            // ExoPlayer Active Media Playback Overlay
            uiState.activePlayingMedia?.let { media ->
                ExoPlayerDialog(
                    media = media,
                    onDismiss = { viewModel.dismissPlayer() }
                )
            }

            // Diálogo de confirmación de borrado
            uiState.pendingDelete?.let { download ->
                DeleteConfirmationDialog(
                    downloadTitle = download.title,
                    onDismiss = { viewModel.cancelDelete() },
                    onDeleteHistoryOnly = { viewModel.confirmDeleteFromHistoryOnly() },
                    onDeleteAll = { viewModel.confirmDeleteFromHistoryAndFile() }
                )
            }
        }
    }
}
}

@Composable
private fun ClipboardSuggestionBanner(
    link: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = SurfaceCard,
        border = BorderStroke(1.dp, GlassBorder),
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.ContentPaste,
                contentDescription = null,
                tint = ActionRed,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Enlace detectado en el portapapeles",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    link,
                    color = TextSubtext,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onAccept) {
                Text("Descargar", color = ActionRed, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Descartar", tint = TextSubtext)
            }
        }
    }
}

@Composable
fun GlassBottomNavigation(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(28.dp))
            .border(1.dp, GlassBorder, RoundedCornerShape(28.dp)),
        color = SurfaceCard,
        shadowElevation = 16.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavItem(
                icon = Icons.Default.Home,
                label = "Inicio",
                isSelected = selectedTab == 0,
                onClick = { onTabSelected(0) },
                tag = "tab_inicio"
            )

            BottomNavItem(
                icon = Icons.Default.Explore,
                label = "Explorar",
                isSelected = selectedTab == 1,
                onClick = { onTabSelected(1) },
                tag = "tab_explorar"
            )

            BottomNavItem(
                icon = Icons.Default.Download,
                label = "Descargas",
                isSelected = selectedTab == 2,
                onClick = { onTabSelected(2) },
                tag = "tab_descargas"
            )

            BottomNavItem(
                icon = Icons.Default.LibraryMusic,
                label = "Biblioteca",
                isSelected = selectedTab == 3,
                onClick = { onTabSelected(3) },
                tag = "tab_biblioteca"
            )
        }
    }
}

@Composable
fun BottomNavItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Box(
        modifier = Modifier
            .testTag(tag)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isSelected) ActionRed else TextSubtext,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                color = if (isSelected) ActionRed else TextSubtext,
                fontSize = 11.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}


