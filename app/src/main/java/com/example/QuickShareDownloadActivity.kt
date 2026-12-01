package com.example

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.ExtractedMediaInfo
import com.example.data.model.MediaOutputFormat
import com.example.data.model.UrlAnalysisResult
import com.example.data.preferences.UserSettings
import com.example.engine.DownloadCoordinator
import com.example.engine.MediaExtractorEngine
import com.example.ui.components.LiquidGlassSurface
import com.example.ui.components.QualitySelectionContent
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsFor
import com.example.ui.theme.MediaFlowTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Floating translucent share-sheet overlay activity.
 * Runs directly on top of the app the user is currently watching without switching away.
 * Includes both fast HTTP extraction AND an embedded silent WebView stream sniffer so
 * social/video links resolve right inside the floating sheet without leaving the current app.
 */
class QuickShareDownloadActivity : ComponentActivity() {

    private var sharedTextState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sharedTextState.value = extractSharedText(intent)

        if (sharedTextState.value.isNullOrBlank()) {
            finishQuietly()
            return
        }

        val app = application as MediaFlowApplication

        setContent {
            val settings by app.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = UserSettings()
            )
            val strings = remember(settings.language) { stringsFor(settings.language) }
            val layoutDirection = if (settings.language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr

            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalAppStrings provides strings
            ) {
                MediaFlowTheme(
                    darkTheme = settings.darkMode,
                    backdropStyle = settings.backdropStyle
                ) {
                    QuickShareSheetScreen(
                        rawSharedText = sharedTextState.value.orEmpty(),
                        settings = settings,
                        app = app,
                        onOpenInSmartBrowser = { url ->
                            val browserIntent = Intent(this, MainActivity::class.java).apply {
                                putExtra(MainActivity.EXTRA_OPEN_BROWSER_URL, url)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                            startActivity(browserIntent)
                            finishQuietly()
                        },
                        onClose = { finishQuietly() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val text = extractSharedText(intent)
        if (!text.isNullOrBlank()) {
            sharedTextState.value = text
        }
    }

    private fun finishQuietly() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            return intent.getStringExtra(Intent.EXTRA_TEXT)
        }
        return null
    }
}

private sealed class QuickShareState {
    data object Analyzing : QuickShareState()
    data class BackgroundSniffing(val url: String, val platformName: String) : QuickShareState()
    data class Ready(val info: ExtractedMediaInfo) : QuickShareState()
    data class NeedsBrowser(val url: String, val platformName: String) : QuickShareState()
    data object Error : QuickShareState()
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QuickShareSheetScreen(
    rawSharedText: String,
    settings: UserSettings,
    app: MediaFlowApplication,
    onOpenInSmartBrowser: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val scope = rememberCoroutineScope()

    var uiState by remember { mutableStateOf<QuickShareState>(QuickShareState.Analyzing) }
    var selectedFormat by remember(settings.defaultFormat) { mutableStateOf(settings.defaultFormat) }
    var retryToken by remember { mutableStateOf(0) }

    BackHandler(onBack = onClose)

    LaunchedEffect(rawSharedText, settings.useDesktopUserAgent, retryToken) {
        uiState = QuickShareState.Analyzing
        when (val result = app.extractorEngine.analyzeUrl(rawSharedText, settings.useDesktopUserAgent)) {
            is UrlAnalysisResult.Success -> {
                selectedFormat = if (result.info.videoOptions.isEmpty() && result.info.audioOptions.isNotEmpty()) {
                    MediaOutputFormat.AUDIO_MP3
                } else {
                    settings.defaultFormat
                }
                uiState = QuickShareState.Ready(result.info)
            }
            is UrlAnalysisResult.NeedsBrowserSniffing -> {
                // Silent headless WebView extractor right inside this overlay (no leaving current app!)
                uiState = QuickShareState.BackgroundSniffing(result.url, result.platformName)
            }
            is UrlAnalysisResult.Error -> {
                uiState = QuickShareState.Error
            }
        }
    }

    // Timeout watcher for silent WebView sniffing
    val sniffingState = uiState as? QuickShareState.BackgroundSniffing
    LaunchedEffect(sniffingState?.url, retryToken) {
        if (sniffingState != null) {
            delay(11500L)
            if (uiState is QuickShareState.BackgroundSniffing) {
                uiState = QuickShareState.NeedsBrowser(sniffingState.url, sniffingState.platformName)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Silent 1dp WebView extractor active only while BackgroundSniffing
        if (sniffingState != null) {
            SilentOverlayStreamSniffer(
                targetUrl = sniffingState.url,
                useDesktopUa = settings.useDesktopUserAgent,
                onYouTubePlayerJson = { jsonStr ->
                    if (uiState is QuickShareState.BackgroundSniffing) {
                        scope.launch {
                            val vidId = app.extractorEngine.extractYouTubeVideoId(sniffingState.url)
                            val info = if (vidId != null) {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        app.extractorEngine.parseYouTubePlayerResponseJson(
                                            sourceUrl = sniffingState.url,
                                            videoId = vidId,
                                            jsonStr = jsonStr
                                        )
                                    }.getOrNull()
                                }
                            } else null
                            if (info != null) {
                                selectedFormat = if (info.videoOptions.isEmpty() && info.audioOptions.isNotEmpty()) {
                                    MediaOutputFormat.AUDIO_MP3
                                } else {
                                    settings.defaultFormat
                                }
                                uiState = QuickShareState.Ready(info)
                            }
                        }
                    }
                },
                onStreamCaptured = { streamUrl, pageTitle, mime ->
                    if (uiState is QuickShareState.BackgroundSniffing) {
                        scope.launch {
                            val info = withContext(Dispatchers.IO) {
                                app.extractorEngine.buildInfoFromDirectStream(
                                    sourceUrl = sniffingState.url,
                                    streamUrl = streamUrl,
                                    mimeType = mime,
                                    contentLength = -1L,
                                    platform = sniffingState.platformName,
                                    explicitTitle = pageTitle
                                )
                            }
                            selectedFormat = if (info.videoOptions.isEmpty() && info.audioOptions.isNotEmpty()) {
                                MediaOutputFormat.AUDIO_MP3
                            } else {
                                settings.defaultFormat
                            }
                            uiState = QuickShareState.Ready(info)
                        }
                    }
                }
            )
        }

        LiquidGlassSurface(
            shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
            glassAlpha = 0.86f,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { }
                )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, start = 20.dp, end = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .background(
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                RoundedCornerShape(50)
                            )
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = strings.appName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.testTag("quick_share_close")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = strings.cancelAction
                            )
                        }
                    }
                }

                when (val state = uiState) {
                    is QuickShareState.Analyzing, is QuickShareState.BackgroundSniffing -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = strings.analyzingTitle,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = strings.analyzingHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is QuickShareState.Ready -> {
                        QualitySelectionContent(
                            mediaInfo = state.info,
                            selectedFormat = selectedFormat,
                            turboThreads = settings.turboThreads,
                            onSelectFormat = { selectedFormat = it },
                            onDownloadOption = { option ->
                                // No extra permission dialogs or Activity switches here: stay over current app!
                                scope.launch {
                                    when (app.downloadCoordinator.enqueueDownload(state.info, option)) {
                                        is DownloadCoordinator.EnqueueOutcome.Started -> {
                                            Toast.makeText(
                                                context,
                                                strings.downloadStartedToast,
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            onClose()
                                        }
                                        DownloadCoordinator.EnqueueOutcome.BlockedByWifiOnly -> {
                                            Toast.makeText(
                                                context,
                                                strings.wifiBlockedMessage,
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            }
                        )
                    }

                    is QuickShareState.NeedsBrowser -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Public,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = "${state.platformName} • ${strings.extractorNeedBrowserTitle}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = strings.extractorNeedBrowserBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onOpenInSmartBrowser(state.url) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("quick_share_open_browser")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Language,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.tabBrowser, maxLines = 1)
                                }
                                Button(
                                    onClick = { retryToken++ },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("quick_share_retry")
                                ) {
                                    Text(strings.retryExtractBtn)
                                }
                            }
                        }
                    }

                    is QuickShareState.Error -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = strings.extractorErrorInvalidUrl,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = onClose,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                            ) {
                                Text(strings.cancelAction)
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SilentOverlayStreamSniffer(
    targetUrl: String,
    useDesktopUa: Boolean,
    onYouTubePlayerJson: (String) -> Unit,
    onStreamCaptured: (streamUrl: String, pageTitle: String, mimeType: String) -> Unit
) {
    var webViewHolder by remember { mutableStateOf<WebView?>(null) }
    var captured by remember(targetUrl) { mutableStateOf(false) }

    DisposableEffect(targetUrl) {
        onDispose {
            webViewHolder?.let { wv ->
                wv.stopLoading()
                wv.destroy()
            }
        }
    }

    LaunchedEffect(webViewHolder, targetUrl) {
        val jsScan = """
            (function() {
                try {
                    if (window.ytInitialPlayerResponse && window.ytInitialPlayerResponse.streamingData) {
                        return 'YTJSON::' + JSON.stringify(window.ytInitialPlayerResponse);
                    }
                } catch(e) {}
                var urls = [];
                document.querySelectorAll('video, audio, source').forEach(function(el) {
                    var src = el.currentSrc || el.src || el.getAttribute('src');
                    if (src && src.startsWith('http') && !src.includes('&range=')) urls.push(src);
                });
                var meta = document.querySelector('meta[property="og:video"], meta[property="og:video:url"], meta[property="og:video:secure_url"]');
                if (meta && meta.content && meta.content.startsWith('http') && !meta.content.includes('/embed/')) {
                    urls.push(meta.content);
                }
                return JSON.stringify(urls);
            })();
        """.trimIndent()

        repeat(8) {
            delay(1300L)
            if (captured) return@LaunchedEffect
            val wv = webViewHolder ?: return@repeat
            val pageTitle = wv.title.orEmpty()
            wv.evaluateJavascript(jsScan) { raw ->
                if (!captured && !raw.isNullOrBlank() && raw != "null") {
                    if (raw.contains("YTJSON::")) {
                        val unescaped = raw.trim('"')
                            .substringAfter("YTJSON::")
                            .replace("\\\"", "\"")
                            .replace("\\\\", "\\")
                        if (unescaped.startsWith("{")) {
                            captured = true
                            onYouTubePlayerJson(unescaped)
                            return@evaluateJavascript
                        }
                    }
                    val cleaned = raw.trim('"').replace("\\\"", "\"")
                    val firstUrl = Regex("""https?://[^"\s,\]]+""").find(cleaned)?.value?.replace("\\/", "/")
                    if (!firstUrl.isNullOrBlank() && !firstUrl.startsWith("blob:") && !firstUrl.contains("&range=")) {
                        captured = true
                        onStreamCaptured(firstUrl, pageTitle, guessMime(firstUrl))
                    }
                }
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(1, 1)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = if (useDesktopUa) MediaExtractorEngine.DESKTOP_UA else MediaExtractorEngine.MOBILE_UA
                }
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString().orEmpty()
                        val accept = request?.requestHeaders?.get("Accept").orEmpty()
                        if (!captured && isMediaStreamRequest(reqUrl, accept)) {
                            captured = true
                            val title = view?.title.orEmpty()
                            view?.post {
                                onStreamCaptured(reqUrl, title, guessMime(reqUrl))
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }
                }
                loadUrl(targetUrl)
                webViewHolder = this
            }
        },
        modifier = Modifier
            .size(1.dp)
            .alpha(0f)
    )
}

private fun isMediaStreamRequest(url: String, acceptHeader: String): Boolean {
    val clean = url.lowercase().substringBefore("?")
    if (clean.endsWith(".ts") || clean.endsWith(".m4s") || clean.endsWith(".vtt") ||
        clean.endsWith(".js") || clean.endsWith(".css") || url.contains("&range=", ignoreCase = true)
    ) {
        return false
    }
    return clean.endsWith(".mp4") ||
        clean.endsWith(".m3u8") ||
        clean.endsWith(".mp3") ||
        clean.endsWith(".m4a") ||
        clean.endsWith(".aac") ||
        url.contains(".m3u8?", ignoreCase = true) ||
        url.contains(".mp4?", ignoreCase = true) ||
        acceptHeader.startsWith("video/") ||
        acceptHeader.startsWith("audio/")
}

private fun guessMime(url: String): String {
    val clean = url.lowercase().substringBefore("?")
    return when {
        clean.endsWith(".m3u8") || url.contains(".m3u8?") -> "application/vnd.apple.mpegurl"
        clean.endsWith(".mp3") -> "audio/mpeg"
        clean.endsWith(".m4a") || clean.endsWith(".aac") -> "audio/mp4"
        clean.endsWith(".webm") -> "video/webm"
        else -> "video/mp4"
    }
}
