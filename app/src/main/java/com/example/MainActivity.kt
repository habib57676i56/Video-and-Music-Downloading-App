package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.model.DownloadStatus
import com.example.ui.MediaFlowViewModel
import com.example.ui.components.MediaPlayerDialog
import com.example.ui.components.QualitySelectionSheet
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SmartBrowserScreen
import com.example.ui.theme.MediaFlowTheme

const val ROUTE_HOME = "home"
const val ROUTE_BROWSER = "browser"
const val ROUTE_DOWNLOADS = "downloads"
const val ROUTE_SETTINGS = "settings"

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_BROWSER_URL = "extra_open_browser_url"
    }

    private val viewModel: MediaFlowViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)

        setContent {
            MediaFlowAppRoot(viewModel = viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        val browserUrl = intent?.getStringExtra(EXTRA_OPEN_BROWSER_URL)
        if (!browserUrl.isNullOrBlank()) {
            viewModel.openInSmartBrowser(browserUrl)
            return
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleIncomingSharedText(sharedText)
            }
        }
    }
}

private data class NavDestinationItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val badgeCount: Int = 0
)

@Composable
fun MediaFlowAppRoot(viewModel: MediaFlowViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val urlInput by viewModel.urlInput.collectAsStateWithLifecycle()
    val analysisState by viewModel.analysisState.collectAsStateWithLifecycle()
    val sheetMediaInfo by viewModel.sheetMediaInfo.collectAsStateWithLifecycle()
    val selectedFormat by viewModel.selectedFormat.collectAsStateWithLifecycle()
    val browserTargetUrl by viewModel.browserTargetUrl.collectAsStateWithLifecycle()
    val sniffedStreams by viewModel.sniffedStreams.collectAsStateWithLifecycle()
    val clipboardCandidate by viewModel.clipboardCandidate.collectAsStateWithLifecycle()
    val playerEntity by viewModel.playerEntity.collectAsStateWithLifecycle()
    val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()
    val pendingNavRoute by viewModel.pendingNavRoute.collectAsStateWithLifecycle()

    val strings = remember(settings.language) { stringsFor(settings.language) }
    val layoutDirection = if (settings.language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { }
    )

    // Check clipboard on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.checkClipboardForLinks(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiMessage) {
        val code = uiMessage ?: return@LaunchedEffect
        val text = when (code) {
            "STARTED" -> strings.downloadStartedToast
            "WIFI_BLOCKED" -> strings.wifiBlockedMessage
            "CLEARED" -> strings.clearCompletedDone
            else -> code
        }
        snackbarHostState.showSnackbar(text)
        viewModel.consumeUiMessage()
    }

    val activeDownloads = remember(downloads) {
        downloads.filter { it.downloadStatus.isActive }
    }
    val completedDownloads = remember(downloads) {
        downloads.filter { it.downloadStatus == DownloadStatus.COMPLETED }
    }
    val aggregateSpeed = remember(activeDownloads) {
        activeDownloads.sumOf { it.speedBytesPerSec }
    }
    val totalCompletedBytes = remember(completedDownloads) {
        completedDownloads.sumOf { it.totalBytes.coerceAtLeast(0L) }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_HOME

    LaunchedEffect(pendingNavRoute) {
        val route = pendingNavRoute ?: return@LaunchedEffect
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        viewModel.consumePendingNavRoute()
    }

    val navItems = listOf(
        NavDestinationItem(
            route = ROUTE_HOME,
            label = strings.tabHome,
            selectedIcon = Icons.Rounded.Download,
            unselectedIcon = Icons.Outlined.Download
        ),
        NavDestinationItem(
            route = ROUTE_BROWSER,
            label = strings.tabBrowser,
            selectedIcon = Icons.Rounded.Language,
            unselectedIcon = Icons.Outlined.Language,
            badgeCount = sniffedStreams.size
        ),
        NavDestinationItem(
            route = ROUTE_DOWNLOADS,
            label = strings.tabDownloads,
            selectedIcon = Icons.Rounded.Folder,
            unselectedIcon = Icons.Outlined.Folder,
            badgeCount = activeDownloads.size
        ),
        NavDestinationItem(
            route = ROUTE_SETTINGS,
            label = strings.tabSettings,
            selectedIcon = Icons.Rounded.Settings,
            unselectedIcon = Icons.Outlined.Settings
        )
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalAppStrings provides strings
    ) {
        MediaFlowTheme(
            darkTheme = settings.darkMode,
            backdropStyle = settings.backdropStyle
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavRail = maxWidth >= 600.dp

                // Atmospheric Studio Backdrop behind all screens
                if (settings.darkMode) {
                    Image(
                        painter = painterResource(id = R.drawable.img_studio_bg),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.88f)
                                    )
                                )
                            )
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.background,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.06f),
                                        MaterialTheme.colorScheme.background
                                    )
                                )
                            )
                    )
                }

                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    bottomBar = {
                        if (!useNavRail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                            ) {
                                navItems.forEach { item ->
                                    val selected = currentRoute == item.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            navController.navigate(item.route) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            BadgedBox(
                                                badge = {
                                                    if (item.badgeCount > 0) {
                                                        Badge { Text("${item.badgeCount}") }
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                    contentDescription = item.label
                                                )
                                            }
                                        },
                                        label = {
                                            Text(
                                                text = item.label,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier.testTag("nav_${item.route}")
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useNavRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxHeight()
                            ) {
                                navItems.forEach { item ->
                                    val selected = currentRoute == item.route
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = {
                                            navController.navigate(item.route) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            BadgedBox(
                                                badge = {
                                                    if (item.badgeCount > 0) {
                                                        Badge { Text("${item.badgeCount}") }
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                    contentDescription = item.label
                                                )
                                            }
                                        },
                                        label = { Text(item.label, maxLines = 1) },
                                        modifier = Modifier.testTag("nav_rail_${item.route}")
                                    )
                                }
                            }
                        }

                        NavHost(
                            navController = navController,
                            startDestination = ROUTE_HOME,
                            modifier = Modifier.weight(1f)
                        ) {
                            composable(ROUTE_HOME) {
                                HomeScreen(
                                    urlInput = urlInput,
                                    analysisState = analysisState,
                                    clipboardCandidate = clipboardCandidate,
                                    turboThreads = settings.turboThreads,
                                    activeCount = activeDownloads.size,
                                    aggregateSpeedBytes = aggregateSpeed,
                                    onUrlChange = viewModel::onUrlInputChange,
                                    onPasteClick = { viewModel.pasteFromClipboard(context) },
                                    onClearClick = viewModel::clearUrlInput,
                                    onAnalyzeClick = viewModel::analyzeCurrentUrl,
                                    onAcceptClipboard = viewModel::acceptClipboardCandidate,
                                    onDismissClipboard = viewModel::dismissClipboardCandidate,
                                    onOpenBrowser = viewModel::openInSmartBrowser
                                )
                            }

                            composable(ROUTE_BROWSER) {
                                SmartBrowserScreen(
                                    targetUrl = browserTargetUrl,
                                    sniffedStreams = sniffedStreams,
                                    onClearTargetUrl = viewModel::clearBrowserTargetUrl,
                                    onStreamSniffed = viewModel::onStreamSniffed,
                                    onClearStreams = viewModel::clearSniffedStreams,
                                    onSelectStreamForDownload = viewModel::openQualityPickerForSniffedStream
                                )
                            }

                            composable(ROUTE_DOWNLOADS) {
                                DownloadsScreen(
                                    downloads = downloads,
                                    onPause = viewModel::pauseDownload,
                                    onResumeOrRetry = viewModel::resumeOrRetryDownload,
                                    onCancel = viewModel::cancelDownload,
                                    onDelete = viewModel::deleteDownload,
                                    onPlay = viewModel::openPlayer
                                )
                            }

                            composable(ROUTE_SETTINGS) {
                                SettingsScreen(
                                    settings = settings,
                                    completedCount = completedDownloads.size,
                                    totalDownloadedBytes = totalCompletedBytes,
                                    onUpdateThreads = viewModel::updateTurboThreads,
                                    onUpdateMaxConcurrent = viewModel::updateMaxConcurrent,
                                    onUpdateDefaultFormat = viewModel::updateDefaultFormat,
                                    onUpdatePreferredVideoQuality = viewModel::updatePreferredVideoQuality,
                                    onUpdatePreferredAudioBitrate = viewModel::updatePreferredAudioBitrate,
                                    onUpdateBackdropStyle = viewModel::updateBackdropStyle,
                                    onUpdateDesktopUa = viewModel::updateUseDesktopUserAgent,
                                    onUpdateWifiOnly = viewModel::updateWifiOnly,
                                    onUpdateDarkMode = viewModel::updateDarkMode,
                                    onUpdateLanguage = viewModel::updateLanguage,
                                    onUpdateAutoClipboard = viewModel::updateAutoClipboard,
                                    onClearCompleted = viewModel::clearCompletedHistory
                                )
                            }
                        }
                    }
                }
            }

            // Quality & Format Selection Sheet (Video MP4 vs Music MP3)
            sheetMediaInfo?.let { info ->
                QualitySelectionSheet(
                    mediaInfo = info,
                    selectedFormat = selectedFormat,
                    turboThreads = settings.turboThreads,
                    onSelectFormat = viewModel::selectFormat,
                    onDownloadOption = { option ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        viewModel.startDownload(info, option)
                        navController.navigate(ROUTE_DOWNLOADS) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onDismiss = viewModel::dismissQualitySheet
                )
            }

            // Built-In In-App Video & MP3 Player
            playerEntity?.let { entity ->
                MediaPlayerDialog(
                    entity = entity,
                    onDismiss = viewModel::closePlayer
                )
            }
        }
    }
}
