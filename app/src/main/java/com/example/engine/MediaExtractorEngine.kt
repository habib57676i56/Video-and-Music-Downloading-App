package com.example.engine

import android.net.Uri
import com.example.data.model.ExtractedMediaInfo
import com.example.data.model.MediaOutputFormat
import com.example.data.model.MediaQualityOption
import com.example.data.model.UrlAnalysisResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

class MediaExtractorEngine {

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    companion object {
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun extractFirstUrl(rawInput: String): String? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null
            val urlRegex = Regex("""https?://[^\s<>"'\)\]]+""", RegexOption.IGNORE_CASE)
            val match = urlRegex.find(trimmed)?.value
            if (match != null) return match.trimEnd('.', ',', ';')

            // If user typed a bare domain like example.com/video.mp4
            if (!trimmed.contains(" ") && trimmed.contains(".")) {
                return "https://$trimmed"
            }
            return null
        }

        fun detectPlatformName(url: String): String {
            val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
            return when {
                host.contains("tiktok") -> "TikTok"
                host.contains("instagram") -> "Instagram"
                host.contains("youtube") || host.contains("youtu.be") -> "YouTube"
                host.contains("twitter") || host == "x.com" || host.endsWith(".x.com") -> "X / Twitter"
                host.contains("facebook") || host.contains("fb.watch") -> "Facebook"
                host.contains("reddit") -> "Reddit"
                host.contains("vimeo") -> "Vimeo"
                host.contains("dailymotion") -> "Dailymotion"
                host.contains("pinterest") -> "Pinterest"
                host.contains("soundcloud") -> "SoundCloud"
                host.contains("twitch") -> "Twitch"
                host.isNotBlank() -> host.removePrefix("www.").replaceFirstChar { it.uppercase() }
                else -> "Web"
            }
        }
    }

    suspend fun analyzeUrl(
        rawInput: String,
        useDesktopUa: Boolean = false
    ): UrlAnalysisResult = withContext(Dispatchers.IO) {
        val cleanUrl = extractFirstUrl(rawInput)
            ?: return@withContext UrlAnalysisResult.Error("INVALID_URL")

        val platform = detectPlatformName(cleanUrl)
        val primaryUa = if (useDesktopUa) DESKTOP_UA else MOBILE_UA

        try {
            // 1. Probe URL headers first (fast path for direct MP4, MP3, M4A, M3U8 links)
            val probeResult = probeDirectMedia(cleanUrl)
            if (probeResult != null) {
                return@withContext UrlAnalysisResult.Success(probeResult)
            }

            // 2. Fetch HTML page with primary UA, then fallback to alternate UA if needed
            val candidateUas = if (useDesktopUa) listOf(DESKTOP_UA, MOBILE_UA) else listOf(MOBILE_UA, DESKTOP_UA)
            for (ua in candidateUas) {
                val request = Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", ua)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                    .get()
                    .build()

                val htmlOrDirect = httpClient.newCall(request).execute().use { response ->
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (!response.isSuccessful) return@use null
                    if (contentType.startsWith("video/") || contentType.startsWith("audio/") ||
                        contentType.contains("mpegurl")
                    ) {
                        val length = response.header("Content-Length")?.toLongOrNull() ?: -1L
                        return@withContext UrlAnalysisResult.Success(
                            buildInfoFromDirectStream(
                                sourceUrl = cleanUrl,
                                streamUrl = response.request.url.toString(),
                                mimeType = contentType.substringBefore(";"),
                                contentLength = length,
                                platform = platform
                            )
                        )
                    }
                    val bodyBytes = response.body?.bytes() ?: ByteArray(0)
                    val limit = minOf(bodyBytes.size, 1_500_000)
                    String(bodyBytes, 0, limit, Charsets.UTF_8)
                }

                if (!htmlOrDirect.isNullOrBlank()) {
                    val parsed = parseHtmlForMedia(cleanUrl, htmlOrDirect, platform)
                    if (parsed != null && (parsed.videoOptions.isNotEmpty() || parsed.audioOptions.isNotEmpty())) {
                        return@withContext UrlAnalysisResult.Success(parsed)
                    }
                }
            }

            UrlAnalysisResult.NeedsBrowserSniffing(cleanUrl, platform)
        } catch (_: Exception) {
            UrlAnalysisResult.NeedsBrowserSniffing(cleanUrl, platform)
        }
    }

    private fun probeDirectMedia(url: String): ExtractedMediaInfo? {
        val lower = url.lowercase().substringBefore("?")
        val isHlsUrl = lower.endsWith(".m3u8")
        val looksLikeDirectMedia = isHlsUrl ||
            lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mkv") ||
            lower.endsWith(".mov") || lower.endsWith(".m4v") ||
            lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".aac") ||
            lower.endsWith(".ogg") || lower.endsWith(".wav") || lower.endsWith(".flac")

        val headReq = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .head()
            .build()

        val probeInfo = runCatching {
            httpClient.newCall(headReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val ct = resp.header("Content-Type").orEmpty().lowercase().substringBefore(";")
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val finalUrl = resp.request.url.toString()
                Pair(ct, Pair(len, finalUrl))
            }
        }.getOrNull()

        val contentType = probeInfo?.first.orEmpty()
        val contentLength = probeInfo?.second?.first ?: -1L
        val finalUrl = probeInfo?.second?.second ?: url

        if (isHlsUrl || contentType.contains("mpegurl")) {
            val hlsVariants = parseHlsMasterPlaylist(finalUrl)
            if (hlsVariants.isNotEmpty()) {
                val platform = detectPlatformName(url)
                val title = inferTitleFromUrl(finalUrl, platform)
                return ExtractedMediaInfo(
                    sourceUrl = url,
                    title = title,
                    authorOrSite = platform,
                    thumbnailUrl = null,
                    durationSeconds = 0L,
                    platformName = platform,
                    videoOptions = hlsVariants,
                    audioOptions = buildAudioOptionsFromStream(
                        streamUrl = hlsVariants.first().streamUrl,
                        isHls = true,
                        sourceAudioBytes = -1L
                    )
                )
            }
        }

        if (looksLikeDirectMedia || contentType.startsWith("video/") || contentType.startsWith("audio/")) {
            val resolvedMime = when {
                contentType.startsWith("video/") || contentType.startsWith("audio/") -> contentType
                lower.endsWith(".mp3") -> "audio/mpeg"
                lower.endsWith(".m4a") || lower.endsWith(".aac") -> "audio/mp4"
                lower.endsWith(".webm") -> "video/webm"
                lower.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
                else -> "video/mp4"
            }
            return buildInfoFromDirectStream(
                sourceUrl = url,
                streamUrl = finalUrl,
                mimeType = resolvedMime,
                contentLength = contentLength,
                platform = detectPlatformName(url)
            )
        }

        return null
    }

    private fun parseHtmlForMedia(
        pageUrl: String,
        html: String,
        platform: String
    ): ExtractedMediaInfo? {
        val title = extractMetaContent(html, "og:title")
            ?: extractMetaContent(html, "twitter:title")
            ?: extractHtmlTitle(html)
            ?: inferTitleFromUrl(pageUrl, platform)

        val thumbnail = extractMetaContent(html, "og:image")
            ?: extractMetaContent(html, "twitter:image")
            ?: extractJsonLdThumbnail(html)

        val rawCandidates = linkedSetOf<String>()

        // 1. OpenGraph & Twitter Card video/audio meta tags
        listOf(
            "og:video:secure_url",
            "og:video:url",
            "og:video",
            "twitter:player:stream",
            "og:audio:secure_url",
            "og:audio:url",
            "og:audio"
        ).forEach { prop ->
            extractMetaContent(html, prop)?.let { rawCandidates.add(resolveRelativeUrl(pageUrl, it)) }
        }

        // 2. HTML5 <video>, <audio>, <source> src attributes
        val tagSrcRegex = Regex(
            """<(?:video|audio|source)[^>]+src\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        tagSrcRegex.findAll(html).forEach { match ->
            rawCandidates.add(resolveRelativeUrl(pageUrl, unescapeUrl(match.groupValues[1])))
        }

        // 3. JSON-LD contentUrl
        extractJsonLdContentUrls(html).forEach {
            rawCandidates.add(resolveRelativeUrl(pageUrl, it))
        }

        // 4. Embedded JSON player fields common on social & video portals
        val jsonFieldRegex = Regex(
            """"(?:playable_url_quality_hd|hd_src|playable_url|sd_src|video_url|playback_url|contentUrl|downloadAddr|playAddr|mp4Url|hlsUrl)"\s*:\s*"(https?:[^"]+)"""",
            RegexOption.IGNORE_CASE
        )
        jsonFieldRegex.findAll(html).forEach { match ->
            rawCandidates.add(unescapeUrl(match.groupValues[1]))
        }

        // 5. Direct media file URLs embedded in scripts
        val mediaUrlRegex = Regex(
            """https?:\\?/\\?/[^\s"'<>\\]+?\.(?:mp4|m3u8|mp3|m4a|webm)(?:\?[^\s"'<>\\]*)?""",
            RegexOption.IGNORE_CASE
        )
        mediaUrlRegex.findAll(html).take(20).forEach { match ->
            rawCandidates.add(unescapeUrl(match.value))
        }

        val validStreams = rawCandidates
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .filterNot { it.endsWith(".jpg") || it.endsWith(".png") || it.endsWith(".webp") || it.endsWith(".css") || it.endsWith(".js") }
            .distinct()

        if (validStreams.isEmpty()) return null

        val videoOptions = mutableListOf<MediaQualityOption>()
        val audioOptions = mutableListOf<MediaQualityOption>()

        for (stream in validStreams.take(8)) {
            val lower = stream.lowercase().substringBefore("?")
            when {
                lower.endsWith(".m3u8") || stream.contains(".m3u8?") -> {
                    val variants = parseHlsMasterPlaylist(stream)
                    if (variants.isNotEmpty()) {
                        videoOptions.addAll(variants)
                    } else {
                        videoOptions.add(
                            MediaQualityOption(
                                id = UUID.randomUUID().toString(),
                                label = "HD Stream (HLS)",
                                streamUrl = stream,
                                mimeType = "application/vnd.apple.mpegurl",
                                resolutionLabel = "HD",
                                isHls = true,
                                outputFormat = MediaOutputFormat.VIDEO_MP4,
                                badge = "HLS"
                            )
                        )
                    }
                }
                lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".aac") || lower.endsWith(".ogg") -> {
                    val size = queryContentLength(stream)
                    val ext = lower.substringAfterLast(".", "mp3").uppercase()
                    audioOptions.add(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "$ext Original Audio (320 kbps)",
                            streamUrl = stream,
                            mimeType = if (ext == "MP3") "audio/mpeg" else "audio/mp4",
                            resolutionLabel = "320 kbps",
                            bitrateKbps = 320,
                            fileSizeBytes = size,
                            isAudioOnly = true,
                            outputFormat = MediaOutputFormat.AUDIO_MP3,
                            badge = ext
                        )
                    )
                }
                else -> {
                    val size = queryContentLength(stream)
                    val qualityTag = inferResolutionTag(stream)
                    videoOptions.add(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "$qualityTag Video (MP4)",
                            streamUrl = stream,
                            mimeType = "video/mp4",
                            resolutionLabel = qualityTag,
                            fileSizeBytes = size,
                            isHls = false,
                            outputFormat = MediaOutputFormat.VIDEO_MP4,
                            badge = "MP4"
                        )
                    )
                }
            }
        }

        // Deduplicate video options by URL, sort highest quality first, and build audio options
        val distinctVideos = videoOptions
            .distinctBy { it.streamUrl }
            .sortedByDescending { qualityRank(it.resolutionLabel, it.bitrateKbps) }
        if (audioOptions.isEmpty() && distinctVideos.isNotEmpty()) {
            val bestVideo = distinctVideos.first()
            audioOptions.addAll(
                buildAudioOptionsFromStream(
                    streamUrl = bestVideo.streamUrl,
                    isHls = bestVideo.isHls,
                    sourceAudioBytes = bestVideo.fileSizeBytes
                )
            )
        }

        return ExtractedMediaInfo(
            sourceUrl = pageUrl,
            title = decodeHtmlEntities(title).take(120),
            authorOrSite = platform,
            thumbnailUrl = thumbnail?.let { resolveRelativeUrl(pageUrl, unescapeUrl(it)) },
            durationSeconds = 0L,
            platformName = platform,
            videoOptions = distinctVideos,
            audioOptions = audioOptions.distinctBy { "${it.streamUrl}_${it.bitrateKbps}" }
        )
    }

    private fun qualityRank(resolutionLabel: String, bitrateKbps: Int): Int {
        val lower = resolutionLabel.lowercase()
        val resScore = when {
            lower.contains("2160") || lower.contains("4k") -> 2160
            lower.contains("1440") || lower.contains("2k") -> 1440
            lower.contains("1080") -> 1080
            lower.contains("720") -> 720
            lower.contains("480") -> 480
            lower.contains("360") -> 360
            lower.contains("hd") -> 720
            else -> 400
        }
        return resScore * 10000 + bitrateKbps
    }

    fun buildInfoFromDirectStream(
        sourceUrl: String,
        streamUrl: String,
        mimeType: String,
        contentLength: Long,
        platform: String,
        explicitTitle: String? = null
    ): ExtractedMediaInfo {
        val isAudio = mimeType.startsWith("audio/") ||
            streamUrl.lowercase().substringBefore("?").let {
                it.endsWith(".mp3") || it.endsWith(".m4a") || it.endsWith(".aac") || it.endsWith(".ogg")
            }
        val isHls = mimeType.contains("mpegurl") || streamUrl.lowercase().contains(".m3u8")
        val title = explicitTitle?.takeIf { it.isNotBlank() } ?: inferTitleFromUrl(streamUrl, platform)

        return if (isAudio) {
            val ext = streamUrl.lowercase().substringBefore("?").substringAfterLast(".", "mp3").uppercase()
            ExtractedMediaInfo(
                sourceUrl = sourceUrl,
                title = title,
                authorOrSite = platform,
                thumbnailUrl = null,
                durationSeconds = 0L,
                platformName = platform,
                videoOptions = emptyList(),
                audioOptions = listOf(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "$ext High Quality Audio",
                        streamUrl = streamUrl,
                        mimeType = mimeType,
                        resolutionLabel = "320 kbps",
                        bitrateKbps = 320,
                        fileSizeBytes = contentLength,
                        isHls = isHls,
                        isAudioOnly = true,
                        outputFormat = MediaOutputFormat.AUDIO_MP3,
                        badge = ext
                    )
                )
            )
        } else {
            val resLabel = inferResolutionTag(streamUrl)
            val videoList = if (isHls) {
                parseHlsMasterPlaylist(streamUrl).ifEmpty {
                    listOf(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "HD Stream (HLS)",
                            streamUrl = streamUrl,
                            mimeType = mimeType,
                            resolutionLabel = "HD",
                            isHls = true,
                            outputFormat = MediaOutputFormat.VIDEO_MP4,
                            badge = "HLS"
                        )
                    )
                }
            } else {
                listOf(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "$resLabel High Speed (MP4)",
                        streamUrl = streamUrl,
                        mimeType = mimeType,
                        resolutionLabel = resLabel,
                        fileSizeBytes = contentLength,
                        isHls = false,
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4"
                    )
                )
            }
            ExtractedMediaInfo(
                sourceUrl = sourceUrl,
                title = title,
                authorOrSite = platform,
                thumbnailUrl = null,
                durationSeconds = 0L,
                platformName = platform,
                videoOptions = videoList,
                audioOptions = buildAudioOptionsFromStream(
                    streamUrl = videoList.first().streamUrl,
                    isHls = videoList.first().isHls,
                    sourceAudioBytes = contentLength
                )
            )
        }
    }

    private fun buildAudioOptionsFromStream(
        streamUrl: String,
        isHls: Boolean,
        sourceAudioBytes: Long
    ): List<MediaQualityOption> {
        // Estimate extracted audio size (~15% of video stream when unknown)
        val estimated320 = if (sourceAudioBytes > 0) (sourceAudioBytes / 5).coerceAtLeast(256_000L) else -1L
        val estimated192 = if (sourceAudioBytes > 0) (sourceAudioBytes / 7).coerceAtLeast(180_000L) else -1L
        val estimated128 = if (sourceAudioBytes > 0) (sourceAudioBytes / 10).coerceAtLeast(128_000L) else -1L

        return listOf(
            MediaQualityOption(
                id = UUID.randomUUID().toString(),
                label = "Studio Audio • 320 kbps",
                streamUrl = streamUrl,
                mimeType = "audio/mp4",
                resolutionLabel = "320 kbps",
                bitrateKbps = 320,
                fileSizeBytes = estimated320,
                isHls = isHls,
                isAudioOnly = false,
                outputFormat = MediaOutputFormat.AUDIO_MP3,
                badge = "MP3/AAC"
            ),
            MediaQualityOption(
                id = UUID.randomUUID().toString(),
                label = "High Quality • 192 kbps",
                streamUrl = streamUrl,
                mimeType = "audio/mp4",
                resolutionLabel = "192 kbps",
                bitrateKbps = 192,
                fileSizeBytes = estimated192,
                isHls = isHls,
                isAudioOnly = false,
                outputFormat = MediaOutputFormat.AUDIO_MP3,
                badge = "MP3/AAC"
            ),
            MediaQualityOption(
                id = UUID.randomUUID().toString(),
                label = "Compact • 128 kbps",
                streamUrl = streamUrl,
                mimeType = "audio/mp4",
                resolutionLabel = "128 kbps",
                bitrateKbps = 128,
                fileSizeBytes = estimated128,
                isHls = isHls,
                isAudioOnly = false,
                outputFormat = MediaOutputFormat.AUDIO_MP3,
                badge = "MP3/AAC"
            )
        )
    }

    fun parseHlsMasterPlaylist(playlistUrl: String): List<MediaQualityOption> {
        return runCatching {
            val req = Request.Builder()
                .url(playlistUrl)
                .header("User-Agent", DESKTOP_UA)
                .get()
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                resp.body?.string().orEmpty()
            }
            if (!body.contains("#EXT-X-STREAM-INF")) return emptyList()

            val lines = body.lines()
            val options = mutableListOf<MediaQualityOption>()
            var i = 0
            while (i < lines.size) {
                val line = lines[i].trim()
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val res = Regex("""RESOLUTION=(\d+x\d+)""").find(line)?.groupValues?.get(1)
                    val height = res?.substringAfter("x")?.toIntOrNull() ?: 0
                    var nextUrl: String? = null
                    var j = i + 1
                    while (j < lines.size) {
                        val candidate = lines[j].trim()
                        if (candidate.isNotEmpty() && !candidate.startsWith("#")) {
                            nextUrl = resolveRelativeUrl(playlistUrl, candidate)
                            break
                        }
                        j++
                    }
                    if (nextUrl != null) {
                        val resTag = when {
                            height >= 2160 -> "4K 2160p"
                            height >= 1440 -> "2K 1440p"
                            height >= 1080 -> "1080p Full HD"
                            height >= 720 -> "720p HD"
                            height >= 480 -> "480p SD"
                            height > 0 -> "${height}p"
                            bw > 2_500_000 -> "1080p HD"
                            bw > 1_000_000 -> "720p HD"
                            else -> "480p SD"
                        }
                        options.add(
                            MediaQualityOption(
                                id = UUID.randomUUID().toString(),
                                label = "$resTag (HLS)",
                                streamUrl = nextUrl,
                                mimeType = "application/vnd.apple.mpegurl",
                                resolutionLabel = resTag,
                                bitrateKbps = bw / 1000,
                                isHls = true,
                                outputFormat = MediaOutputFormat.VIDEO_MP4,
                                badge = "HLS"
                            )
                        )
                    }
                }
                i++
            }
            options.sortedByDescending { it.bitrateKbps }
        }.getOrDefault(emptyList())
    }

    private fun queryContentLength(url: String): Long {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .head()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.header("Content-Length")?.toLongOrNull() ?: -1L
            }
        }.getOrDefault(-1L)
    }

    private fun extractMetaContent(html: String, propertyName: String): String? {
        val escaped = Regex.escape(propertyName)
        val pattern1 = Regex(
            """<meta[^>]+(?:property|name)\s*=\s*["']$escaped["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val pattern2 = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+(?:property|name)\s*=\s*["']$escaped["']""",
            RegexOption.IGNORE_CASE
        )
        return (pattern1.find(html) ?: pattern2.find(html))?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    private fun extractHtmlTitle(html: String): String? {
        val match = Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE).find(html)
        return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun extractJsonLdContentUrls(html: String): List<String> {
        val results = mutableListOf<String>()
        val scriptRegex = Regex(
            """<script[^>]+type\s*=\s*["']application/ld\+json["'][^>]*>([\s\S]*?)</script>""",
            RegexOption.IGNORE_CASE
        )
        scriptRegex.findAll(html).forEach { match ->
            val raw = match.groupValues[1].trim()
            runCatching {
                if (raw.startsWith("{")) {
                    val obj = JSONObject(raw)
                    obj.optString("contentUrl").takeIf { it.isNotBlank() }?.let { results.add(it) }
                } else if (raw.startsWith("[")) {
                    val arr = JSONArray(raw)
                    for (idx in 0 until arr.length()) {
                        val obj = arr.optJSONObject(idx)
                        obj?.optString("contentUrl")?.takeIf { it.isNotBlank() }?.let { results.add(it) }
                    }
                }
            }
        }
        return results
    }

    private fun extractJsonLdThumbnail(html: String): String? {
        val scriptRegex = Regex(
            """<script[^>]+type\s*=\s*["']application/ld\+json["'][^>]*>([\s\S]*?)</script>""",
            RegexOption.IGNORE_CASE
        )
        scriptRegex.findAll(html).forEach { match ->
            val raw = match.groupValues[1].trim()
            val thumb = runCatching {
                if (raw.startsWith("{")) {
                    val obj = JSONObject(raw)
                    obj.optString("thumbnailUrl").takeIf { it.isNotBlank() }
                } else null
            }.getOrNull()
            if (thumb != null) return thumb
        }
        return null
    }

    private fun inferResolutionTag(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("2160") || lower.contains("4k") -> "4K 2160p"
            lower.contains("1440") || lower.contains("2k") -> "2K 1440p QHD"
            lower.contains("1080") || lower.contains("hd") -> "1080p Full HD"
            lower.contains("720") -> "720p HD"
            lower.contains("480") -> "480p SD"
            lower.contains("360") -> "360p"
            else -> "HD"
        }
    }

    private fun inferTitleFromUrl(url: String, platform: String): String {
        val pathSegment = runCatching {
            Uri.parse(url).lastPathSegment
                ?.substringBeforeLast(".")
                ?.replace("_", " ")
                ?.replace("-", " ")
                ?.trim()
        }.getOrNull()
        return if (!pathSegment.isNullOrBlank() && pathSegment.length > 3 && !pathSegment.all { it.isDigit() }) {
            pathSegment.take(64)
        } else {
            "$platform Media ${System.currentTimeMillis() % 10000}"
        }
    }

    private fun resolveRelativeUrl(baseUrl: String, candidate: String): String {
        return runCatching {
            URL(URL(baseUrl), candidate).toString()
        }.getOrDefault(candidate)
    }

    private fun unescapeUrl(raw: String): String {
        return raw
            .replace("\\u002F", "/")
            .replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
    }

    private fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }
}
