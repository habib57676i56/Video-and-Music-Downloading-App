package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

object AudioExtractor {

    /**
     * Extracts the audio track from a downloaded video file (MP4/M4V/TS) into an M4A (AAC) music file
     * using native Android MediaExtractor + MediaMuxer for instant, zero-overhead extraction.
     * Returns the resulting audio file (or copies original if already audio-only).
     */
    suspend fun extractAudioFromMediaFile(
        sourceFile: File,
        targetAudioFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                return@withContext false
            }

            val audioMime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val outputMuxerFormat = when {
                audioMime.contains("opus", ignoreCase = true) ||
                    audioMime.contains("vorbis", ignoreCase = true) -> {
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                }
                else -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(targetAudioFile.absolutePath, outputMuxerFormat)
            val muxerTrackIndex = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInputSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(128 * 1024)
            } else {
                256 * 1024
            }

            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()

            while (true) {
                bufferInfo.offset = 0
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    bufferInfo.size = 0
                    break
                }
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = extractor.sampleTime
                @Suppress("DEPRECATION")
                bufferInfo.flags = extractor.sampleFlags
                muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)
                extractor.advance()
            }

            muxer.stop()
            targetAudioFile.exists() && targetAudioFile.length() > 0L
        } catch (_: Exception) {
            targetAudioFile.delete()
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }
}
