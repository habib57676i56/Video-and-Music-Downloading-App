package com.example.engine

import android.net.Uri
import com.example.data.model.ExtractedMediaInfo
import com.example.data.model.MediaOutputFormat
import com.example.data.model.MediaQualityOption
import com.example.data.model.UrlAnalysisResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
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

        try {
            // 0A. Dedicated YouTube InnerTube + Watch HTML + Invidious + Piped extraction
            val youtubeId = extractYouTubeVideoId(cleanUrl)
            if (youtubeId != null) {
                val ytInfo = extractYouTubeMedia(cleanUrl, youtubeId)
                if (ytInfo != null && (ytInfo.videoOptions.isNotEmpty() || ytInfo.audioOptions.isNotEmpty())) {
                    return@withContext UrlAnalysisResult.Success(ytInfo)
                }
            }

            // 0B. Dedicated TikTok HD extraction
            if (platform == "TikTok") {
                val ttInfo = extractTikTokMedia(cleanUrl)
                if (ttInfo != null && (ttInfo.videoOptions.isNotEmpty() || ttInfo.audioOptions.isNotEmpty())) {
                    return@withContext UrlAnalysisResult.Success(ttInfo)
                }
            }

            // 0C. Dedicated X / Twitter HD extraction (fxtwitter / vxtwitter)
            if (platform == "X / Twitter") {
                val xInfo = extractTwitterMedia(cleanUrl)
                if (xInfo != null && (xInfo.videoOptions.isNotEmpty() || xInfo.audioOptions.isNotEmpty())) {
                    return@withContext UrlAnalysisResult.Success(xInfo)
                }
            }

            // 0D. Dedicated Reddit extraction
            if (platform == "Reddit") {
                val rInfo = extractRedditMedia(cleanUrl)
                if (rInfo != null && (rInfo.videoOptions.isNotEmpty() || rInfo.audioOptions.isNotEmpty())) {
                    return@withContext UrlAnalysisResult.Success(rInfo)
                }
            }

            // 1. Direct media stream probe (MP4, MP3, M4A, M3U8)
            val probeResult = probeDirectMedia(cleanUrl)
            if (probeResult != null) {
                return@withContext UrlAnalysisResult.Success(probeResult)
            }

            // 2. HTML page extraction (excluding embed/player webpage traps!)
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

    // --- YouTube Real InnerTube + Watch HTML + Invidious + Piped Multi-Mirror Extractor ---

    fun extractYouTubeVideoId(url: String): String? {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = parsed.host.orEmpty().lowercase()
        if (!host.contains("youtube") && !host.contains("youtu.be")) return null

        if (host.contains("youtu.be")) {
            val seg = parsed.pathSegments.firstOrNull()
            if (!seg.isNullOrBlank() && seg.length >= 10) return seg
        }

        parsed.getQueryParameter("v")?.takeIf { it.length >= 10 }?.let { return it }

        val segments = parsed.pathSegments
        for (marker in listOf("shorts", "live", "embed", "v")) {
            val idx = segments.indexOf(marker)
            if (idx >= 0 && idx + 1 < segments.size) {
                val id = segments[idx + 1]
                if (id.length >= 10) return id
            }
        }
        return null
    }

    private fun extractYouTubeMedia(sourceUrl: String, videoId: String): ExtractedMediaInfo? {
        // 1. Try Watch page first to obtain live visitorData (and direct playerResponse if unencrypted)
        var visitorData: String? = null
        val watchPagePair = runCatching { fetchYouTubeWatchPageData(sourceUrl, videoId) }.getOrNull()
        if (watchPagePair != null) {
            visitorData = watchPagePair.first
            watchPagePair.second?.let { info ->
                if (info.videoOptions.isNotEmpty() || info.audioOptions.isNotEmpty()) {
                    return info
                }
            }
        }

        // 2. Try multiple InnerTube clients: IOS, ANDROID_VR, TVHTML5_SIMPLY_EMBEDDED_PLAYER, ANDROID
        val clients = listOf(
            InnerTubeClient("IOS", "5", "20.03.02", "com.google.ios.youtube/20.03.02 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X)"),
            InnerTubeClient("ANDROID_VR", "28", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 14)"),
            InnerTubeClient("TVHTML5_SIMPLY_EMBEDDED_PLAYER", "85", "2.0", "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"),
            InnerTubeClient("ANDROID", "3", "19.45.38", "com.google.android.youtube/19.45.38 (Linux; U; Android 14) gzip")
        )

        for (client in clients) {
            val result = runCatching { queryInnerTube(sourceUrl, videoId, client, visitorData) }.getOrNull()
            if (result != null && (result.videoOptions.isNotEmpty() || result.audioOptions.isNotEmpty())) {
                return result
            }
        }

        // 3. Fallback to public Invidious API mirrors (returns direct formatStreams + adaptiveFormats)
        val invidiousMirrors = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://invidious.f5.si",
            "https://yewtu.be"
        )
        for (mirror in invidiousMirrors) {
            val result = runCatching { queryInvidiousMirror(sourceUrl, videoId, mirror) }.getOrNull()
            if (result != null && (result.videoOptions.isNotEmpty() || result.audioOptions.isNotEmpty())) {
                return result
            }
        }

        // 4. Fallback to public Piped API mirrors
        val pipedMirrors = listOf(
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.tokhmi.xyz",
            "https://pipedapi.adminforge.de",
            "https://api.piped.private.coffee",
            "https://pipedapi.moomoo.me"
        )
        for (mirror in pipedMirrors) {
            val result = runCatching { queryPipedMirror(sourceUrl, videoId, mirror) }.getOrNull()
            if (result != null && (result.videoOptions.isNotEmpty() || result.audioOptions.isNotEmpty())) {
                return result
            }
        }
        return null
    }

    private data class InnerTubeClient(
        val clientName: String,
        val clientId: String,
        val clientVersion: String,
        val userAgent: String
    )

    private fun fetchYouTubeWatchPageData(
        sourceUrl: String,
        videoId: String
    ): Pair<String?, ExtractedMediaInfo?>? {
        val req = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1")
            .header("User-Agent", DESKTOP_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()

        val html = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return null

        val visitorData = Regex(""""visitorData"\s*:\s*"([^"]+)"""")
            .find(html)?.groupValues?.getOrNull(1)

        val playerJson = extractBalancedJsonAfter(html, "ytInitialPlayerResponse =")
        val extracted = if (!playerJson.isNullOrBlank()) {
            runCatching { parseYouTubePlayerResponseJson(sourceUrl, videoId, playerJson) }.getOrNull()
        } else {
            null
        }
        return Pair(visitorData, extracted)
    }

    private fun extractBalancedJsonAfter(text: String, marker: String): String? {
        val idx = text.indexOf(marker)
        if (idx < 0) return null
        val start = text.indexOf('{', idx + marker.length)
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var escaped = false
        val maxEnd = minOf(text.length, start + 600_000)
        for (i in start until maxEnd) {
            val c = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inStr) {
                escaped = true
                continue
            }
            if (c == '"') {
                inStr = !inStr
                continue
            }
            if (!inStr) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun queryInnerTube(
        sourceUrl: String,
        videoId: String,
        client: InnerTubeClient,
        visitorData: String?
    ): ExtractedMediaInfo? {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", client.clientName)
                    put("clientVersion", client.clientVersion)
                    put("hl", "en")
                    put("gl", "US")
                    if (!visitorData.isNullOrBlank()) {
                        put("visitorData", visitorData)
                    }
                    when (client.clientName) {
                        "IOS" -> {
                            put("deviceMake", "Apple")
                            put("deviceModel", "iPhone16,2")
                            put("osName", "iPhone")
                            put("osVersion", "18.2.0")
                        }
                        "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> {
                            put("clientScreen", "EMBED")
                        }
                        else -> {
                            put("osName", "Android")
                            put("osVersion", "14")
                            put("androidSdkVersion", 34)
                        }
                    }
                })
                if (client.clientName == "TVHTML5_SIMPLY_EMBEDDED_PLAYER") {
                    put("thirdParty", JSONObject().apply {
                        put("embedUrl", "https://www.youtube.com/")
                    })
                }
            })
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val reqBuilder = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", client.userAgent)
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/watch?v=$videoId")
            .header("X-YouTube-Client-Name", client.clientId)
            .header("X-YouTube-Client-Version", client.clientVersion)

        if (!visitorData.isNullOrBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        }

        val req = reqBuilder
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val jsonStr = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        return parseYouTubePlayerResponseJson(sourceUrl, videoId, jsonStr)
    }

    fun parseYouTubePlayerResponseJson(
        sourceUrl: String,
        videoId: String,
        jsonStr: String
    ): ExtractedMediaInfo? {
        if (jsonStr.isBlank()) return null

        val root = JSONObject(jsonStr)
        val playStatus = root.optJSONObject("playabilityStatus")?.optString("status")
        if (playStatus != "OK") return null

        val details = root.optJSONObject("videoDetails")
        val title = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "YouTube Video"
        val author = details?.optString("author")?.takeIf { it.isNotBlank() } ?: "YouTube"
        val durationSec = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
        val thumbs = details?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumbnailUrl = if (thumbs != null && thumbs.length() > 0) {
            thumbs.optJSONObject(thumbs.length() - 1)?.optString("url")
        } else {
            "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        }

        val streamingData = root.optJSONObject("streamingData") ?: return null
        val adaptiveArr = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()
        val formatsArr = streamingData.optJSONArray("formats") ?: JSONArray()

        val audioOptions = mutableListOf<MediaQualityOption>()
        var bestAudioUrl: String? = null
        var bestAudioBitrate = -1
        var bestAudioBytes = 0L

        // 1. Extract direct M4A/MP4 audio-only streams first
        for (i in 0 until adaptiveArr.length()) {
            val f = adaptiveArr.optJSONObject(i) ?: continue
            val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
            val mime = f.optString("mimeType")
            if (mime.startsWith("audio/mp4") || mime.startsWith("audio/")) {
                val bitrateBps = f.optInt("averageBitrate", f.optInt("bitrate", 128000))
                val kbps = (bitrateBps / 1000).coerceAtLeast(48)
                val rawLen = f.optString("contentLength").toLongOrNull() ?: -1L
                val size = estimateSizeIfMissing(rawLen, bitrateBps, durationSec)
                val isM4a = mime.contains("mp4", ignoreCase = true)
                if (isM4a && kbps > bestAudioBitrate) {
                    bestAudioBitrate = kbps
                    bestAudioUrl = url
                    bestAudioBytes = size.coerceAtLeast(0L)
                }
                if (isM4a) {
                    audioOptions.add(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "M4A / MP3 Audio • $kbps kbps",
                            streamUrl = url,
                            mimeType = "audio/mp4",
                            resolutionLabel = "$kbps kbps",
                            bitrateKbps = kbps,
                            fileSizeBytes = size,
                            isHls = false,
                            isAudioOnly = true,
                            outputFormat = MediaOutputFormat.AUDIO_MP3,
                            badge = "MP3/M4A"
                        )
                    )
                }
            }
        }

        val videoOptions = mutableListOf<MediaQualityOption>()

        // 2. Adaptive MP4 (H.264/avc1 preferred for universal Android Gallery compatibility!) up to 4K/2K/1080p
        if (bestAudioUrl != null) {
            val seenHeights = mutableSetOf<Int>()
            val candidates = mutableListOf<JSONObject>()
            for (i in 0 until adaptiveArr.length()) {
                val f = adaptiveArr.optJSONObject(i) ?: continue
                val mime = f.optString("mimeType")
                val url = f.optString("url")
                if (url.startsWith("http") && mime.startsWith("video/mp4")) {
                    candidates.add(f)
                }
            }
            // Prefer avc1 (H.264) over av01 for universal Android Gallery playback
            candidates.sortWith(
                compareByDescending<JSONObject> { it.optInt("height", 0) }
                    .thenByDescending { if (it.optString("mimeType").contains("avc1")) 1 else 0 }
                    .thenByDescending { it.optInt("bitrate", 0) }
            )

            for (f in candidates) {
                val height = f.optInt("height", 0)
                if (height <= 0 || !seenHeights.add(height)) continue
                val url = f.optString("url")
                val rawLen = f.optString("contentLength").toLongOrNull() ?: -1L
                val bitrateBps = f.optInt("bitrate", 0)
                val size = estimateSizeIfMissing(rawLen, bitrateBps, durationSec).let {
                    if (it > 0L && bestAudioBytes > 0L) it + bestAudioBytes else it
                }
                val bitrateKbps = bitrateBps / 1000
                val resLabel = heightToLabel(height)
                videoOptions.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "$resLabel (MP4 + Audio)",
                        streamUrl = url,
                        mimeType = "video/mp4",
                        resolutionLabel = resLabel,
                        bitrateKbps = bitrateKbps,
                        fileSizeBytes = size,
                        isHls = false,
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4",
                        separateAudioUrl = bestAudioUrl
                    )
                )
            }
        }

        // 3. Progressive formats (360p/720p single stream with audio)
        for (i in 0 until formatsArr.length()) {
            val f = formatsArr.optJSONObject(i) ?: continue
            val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("video/mp4")) continue
            val height = f.optInt("height", 360)
            val resLabel = heightToLabel(height)
            if (videoOptions.none { it.resolutionLabel == resLabel }) {
                val rawLen = f.optString("contentLength").toLongOrNull() ?: -1L
                val bitrateBps = f.optInt("bitrate", 0)
                val size = estimateSizeIfMissing(rawLen, bitrateBps, durationSec)
                val kbps = bitrateBps / 1000
                videoOptions.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "$resLabel Fast (MP4)",
                        streamUrl = url,
                        mimeType = "video/mp4",
                        resolutionLabel = resLabel,
                        bitrateKbps = kbps,
                        fileSizeBytes = size,
                        isHls = false,
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4"
                    )
                )
            }
        }

        // 4. HLS fallback if adaptive/progressive didn't populate
        val hlsUrl = streamingData.optString("hlsManifestUrl")
        if (videoOptions.isEmpty() && hlsUrl.startsWith("http")) {
            val hlsVariants = parseHlsMasterPlaylist(hlsUrl)
            videoOptions.addAll(hlsVariants)
        }

        if (audioOptions.isEmpty() && videoOptions.isNotEmpty()) {
            audioOptions.addAll(
                buildAudioOptionsFromStream(
                    streamUrl = videoOptions.first().streamUrl,
                    isHls = videoOptions.first().isHls,
                    sourceAudioBytes = videoOptions.first().fileSizeBytes
                )
            )
        }

        val sortedVideos = videoOptions
            .distinctBy { it.resolutionLabel }
            .sortedByDescending { qualityRank(it.resolutionLabel, it.bitrateKbps) }

        val sortedAudio = audioOptions
            .distinctBy { it.bitrateKbps }
            .sortedByDescending { it.bitrateKbps }

        if (sortedVideos.isEmpty() && sortedAudio.isEmpty()) return null

        return ExtractedMediaInfo(
            sourceUrl = sourceUrl,
            title = title,
            authorOrSite = author,
            thumbnailUrl = thumbnailUrl,
            durationSeconds = durationSec,
            platformName = "YouTube",
            videoOptions = sortedVideos,
            audioOptions = sortedAudio
        )
    }

    private fun estimateSizeIfMissing(rawLen: Long, bitrateBps: Int, durationSec: Long): Long {
        if (rawLen > 0L) return rawLen
        if (bitrateBps > 0 && durationSec > 0L) {
            return (bitrateBps.toLong() * durationSec) / 8L
        }
        return -1L
    }

    private fun queryInvidiousMirror(
        sourceUrl: String,
        videoId: String,
        mirrorBase: String
    ): ExtractedMediaInfo? {
        val req = Request.Builder()
            .url("$mirrorBase/api/v1/videos/$videoId?local=true")
            .header("User-Agent", MOBILE_UA)
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        val root = JSONObject(body)
        val title = root.optString("title").takeIf { it.isNotBlank() } ?: "YouTube Video"
        val author = root.optString("author").takeIf { it.isNotBlank() } ?: "YouTube"
        val durationSec = root.optLong("lengthSeconds", 0L)
        val thumbs = root.optJSONArray("videoThumbnails")
        val thumb = if (thumbs != null && thumbs.length() > 0) {
            thumbs.optJSONObject(0)?.optString("url")
        } else {
            "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        }

        val formatStreams = root.optJSONArray("formatStreams") ?: JSONArray()
        val adaptiveFormats = root.optJSONArray("adaptiveFormats") ?: JSONArray()

        val audioOptions = mutableListOf<MediaQualityOption>()
        var bestAudioUrl: String? = null
        var bestBitrate = -1
        var bestAudioSize = 0L

        for (i in 0 until adaptiveFormats.length()) {
            val f = adaptiveFormats.optJSONObject(i) ?: continue
            val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
            val type = f.optString("type")
            if (type.startsWith("audio/mp4") || type.startsWith("audio/")) {
                val bps = f.optString("bitrate").toIntOrNull() ?: 128000
                val kbps = (bps / 1000).coerceAtLeast(48)
                val size = estimateSizeIfMissing(f.optString("clen").toLongOrNull() ?: -1L, bps, durationSec)
                if (type.contains("mp4", true) && kbps > bestBitrate) {
                    bestBitrate = kbps
                    bestAudioUrl = url
                    bestAudioSize = size.coerceAtLeast(0L)
                }
                if (type.contains("mp4", true)) {
                    audioOptions.add(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "MP3 / M4A • $kbps kbps",
                            streamUrl = url,
                            mimeType = "audio/mp4",
                            resolutionLabel = "$kbps kbps",
                            bitrateKbps = kbps,
                            fileSizeBytes = size,
                            isAudioOnly = true,
                            outputFormat = MediaOutputFormat.AUDIO_MP3,
                            badge = "MP3/M4A"
                        )
                    )
                }
            }
        }

        val videoOptions = mutableListOf<MediaQualityOption>()
        if (bestAudioUrl != null) {
            for (i in 0 until adaptiveFormats.length()) {
                val f = adaptiveFormats.optJSONObject(i) ?: continue
                val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
                val type = f.optString("type")
                if (!type.startsWith("video/mp4")) continue
                val res = f.optString("resolution")
                val height = res.removeSuffix("p").toIntOrNull() ?: 0
                if (height <= 0) continue
                val label = heightToLabel(height)
                val bps = f.optString("bitrate").toIntOrNull() ?: 0
                val size = estimateSizeIfMissing(f.optString("clen").toLongOrNull() ?: -1L, bps, durationSec)
                videoOptions.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "$label (MP4 + Audio)",
                        streamUrl = url,
                        mimeType = "video/mp4",
                        resolutionLabel = label,
                        bitrateKbps = bps / 1000,
                        fileSizeBytes = if (size > 0 && bestAudioSize > 0) size + bestAudioSize else size,
                        isHls = false,
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4",
                        separateAudioUrl = bestAudioUrl
                    )
                )
            }
        }

        for (i in 0 until formatStreams.length()) {
            val f = formatStreams.optJSONObject(i) ?: continue
            val url = f.optString("url").takeIf { it.startsWith("http") } ?: continue
            val res = f.optString("resolution")
            val height = res.removeSuffix("p").toIntOrNull() ?: 360
            val label = heightToLabel(height)
            if (videoOptions.none { it.resolutionLabel == label }) {
                val size = f.optString("size").toLongOrNull() ?: estimateSizeIfMissing(-1L, height * 2200, durationSec)
                videoOptions.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "$label Fast (MP4)",
                        streamUrl = url,
                        mimeType = "video/mp4",
                        resolutionLabel = label,
                        bitrateKbps = height * 2,
                        fileSizeBytes = size,
                        isHls = false,
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4"
                    )
                )
            }
        }

        val sortedVideos = videoOptions
            .distinctBy { it.resolutionLabel }
            .sortedByDescending { qualityRank(it.resolutionLabel, it.bitrateKbps) }
        val sortedAudio = audioOptions
            .distinctBy { it.bitrateKbps }
            .sortedByDescending { it.bitrateKbps }
        if (sortedVideos.isEmpty() && sortedAudio.isEmpty()) return null

        return ExtractedMediaInfo(
            sourceUrl = sourceUrl,
            title = title,
            authorOrSite = author,
            thumbnailUrl = thumb,
            durationSeconds = durationSec,
            platformName = "YouTube",
            videoOptions = sortedVideos,
            audioOptions = sortedAudio
        )
    }

    private fun queryPipedMirror(
        sourceUrl: String,
        videoId: String,
        mirrorBase: String
    ): ExtractedMediaInfo? {
        val req = Request.Builder()
            .url("$mirrorBase/streams/$videoId")
            .header("User-Agent", MOBILE_UA)
            .get()
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        val root = JSONObject(body)
        val title = root.optString("title").takeIf { it.isNotBlank() } ?: "YouTube Video"
        val author = root.optString("uploader").takeIf { it.isNotBlank() } ?: "YouTube"
        val thumb = root.optString("thumbnailUrl").takeIf { it.startsWith("http") }
        val durationSec = root.optLong("duration", 0L)

        val audioStreams = root.optJSONArray("audioStreams") ?: JSONArray()
        val videoStreams = root.optJSONArray("videoStreams") ?: JSONArray()

        val audioOptions = mutableListOf<MediaQualityOption>()
        var bestM4aAudioUrl: String? = null
        var bestBitrate = -1

        for (i in 0 until audioStreams.length()) {
            val a = audioStreams.optJSONObject(i) ?: continue
            val url = a.optString("url").takeIf { it.startsWith("http") } ?: continue
            val mime = a.optString("mimeType")
            val bitrateKbps = (a.optInt("bitrate", 128000) / 1000).coerceAtLeast(48)
            if (mime.contains("mp4", true) || mime.contains("m4a", true)) {
                if (bitrateKbps > bestBitrate) {
                    bestBitrate = bitrateKbps
                    bestM4aAudioUrl = url
                }
                audioOptions.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "MP3 / M4A • $bitrateKbps kbps",
                        streamUrl = url,
                        mimeType = "audio/mp4",
                        resolutionLabel = "$bitrateKbps kbps",
                        bitrateKbps = bitrateKbps,
                        isAudioOnly = true,
                        outputFormat = MediaOutputFormat.AUDIO_MP3,
                        badge = "MP3/M4A"
                    )
                )
            }
        }

        val videoOptions = mutableListOf<MediaQualityOption>()
        for (i in 0 until videoStreams.length()) {
            val v = videoStreams.optJSONObject(i) ?: continue
            val url = v.optString("url").takeIf { it.startsWith("http") } ?: continue
            val format = v.optString("format")
            val videoOnly = v.optBoolean("videoOnly", false)
            if (!format.contains("MPEG_4", true) && !v.optString("mimeType").contains("mp4", true)) continue
            if (videoOnly && bestM4aAudioUrl == null) continue

            val height = v.optInt("height", 0)
            val qualityStr = if (height > 0) heightToLabel(height) else v.optString("quality", "HD")
            val bitrateKbps = v.optInt("bitrate", 0) / 1000
            videoOptions.add(
                MediaQualityOption(
                    id = UUID.randomUUID().toString(),
                    label = "$qualityStr (MP4)",
                    streamUrl = url,
                    mimeType = "video/mp4",
                    resolutionLabel = qualityStr,
                    bitrateKbps = bitrateKbps,
                    isHls = false,
                    outputFormat = MediaOutputFormat.VIDEO_MP4,
                    badge = "MP4",
                    separateAudioUrl = if (videoOnly) bestM4aAudioUrl else null
                )
            )
        }

        val sortedVideos = videoOptions
            .distinctBy { it.resolutionLabel }
            .sortedByDescending { qualityRank(it.resolutionLabel, it.bitrateKbps) }
        val sortedAudio = audioOptions
            .distinctBy { it.bitrateKbps }
            .sortedByDescending { it.bitrateKbps }

        if (sortedVideos.isEmpty() && sortedAudio.isEmpty()) return null
        return ExtractedMediaInfo(
            sourceUrl = sourceUrl,
            title = title,
            authorOrSite = author,
            thumbnailUrl = thumb,
            durationSeconds = durationSec,
            platformName = "YouTube",
            videoOptions = sortedVideos,
            audioOptions = sortedAudio
        )
    }

    // --- TikTok Extractor ---

    private fun extractTikTokMedia(sourceUrl: String): ExtractedMediaInfo? {
        return runCatching {
            val encoded = URLEncoder.encode(sourceUrl, "UTF-8")
            val req = Request.Builder()
                .url("https://www.tikwm.com/api/?url=$encoded&hd=1")
                .header("User-Agent", MOBILE_UA)
                .get()
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string().orEmpty()
            }
            val root = JSONObject(body)
            if (root.optInt("code", -1) != 0) return null
            val data = root.optJSONObject("data") ?: return null

            val title = data.optString("title").takeIf { it.isNotBlank() } ?: "TikTok Video"
            val author = data.optJSONObject("author")?.optString("nickname").orEmpty().ifBlank { "TikTok" }
            val cover = data.optString("cover").takeIf { it.startsWith("http") }
            val duration = data.optLong("duration", 0L)
            val hdUrl = data.optString("hdplay").takeIf { it.startsWith("http") }
            val sdUrl = data.optString("play").takeIf { it.startsWith("http") }
            val musicUrl = data.optString("music").takeIf { it.startsWith("http") }

            val videos = mutableListOf<MediaQualityOption>()
            if (hdUrl != null) {
                videos.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "1080p Full HD (No Watermark)",
                        streamUrl = hdUrl,
                        mimeType = "video/mp4",
                        resolutionLabel = "1080p Full HD",
                        fileSizeBytes = data.optLong("hd_size", -1L),
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "HD MP4"
                    )
                )
            }
            if (sdUrl != null) {
                videos.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "720p HD (No Watermark)",
                        streamUrl = sdUrl,
                        mimeType = "video/mp4",
                        resolutionLabel = "720p HD",
                        fileSizeBytes = data.optLong("size", -1L),
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4"
                    )
                )
            }

            val audios = mutableListOf<MediaQualityOption>()
            if (musicUrl != null) {
                audios.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "Original MP3 Audio (320 kbps)",
                        streamUrl = musicUrl,
                        mimeType = "audio/mpeg",
                        resolutionLabel = "320 kbps",
                        bitrateKbps = 320,
                        isAudioOnly = true,
                        outputFormat = MediaOutputFormat.AUDIO_MP3,
                        badge = "MP3"
                    )
                )
            } else if (videos.isNotEmpty()) {
                audios.addAll(buildAudioOptionsFromStream(videos.first().streamUrl, false, videos.first().fileSizeBytes))
            }

            if (videos.isEmpty() && audios.isEmpty()) return null
            ExtractedMediaInfo(
                sourceUrl = sourceUrl,
                title = title,
                authorOrSite = author,
                thumbnailUrl = cover,
                durationSeconds = duration,
                platformName = "TikTok",
                videoOptions = videos,
                audioOptions = audios
            )
        }.getOrNull()
    }

    // --- X / Twitter Extractor (fxtwitter / vxtwitter API) ---

    private fun extractTwitterMedia(sourceUrl: String): ExtractedMediaInfo? {
        return runCatching {
            val path = Uri.parse(sourceUrl).path ?: return null
            val endpoints = listOf(
                "https://api.fxtwitter.com$path",
                "https://api.vxtwitter.com$path"
            )
            for (apiUrl in endpoints) {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("User-Agent", MOBILE_UA)
                    .get()
                    .build()
                val body = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
                }
                if (body.isBlank()) continue
                val root = JSONObject(body)
                val tweet = root.optJSONObject("tweet") ?: root
                val title = tweet.optString("text").takeIf { it.isNotBlank() }?.take(100) ?: "X Video"
                val author = tweet.optJSONObject("author")?.optString("name")
                    ?: tweet.optString("user_name").ifBlank { "X / Twitter" }

                val videoList = mutableListOf<MediaQualityOption>()
                var thumb: String? = null

                // fxtwitter format
                val mediaVideos = tweet.optJSONObject("media")?.optJSONArray("videos")
                if (mediaVideos != null && mediaVideos.length() > 0) {
                    val v = mediaVideos.optJSONObject(0)
                    thumb = v?.optString("thumbnail_url")?.takeIf { it.startsWith("http") }
                    val variants = v?.optJSONArray("variants")
                    if (variants != null) {
                        for (i in 0 until variants.length()) {
                            val item = variants.optJSONObject(i) ?: continue
                            val url = item.optString("url").takeIf { it.startsWith("http") } ?: continue
                            val ct = item.optString("content_type")
                            if (!ct.contains("mp4", true)) continue
                            val bps = item.optInt("bitrate", 0)
                            val label = inferResolutionTag(url)
                            videoList.add(
                                MediaQualityOption(
                                    id = UUID.randomUUID().toString(),
                                    label = "$label (MP4)",
                                    streamUrl = url,
                                    mimeType = "video/mp4",
                                    resolutionLabel = label,
                                    bitrateKbps = bps / 1000,
                                    outputFormat = MediaOutputFormat.VIDEO_MP4,
                                    badge = "MP4"
                                )
                            )
                        }
                    }
                }

                // vxtwitter format fallback
                if (videoList.isEmpty()) {
                    val mediaUrls = tweet.optJSONArray("media_extended")
                    if (mediaUrls != null) {
                        for (i in 0 until mediaUrls.length()) {
                            val m = mediaUrls.optJSONObject(i) ?: continue
                            val url = m.optString("url").takeIf { it.startsWith("http") } ?: continue
                            if (thumb == null) thumb = m.optString("thumbnail_url").takeIf { it.startsWith("http") }
                            if (m.optString("type") == "video" || url.contains(".mp4")) {
                                videoList.add(
                                    MediaQualityOption(
                                        id = UUID.randomUUID().toString(),
                                        label = "HD Video (MP4)",
                                        streamUrl = url,
                                        mimeType = "video/mp4",
                                        resolutionLabel = "720p HD",
                                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                                        badge = "MP4"
                                    )
                                )
                            }
                        }
                    }
                }

                val sorted = videoList.distinctBy { it.streamUrl }.sortedByDescending { it.bitrateKbps }
                if (sorted.isNotEmpty()) {
                    return@runCatching ExtractedMediaInfo(
                        sourceUrl = sourceUrl,
                        title = title,
                        authorOrSite = author,
                        thumbnailUrl = thumb,
                        durationSeconds = 0L,
                        platformName = "X / Twitter",
                        videoOptions = sorted,
                        audioOptions = buildAudioOptionsFromStream(sorted.first().streamUrl, false, -1L)
                    )
                }
            }
            null
        }.getOrNull()
    }

    // --- Reddit Extractor ---

    private fun extractRedditMedia(sourceUrl: String): ExtractedMediaInfo? {
        return runCatching {
            val clean = sourceUrl.substringBefore("?").trimEnd('/')
            val req = Request.Builder()
                .url("$clean.json")
                .header("User-Agent", MOBILE_UA)
                .get()
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string().orEmpty()
            }
            val arr = JSONArray(body)
            val post = arr.optJSONObject(0)
                ?.optJSONObject("data")
                ?.optJSONArray("children")
                ?.optJSONObject(0)
                ?.optJSONObject("data") ?: return null
            val title = post.optString("title").takeIf { it.isNotBlank() } ?: "Reddit Video"
            val redditVideo = post.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                ?: post.optJSONObject("media")?.optJSONObject("reddit_video")
                ?: return null
            val fallbackUrl = redditVideo.optString("fallback_url").takeIf { it.startsWith("http") } ?: return null
            val hlsUrl = redditVideo.optString("hls_url").takeIf { it.startsWith("http") }
            val thumb = post.optString("thumbnail").takeIf { it.startsWith("http") }
            val videos = mutableListOf<MediaQualityOption>()
            if (hlsUrl != null) {
                videos.addAll(parseHlsMasterPlaylist(hlsUrl))
            }
            if (videos.isEmpty()) {
                videos.add(
                    MediaQualityOption(
                        id = UUID.randomUUID().toString(),
                        label = "HD Video (MP4)",
                        streamUrl = fallbackUrl,
                        mimeType = "video/mp4",
                        resolutionLabel = "720p HD",
                        outputFormat = MediaOutputFormat.VIDEO_MP4,
                        badge = "MP4"
                    )
                )
            }
            ExtractedMediaInfo(
                sourceUrl = sourceUrl,
                title = title,
                authorOrSite = "Reddit",
                thumbnailUrl = thumb,
                durationSeconds = redditVideo.optLong("duration", 0L),
                platformName = "Reddit",
                videoOptions = videos,
                audioOptions = buildAudioOptionsFromStream(videos.first().streamUrl, videos.first().isHls, -1L)
            )
        }.getOrNull()
    }

    private fun heightToLabel(height: Int): String = when {
        height >= 2160 -> "4K 2160p"
        height >= 1440 -> "2K 1440p QHD"
        height >= 1080 -> "1080p Full HD"
        height >= 720 -> "720p HD"
        height >= 480 -> "480p SD"
        else -> "${height}p"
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
            .header("User-Agent", MOBILE_UA)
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

        if (contentType.startsWith("text/") || contentType.contains("html")) {
            return null
        }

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

        val tagSrcRegex = Regex(
            """<(?:video|audio|source)[^>]+src\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        tagSrcRegex.findAll(html).forEach { match ->
            rawCandidates.add(resolveRelativeUrl(pageUrl, unescapeUrl(match.groupValues[1])))
        }

        extractJsonLdContentUrls(html).forEach {
            rawCandidates.add(resolveRelativeUrl(pageUrl, it))
        }

        val jsonFieldRegex = Regex(
            """"(?:playable_url_quality_hd|hd_src|playable_url|sd_src|video_url|playback_url|contentUrl|downloadAddr|playAddr|mp4Url|hlsUrl)"\s*:\s*"(https?:[^"]+)"""",
            RegexOption.IGNORE_CASE
        )
        jsonFieldRegex.findAll(html).forEach { match ->
            rawCandidates.add(unescapeUrl(match.groupValues[1]))
        }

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
            .filterNot { isEmbedOrWebpageTrap(it) }
            .distinct()

        if (validStreams.isEmpty()) return null

        val videoOptions = mutableListOf<MediaQualityOption>()
        val audioOptions = mutableListOf<MediaQualityOption>()

        for (stream in validStreams.take(8)) {
            val lower = stream.lowercase().substringBefore("?")
            // Verify stream is NOT text/html before presenting it as a downloadable video!
            val probed = probeHeaders(stream)
            val ct = probed.first
            if (ct.startsWith("text/") || ct.contains("html")) continue

            when {
                lower.endsWith(".m3u8") || stream.contains(".m3u8?") || ct.contains("mpegurl") -> {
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
                lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".aac") ||
                    lower.endsWith(".ogg") || ct.startsWith("audio/") -> {
                    val ext = lower.substringAfterLast(".", "mp3").uppercase()
                    audioOptions.add(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "$ext Original Audio (320 kbps)",
                            streamUrl = stream,
                            mimeType = if (ext == "MP3") "audio/mpeg" else "audio/mp4",
                            resolutionLabel = "320 kbps",
                            bitrateKbps = 320,
                            fileSizeBytes = probed.second,
                            isAudioOnly = true,
                            outputFormat = MediaOutputFormat.AUDIO_MP3,
                            badge = ext
                        )
                    )
                }
                else -> {
                    val qualityTag = inferResolutionTag(stream)
                    videoOptions.add(
                        MediaQualityOption(
                            id = UUID.randomUUID().toString(),
                            label = "$qualityTag Video (MP4)",
                            streamUrl = stream,
                            mimeType = "video/mp4",
                            resolutionLabel = qualityTag,
                            fileSizeBytes = probed.second,
                            isHls = false,
                            outputFormat = MediaOutputFormat.VIDEO_MP4,
                            badge = "MP4"
                        )
                    )
                }
            }
        }

        val distinctVideos = videoOptions
            .distinctBy { it.streamUrl }
            .sortedByDescending { qualityRank(it.resolutionLabel, it.bitrateKbps) }

        if (distinctVideos.isEmpty() && audioOptions.isEmpty()) return null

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

    private fun isEmbedOrWebpageTrap(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
            lower.endsWith(".webp") || lower.endsWith(".css") || lower.endsWith(".js") ||
            lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".php")
        ) {
            return true
        }
        return lower.contains("/embed/") ||
            lower.contains("youtube.com/watch") ||
            lower.contains("player.vimeo.com/video") ||
            lower.contains("/iframe")
    }

    private fun probeHeaders(url: String): Pair<String, Long> {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", MOBILE_UA)
                .head()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val ct = resp.header("Content-Type").orEmpty().lowercase().substringBefore(";")
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                Pair(ct, len)
            }
        }.getOrDefault(Pair("", -1L))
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
                .header("User-Agent", MOBILE_UA)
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
                            height >= 1440 -> "2K 1440p QHD"
                            height >= 1080 -> "1080p Full HD"
                            height >= 720 -> "720p HD"
                            height >= 480 -> "480p SD"
                            height > 0 -> "${height}p"
                            bw > 2_500_000 -> "1080p Full HD"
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
