package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.MediaOutputFormat
import com.example.data.preferences.PreferredAudioBitrate
import com.example.data.preferences.PreferredVideoQuality
import com.example.data.preferences.StudioBackdropStyle
import com.example.data.preferences.UserSettings
import com.example.engine.FormatUtils
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.SpaceGroteskFontFamily

@Composable
fun SettingsScreen(
    settings: UserSettings,
    completedCount: Int,
    totalDownloadedBytes: Long,
    onUpdateThreads: (Int) -> Unit,
    onUpdateMaxConcurrent: (Int) -> Unit,
    onUpdateDefaultFormat: (MediaOutputFormat) -> Unit,
    onUpdatePreferredVideoQuality: (PreferredVideoQuality) -> Unit,
    onUpdatePreferredAudioBitrate: (PreferredAudioBitrate) -> Unit,
    onUpdateBackdropStyle: (StudioBackdropStyle) -> Unit,
    onUpdateDesktopUa: (Boolean) -> Unit,
    onUpdateWifiOnly: (Boolean) -> Unit,
    onUpdateDarkMode: (Boolean) -> Unit,
    onUpdateLanguage: (AppLanguage) -> Unit,
    onUpdateAutoClipboard: (Boolean) -> Unit,
    onClearCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = strings.settingsTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            // Turbo Speed & Concurrency Section
            SettingsSectionCard(title = strings.turboEngineSection) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.parallelThreadsLabel, style = MaterialTheme.typography.titleSmall)
                            Text(
                                strings.parallelThreadsDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        listOf(4, 8, 16).forEach { count ->
                            SelectablePillBox(
                                text = "${count}x",
                                selected = settings.turboThreads == count,
                                accentColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("threads_$count"),
                                onClick = { onUpdateThreads(count) }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(strings.maxConcurrentLabel, style = MaterialTheme.typography.titleSmall)
                            Text(
                                strings.maxConcurrentDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        listOf(1, 2, 3, 4).forEach { count ->
                            SelectablePillBox(
                                text = "$count",
                                selected = settings.maxConcurrentDownloads == count,
                                accentColor = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("concurrent_$count"),
                                onClick = { onUpdateMaxConcurrent(count) }
                            )
                        }
                    }
                }

                SettingsSwitchRow(
                    icon = Icons.Rounded.Wifi,
                    title = strings.wifiOnlyLabel,
                    subtitle = strings.wifiOnlyDesc,
                    checked = settings.wifiOnly,
                    testTag = "switch_wifi_only",
                    onCheckedChange = onUpdateWifiOnly
                )

                SettingsSwitchRow(
                    icon = Icons.Rounded.ContentPaste,
                    title = strings.clipboardAutoLabel,
                    subtitle = strings.clipboardAutoDesc,
                    checked = settings.autoDetectClipboard,
                    testTag = "switch_auto_clipboard",
                    onCheckedChange = onUpdateAutoClipboard
                )
            }

            // High Quality & Extraction Section
            SettingsSectionCard(title = strings.qualityDefaultsSection) {
                Text(strings.defaultFormatLabel, style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FormatChoiceChip(
                        label = strings.formatVideo,
                        icon = Icons.Rounded.Videocam,
                        selected = settings.defaultFormat == MediaOutputFormat.VIDEO_MP4,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("default_format_video"),
                        onClick = { onUpdateDefaultFormat(MediaOutputFormat.VIDEO_MP4) }
                    )
                    FormatChoiceChip(
                        label = strings.formatAudioMp3,
                        icon = Icons.Rounded.MusicNote,
                        selected = settings.defaultFormat == MediaOutputFormat.AUDIO_MP3,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("default_format_audio"),
                        onClick = { onUpdateDefaultFormat(MediaOutputFormat.AUDIO_MP3) }
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HighQuality,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(strings.preferredVideoQualityLabel, style = MaterialTheme.typography.titleSmall)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            PreferredVideoQuality.BEST_4K,
                            PreferredVideoQuality.QHD_2K,
                            PreferredVideoQuality.FHD_1080
                        ).forEach { q ->
                            val label = if (settings.language == AppLanguage.AR) q.labelAr else q.labelEn
                            SelectablePillBox(
                                text = label,
                                selected = settings.preferredVideoQuality == q,
                                accentColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pref_video_${q.name}"),
                                onClick = { onUpdatePreferredVideoQuality(q) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(PreferredVideoQuality.HD_720, PreferredVideoQuality.SD_480).forEach { q ->
                            val label = if (settings.language == AppLanguage.AR) q.labelAr else q.labelEn
                            SelectablePillBox(
                                text = label,
                                selected = settings.preferredVideoQuality == q,
                                accentColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pref_video_${q.name}"),
                                onClick = { onUpdatePreferredVideoQuality(q) }
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Text(strings.preferredAudioBitrateLabel, style = MaterialTheme.typography.titleSmall)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PreferredAudioBitrate.entries.forEach { bitrate ->
                        SelectablePillBox(
                            text = bitrate.label,
                            selected = settings.preferredAudioBitrate == bitrate,
                            accentColor = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pref_audio_${bitrate.kbps}"),
                            onClick = { onUpdatePreferredAudioBitrate(bitrate) }
                        )
                    }
                }

                SettingsSwitchRow(
                    icon = Icons.Rounded.Computer,
                    title = strings.desktopUaLabel,
                    subtitle = strings.desktopUaDesc,
                    checked = settings.useDesktopUserAgent,
                    testTag = "switch_desktop_ua",
                    onCheckedChange = onUpdateDesktopUa
                )
            }

            // Appearance & Backdrop Section
            SettingsSectionCard(title = strings.appearanceSection) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(strings.backdropStyleLabel, style = MaterialTheme.typography.titleSmall)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Triple(StudioBackdropStyle.AURORA_MIDNIGHT, strings.styleAurora, Color(0xFF00E5FF)),
                        Triple(StudioBackdropStyle.CYBER_EMERALD, strings.styleEmerald, Color(0xFF10B981)),
                        Triple(StudioBackdropStyle.ROYAL_VIOLET, strings.styleViolet, Color(0xFFA78BFA))
                    ).forEach { (style, label, color) ->
                        SelectablePillBox(
                            text = label,
                            selected = settings.backdropStyle == style,
                            accentColor = color,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("backdrop_${style.name}"),
                            onClick = { onUpdateBackdropStyle(style) }
                        )
                    }
                }

                SettingsSwitchRow(
                    icon = Icons.Rounded.DarkMode,
                    title = strings.darkModeLabel,
                    subtitle = null,
                    checked = settings.darkMode,
                    testTag = "switch_dark_mode",
                    onCheckedChange = onUpdateDarkMode
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(strings.languageLabel, style = MaterialTheme.typography.titleSmall)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(
                        AppLanguage.AR to strings.arabicOption,
                        AppLanguage.EN to strings.englishOption
                    ).forEach { (lang, label) ->
                        SelectablePillBox(
                            text = label,
                            selected = settings.language == lang,
                            accentColor = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("lang_${lang.code}"),
                            onClick = { onUpdateLanguage(lang) }
                        )
                    }
                }
            }

            // Storage & Independence
            SettingsSectionCard(title = strings.storageSection) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.standaloneAppBadge,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.totalDownloadedLabel, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "$completedCount • ${FormatUtils.formatBytes(totalDownloadedBytes)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = SpaceGroteskFontFamily,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedButton(
                    onClick = onClearCompleted,
                    enabled = completedCount > 0,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("clear_completed_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = strings.clearCompletedBtn
                    )
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    Text(strings.clearCompletedBtn)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SelectablePillBox(
    text: String,
    selected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) accentColor.copy(alpha = 0.2f)
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun FormatChoiceChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.padding(horizontal = 3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}
