package com.example.data.model

enum class MediaOutputFormat {
    VIDEO_MP4,
    AUDIO_MP3
}

enum class DownloadStatus {
    QUEUED,
    ANALYZING,
    DOWNLOADING,
    CONVERTING_AUDIO,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELED

    val isActive: Boolean
        get() = this == QUEUED || this == ANALYZING || this == DOWNLOADING || this == CONVERTING_AUDIO
}

data class MediaQualityOption(
    val id: String,
    val label: String,
    val streamUrl: String,
    val mimeType: String,
    val resolutionLabel: String,
    val bitrateKbps: Int = 0,
    val fileSizeBytes: Long = -1L,
    val isHls: Boolean = false,
    val isAudioOnly: Boolean = false,
    val outputFormat: MediaOutputFormat = MediaOutputFormat.VIDEO_MP4,
    val badge: String = "",
    val separateAudioUrl: String? = null
)

data class ExtractedMediaInfo(
    val sourceUrl: String,
    val title: String,
    val authorOrSite: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val platformName: String,
    val videoOptions: List<MediaQualityOption>,
    val audioOptions: List<MediaQualityOption>,
    val requiresWebViewSniffing: Boolean = false
)

sealed class UrlAnalysisResult {
    data class Success(val info: ExtractedMediaInfo) : UrlAnalysisResult()
    data class NeedsBrowserSniffing(val url: String, val platformName: String) : UrlAnalysisResult()
    data class Error(val message: String) : UrlAnalysisResult()
}

data class SniffedMediaStream(
    val streamUrl: String,
    val pageUrl: String,
    val title: String,
    val mimeType: String,
    val isHls: Boolean,
    val isAudioOnly: Boolean,
    val estimatedSizeBytes: Long = -1L,
    val detectedAt: Long = System.currentTimeMillis()
)
