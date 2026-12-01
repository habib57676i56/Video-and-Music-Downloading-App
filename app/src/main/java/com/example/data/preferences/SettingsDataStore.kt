package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.MediaOutputFormat
import com.example.ui.i18n.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "mediaflow_settings")

enum class StudioBackdropStyle {
    AURORA_MIDNIGHT,
    CYBER_EMERALD,
    ROYAL_VIOLET
}

enum class PreferredVideoQuality(val labelAr: String, val labelEn: String, val targetHeight: Int) {
    BEST_4K("أعلى دقة (4K)", "Max Quality (4K)", 2160),
    QHD_2K("2K (1440p)", "2K (1440p)", 1440),
    FHD_1080("1080p Full HD", "1080p Full HD", 1080),
    HD_720("720p HD", "720p HD", 720),
    SD_480("480p SD", "480p SD", 480)
}

enum class PreferredAudioBitrate(val kbps: Int, val label: String) {
    STUDIO_320(320, "320 kbps"),
    HIGH_192(192, "192 kbps"),
    COMPACT_128(128, "128 kbps")
}

data class UserSettings(
    val turboThreads: Int = 8,
    val maxConcurrentDownloads: Int = 3,
    val defaultFormat: MediaOutputFormat = MediaOutputFormat.VIDEO_MP4,
    val preferredVideoQuality: PreferredVideoQuality = PreferredVideoQuality.BEST_4K,
    val preferredAudioBitrate: PreferredAudioBitrate = PreferredAudioBitrate.STUDIO_320,
    val backdropStyle: StudioBackdropStyle = StudioBackdropStyle.AURORA_MIDNIGHT,
    val useDesktopUserAgent: Boolean = false,
    val wifiOnly: Boolean = false,
    val darkMode: Boolean = true,
    val language: AppLanguage = AppLanguage.AR,
    val autoDetectClipboard: Boolean = true
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val TURBO_THREADS = intPreferencesKey("turbo_threads")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent")
        val DEFAULT_FORMAT = stringPreferencesKey("default_format")
        val PREFERRED_VIDEO_Q = stringPreferencesKey("preferred_video_q")
        val PREFERRED_AUDIO_KBPS = stringPreferencesKey("preferred_audio_kbps")
        val BACKDROP_STYLE = stringPreferencesKey("backdrop_style")
        val DESKTOP_UA = booleanPreferencesKey("desktop_ua")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val LANGUAGE = stringPreferencesKey("language_code")
        val AUTO_CLIPBOARD = booleanPreferencesKey("auto_clipboard")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        UserSettings(
            turboThreads = (prefs[Keys.TURBO_THREADS] ?: 8).coerceIn(2, 16),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 3).coerceIn(1, 4),
            defaultFormat = runCatching {
                MediaOutputFormat.valueOf(prefs[Keys.DEFAULT_FORMAT] ?: MediaOutputFormat.VIDEO_MP4.name)
            }.getOrDefault(MediaOutputFormat.VIDEO_MP4),
            preferredVideoQuality = runCatching {
                PreferredVideoQuality.valueOf(prefs[Keys.PREFERRED_VIDEO_Q] ?: PreferredVideoQuality.BEST_4K.name)
            }.getOrDefault(PreferredVideoQuality.BEST_4K),
            preferredAudioBitrate = runCatching {
                PreferredAudioBitrate.valueOf(prefs[Keys.PREFERRED_AUDIO_KBPS] ?: PreferredAudioBitrate.STUDIO_320.name)
            }.getOrDefault(PreferredAudioBitrate.STUDIO_320),
            backdropStyle = runCatching {
                StudioBackdropStyle.valueOf(prefs[Keys.BACKDROP_STYLE] ?: StudioBackdropStyle.AURORA_MIDNIGHT.name)
            }.getOrDefault(StudioBackdropStyle.AURORA_MIDNIGHT),
            useDesktopUserAgent = prefs[Keys.DESKTOP_UA] ?: false,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            darkMode = prefs[Keys.DARK_MODE] ?: true,
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE] ?: AppLanguage.AR.code),
            autoDetectClipboard = prefs[Keys.AUTO_CLIPBOARD] ?: true
        )
    }

    suspend fun setTurboThreads(threads: Int) {
        context.settingsDataStore.edit { it[Keys.TURBO_THREADS] = threads.coerceIn(2, 16) }
    }

    suspend fun setMaxConcurrent(count: Int) {
        context.settingsDataStore.edit { it[Keys.MAX_CONCURRENT] = count.coerceIn(1, 4) }
    }

    suspend fun setDefaultFormat(format: MediaOutputFormat) {
        context.settingsDataStore.edit { it[Keys.DEFAULT_FORMAT] = format.name }
    }

    suspend fun setPreferredVideoQuality(quality: PreferredVideoQuality) {
        context.settingsDataStore.edit { it[Keys.PREFERRED_VIDEO_Q] = quality.name }
    }

    suspend fun setPreferredAudioBitrate(bitrate: PreferredAudioBitrate) {
        context.settingsDataStore.edit { it[Keys.PREFERRED_AUDIO_KBPS] = bitrate.name }
    }

    suspend fun setBackdropStyle(style: StudioBackdropStyle) {
        context.settingsDataStore.edit { it[Keys.BACKDROP_STYLE] = style.name }
    }

    suspend fun setUseDesktopUserAgent(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DESKTOP_UA] = enabled }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DARK_MODE] = enabled }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setAutoDetectClipboard(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_CLIPBOARD] = enabled }
    }
}
