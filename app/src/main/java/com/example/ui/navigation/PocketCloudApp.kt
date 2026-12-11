package com.example.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.cloud.FirebaseHubRepository
import com.example.data.local.UserPreferencesRepository
import com.example.media.MediaPlayerScreen
import com.example.media.PdfViewerScreen
import com.example.ui.PocketCloudViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOut
import com.example.ui.files.FilesVaultScreen
import com.example.ui.hub.HubScreen
import com.example.ui.logs.ActivityAndFeedScreen
import com.example.ui.media.MoviesScreen
import com.example.ui.media.MusicScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.PocketCloudTheme
import com.example.ui.theme.ThemeMode
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.serialization.Serializable

@Serializable data object HubRoute
@Serializable data object MoviesRoute
@Serializable data object MusicRoute
@Serializable data object FilesRoute
@Serializable data object ActivityRoute
@Serializable data object SettingsRoute
@Serializable data class VideoPlayerRoute(
    val title: String,
    val uriString: String,
    val initialPositionMs: Long,
    val movieId: String
)
@Serializable data class PdfViewerRoute(
    val title: String,
    val uriString: String
)

private data class TopTab(
    val label: String,
    val icon: ImageVector,
    val route: Any,
    val testTag: String
)

private tailrec fun Context?.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun PocketCloudApp(
    incomingNfcPayload: String?,
    onConsumedNfcPayload: () -> Unit
) {
    val context = LocalContext.current
    val prefsRepo = remember(context) { UserPreferencesRepository(context.applicationContext) }
    val globalSettings by prefsRepo.settingsFlow.collectAsStateWithLifecycle(
        initialValue = com.example.data.local.PocketCloudSettings(themeMode = ThemeMode.OLED_DARK)
    )

    var authUid by remember { mutableStateOf(Firebase.auth.currentUser?.uid) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            authUid = auth.currentUser?.uid
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    PocketCloudTheme(themeMode = globalSettings.themeMode) {
        val activeUid = authUid
        if (activeUid == null) {
            AuthScreen(
                onAuthSuccess = {
                    authUid = Firebase.auth.currentUser?.uid
                }
            )
        } else {
            key(activeUid) {
                val vm: PocketCloudViewModel = viewModel(
                    key = activeUid,
                    factory = viewModelFactory {
                        initializer {
                            PocketCloudViewModel(
                                appContext = context.applicationContext,
                                hubRepository = FirebaseHubRepository(context.applicationContext),
                                currentUserId = activeUid
                            )
                        }
                    }
                )
                AuthenticatedShell(
                    viewModel = vm,
                    incomingNfcPayload = incomingNfcPayload,
                    onConsumedNfcPayload = onConsumedNfcPayload
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun AuthenticatedShell(
    viewModel: PocketCloudViewModel,
    incomingNfcPayload: String?,
    onConsumedNfcPayload: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val serverState by viewModel.serverState.collectAsStateWithLifecycle()
    val proximityState by viewModel.proximityState.collectAsStateWithLifecycle()
    val hubNodesState by viewModel.hubNodes.collectAsStateWithLifecycle()
    val linkedNodesState by viewModel.linkedNodes.collectAsStateWithLifecycle()
    val savedPeers by viewModel.savedPeers.collectAsStateWithLifecycle()
    val movies by viewModel.movies.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val activeTrack by viewModel.activeAudioTrack.collectAsStateWithLifecycle()
    val sharedFolders by viewModel.sharedFolders.collectAsStateWithLifecycle()
    val lockedEntries by viewModel.lockedEntries.collectAsStateWithLifecycle()
    val unlockedTargets by viewModel.unlockedVaultTargets.collectAsStateWithLifecycle()
    val localLogs by viewModel.localLogs.collectAsStateWithLifecycle()
    val hubPostsState by viewModel.hubPosts.collectAsStateWithLifecycle()
    val aiState by viewModel.aiDiagnosticState.collectAsStateWithLifecycle()
    val updaterState by viewModel.updaterState.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanningMedia.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    var activityInitialTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(incomingNfcPayload) {
        if (!incomingNfcPayload.isNullOrBlank()) {
            viewModel.onQrOrNfcDecoded(incomingNfcPayload)
            onConsumedNfcPayload()
        }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    val tabs = remember {
        listOf(
            TopTab("Hub", Icons.Filled.Hub, HubRoute, "nav_hub"),
            TopTab("Movies", Icons.Filled.Movie, MoviesRoute, "nav_movies"),
            TopTab("Music", Icons.Filled.MusicNote, MusicRoute, "nav_music"),
            TopTab("Files", Icons.Filled.Folder, FilesRoute, "nav_files"),
            TopTab("Activity", Icons.Filled.DynamicFeed, ActivityRoute, "nav_activity"),
            TopTab("Settings", Icons.Filled.Settings, SettingsRoute, "nav_settings")
        )
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val isFullScreenMedia = currentDest?.hasRoute<VideoPlayerRoute>() == true ||
        currentDest?.hasRoute<PdfViewerRoute>() == true

    val activity = context.findHostActivity()
    val widthClass = activity?.let { calculateWindowSizeClass(it).widthSizeClass } ?: WindowWidthSizeClass.Compact
    val useRail = widthClass != WindowWidthSizeClass.Compact

    fun navigateTopTab(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (!isFullScreenMedia && !useRail) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.navigationBarsPadding()
                ) {
                    tabs.forEach { tab ->
                        val selected = currentDest?.hasRoute(tab.route::class) == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTopTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, maxLines = 1) },
                            modifier = Modifier.testTag(tab.testTag)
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
            if (!isFullScreenMedia && useRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { tab ->
                        val selected = currentDest?.hasRoute(tab.route::class) == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            modifier = Modifier.testTag("${tab.testTag}_rail")
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = HubRoute
                ) {
                    composable<HubRoute> {
                        HubScreen(
                            serverState = serverState,
                            proximityState = proximityState,
                            hubNodesState = hubNodesState,
                            linkedNodesState = linkedNodesState,
                            savedPeers = savedPeers,
                            onToggleServer = viewModel::toggleServer,
                            onQrDecoded = viewModel::onQrOrNfcDecoded,
                            onJoinByCodeOrHost = viewModel::joinByServerCodeOrHost,
                            onStartRadar = viewModel::startProximityDiscovery,
                            onConnectPeer = viewModel::saveConnectedPeer,
                            onShareCredentialsNearby = viewModel::shareCredentialsToNearby,
                            onOpenAiArchitect = {
                                activityInitialTab = 2
                                navigateTopTab(ActivityRoute)
                            }
                        )
                    }

                    composable<MoviesRoute> {
                        MoviesScreen(
                            movies = movies,
                            isScanning = isScanning,
                            onPickMoviesFolder = { uri -> viewModel.onFolderSelected(uri, "MOVIES") },
                            onPlayMovie = { movie ->
                                navController.navigate(
                                    VideoPlayerRoute(
                                        title = movie.title,
                                        uriString = movie.uriString,
                                        initialPositionMs = movie.lastPositionMs,
                                        movieId = movie.id
                                    )
                                )
                            }
                        )
                    }

                    composable<MusicRoute> {
                        MusicScreen(
                            tracks = tracks,
                            activeTrack = activeTrack,
                            onPickMusicFolder = { uri -> viewModel.onFolderSelected(uri, "MUSIC") },
                            onSelectTrack = viewModel::setActiveAudioTrack,
                            onAssignPlaylist = viewModel::assignTrackPlaylist
                        )
                    }

                    composable<FilesRoute> {
                        FilesVaultScreen(
                            serverState = serverState,
                            sharedFolders = sharedFolders,
                            lockedEntries = lockedEntries,
                            unlockedTargets = unlockedTargets,
                            movieCount = movies.size,
                            trackCount = tracks.size,
                            onPickSharedFolder = { uri -> viewModel.onFolderSelected(uri, "FILES") },
                            onOpenPdf = { title, uriString ->
                                navController.navigate(PdfViewerRoute(title = title, uriString = uriString))
                            },
                            onOpenVideo = { title, uriString ->
                                navController.navigate(
                                    VideoPlayerRoute(
                                        title = title,
                                        uriString = uriString,
                                        initialPositionMs = 0L,
                                        movieId = ""
                                    )
                                )
                            },
                            onShareNearby = viewModel::shareFileToNearby,
                            onLockItem = viewModel::lockFolderOrFile,
                            onUnlockWithSecret = viewModel::unlockTargetWithSecret,
                            onMarkBiometricUnlocked = viewModel::markTargetUnlockedByBiometric,
                            onRemoveLock = viewModel::removeLock
                        )
                    }

                    composable<ActivityRoute> {
                        ActivityAndFeedScreen(
                            serverState = serverState,
                            localLogs = localLogs,
                            hubPostsState = hubPostsState,
                            aiState = aiState,
                            initialTab = activityInitialTab,
                            onPostToFeed = viewModel::postToHubFeed,
                            onAskAiArchitect = viewModel::askAiArchitect
                        )
                    }

                    composable<SettingsRoute> {
                        SettingsScreen(
                            settings = settings,
                            updaterState = updaterState,
                            onUpdateTheme = viewModel::updateThemeMode,
                            onUpdatePort = viewModel::updateServerPort,
                            onUpdateAdminPin = viewModel::updateAdminPin,
                            onUpdateGuestReadOnly = viewModel::updateGuestReadOnly,
                            onUpdateBiometricLock = viewModel::updateBiometricLock,
                            onUpdateRelayUrl = viewModel::updateRelayUrl,
                            onUpdateManifestUrl = viewModel::updateManifestUrl,
                            onCheckUpdates = viewModel::checkUpdates,
                            onInstallUpdate = viewModel::installUpdate,
                            onSignOut = { signOut(credentialManager, scope) }
                        )
                    }

                    composable<VideoPlayerRoute> { entry ->
                        val args = entry.toRoute<VideoPlayerRoute>()
                        val movieMatch = movies.firstOrNull { it.id == args.movieId }
                        MediaPlayerScreen(
                            title = args.title,
                            mediaUriString = args.uriString,
                            initialPositionMs = args.initialPositionMs,
                            onSaveProgress = { pos, dur ->
                                if (movieMatch != null) {
                                    viewModel.saveWatchPosition(movieMatch, pos, dur)
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<PdfViewerRoute> { entry ->
                        val args = entry.toRoute<PdfViewerRoute>()
                        PdfViewerScreen(
                            title = args.title,
                            pdfUriString = args.uriString,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
