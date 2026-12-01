package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.local.DownloadEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaOutputFormat
import com.example.data.repository.DownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

class FastDownloadEngine(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val repository: DownloadRepository
) {

    data class ProbeInfo(
        val totalBytes: Long,
        val supportsRanges: Boolean,
        val contentType: String
    )

    suspend fun download(
        item: DownloadEntity,
        turboThreads: Int,
        onProgressNotification: (DownloadEntity) -> Unit
    ) = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "dl_work/${item.id}").apply { mkdirs() }
        val rawTempFile = File(workDir, "raw_payload.tmp")

        try {
            repository.updateProgress(
                id = item.id,
                downloadedBytes = item.downloadedBytes,
                totalBytes = item.totalBytes,
                speedBytesPerSec = 0L,
                status = DownloadStatus.DOWNLOADING.name,
                activeThreads = turboThreads
            )

            val isHls = item.isHls || item.streamUrl.lowercase().contains(".m3u8")

            if (isHls) {
                downloadHlsStream(item, workDir, rawTempFile, turboThreads, onProgressNotification)
            } else {
                val probe = probeStream(item.streamUrl)
                if (probe.supportsRanges && probe.totalBytes > 512 * 1024L && turboThreads > 1) {
                    downloadMultiChunk(
                        item = item,
                        totalBytes = probe.totalBytes,
                        threads = turboThreads,
                        workDir = workDir,
                        outputFile = rawTempFile,
                        onProgressNotification = onProgressNotification
                    )
                } else {
                    downloadSingleStream(
                        item = item,
                        knownLength = probe.totalBytes,
                        outputFile = rawTempFile,
                        onProgressNotification = onProgressNotification
                    )
                }
            }

            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Download canceled")
            }

            // Convert/extract audio if user requested AUDIO_MP3 from a video stream
            var finalSourceFile = rawTempFile
            var finalMimeType = item.mimeType
            var finalExtension = inferExtension(item.outputFormat, item.streamUrl, finalMimeType)

            if (item.outputFormat == MediaOutputFormat.AUDIO_MP3 && !isAlreadyAudioFile(item.streamUrl, item.mimeType)) {
                repository.updateProgress(
                    id = item.id,
                    downloadedBytes = rawTempFile.length(),
                    totalBytes = rawTempFile.length(),
                    speedBytesPerSec = 0L,
                    status = DownloadStatus.CONVERTING_AUDIO.name,
                    activeThreads = 1
                )
                val extractedAudio = File(workDir, "extracted_audio.m4a")
                val extractedOk = AudioExtractor.extractAudioFromMediaFile(rawTempFile, extractedAudio)
                if (extractedOk) {
                    finalSourceFile = extractedAudio
                    finalMimeType = "audio/mp4"
                    finalExtension = "m4a"
                }
            } else if (item.outputFormat == MediaOutputFormat.AUDIO_MP3) {
                finalMimeType = if (finalExtension == "mp3") "audio/mpeg" else "audio/mp4"
            } else {
                finalMimeType = "video/mp4"
                finalExtension = "mp4"
            }

            val cleanBaseName = sanitizeFileName(item.title).ifBlank { "media_${System.currentTimeMillis()}" }
            val finalFileName = "$cleanBaseName.$finalExtension"
            val exported = exportToPublicMediaStore(
                sourceFile = finalSourceFile,
                fileName = finalFileName,
                mimeType = finalMimeType,
                isAudio = item.outputFormat == MediaOutputFormat.AUDIO_MP3
            )

            val finalSize = finalSourceFile.length().coerceAtLeast(1L)
            repository.markCompleted(
                id = item.id,
                localUri = exported.first?.toString(),
                localFilePath = exported.second,
                totalBytes = finalSize,
                mimeType = finalMimeType,
                fileName = finalFileName,
                completedAt = System.currentTimeMillis()
            )
            // Cleanup temp chunks
            workDir.deleteRecursively()
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            repository.markStatus(
                id = item.id,
                status = DownloadStatus.FAILED.name,
                errorMessage = ex.localizedMessage ?: "Download failed"
            )
        }
    }

    private fun probeStream(url: String): ProbeInfo {
        // First try a 1-byte Range GET, which reliably reveals Accept-Ranges & total length on CDNs
        val rangeReq = Request.Builder()
            .url(url)
            .header("User-Agent", MediaExtractorEngine.DESKTOP_UA)
            .header("Range", "bytes=0-0")
            .get()
            .build()

        runCatching {
            httpClient.newCall(rangeReq).execute().use { resp ->
                val contentType = resp.header("Content-Type").orEmpty().lowercase().substringBefore(";")
                if (resp.code == 206) {
                    val contentRange = resp.header("Content-Range").orEmpty()
                    val total = contentRange.substringAfter("/", "").toLongOrNull() ?: -1L
                    if (total > 0L) {
                        return ProbeInfo(totalBytes = total, supportsRanges = true, contentType = contentType)
                    }
                }
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val accepts = resp.header("Accept-Ranges").orEmpty().equals("bytes", ignoreCase = true)
                return ProbeInfo(totalBytes = len, supportsRanges = accepts && len > 0L, contentType = contentType)
            }
        }
        return ProbeInfo(totalBytes = -1L, supportsRanges = false, contentType = "")
    }

    private suspend fun downloadMultiChunk(
        item: DownloadEntity,
        totalBytes: Long,
        threads: Int,
        workDir: File,
        outputFile: File,
        onProgressNotification: (DownloadEntity) -> Unit
    ) = coroutineScope {
        val chunkCount = threads.coerceIn(2, 16)
        val chunkSize = totalBytes / chunkCount
        val totalDownloaded = AtomicLong(0L)
        val partFiles = Array(chunkCount) { idx -> File(workDir, "part_$idx.tmp") }

        // Pre-account already downloaded bytes for fast resume
        partFiles.forEach { part ->
            if (part.exists()) totalDownloaded.addAndGet(part.length())
        }

        // Progress & speed reporter coroutine
        val tickerJob = launch(Dispatchers.IO) {
            var lastBytes = totalDownloaded.get()
            var lastTime = System.currentTimeMillis()
            var emaSpeed = 0L
            while (isActive) {
                delay(350L)
                val currentBytes = totalDownloaded.get().coerceAtMost(totalBytes)
                val now = System.currentTimeMillis()
                val dtMs = (now - lastTime).coerceAtLeast(1L)
                val instantSpeed = ((currentBytes - lastBytes) * 1000L) / dtMs
                emaSpeed = if (emaSpeed == 0L) instantSpeed else ((emaSpeed * 6 + instantSpeed * 4) / 10)
                lastBytes = currentBytes
                lastTime = now

                repository.updateProgress(
                    id = item.id,
                    downloadedBytes = currentBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = emaSpeed.coerceAtLeast(0L),
                    status = DownloadStatus.DOWNLOADING.name,
                    activeThreads = chunkCount
                )
                onProgressNotification(
                    item.copy(
                        downloadedBytes = currentBytes,
                        totalBytes = totalBytes,
                        speedBytesPerSec = emaSpeed.coerceAtLeast(0L),
                        activeThreads = chunkCount,
                        status = DownloadStatus.DOWNLOADING.name
                    )
                )
            }
        }

        try {
            val chunkTasks = (0 until chunkCount).map { index ->
                async(Dispatchers.IO) {
                    val start = index * chunkSize
                    val end = if (index == chunkCount - 1) totalBytes - 1 else (start + chunkSize - 1)
                    val partFile = partFiles[index]
                    val existing = if (partFile.exists()) partFile.length() else 0L
                    val resumeStart = start + existing
                    if (resumeStart > end) return@async

                    val req = Request.Builder()
                        .url(item.streamUrl)
                        .header("User-Agent", MediaExtractorEngine.DESKTOP_UA)
                        .header("Range", "bytes=$resumeStart-$end")
                        .get()
                        .build()

                    httpClient.newCall(req).execute().use { response ->
                        if (!response.isSuccessful && response.code != 206) {
                            throw IllegalStateException("HTTP ${response.code} on chunk $index")
                        }
                        val bodyStream = response.body?.byteStream()
                            ?: throw IllegalStateException("Empty body on chunk $index")
                        FileOutputStream(partFile, existing > 0L).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (currentCoroutineContext().isActive) {
                                val read = bodyStream.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                                totalDownloaded.addAndGet(read.toLong())
                            }
                        }
                    }
                }
            }
            chunkTasks.awaitAll()
        } finally {
            tickerJob.cancel()
        }

        // Assemble parts sequentially into rawTempFile
        FileOutputStream(outputFile, false).use { out ->
            val buf = ByteArray(128 * 1024)
            partFiles.forEach { part ->
                if (part.exists()) {
                    FileInputStream(part).use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            out.write(buf, 0, r)
                        }
                    }
                    part.delete()
                }
            }
        }
    }

    private suspend fun downloadSingleStream(
        item: DownloadEntity,
        knownLength: Long,
        outputFile: File,
        onProgressNotification: (DownloadEntity) -> Unit
    ) {
        val existing = if (outputFile.exists()) outputFile.length() else 0L
        val reqBuilder = Request.Builder()
            .url(item.streamUrl)
            .header("User-Agent", MediaExtractorEngine.DESKTOP_UA)
        if (existing > 0L && knownLength > existing) {
            reqBuilder.header("Range", "bytes=$existing-")
        }

        httpClient.newCall(reqBuilder.get().build()).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            val append = response.code == 206 && existing > 0L
            val contentLength = response.body?.contentLength() ?: -1L
            val total = when {
                append && knownLength > 0L -> knownLength
                contentLength > 0L -> contentLength + if (append) existing else 0L
                knownLength > 0L -> knownLength
                else -> -1L
            }
            val input = response.body?.byteStream() ?: throw IllegalStateException("Empty stream")
            var downloaded = if (append) existing else 0L
            var lastBytes = downloaded
            var lastTime = System.currentTimeMillis()
            var emaSpeed = 0L

            FileOutputStream(outputFile, append).use { out ->
                val buf = ByteArray(64 * 1024)
                while (currentCoroutineContext().isActive) {
                    val read = input.read(buf)
                    if (read == -1) break
                    out.write(buf, 0, read)
                    downloaded += read

                    val now = System.currentTimeMillis()
                    if (now - lastTime >= 350L) {
                        val dt = (now - lastTime).coerceAtLeast(1L)
                        val instant = ((downloaded - lastBytes) * 1000L) / dt
                        emaSpeed = if (emaSpeed == 0L) instant else ((emaSpeed * 6 + instant * 4) / 10)
                        lastBytes = downloaded
                        lastTime = now

                        repository.updateProgress(
                            id = item.id,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            speedBytesPerSec = emaSpeed.coerceAtLeast(0L),
                            status = DownloadStatus.DOWNLOADING.name,
                            activeThreads = 1
                        )
                        onProgressNotification(
                            item.copy(
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                speedBytesPerSec = emaSpeed.coerceAtLeast(0L),
                                activeThreads = 1,
                                status = DownloadStatus.DOWNLOADING.name
                            )
                        )
                    }
                }
            }
        }
    }

    private suspend fun downloadHlsStream(
        item: DownloadEntity,
        workDir: File,
        outputFile: File,
        threads: Int,
        onProgressNotification: (DownloadEntity) -> Unit
    ) = coroutineScope {
        val playlistReq = Request.Builder()
            .url(item.streamUrl)
            .header("User-Agent", MediaExtractorEngine.DESKTOP_UA)
            .get()
            .build()
        val playlistBody = httpClient.newCall(playlistReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HLS HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }

        // If this points to a master playlist, pick the first/highest stream variant
        val mediaPlaylistUrl = if (playlistBody.contains("#EXT-X-STREAM-INF")) {
            val firstVariant = playlistBody.lines()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                ?.let { URL(URL(item.streamUrl), it).toString() }
                ?: item.streamUrl
            firstVariant
        } else {
            item.streamUrl
        }

        val mediaPlaylistText = if (mediaPlaylistUrl == item.streamUrl) {
            playlistBody
        } else {
            httpClient.newCall(
                Request.Builder().url(mediaPlaylistUrl).header("User-Agent", MediaExtractorEngine.DESKTOP_UA).get().build()
            ).execute().use { it.body?.string().orEmpty() }
        }

        val segmentUrls = mutableListOf<String>()
        mediaPlaylistText.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-MAP:")) {
                val initUri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                if (initUri != null) {
                    segmentUrls.add(URL(URL(mediaPlaylistUrl), initUri).toString())
                }
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                segmentUrls.add(URL(URL(mediaPlaylistUrl), line).toString())
            }
        }

        if (segmentUrls.isEmpty()) throw IllegalStateException("No HLS media segments found")

        val totalSegments = segmentUrls.size
        val semaphore = Semaphore(threads.coerceIn(2, 12))
        val downloadedBytes = AtomicLong(0L)
        val completedSegments = AtomicLong(0L)
        val segFiles = Array(totalSegments) { idx -> File(workDir, "seg_$idx.ts") }

        val tickerJob = launch(Dispatchers.IO) {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400L)
                val curBytes = downloadedBytes.get()
                val done = completedSegments.get()
                val now = System.currentTimeMillis()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val speed = ((curBytes - lastBytes) * 1000L) / dt
                lastBytes = curBytes
                lastTime = now

                val estimatedTotal = if (done > 0L) (curBytes * totalSegments) / done else -1L
                repository.updateProgress(
                    id = item.id,
                    downloadedBytes = curBytes,
                    totalBytes = estimatedTotal,
                    speedBytesPerSec = speed.coerceAtLeast(0L),
                    status = DownloadStatus.DOWNLOADING.name,
                    activeThreads = threads
                )
                onProgressNotification(
                    item.copy(
                        downloadedBytes = curBytes,
                        totalBytes = estimatedTotal,
                        speedBytesPerSec = speed.coerceAtLeast(0L),
                        activeThreads = threads,
                        status = DownloadStatus.DOWNLOADING.name
                    )
                )
            }
        }

        try {
            segmentUrls.mapIndexed { idx, segUrl ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val segFile = segFiles[idx]
                        if (segFile.exists() && segFile.length() > 0L) {
                            downloadedBytes.addAndGet(segFile.length())
                            completedSegments.incrementAndGet()
                            return@withPermit
                        }
                        val req = Request.Builder()
                            .url(segUrl)
                            .header("User-Agent", MediaExtractorEngine.DESKTOP_UA)
                            .get()
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) throw IllegalStateException("Segment HTTP ${resp.code}")
                            val stream = resp.body?.byteStream() ?: return@use
                            FileOutputStream(segFile).use { out ->
                                val buf = ByteArray(32 * 1024)
                                while (currentCoroutineContext().isActive) {
                                    val r = stream.read(buf)
                                    if (r == -1) break
                                    out.write(buf, 0, r)
                                    downloadedBytes.addAndGet(r.toLong())
                                }
                            }
                        }
                        completedSegments.incrementAndGet()
                    }
                }
            }.awaitAll()
        } finally {
            tickerJob.cancel()
        }

        FileOutputStream(outputFile, false).use { out ->
            val buf = ByteArray(128 * 1024)
            segFiles.forEach { seg ->
                if (seg.exists()) {
                    FileInputStream(seg).use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r == -1) break
                            out.write(buf, 0, r)
                        }
                    }
                    seg.delete()
                }
            }
        }
    }

    private fun exportToPublicMediaStore(
        sourceFile: File,
        fileName: String,
        mimeType: String,
        isAudio: Boolean
    ): Pair<Uri?, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = if (isAudio) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val relPath = if (isAudio) {
                "${Environment.DIRECTORY_MUSIC}/MediaFlow"
            } else {
                "${Environment.DIRECTORY_MOVIES}/MediaFlow"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (isAudio) {
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                }
            }

            val itemUri = resolver.insert(collection, values)
            if (itemUri != null) {
                try {
                    resolver.openOutputStream(itemUri)?.use { out: OutputStream ->
                        FileInputStream(sourceFile).use { input ->
                            input.copyTo(out, 64 * 1024)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(itemUri, values, null, null)
                    return Pair(itemUri, null)
                } catch (_: Exception) {
                    resolver.delete(itemUri, null, null)
                }
            }
        }

        // Fallback for API 24-28 (zero broad storage permissions needed via app external media dir)
        val dirType = if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        val targetDir = File(context.getExternalFilesDir(dirType), "MediaFlow").apply { mkdirs() }
        val destFile = File(targetDir, fileName)
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(destFile).use { out ->
                input.copyTo(out, 64 * 1024)
            }
        }
        MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mimeType), null)
        return Pair(Uri.fromFile(destFile), destFile.absolutePath)
    }

    private fun isAlreadyAudioFile(url: String, mimeType: String): Boolean {
        val lower = url.lowercase().substringBefore("?")
        return mimeType.startsWith("audio/") ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".aac") ||
            lower.endsWith(".ogg") || lower.endsWith(".wav") || lower.endsWith(".flac")
    }

    private fun inferExtension(format: MediaOutputFormat, url: String, mimeType: String): String {
        val lower = url.lowercase().substringBefore("?")
        return if (format == MediaOutputFormat.AUDIO_MP3) {
            when {
                lower.endsWith(".mp3") || mimeType == "audio/mpeg" -> "mp3"
                lower.endsWith(".aac") -> "aac"
                lower.endsWith(".ogg") -> "ogg"
                else -> "m4a"
            }
        } else {
            when {
                lower.endsWith(".webm") -> "webm"
                else -> "mp4"
            }
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(56)
    }
}
