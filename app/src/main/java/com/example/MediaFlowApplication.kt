package com.example

import android.app.Application
import com.example.data.local.MediaFlowDatabase
import com.example.data.preferences.SettingsRepository
import com.example.data.repository.DownloadRepository
import com.example.engine.DownloadCoordinator
import com.example.engine.MediaExtractorEngine

class MediaFlowApplication : Application() {
    val database: MediaFlowDatabase by lazy { MediaFlowDatabase.getInstance(this) }
    val downloadRepository: DownloadRepository by lazy { DownloadRepository(database.downloadDao()) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val extractorEngine: MediaExtractorEngine by lazy { MediaExtractorEngine() }
    val downloadCoordinator: DownloadCoordinator by lazy {
        DownloadCoordinator(
            context = this,
            repository = downloadRepository,
            settingsRepository = settingsRepository,
            extractorEngine = extractorEngine
        )
    }
}
