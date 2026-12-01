package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

object VideoRemuxer {

    fun isLikelyHtmlOrText(file: File): Boolean {
        if (!file.exists() || file.length() < 16L) return true
        return runCatching {
            val head = ByteArray(128)
            val read = FileInputStream(file).use { it.read(head) }
            if (read <= 0) return true
            val snippet = String(head, 0, read, Charsets.UTF_8).trimStart().lowercase()
            snippet.startsWith("<!doctype") ||
                snippet.startsWith("<html") ||
                snippet.startsWith("<?xml") ||
                (snippet.startsWith("{") && snippet.contains("\"error\""))
        }.getOrDefault(false)
    }

    fun isMpegTsFile(file: File): Boolean {
        if (!file.exists() || file.length() < 188L) return false
        return runCatching {
            val buf = ByteArray(376)
            val read = FileInputStream(file).use { it.read(buf) }
            read >= 189 && buf[0] == 0x47.toByte() && buf[188] == 0x47.toByte()
        }.getOrDefault(false)
    }

    fun hasValidMediaTrack(file: File, requireVideo: Boolean): Boolean {
        if (!file.exists() || file.length() < 512L || isLikelyHtmlOrText(file)) return false
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var foundVideo = false
            var foundAudio = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) foundVideo = true
                if (mime.startsWith("audio/")) foundAudio = true
            }
            if (requireVideo) foundVideo else (foundAudio || foundVideo)
        } catch (_: Exception) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    suspend fun remuxToValidMp4(
        sourceFile: File,
        targetMp4File: File
    ): Boolean = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || sourceFile.length() == 0L) return@withContext false
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            extractor.setDataSource(sourceFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) return@withContext false

            muxer = MediaMuxer(targetMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val trackIndexMap = HashMap<Int, Int>()
            val lastPtsMap = HashMap<Int, Long>()
            var maxBufferSize = 512 * 1024

            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val added = runCatching { muxer.addTrack(format) }.getOrNull()
                    if (added != null && added >= 0) {
                        extractor.selectTrack(i)
                        trackIndexMap[i] = added
                        lastPtsMap[i] = -1L
                        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                            val sz = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                            if (sz > maxBufferSize) maxBufferSize = sz
                        }
                    }
                }
            }

            if (trackIndexMap.isEmpty()) return@withContext false

            muxer.start()

            val buffer = ByteBuffer.allocate(maxBufferSize.coerceAtLeast(512 * 1024))
            val bufferInfo = MediaCodec.BufferInfo()

            while (true) {
                val sampleTrack = extractor.sampleTrackIndex
                if (sampleTrack < 0) break

                val muxerTrack = trackIndexMap[sampleTrack]
                if (muxerTrack == null) {
                    extractor.advance()
                    continue
                }

                bufferInfo.offset = 0
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                var pts = extractor.sampleTime
                val prevPts = lastPtsMap[sampleTrack] ?: -1L
                if (pts <= prevPts) pts = prevPts + 1L
                lastPtsMap[sampleTrack] = pts

                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = pts
                @Suppress("DEPRECATION")
                bufferInfo.flags = extractor.sampleFlags

                muxer.writeSampleData(muxerTrack, buffer, bufferInfo)
                extractor.advance()
            }

            muxer.stop()
            targetMp4File.exists() && targetMp4File.length() > 1024L
        } catch (_: Exception) {
            targetMp4File.delete()
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Combines an adaptive video-only MP4 file (e.g., 4K/2K/1080p) and a separate M4A audio file
     * into a single Gallery-ready MP4 file with full synchronized audio and video.
     */
    suspend fun muxVideoAndAudioToMp4(
        videoFile: File,
        audioFile: File,
        targetMp4File: File
    ): Boolean = withContext(Dispatchers.IO) {
        if (!videoFile.exists() || !audioFile.exists()) return@withContext false
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoTrack = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    videoTrack = i
                    videoFormat = fmt
                    break
                }
            }

            var audioTrack = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrack = i
                    audioFormat = fmt
                    break
                }
            }

            if (videoTrack < 0 || videoFormat == null) return@withContext false

            muxer = MediaMuxer(targetMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            videoExtractor.selectTrack(videoTrack)
            val muxerVideoTrack = muxer.addTrack(videoFormat)

            val muxerAudioTrack = if (audioTrack >= 0 && audioFormat != null) {
                runCatching {
                    val idx = muxer.addTrack(audioFormat)
                    audioExtractor.selectTrack(audioTrack)
                    idx
                }.getOrDefault(-1)
            } else -1

            muxer.start()

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()

            var lastVideoPts = -1L
            while (true) {
                bufferInfo.offset = 0
                val size = videoExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                var pts = videoExtractor.sampleTime
                if (pts <= lastVideoPts) pts = lastVideoPts + 1L
                lastVideoPts = pts
                bufferInfo.size = size
                bufferInfo.presentationTimeUs = pts
                @Suppress("DEPRECATION")
                bufferInfo.flags = videoExtractor.sampleFlags
                muxer.writeSampleData(muxerVideoTrack, buffer, bufferInfo)
                videoExtractor.advance()
            }

            if (muxerAudioTrack >= 0) {
                var lastAudioPts = -1L
                while (true) {
                    bufferInfo.offset = 0
                    val size = audioExtractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    var pts = audioExtractor.sampleTime
                    if (pts <= lastAudioPts) pts = lastAudioPts + 1L
                    lastAudioPts = pts
                    bufferInfo.size = size
                    bufferInfo.presentationTimeUs = pts
                    @Suppress("DEPRECATION")
                    bufferInfo.flags = audioExtractor.sampleFlags
                    muxer.writeSampleData(muxerAudioTrack, buffer, bufferInfo)
                    audioExtractor.advance()
                }
            }

            muxer.stop()
            targetMp4File.exists() && targetMp4File.length() > 1024L
        } catch (_: Exception) {
            targetMp4File.delete()
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }
}
