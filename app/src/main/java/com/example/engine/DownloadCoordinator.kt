package com.example.engine

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.data.local.DownloadEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.ExtractedMediaInfo
import com.example.data.model.MediaQualityOption
import com.example.data.preferences.SettingsRepository
import com.example.data.repository.DownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadCoordinator(
    private val context: Context,
    private val repository: DownloadRepository,
    private val settingsRepository: SettingsRepository,
    val extractorEngine: MediaExtractorEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadEngine = FastDownloadEngine(
        context = context,
        httpClient = extractorEngine.httpClient,
        repository = repository
    )

    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _activeNotifications = MutableStateFlow<Map<String, DownloadEntity>>(emptyMap())
    val activeNotifications: StateFlow<Map<String, DownloadEntity>> = _activeNotifications.asStateFlow()

    suspend fun enqueueDownload(
        mediaInfo: ExtractedMediaInfo,
        option: MediaQualityOption
    ): EnqueueOutcome {
        val settings = settingsRepository.settingsFlow.first()
        if (settings.wifiOnly && !isOnWifiOrUnmetered()) {
            return EnqueueOutcome.BlockedByWifiOnly
        }

        val id = UUID.randomUUID().toString()
        val ext = if (option.outputFormat.name == "AUDIO_MP3") "m4a" else "mp4"
        val entity = DownloadEntity(
            id = id,
            title = mediaInfo.title,
            sourceUrl = mediaInfo.sourceUrl,
            streamUrl = option.streamUrl,
            platformName = mediaInfo.platformName,
            thumbnailUrl = mediaInfo.thumbnailUrl,
            format = option.outputFormat.name,
            qualityLabel = option.resolutionLabel,
            mimeType = option.mimeType,
            fileName = "${mediaInfo.title.take(40)}.$ext",
            localUri = null,
            localFilePath = null,
            totalBytes = option.fileSizeBytes,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            activeThreads = settings.turboThreads,
            status = DownloadStatus.QUEUED.name,
            errorMessage = null,
            durationSeconds = mediaInfo.durationSeconds,
            isHls = option.isHls,
            targetBitrateKbps = option.bitrateKbps,
            createdAt = System.currentTimeMillis(),
            completedAt = null,
            separateAudioUrl = option.separateAudioUrl
        )

        repository.upsert(entity)
        launchDownloadJob(entity, settings.turboThreads)
        return EnqueueOutcome.Started(id)
    }

    fun resumeOrRetry(id: String) {
        scope.launch {
            val entity = repository.getById(id) ?: return@launch
            if (activeJobs.containsKey(id)) return@launch
            val settings = settingsRepository.settingsFlow.first()
            if (settings.wifiOnly && !isOnWifiOrUnmetered()) {
                repository.markStatus(id, DownloadStatus.PAUSED.name, "Waiting for Wi-Fi")
                return@launch
            }
            launchDownloadJob(entity, settings.turboThreads)
        }
    }

    fun pauseDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        scope.launch {
            repository.markStatus(id, DownloadStatus.PAUSED.name, null)
            removeFromNotificationMap(id)
        }
    }

    fun cancelDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        scope.launch {
            repository.markStatus(id, DownloadStatus.CANCELED.name, null)
            File(context.cacheDir, "dl_work/$id").deleteRecursively()
            removeFromNotificationMap(id)
        }
    }

    fun deleteDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        scope.launch {
            repository.deleteById(id)
            File(context.cacheDir, "dl_work/$id").deleteRecursively()
            removeFromNotificationMap(id)
        }
    }

    private val activePermitsLock = kotlinx.coroutines.sync.Mutex()
    private val queuedOrder = ArrayDeque<String>()

    private fun launchDownloadJob(entity: DownloadEntity, turboThreads: Int) {
        ensureForegroundServiceStarted()
        val job = scope.launch {
            try {
                val maxConc = settingsRepository.settingsFlow.first().maxConcurrentDownloads.coerceIn(1, 4)
                // Wait briefly if already at max concurrent downloads
                while (activeJobs.count { it.key != entity.id && it.value.isActive } >= maxConc) {
                    kotlinx.coroutines.delay(500L)
                }
                _activeNotifications.value = _activeNotifications.value + (entity.id to entity)
                downloadEngine.download(
                    item = entity,
                    turboThreads = turboThreads,
                    onProgressNotification = { updated ->
                        _activeNotifications.value = _activeNotifications.value + (updated.id to updated)
                    }
                )
            } catch (_: CancellationException) {
                // Handled by pause/cancel
            } finally {
                activeJobs.remove(entity.id)
                removeFromNotificationMap(entity.id)
            }
        }
        activeJobs[entity.id] = job
    }

    private fun removeFromNotificationMap(id: String) {
        val updated = _activeNotifications.value - id
        _activeNotifications.value = updated
        if (updated.isEmpty()) {
            stopForegroundServiceIfIdle()
        }
    }

    private fun ensureForegroundServiceStarted() {
        val intent = Intent(context, DownloadForegroundService::class.java)
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private fun stopForegroundServiceIfIdle() {
        val intent = Intent(context, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_STOP_IF_IDLE
        }
        runCatching {
            context.startService(intent)
        }
    }

    private fun isOnWifiOrUnmetered(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }

    sealed class EnqueueOutcome {
        data class Started(val id: String) : EnqueueOutcome()
        data object BlockedByWifiOnly : EnqueueOutcome()
    }
}
