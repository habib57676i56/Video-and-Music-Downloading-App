package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaOutputFormat

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceUrl: String,
    val streamUrl: String,
    val platformName: String,
    val thumbnailUrl: String?,
    val format: String,
    val qualityLabel: String,
    val mimeType: String,
    val fileName: String,
    val localUri: String?,
    val localFilePath: String?,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val speedBytesPerSec: Long,
    val activeThreads: Int,
    val status: String,
    val errorMessage: String?,
    val durationSeconds: Long,
    val isHls: Boolean,
    val targetBitrateKbps: Int,
    val createdAt: Long,
    val completedAt: Long?,
    val separateAudioUrl: String? = null
) {
    val downloadStatus: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.QUEUED)

    val outputFormat: MediaOutputFormat
        get() = runCatching { MediaOutputFormat.valueOf(format) }.getOrDefault(MediaOutputFormat.VIDEO_MP4)

    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}
