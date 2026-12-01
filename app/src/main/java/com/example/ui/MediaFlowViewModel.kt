package com.example.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MediaFlowApplication
import com.example.data.local.DownloadEntity
import com.example.data.model.ExtractedMediaInfo
import com.example.data.model.MediaOutputFormat
import com.example.data.model.MediaQualityOption
import com.example.data.model.SniffedMediaStream
import com.example.data.model.UrlAnalysisResult
import com.example.data.preferences.PreferredAudioBitrate
import com.example.data.preferences.PreferredVideoQuality
import com.example.data.preferences.StudioBackdropStyle
import com.example.data.preferences.UserSettings
import com.example.engine.DownloadCoordinator
import com.example.engine.MediaExtractorEngine
import com.example.ui.i18n.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class HomeAnalysisUiState {
    data object Idle : HomeAnalysisUiState()
    data object Loading : HomeAnalysisUiState()
    data class Ready(val info: ExtractedMediaInfo) : HomeAnalysisUiState()
    data class NeedsBrowser(val url: String, val platformName: String) : HomeAnalysisUiState()
    data class Error(val errorCode: String) : HomeAnalysisUiState()
}

class MediaFlowViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MediaFlowApplication
    private val downloadRepo = app.downloadRepository
    private val settingsRepo = app.settingsRepository
    private val extractor = app.extractorEngine
    private val coordinator = app.downloadCoordinator

    val settings: StateFlow<UserSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    val downloads: StateFlow<List<DownloadEntity>> = downloadRepo.allDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _analysisState = MutableStateFlow<HomeAnalysisUiState>(HomeAnalysisUiState.Idle)
    val analysisState: StateFlow<HomeAnalysisUiState> = _analysisState.asStateFlow()

    private val _sheetMediaInfo = MutableStateFlow<ExtractedMediaInfo?>(null)
    val sheetMediaInfo: StateFlow<ExtractedMediaInfo?> = _sheetMediaInfo.asStateFlow()

    private val _selectedFormat = MutableStateFlow(MediaOutputFormat.VIDEO_MP4)
    val selectedFormat: StateFlow<MediaOutputFormat> = _selectedFormat.asStateFlow()

    private val _browserTargetUrl = MutableStateFlow<String?>(null)
    val browserTargetUrl: StateFlow<String?> = _browserTargetUrl.asStateFlow()

    private val _sniffedStreams = MutableStateFlow<List<SniffedMediaStream>>(emptyList())
    val sniffedStreams: StateFlow<List<SniffedMediaStream>> = _sniffedStreams.asStateFlow()

    private val _clipboardCandidate = MutableStateFlow<String?>(null)
    val clipboardCandidate: StateFlow<String?> = _clipboardCandidate.asStateFlow()

    private val _playerEntity = MutableStateFlow<DownloadEntity?>(null)
    val playerEntity: StateFlow<DownloadEntity?> = _playerEntity.asStateFlow()

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    private val _pendingNavRoute = MutableStateFlow<String?>(null)
    val pendingNavRoute: StateFlow<String?> = _pendingNavRoute.asStateFlow()

    private var lastHandledClipboardUrl: String? = null

    init {
        viewModelScope.launch {
            settings.collect { s ->
                if (_sheetMediaInfo.value == null) {
                    _selectedFormat.value = s.defaultFormat
                }
            }
        }
    }

    fun onUrlInputChange(newValue: String) {
        _urlInput.value = newValue
        if (_analysisState.value is HomeAnalysisUiState.Error) {
            _analysisState.value = HomeAnalysisUiState.Idle
        }
    }

    fun clearUrlInput() {
        _urlInput.value = ""
        _analysisState.value = HomeAnalysisUiState.Idle
    }

    fun pasteFromClipboard(context: Context): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val text = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        val extracted = MediaExtractorEngine.extractFirstUrl(text) ?: text.trim()
        if (extracted.isNotBlank()) {
            _urlInput.value = extracted
            _clipboardCandidate.value = null
            lastHandledClipboardUrl = extracted
        }
        return extracted.takeIf { it.isNotBlank() }
    }

    fun checkClipboardForLinks(context: Context) {
        if (!settings.value.autoDetectClipboard) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = cm.primaryClip ?: return
        if (clip.itemCount <= 0) return
        val text = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        val url = MediaExtractorEngine.extractFirstUrl(text) ?: return
        if (url != lastHandledClipboardUrl && url != _urlInput.value.trim()) {
            _clipboardCandidate.value = url
        }
    }

    fun acceptClipboardCandidate() {
        val url = _clipboardCandidate.value ?: return
        lastHandledClipboardUrl = url
        _clipboardCandidate.value = null
        _urlInput.value = url
        analyzeUrl(url)
    }

    fun dismissClipboardCandidate() {
        lastHandledClipboardUrl = _clipboardCandidate.value
        _clipboardCandidate.value = null
    }

    fun handleIncomingSharedText(sharedText: String) {
        val url = MediaExtractorEngine.extractFirstUrl(sharedText) ?: return
        _urlInput.value = url
        _pendingNavRoute.value = "home"
        analyzeUrl(url)
    }

    fun consumePendingNavRoute() {
        _pendingNavRoute.value = null
    }

    fun analyzeCurrentUrl() {
        analyzeUrl(_urlInput.value)
    }

    fun analyzeUrl(rawUrl: String) {
        viewModelScope.launch {
            _analysisState.value = HomeAnalysisUiState.Loading
            when (val result = extractor.analyzeUrl(rawUrl, useDesktopUa = settings.value.useDesktopUserAgent)) {
                is UrlAnalysisResult.Success -> {
                    _analysisState.value = HomeAnalysisUiState.Ready(result.info)
                    _selectedFormat.value = when {
                        result.info.videoOptions.isEmpty() && result.info.audioOptions.isNotEmpty() ->
                            MediaOutputFormat.AUDIO_MP3
                        else -> settings.value.defaultFormat
                    }
                    _sheetMediaInfo.value = result.info
                }
                is UrlAnalysisResult.NeedsBrowserSniffing -> {
                    _analysisState.value = HomeAnalysisUiState.NeedsBrowser(result.url, result.platformName)
                }
                is UrlAnalysisResult.Error -> {
                    _analysisState.value = HomeAnalysisUiState.Error(result.message)
                }
            }
        }
    }

    fun openInSmartBrowser(url: String) {
        _browserTargetUrl.value = url
        _pendingNavRoute.value = "browser"
    }

    fun clearBrowserTargetUrl() {
        _browserTargetUrl.value = null
    }

    fun onStreamSniffed(stream: SniffedMediaStream) {
        val current = _sniffedStreams.value
        if (current.any { it.streamUrl == stream.streamUrl }) return
        _sniffedStreams.value = (listOf(stream) + current).take(25)
    }

    fun clearSniffedStreams() {
        _sniffedStreams.value = emptyList()
    }

    fun openQualityPickerForSniffedStream(stream: SniffedMediaStream) {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) {
                extractor.buildInfoFromDirectStream(
                    sourceUrl = stream.pageUrl,
                    streamUrl = stream.streamUrl,
                    mimeType = stream.mimeType,
                    contentLength = stream.estimatedSizeBytes,
                    platform = MediaExtractorEngine.detectPlatformName(stream.pageUrl),
                    explicitTitle = stream.title
                )
            }
            _selectedFormat.value = if (stream.isAudioOnly) {
                MediaOutputFormat.AUDIO_MP3
            } else {
                settings.value.defaultFormat
            }
            _sheetMediaInfo.value = info
        }
    }

    fun dismissQualitySheet() {
        _sheetMediaInfo.value = null
    }

    fun selectFormat(format: MediaOutputFormat) {
        _selectedFormat.value = format
    }

    fun startDownload(mediaInfo: ExtractedMediaInfo, option: MediaQualityOption) {
        viewModelScope.launch {
            when (coordinator.enqueueDownload(mediaInfo, option)) {
                is DownloadCoordinator.EnqueueOutcome.Started -> {
                    _sheetMediaInfo.value = null
                    _uiMessage.value = "STARTED"
                }
                DownloadCoordinator.EnqueueOutcome.BlockedByWifiOnly -> {
                    _uiMessage.value = "WIFI_BLOCKED"
                }
            }
        }
    }

    fun pauseDownload(id: String) = coordinator.pauseDownload(id)
    fun resumeOrRetryDownload(id: String) = coordinator.resumeOrRetry(id)
    fun cancelDownload(id: String) = coordinator.cancelDownload(id)
    fun deleteDownload(id: String) = coordinator.deleteDownload(id)

    fun clearCompletedHistory() {
        viewModelScope.launch {
            downloadRepo.clearTerminal()
            _uiMessage.value = "CLEARED"
        }
    }

    fun openPlayer(entity: DownloadEntity) {
        _playerEntity.value = entity
    }

    fun closePlayer() {
        _playerEntity.value = null
    }

    fun consumeUiMessage() {
        _uiMessage.value = null
    }

    fun updateTurboThreads(threads: Int) {
        viewModelScope.launch { settingsRepo.setTurboThreads(threads) }
    }

    fun updateMaxConcurrent(count: Int) {
        viewModelScope.launch { settingsRepo.setMaxConcurrent(count) }
    }

    fun updateDefaultFormat(format: MediaOutputFormat) {
        viewModelScope.launch { settingsRepo.setDefaultFormat(format) }
    }

    fun updatePreferredVideoQuality(quality: PreferredVideoQuality) {
        viewModelScope.launch { settingsRepo.setPreferredVideoQuality(quality) }
    }

    fun updatePreferredAudioBitrate(bitrate: PreferredAudioBitrate) {
        viewModelScope.launch { settingsRepo.setPreferredAudioBitrate(bitrate) }
    }

    fun updateBackdropStyle(style: StudioBackdropStyle) {
        viewModelScope.launch { settingsRepo.setBackdropStyle(style) }
    }

    fun updateUseDesktopUserAgent(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setUseDesktopUserAgent(enabled) }
    }

    fun updateWifiOnly(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setWifiOnly(enabled) }
    }

    fun updateDarkMode(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setDarkMode(enabled) }
    }

    fun updateLanguage(language: AppLanguage) {
        viewModelScope.launch { settingsRepo.setLanguage(language) }
    }

    fun updateAutoClipboard(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoDetectClipboard(enabled) }
    }
}
