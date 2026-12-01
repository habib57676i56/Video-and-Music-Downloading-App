package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.DownloadEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaOutputFormat
import com.example.engine.FormatUtils
import com.example.ui.components.LiquidGlassPillChip
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import java.io.File

private enum class LibraryFilter {
    ALL, ACTIVE, VIDEO, AUDIO
}

@Composable
fun DownloadsScreen(
    downloads: List<DownloadEntity>,
    onPause: (String) -> Unit,
    onResumeOrRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onPlay: (DownloadEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var selectedFilter by remember { mutableStateOf(LibraryFilter.ALL) }

    val filtered = remember(downloads, selectedFilter) {
        when (selectedFilter) {
            LibraryFilter.ALL -> downloads
            LibraryFilter.ACTIVE -> downloads.filter {
                it.downloadStatus.isActive || it.downloadStatus == DownloadStatus.PAUSED
            }
            LibraryFilter.VIDEO -> downloads.filter { it.outputFormat == MediaOutputFormat.VIDEO_MP4 }
            LibraryFilter.AUDIO -> downloads.filter { it.outputFormat == MediaOutputFormat.AUDIO_MP3 }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
        ) {
            Text(
                text = strings.downloadsTitle,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    LiquidGlassPillChip(
                        label = strings.filterAll,
                        selected = selectedFilter == LibraryFilter.ALL,
                        tag = "filter_all",
                        onClick = { selectedFilter = LibraryFilter.ALL }
                    )
                }
                item {
                    LiquidGlassPillChip(
                        label = strings.filterActive,
                        selected = selectedFilter == LibraryFilter.ACTIVE,
                        tag = "filter_active",
                        onClick = { selectedFilter = LibraryFilter.ACTIVE }
                    )
                }
                item {
                    LiquidGlassPillChip(
                        label = strings.filterVideo,
                        selected = selectedFilter == LibraryFilter.VIDEO,
                        tag = "filter_video",
                        onClick = { selectedFilter = LibraryFilter.VIDEO }
                    )
                }
                item {
                    LiquidGlassPillChip(
                        label = strings.filterAudio,
                        selected = selectedFilter == LibraryFilter.AUDIO,
                        tag = "filter_audio",
                        onClick = { selectedFilter = LibraryFilter.AUDIO }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_empty_vault),
                                contentDescription = strings.emptyDownloadsTitle,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(152.dp)
                                    .clip(RoundedCornerShape(26.dp))
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            Text(
                                text = strings.emptyDownloadsTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = strings.emptyDownloadsSubtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filtered, key = { it.id }) { item ->
                        DownloadItemCard(
                            entity = item,
                            onPause = { onPause(item.id) },
                            onResumeOrRetry = { onResumeOrRetry(item.id) },
                            onCancel = { onCancel(item.id) },
                            onDelete = { onDelete(item.id) },
                            onPlay = { onPlay(item) },
                            onShare = {
                                val shareUri = when {
                                    !item.localUri.isNullOrBlank() -> Uri.parse(item.localUri)
                                    !item.localFilePath.isNullOrBlank() -> {
                                        val file = File(item.localFilePath)
                                        FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file
                                        )
                                    }
                                    else -> null
                                }
                                if (shareUri != null) {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = item.mimeType
                                        putExtra(Intent.EXTRA_STREAM, shareUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, item.title))
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    entity: DownloadEntity,
    onPause: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
    onShare: () -> Unit
) {
    val strings = LocalAppStrings.current
    val status = entity.downloadStatus
    val isAudio = entity.outputFormat == MediaOutputFormat.AUDIO_MP3
    val accent = if (isAudio) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    var quickHighlight by remember(entity.id) { mutableStateOf(false) }

    val statusText = when (status) {
        DownloadStatus.QUEUED -> strings.statusQueued
        DownloadStatus.ANALYZING -> strings.statusAnalyzing
        DownloadStatus.DOWNLOADING -> strings.statusDownloading
        DownloadStatus.CONVERTING_AUDIO -> strings.statusExtractingAudio
        DownloadStatus.PAUSED -> strings.statusPaused
        DownloadStatus.COMPLETED -> strings.statusCompleted
        DownloadStatus.FAILED -> strings.statusFailed
        DownloadStatus.CANCELED -> strings.statusCanceled
    }

    LiquidGlassSurface(
        shape = RoundedCornerShape(22.dp),
        accentColor = accent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        enableLiquidDrag = true,
        onClick = if (status == DownloadStatus.COMPLETED) onPlay else null,
        onLongPress = { quickHighlight = !quickHighlight },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("download_card_${entity.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!entity.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = entity.thumbnailUrl,
                            contentDescription = entity.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isAudio) Icons.Rounded.MusicNote else Icons.Rounded.Videocam,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entity.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = accent.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (isAudio) "MP3/AAC • ${entity.qualityLabel}" else "MP4 • ${entity.qualityLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = SpaceGroteskFontFamily,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = entity.platformName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Progress & Live Metrics for active or paused downloads
            if (status.isActive || status == DownloadStatus.PAUSED) {
                if (entity.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { entity.progressFraction },
                        color = accent,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                } else {
                    LinearProgressIndicator(
                        color = accent,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (status == DownloadStatus.DOWNLOADING && entity.activeThreads > 1) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "${entity.activeThreads}x",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = SpaceGroteskFontFamily,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        val sizePart = if (entity.totalBytes > 0L) {
                            "${FormatUtils.formatBytes(entity.downloadedBytes)} / ${FormatUtils.formatBytes(entity.totalBytes)}"
                        } else {
                            FormatUtils.formatBytes(entity.downloadedBytes)
                        }
                        Text(
                            text = sizePart,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (status == DownloadStatus.DOWNLOADING) {
                        val remaining = (entity.totalBytes - entity.downloadedBytes).coerceAtLeast(0L)
                        val eta = FormatUtils.formatEta(remaining, entity.speedBytesPerSec)
                        Text(
                            text = "${FormatUtils.formatSpeed(entity.speedBytesPerSec)} • $eta",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = SpaceGroteskFontFamily,
                            color = accent
                        )
                    } else {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (status == DownloadStatus.COMPLETED) {
                            "$statusText • ${FormatUtils.formatBytes(entity.totalBytes)}"
                        } else {
                            entity.errorMessage ?: statusText
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Action Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.ANALYZING -> {
                        IconButton(onClick = onPause, modifier = Modifier.testTag("pause_${entity.id}")) {
                            Icon(
                                Icons.Rounded.Pause,
                                contentDescription = strings.pauseAction,
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.testTag("cancel_${entity.id}")) {
                            Icon(
                                Icons.Rounded.Cancel,
                                contentDescription = strings.cancelAction,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        IconButton(
                            onClick = onResumeOrRetry,
                            modifier = Modifier.testTag("retry_${entity.id}")
                        ) {
                            Icon(
                                imageVector = if (status == DownloadStatus.PAUSED) Icons.Rounded.PlayArrow else Icons.Rounded.Refresh,
                                contentDescription = strings.resumeAction,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_${entity.id}")) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = strings.deleteAction,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DownloadStatus.COMPLETED -> {
                        IconButton(onClick = onPlay, modifier = Modifier.testTag("play_${entity.id}")) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = strings.playAction,
                                tint = accent
                            )
                        }
                        IconButton(onClick = onShare, modifier = Modifier.testTag("share_${entity.id}")) {
                            Icon(
                                Icons.Rounded.Share,
                                contentDescription = strings.shareAction,
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_${entity.id}")) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = strings.deleteAction,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DownloadStatus.CONVERTING_AUDIO -> {
                        Text(
                            text = strings.statusExtractingAudio,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            AnimatedVisibility(visible = quickHighlight && status == DownloadStatus.COMPLETED) {
                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${entity.qualityLabel} • ${FormatUtils.formatBytes(entity.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
