package com.cliphub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cliphub.data.local.DownloadEntity
import com.cliphub.ui.components.GlassCard
import com.cliphub.ui.theme.*
import com.cliphub.ui.viewmodel.MainViewModel

@Composable
fun LibraryScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableStateOf(0) } // 0: Videos, 1: Música, 2: Listas de reproducción
    val videos by viewModel.completedVideos.collectAsState()
    val music by viewModel.completedMusic.collectAsState()
    val playlists by viewModel.playlists.collectAsState()

    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Biblioteca Local",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    text = "Tus archivos y listas guardadas",
                    fontSize = 12.sp,
                    color = TextSubtext
                )
            }

            if (selectedTab == 2) {
                IconButton(
                    onClick = { showNewPlaylistDialog = true },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(ActionRed)
                        .testTag("create_playlist_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Nueva Lista", tint = Color.White)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Tabs Row: Videos, Música, Playlists
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(GlassSurface)
                .border(1.dp, GlassBorder, RoundedCornerShape(12.dp))
                .padding(4.dp)
        ) {
            TabPill(
                title = "Videos (${videos.size})",
                icon = Icons.Default.Movie,
                isSelected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                modifier = Modifier.weight(1f)
            )

            TabPill(
                title = "Música (${music.size})",
                icon = Icons.Default.MusicNote,
                isSelected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                modifier = Modifier.weight(1f)
            )

            TabPill(
                title = "Listas (${playlists.size})",
                icon = Icons.Default.PlaylistPlay,
                isSelected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Content List
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 100.dp)
        ) {
            when (selectedTab) {
                0 -> { // Videos
                    if (videos.isEmpty()) {
                        item {
                            EmptyLibraryCard("No tienes videos guardados aún.")
                        }
                    } else {
                        items(videos) { video ->
                            CompletedDownloadCard(
                                download = video,
                                onPlay = { viewModel.playMedia(video) },
                                onDelete = { viewModel.requestDeleteDownload(video) }
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }
                }
                1 -> { // Music
                    if (music.isEmpty()) {
                        item {
                            EmptyLibraryCard("No tienes pistas de música guardadas aún.")
                        }
                    } else {
                        items(music) { track ->
                            CompletedDownloadCard(
                                download = track,
                                onPlay = { viewModel.playMedia(track) },
                                onDelete = { viewModel.requestDeleteDownload(track) }
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }
                }
                2 -> { // Playlists
                    if (playlists.isEmpty()) {
                        item {
                            EmptyLibraryCard("No has creado ninguna lista de reproducción aún.")
                        }
                    } else {
                        items(playlists) { playlist ->
                            GlassCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.LibraryMusic,
                                        contentDescription = null,
                                        tint = PrimaryGradientEnd,
                                        modifier = Modifier.size(28.dp)
                                    )

                                    Spacer(modifier = Modifier.width(14.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = playlist.name,
                                            color = TextPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Lista personalizada",
                                            color = TextSubtext,
                                            fontSize = 11.sp
                                        )
                                    }

                                    IconButton(onClick = { viewModel.deletePlaylist(playlist.id) }) {
                                        Icon(
                                            Icons.Default.Add,
                                            contentDescription = "Eliminar lista",
                                            tint = TextSubtext
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // New Playlist Dialog
    if (showNewPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false },
            title = { Text("Nueva Lista de Reproducción", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("Nombre de la lista", color = TextSubtext) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ActionRed,
                        unfocusedBorderColor = GlassBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createPlaylist(newPlaylistName)
                        newPlaylistName = ""
                        showNewPlaylistDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ActionRed)
                ) {
                    Text("Crear", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylistDialog = false }) {
                    Text("Cancelar", color = TextSubtext)
                }
            },
            containerColor = SurfaceCard
        )
    }
}

@Composable
private fun TabPill(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.clip(RoundedCornerShape(8.dp)),
        color = if (isSelected) ActionRed else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) Color.White else TextSubtext,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = title,
                color = if (isSelected) Color.White else TextSubtext,
                fontSize = 11.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun EmptyLibraryCard(message: String) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.AudioFile,
                contentDescription = null,
                tint = TextSubtext,
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = message,
                color = TextSubtext,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
