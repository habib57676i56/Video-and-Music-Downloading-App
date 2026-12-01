package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import coil.compose.AsyncImage
import com.example.data.model.ExtractedMediaInfo
import com.example.data.model.MediaOutputFormat
import com.example.data.model.MediaQualityOption
import com.example.engine.FormatUtils
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.SpaceGroteskFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySelectionSheet(
    mediaInfo: ExtractedMediaInfo,
    selectedFormat: MediaOutputFormat,
    turboThreads: Int,
    onSelectFormat: (MediaOutputFormat) -> Unit,
    onDownloadOption: (MediaQualityOption) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        QualitySelectionContent(
            mediaInfo = mediaInfo,
            selectedFormat = selectedFormat,
            turboThreads = turboThreads,
            onSelectFormat = onSelectFormat,
            onDownloadOption = onDownloadOption
        )
    }
}

@Composable
fun QualitySelectionContent(
    mediaInfo: ExtractedMediaInfo,
    selectedFormat: MediaOutputFormat,
    turboThreads: Int,
    onSelectFormat: (MediaOutputFormat) -> Unit,
    onDownloadOption: (MediaQualityOption) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    var showAllFormats by remember(mediaInfo.sourceUrl) { mutableStateOf(false) }

    val defaultOption = remember(mediaInfo, selectedFormat) {
        if (selectedFormat == MediaOutputFormat.AUDIO_MP3 && mediaInfo.audioOptions.isNotEmpty()) {
            mediaInfo.audioOptions.first()
        } else {
            mediaInfo.videoOptions.firstOrNull() ?: mediaInfo.audioOptions.firstOrNull()
        }
    }
    var pickedOption by remember(mediaInfo.sourceUrl) { mutableStateOf(defaultOption) }

    LaunchedEffect(selectedFormat, mediaInfo.sourceUrl) {
        if (pickedOption == null || pickedOption?.outputFormat != selectedFormat) {
            pickedOption = if (selectedFormat == MediaOutputFormat.AUDIO_MP3) {
                mediaInfo.audioOptions.firstOrNull() ?: mediaInfo.videoOptions.firstOrNull()
            } else {
                mediaInfo.videoOptions.firstOrNull() ?: mediaInfo.audioOptions.firstOrNull()
            }
        }
    }

    val compactAudio = remember(mediaInfo.audioOptions) {
        val list = mediaInfo.audioOptions
        if (list.size <= 2) list else listOf(list.last(), list.first())
    }
    val compactVideo = remember(mediaInfo.videoOptions) {
        val list = mediaInfo.videoOptions
        if (list.size <= 3) list else {
            val fast = list.lastOrNull()
            val mid = list.firstOrNull { it.resolutionLabel.contains("720") }
            val top = list.firstOrNull()
            listOfNotNull(fast, mid, top).distinctBy { it.id }
        }
    }

    val displayedAudio = if (showAllFormats) mediaInfo.audioOptions else compactAudio
    val displayedVideo = if (showAllFormats) mediaInfo.videoOptions else compactVideo
    val hasMoreFormats = (mediaInfo.audioOptions.size > compactAudio.size) ||
        (mediaInfo.videoOptions.size > compactVideo.size)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 22.dp)
    ) {
        // Media Preview Header (Thumbnail + Title + Platform + 16x Turbo Badge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (!mediaInfo.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = mediaInfo.thumbnailUrl,
                        contentDescription = mediaInfo.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = mediaInfo.platformName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "${turboThreads}x ${strings.threadsBadge}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = mediaInfo.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = strings.downloadVideoAsTitle,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Unified Scrollable Music + Video Options (like Snaptube's instant sheet, wrapped in Liquid Glass)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (displayedAudio.isNotEmpty()) {
                Text(
                    text = strings.musicSectionHeader,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 2.dp, bottom = 2.dp)
                        .testTag("format_audio_tab")
                )

                displayedAudio.forEachIndexed { idx, option ->
                    val friendlyTitle = when {
                        showAllFormats -> "${option.resolutionLabel} • ${option.badge}"
                        idx == 0 && displayedAudio.size > 1 -> "${strings.fastLabel} (${option.resolutionLabel})"
                        else -> "${strings.classicMp3Label} (${option.resolutionLabel})"
                    }
                    SnaptubeStyleOptionRow(
                        title = friendlyTitle,
                        sizeBytes = option.fileSizeBytes,
                        unknownSizeText = strings.unknownSize,
                        selected = pickedOption?.id == option.id,
                        isAudio = true,
                        accent = MaterialTheme.colorScheme.tertiary,
                        testTag = "quality_option_audio_${option.resolutionLabel}",
                        onClick = {
                            pickedOption = option
                            onSelectFormat(MediaOutputFormat.AUDIO_MP3)
                        }
                    )
                }
            }

            if (displayedVideo.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = strings.videoSectionHeader,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 2.dp, bottom = 2.dp)
                        .testTag("format_video_tab")
                )

                displayedVideo.forEach { option ->
                    val friendlyTitle = when {
                        option.resolutionLabel.contains("360") -> "${strings.fastLabel} (360p)"
                        option.resolutionLabel.contains("720") -> "${strings.highQualityLabel} (720p)"
                        else -> option.resolutionLabel
                    }
                    SnaptubeStyleOptionRow(
                        title = friendlyTitle,
                        sizeBytes = option.fileSizeBytes,
                        unknownSizeText = strings.unknownSize,
                        selected = pickedOption?.id == option.id,
                        isAudio = false,
                        accent = MaterialTheme.colorScheme.primary,
                        testTag = "quality_option_${option.resolutionLabel}",
                        onClick = {
                            pickedOption = option
                            onSelectFormat(MediaOutputFormat.VIDEO_MP4)
                        }
                    )
                }
            }

            AnimatedVisibility(visible = hasMoreFormats) {
                Column {
                    Spacer(modifier = Modifier.height(2.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showAllFormats = !showAllFormats }
                            .padding(horizontal = 6.dp, vertical = 10.dp)
                            .testTag("toggle_more_formats"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (showAllFormats) strings.showLessFormatsBtn else strings.moreFormatsBtn,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            imageVector = if (showAllFormats) {
                                Icons.Rounded.ExpandLess
                            } else {
                                Icons.AutoMirrored.Rounded.KeyboardArrowRight
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val activeSelection = pickedOption
        val activeAccent = if (activeSelection?.outputFormat == MediaOutputFormat.AUDIO_MP3) {
            MaterialTheme.colorScheme.tertiary
        } else {
            MaterialTheme.colorScheme.primary
        }

        // Primary Instant Download Button (No Ads, Zero Delay!)
        Button(
            onClick = {
                activeSelection?.let { onDownloadOption(it) }
            },
            enabled = activeSelection != null,
            shape = RoundedCornerShape(28.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("confirm_instant_download")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                activeAccent,
                                MaterialTheme.colorScheme.secondary
                            )
                        ),
                        RoundedCornerShape(28.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = strings.downloadNowBtn,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun SnaptubeStyleOptionRow(
    title: String,
    sizeBytes: Long,
    unknownSizeText: String,
    selected: Boolean,
    isAudio: Boolean,
    accent: Color,
    testTag: String,
    onClick: () -> Unit
) {
    val sizeText = if (sizeBytes > 0L) FormatUtils.formatBytes(sizeBytes) else unknownSizeText
    val bgTint by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        label = "opt_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.14f),
        label = "opt_border"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(16.dp))
            .background(bgTint)
            .border(width = if (selected) 1.4.dp else 1.dp, color = borderColor, shape = RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (isAudio) Icons.Rounded.MusicNote else Icons.Rounded.Videocam,
            contentDescription = null,
            tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )

        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Text(
            text = sizeText,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = SpaceGroteskFontFamily,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Radio selection circle (like iOS/Snaptube selector)
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (selected) accent else Color.Transparent)
                .border(
                    width = 1.8.dp,
                    color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
