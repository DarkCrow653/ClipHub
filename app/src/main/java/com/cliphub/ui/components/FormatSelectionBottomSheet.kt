package com.cliphub.ui.components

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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cliphub.model.ExtractionResult
import com.cliphub.model.FormatCategory
import com.cliphub.model.MediaFormatOption
import com.cliphub.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormatSelectionBottomSheet(
    extractionResult: ExtractionResult,
    selectedFormat: MediaFormatOption?,
    onFormatSelected: (MediaFormatOption) -> Unit,
    onConfirmDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DarkBackground,
        scrimColor = Color.Black.copy(alpha = 0.7f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .background(TextSubtext.copy(alpha = 0.5f), CircleShape)
            )
        }
    ) {
        // Solo se muestran las pestañas que realmente tienen calidades, y la
        // pestaña inicial es la primera con contenido: así nunca aparece vacía.
        val grouped = remember(extractionResult) {
            extractionResult.availableFormats.groupBy { it.category }
        }
        val availableTabs = remember(grouped) {
            listOf(
                FormatCategory.VIDEO_AUDIO_MIXED,
                FormatCategory.VIDEO_ONLY,
                FormatCategory.AUDIO_ONLY
            ).filter { !grouped[it].isNullOrEmpty() }
        }
        var selectedCategoryTab by remember(extractionResult) {
            mutableStateOf(availableTabs.firstOrNull() ?: FormatCategory.VIDEO_AUDIO_MIXED)
        }

        val filteredFormats = remember(grouped, selectedCategoryTab) {
            (grouped[selectedCategoryTab] ?: emptyList()).sortedByDescending { format ->
                Regex("(\\d+)").find(format.resolutionOrBitrate)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            // Header: Thumbnail + Title + Platform badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = extractionResult.thumbnailUrl,
                    contentDescription = extractionResult.title,
                    modifier = Modifier
                        .size(80.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceCard),
                    contentScale = ContentScale.Crop
                )

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Surface(
                        color = ActionRed.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = extractionResult.platform,
                            color = ActionRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = extractionResult.title,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "Duración: ${extractionResult.durationText}",
                        color = TextSubtext,
                        fontSize = 12.sp
                    )
                }

                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = TextSubtext)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Format Category Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassSurface)
                    .border(1.dp, GlassBorder, RoundedCornerShape(12.dp))
                    .padding(4.dp)
            ) {
                availableTabs.forEach { tab ->
                    FormatTabButton(
                        text = when (tab) {
                            FormatCategory.VIDEO_AUDIO_MIXED -> "Video + Audio"
                            FormatCategory.VIDEO_ONLY -> "Solo Video"
                            FormatCategory.AUDIO_ONLY -> "Solo Audio"
                        },
                        icon = when (tab) {
                            FormatCategory.VIDEO_AUDIO_MIXED -> Icons.Default.Movie
                            FormatCategory.VIDEO_ONLY -> Icons.Default.Videocam
                            FormatCategory.AUDIO_ONLY -> Icons.Default.MusicNote
                        },
                        isSelected = selectedCategoryTab == tab,
                        onClick = { selectedCategoryTab = tab },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = if (filteredFormats.isEmpty()) "Sin calidades disponibles en esta categoría"
                       else "Selecciona la calidad (${filteredFormats.size} disponibles):",
                color = TextSubtext,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Formats List
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
            ) {
                items(filteredFormats) { format ->
                    val isSelected = selectedFormat?.id == format.id

                    Surface(
                        onClick = { onFormatSelected(format) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) ActionRed else GlassBorder,
                                shape = RoundedCornerShape(12.dp)
                            ),
                        color = if (isSelected) ActionRed.copy(alpha = 0.15f) else GlassSurface
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (format.category == FormatCategory.AUDIO_ONLY) Icons.Default.AudioFile else Icons.Default.Movie,
                                contentDescription = null,
                                tint = if (isSelected) ActionRed else TextSubtext,
                                modifier = Modifier.size(24.dp)
                            )

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = format.label,
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = buildString {
                                        append(format.extension.uppercase())
                                        append(" • ")
                                        append(format.resolutionOrBitrate)
                                        if (format.needsMuxing) append(" • se unirá con audio")
                                        if (format.isHls) append(" • streaming")
                                    },
                                    color = TextSubtext,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = format.sizeText,
                                    color = if (isSelected) ActionRed else PrimaryGradientEnd,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                if (format.sizeIsExact) {
                                    Text(
                                        text = "peso exacto",
                                        color = TextSubtext,
                                        fontSize = 9.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Download Trigger Button
            Button(
                onClick = onConfirmDownload,
                enabled = selectedFormat != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("confirm_download_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ActionRed,
                    disabledContainerColor = ActionRed.copy(alpha = 0.4f)
                ),
                shape = RoundedCornerShape(26.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = "Descargar",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = selectedFormat?.let { "DESCARGAR • ${it.sizeText}" }
                            ?: "SELECCIONA UNA CALIDAD",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FormatTabButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp)),
        color = if (isSelected) ActionRed else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = if (isSelected) Color.White else TextSubtext,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = text,
                color = if (isSelected) Color.White else TextPrimary,
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
