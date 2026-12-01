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

    /**
     * Checks whether a file starts with valid MP4 ('ftyp'), WebM/MKV, MPEG-TS (0x47), or MP3/M4A bytes,
     * and rejects HTML/JSON error pages accidentally returned by CDNs.
     */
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
            // MPEG-TS packets are 188 bytes starting with sync byte 0x47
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

    /**
     * Remuxes an MPEG-TS (.ts) or raw stream container into a true ISO BMFF .mp4 file
     * so Android Gallery and all system video players play it cleanly.
     */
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
                    // Only add tracks supported by MP4 muxer (avc/hevc/mp4v + aac/mp3/ac3)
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

            if (trackIndexMap.isEmpty()) {
                return@withContext false
            }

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
                if (pts <= prevPts) {
                    pts = prevPts + 1L
                }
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
}
