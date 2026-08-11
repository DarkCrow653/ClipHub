package com.cliphub.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cliphub.data.local.DownloadEntity
import com.cliphub.ui.components.GlassCard
import com.cliphub.ui.theme.*
import com.cliphub.ui.viewmodel.MainViewModel

@Composable
fun DownloadsScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val activeDownloads by viewModel.activeDownloads.collectAsState()
    val allDownloads by viewModel.allDownloads.collectAsState()
    val completedDownloads by viewModel.completedDownloads.collectAsState()
    val failedDownloads by viewModel.failedDownloads.collectAsState()
    val autoCleanupOption by viewModel.autoCleanupOption.collectAsState()

    var selectedFilter by remember { mutableStateOf("TODAS") } // "TODAS", "COMPLETADAS", "FALLIDAS"
    var showAutoCleanupDialog by remember { mutableStateOf(false) }

    val displayedHistory = remember(allDownloads, completedDownloads, failedDownloads, selectedFilter) {
        when (selectedFilter) {
            "COMPLETADAS" -> completedDownloads
            "FALLIDAS" -> failedDownloads
            else -> allDownloads.filter { it.status == "COMPLETED" || it.status == "FAILED" }
        }
    }

    if (showAutoCleanupDialog) {
        AutoCleanupSettingsDialog(
            currentOption = autoCleanupOption,
            onOptionSelected = { option ->
                viewModel.setAutoCleanupOption(option)
                showAutoCleanupDialog = false
            },
            onDismiss = { showAutoCleanupDialog = false }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 100.dp, top = 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Gestor de Descargas",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Text(
                        text = "Historial persistente en base de datos local Room",
                        fontSize = 12.sp,
                        color = TextSubtext
                    )
                }

                FilterChip(
                    selected = true,
                    onClick = { showAutoCleanupDialog = true },
                    label = {
                        Text(
                            getAutoCleanupLabel(autoCleanupOption),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.AutoDelete,
                            contentDescription = "Configurar auto-limpieza",
                            modifier = Modifier.size(14.dp),
                            tint = ActionRed
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SurfaceCard,
                        selectedLabelColor = TextPrimary
                    ),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.testTag("auto_cleanup_setting_chip")
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }

        // Active Downloads Section
        if (activeDownloads.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "EN PROGRESO (${activeDownloads.size})",
                        color = ActionRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Máx. 3 hilos simultáneos",
                        color = TextSubtext,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
            }

            items(activeDownloads, key = { it.id }) { download ->
                ActiveDownloadCard(
                    download = download,
                    onPause = { viewModel.pauseDownload(download.id) },
                    onResume = { viewModel.resumeDownload(download.id) },
                    onCancel = { viewModel.cancelDownload(download.id) }
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }

        // Filter Header with Tabs and Clear Failed Button
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("TODAS", "COMPLETADAS", "FALLIDAS").forEach { filter ->
                        val count = when (filter) {
                            "COMPLETADAS" -> completedDownloads.size
                            "FALLIDAS" -> failedDownloads.size
                            else -> completedDownloads.size + failedDownloads.size
                        }
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = { Text("$filter ($count)", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ActionRed,
                                selectedLabelColor = Color.White,
                                containerColor = SurfaceCard,
                                labelColor = TextSubtext
                            ),
                            border = null,
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }

                if (failedDownloads.isNotEmpty() && (selectedFilter == "TODAS" || selectedFilter == "FALLIDAS")) {
                    TextButton(
                        onClick = { viewModel.clearFailedDownloads() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Limpiar fallidas", color = TextSubtext, fontSize = 11.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }

        // History Items from Room Database
        if (displayedHistory.isEmpty() && activeDownloads.isEmpty()) {
            item {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .padding(24.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Download,
                            contentDescription = "Sin descargas",
                            tint = TextSubtext,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "No hay descargas en el historial",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Pega un enlace o explora videos para comenzar a descargar",
                            color = TextSubtext,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else {
            items(displayedHistory, key = { it.id }) { download ->
                if (download.status == "FAILED") {
                    FailedDownloadCard(
                        download = download,
                        onRetry = { viewModel.retryDownload(download.id) },
                        onDelete = { viewModel.requestDeleteDownload(download) }
                    )
                } else {
                    CompletedDownloadCard(
                        download = download,
                        onPlay = { viewModel.playMedia(download) },
                        onDelete = { viewModel.requestDeleteDownload(download) }
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
fun ActiveDownloadCard(
    download: DownloadEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = download.thumbnailUrl,
                    contentDescription = download.title,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = download.title,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "${download.platform} • ${download.formatQuality}",
                        color = TextSubtext,
                        fontSize = 11.sp
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = if (download.status == "PAUSED") "En pausa" else "Descargando: ${download.progressPercentage}%",
                        color = if (download.status == "PAUSED") PrimaryGradientEnd else ActionRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Pause / Resume / Cancel Controls
                Row {
                    IconButton(
                        onClick = if (download.status == "PAUSED") onResume else onPause,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(GlassSurface)
                    ) {
                        Icon(
                            imageVector = if (download.status == "PAUSED") Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = "Pausar o Reanudar",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(GlassSurface)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Cancelar descarga",
                            tint = TextSubtext,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LinearProgressIndicator(
                progress = { download.progressPercentage / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = if (download.status == "PAUSED") PrimaryGradientEnd else ActionRed,
                trackColor = SurfaceCard
            )
        }
    }
}

@Composable
fun CompletedDownloadCard(
    download: DownloadEntity,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("completed_item_${download.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = download.thumbnailUrl,
                    contentDescription = download.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )

                IconButton(
                    onClick = onPlay,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(ActionRed.copy(alpha = 0.85f))
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Reproducir",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = download.title,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (download.mediaType == "AUDIO") Icons.Default.AudioFile else Icons.Default.Movie,
                        contentDescription = null,
                        tint = TextSubtext,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "${download.formatQuality} • ${download.platform}",
                        color = TextSubtext,
                        fontSize = 11.sp
                    )
                }
            }

            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Eliminar",
                    tint = TextSubtext,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun FailedDownloadCard(
    download: DownloadEntity,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("failed_item_${download.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = download.thumbnailUrl,
                    contentDescription = download.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.ErrorOutline,
                        contentDescription = "Error de descarga",
                        tint = Color(0xFFFF5252),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = download.title,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = download.errorMessage ?: "Falló la descarga del archivo",
                    color = Color(0xFFFF5252),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onRetry) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "Reintentar",
                    tint = PrimaryGradientEnd,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Eliminar",
                    tint = TextSubtext,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun DeleteConfirmationDialog(
    downloadTitle: String,
    onDismiss: () -> Unit,
    onDeleteHistoryOnly: () -> Unit,
    onDeleteAll: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        titleContentColor = TextPrimary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = ActionRed,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Eliminar descarga",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column {
                Text(
                    text = downloadTitle,
                    fontSize = 13.sp,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "¿Qué quieres hacer?",
                    fontSize = 12.sp,
                    color = TextSubtext
                )
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDeleteHistoryOnly) {
                    Text("Solo del historial", color = PrimaryGradientEnd, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDeleteAll) {
                    Text("Historial y archivo", color = ActionRed, fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = TextSubtext)
            }
        }
    )
}

fun getAutoCleanupLabel(option: String): String {
    return when (option) {
        "IMMEDIATE" -> "Inmediata"
        "ONE_HOUR" -> "1 hora"
        "TWENTY_FOUR_HOURS" -> "24 horas"
        "SEVEN_DAYS" -> "7 días"
        else -> "Desactivada"
    }
}

@Composable
fun AutoCleanupSettingsDialog(
    currentOption: String,
    onOptionSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        "IMMEDIATE" to ("Inmediatamente" to "Borra errores o cancelaciones al instante"),
        "ONE_HOUR" to ("Después de 1 hora" to "Conserva los errores durante 60 minutos"),
        "TWENTY_FOUR_HOURS" to ("Después de 24 horas" to "Limpieza automática diaria (Recomendado)"),
        "SEVEN_DAYS" to ("Después de 7 días" to "Conserva el historial de fallos durante 1 semana"),
        "NEVER" to ("Nunca" to "Guardar siempre todo el historial de errores")
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        titleContentColor = TextPrimary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.AutoDelete,
                    contentDescription = null,
                    tint = ActionRed,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Limpieza de Errores",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Selecciona cuándo eliminar automáticamente de la base de datos Room las entradas de descargas fallidas o canceladas:",
                    fontSize = 12.sp,
                    color = TextSubtext
                )

                Spacer(modifier = Modifier.height(4.dp))

                options.forEach { (key, pair) ->
                    val (title, description) = pair
                    val isSelected = currentOption == key

                    Card(
                        onClick = { onOptionSelected(key) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) ActionRed.copy(alpha = 0.15f) else GlassSurface
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) ActionRed else GlassBorder
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auto_clean_option_$key")
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(12.dp)
                                .fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { onOptionSelected(key) },
                                colors = RadioButtonDefaults.colors(selectedColor = ActionRed)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) ActionRed else TextPrimary
                                )
                                Text(
                                    text = description,
                                    fontSize = 11.sp,
                                    color = TextSubtext
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar", color = ActionRed, fontWeight = FontWeight.Bold)
            }
        }
    )
}
