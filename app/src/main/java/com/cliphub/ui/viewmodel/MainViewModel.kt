package com.cliphub.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cliphub.data.local.DownloadEntity
import com.cliphub.data.local.PlaylistEntity
import com.cliphub.model.ExtractionResult
import com.cliphub.model.MediaFormatOption
import com.cliphub.engine.MediaExtractorEngine
import com.cliphub.model.FormatCategory
import com.cliphub.repository.MediaRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class TrendingVideo(
    val id: String,
    val title: String,
    val channelName: String,
    val views: String,
    val duration: String,
    val thumbnailUrl: String,
    val sourceUrl: String,
    val category: String
)

data class MainUiState(
    val urlInput: String = "",
    val isExtracting: Boolean = false,
    val currentExtraction: ExtractionResult? = null,
    val selectedFormat: MediaFormatOption? = null,
    val extractionError: String? = null,
    val selectedTab: Int = 0, // 0: Inicio, 1: Explorar, 2: Descargas, 3: Biblioteca
    val selectedCategory: String = "Todos",
    val activePlayingMedia: DownloadEntity? = null,
    val isPlayingAudioInBackground: Boolean = false,
    val searchQuery: String = "",
    /** Enlace soportado encontrado en el portapapeles, listo para sugerirlo. */
    val clipboardSuggestion: String? = null,
    /** Descarga pendiente de confirmación de borrado. */
    val pendingDelete: DownloadEntity? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MediaRepository(application)

    init {
        viewModelScope.launch {
            runCatching { repository.markStaleDownloadsAsFailed() }
        }
    }

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val activeDownloads: StateFlow<List<DownloadEntity>> = repository.activeDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allDownloads: StateFlow<List<DownloadEntity>> = repository.allDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val completedDownloads: StateFlow<List<DownloadEntity>> = repository.completedDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val failedDownloads: StateFlow<List<DownloadEntity>> = repository.failedDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val completedVideos: StateFlow<List<DownloadEntity>> = repository.completedVideos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val completedMusic: StateFlow<List<DownloadEntity>> = repository.completedMusic
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistEntity>> = repository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val autoCleanupOption = MutableStateFlow(repository.getAutoCleanupOption())

    init {
        viewModelScope.launch {
            repository.performAutoCleanup()
        }
    }

    val trendingVideos = MutableStateFlow<List<TrendingVideo>>(emptyList())

    fun updateUrlInput(url: String) {
        _uiState.update { it.copy(urlInput = url, extractionError = null) }
    }

    /**
     * Comprueba el portapapeles al volver a la app, como hace ClipHub: si hay
     * un enlace de una plataforma soportada se ofrece con un toque.
     */
    fun checkClipboard(rawClipboardText: String?) {
        val text = rawClipboardText?.takeIf { it.isNotBlank() } ?: return
        val link = MediaExtractorEngine.extractFirstUrl(text) ?: return
        if (!MediaExtractorEngine.looksLikeSupportedLink(text)) return
        if (link == _uiState.value.urlInput) return
        if (link == dismissedClipboardLink) return
        _uiState.update { it.copy(clipboardSuggestion = link) }
    }

    private var dismissedClipboardLink: String? = null

    /** Muestra un mensaje de error en la pantalla de inicio. */
    fun showTransientError(message: String) {
        _uiState.update { it.copy(extractionError = message) }
    }

    fun dismissClipboardSuggestion() {
        dismissedClipboardLink = _uiState.value.clipboardSuggestion
        _uiState.update { it.copy(clipboardSuggestion = null) }
    }

    fun acceptClipboardSuggestion() {
        val link = _uiState.value.clipboardSuggestion ?: return
        dismissedClipboardLink = link
        _uiState.update { it.copy(clipboardSuggestion = null, urlInput = link) }
        extractFromUrl(link)
    }

    fun updateTab(tabIndex: Int) {
        _uiState.update { it.copy(selectedTab = tabIndex) }
    }

    fun updateCategory(category: String) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun extractFromUrl(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isExtracting = true, extractionError = null, currentExtraction = null) }
            try {
                val result = repository.extractInfo(url)
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        currentExtraction = result,
                        selectedFormat = pickDefaultFormat(result)
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        extractionError = e.localizedMessage
                            ?: "No se pudo analizar el enlace. Comprueba tu conexión e inténtalo de nuevo."
                    )
                }
            }
        }
    }

    /**
     * Preselecciona la mejor opción con vídeo y audio (o la de mayor calidad
     * disponible), para que el botón de descargar sirva de inmediato.
     */
    private fun pickDefaultFormat(result: ExtractionResult): MediaFormatOption? {
        val mixed = result.availableFormats.filter { it.category == FormatCategory.VIDEO_AUDIO_MIXED }
        val pool = mixed.ifEmpty { result.availableFormats }
        return pool.maxByOrNull { format ->
            Regex("(\\d+)").find(format.resolutionOrBitrate)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        } ?: result.availableFormats.firstOrNull()
    }

    fun selectFormat(format: MediaFormatOption) {
        _uiState.update { it.copy(selectedFormat = format) }
    }

    fun startDownloadWithSelectedFormat() {
        val state = _uiState.value
        val result = state.currentExtraction ?: return
        val format = state.selectedFormat ?: return

        viewModelScope.launch {
            repository.startDownload(result, format)
            _uiState.update {
                it.copy(
                    currentExtraction = null,
                    selectedFormat = null,
                    urlInput = "",
                    selectedTab = 2 // Switch to Descargas tab
                )
            }
        }
    }

    fun dismissFormatDialog() {
        _uiState.update { it.copy(currentExtraction = null, selectedFormat = null) }
    }

    fun pauseDownload(id: String) {
        repository.pauseDownload(id)
    }

    fun resumeDownload(id: String) {
        repository.resumeDownload(id)
    }

    fun cancelDownload(id: String) {
        repository.cancelDownload(id)
    }

    fun clearFailedDownloads() {
        viewModelScope.launch {
            repository.clearFailedDownloads()
        }
    }

    fun setAutoCleanupOption(option: String) {
        viewModelScope.launch {
            repository.setAutoCleanupOption(option)
            autoCleanupOption.value = option
        }
    }

    fun retryDownload(id: String) {
        viewModelScope.launch {
            repository.retryDownload(id)
        }
    }

    fun deleteDownload(id: String) {
        viewModelScope.launch {
            repository.deleteDownload(id, deleteFile = false)
        }
    }

    /** Muestra el diálogo de confirmación antes de borrar. */
    fun requestDeleteDownload(download: DownloadEntity) {
        _uiState.update { it.copy(pendingDelete = download) }
    }

    /** Borra solo del historial, el archivo se queda en el teléfono. */
    fun confirmDeleteFromHistoryOnly() {
        val download = _uiState.value.pendingDelete ?: return
        _uiState.update { it.copy(pendingDelete = null) }
        viewModelScope.launch {
            repository.deleteDownload(download.id, deleteFile = false)
        }
    }

    /** Borra del historial y también elimina el archivo del teléfono. */
    fun confirmDeleteFromHistoryAndFile() {
        val download = _uiState.value.pendingDelete ?: return
        _uiState.update { it.copy(pendingDelete = null) }
        viewModelScope.launch {
            repository.deleteDownload(download.id, deleteFile = true)
        }
    }

    fun cancelDelete() {
        _uiState.update { it.copy(pendingDelete = null) }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repository.createPlaylist(name)
        }
    }

    fun deletePlaylist(id: String) {
        viewModelScope.launch {
            repository.deletePlaylist(id)
        }
    }

    fun playMedia(media: DownloadEntity) {
        _uiState.update { it.copy(activePlayingMedia = media) }
    }

    fun dismissPlayer() {
        _uiState.update { it.copy(activePlayingMedia = null) }
    }
}
