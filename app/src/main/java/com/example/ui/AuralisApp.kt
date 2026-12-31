package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.update.ApkInstaller
import com.example.data.update.UpdateDialogState
import com.example.domain.model.DownloadStatus
import com.example.domain.model.PlaylistSummary
import com.example.domain.model.Track
import com.example.domain.model.TrackValidators
import com.example.ui.components.AuralisSecondaryButton
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.QualitySelectorSheet
import com.example.ui.components.UpdateAvailableDialog
import com.example.ui.screens.DownloadQueueSheet
import com.example.ui.screens.FullPlayerScreen
import com.example.ui.screens.OfflineScreen
import com.example.ui.screens.OnlineScreen
import com.example.ui.screens.SettingsSheet
import com.example.ui.screens.YouTubeLoginDialog
import com.example.ui.theme.AuralisLike
import java.io.File

@Composable
fun AuralisApp(viewModel: AuralisViewModel) {
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val onlineState by viewModel.onlineState.collectAsStateWithLifecycle()
    val offlineState by viewModel.offlineState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val likedTrackIds by viewModel.likedTrackIds.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val downloadQueue by viewModel.downloadQueue.collectAsStateWithLifecycle()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val isSettingsVisible by viewModel.isSettingsVisible.collectAsStateWithLifecycle()
    val isYouTubeLoginVisible by viewModel.isYouTubeLoginVisible.collectAsStateWithLifecycle()
    val isDownloadQueueVisible by viewModel.isDownloadQueueVisible.collectAsStateWithLifecycle()
    val pendingDownloadBatch by viewModel.pendingDownloadBatch.collectAsStateWithLifecycle()
    val trackForPlaylist by viewModel.trackForPlaylistSheet.collectAsStateWithLifecycle()
    val updateDialogState by viewModel.updateDialogState.collectAsStateWithLifecycle()
    val manualUpdateCheckState by viewModel.manualUpdateCheckState.collectAsStateWithLifecycle()
    val activeQueueCount = downloadQueue.count { it.status.isActiveOrPending }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.snackbar.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.updateEvents.collect { event ->
            when (event) {
                is AuralisViewModel.UpdateActionEvent.InstallApk -> {
                    val file = File(event.apkPath)
                    if (file.exists()) {
                        val launched = ApkInstaller.launchInstallOrPermission(context, file)
                        if (launched) {
                            viewModel.markUpdateInstallLaunched()
                        } else {
                            viewModel.onInstallPermissionRequired(event.release, event.apkPath)
                        }
                    } else {
                        ApkInstaller.openReleaseInBrowser(context, event.release.htmlUrl)
                        viewModel.markUpdateInstallLaunched()
                    }
                }
                is AuralisViewModel.UpdateActionEvent.OpenBrowser -> {
                    ApkInstaller.openReleaseInBrowser(context, event.url)
                }
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted -> viewModel.onAudioPermissionResult(granted) },
    )

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* Optional notification display */ },
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        val isFocusedSearchOpen = selectedTab == AuralisTab.ONLINE && onlineState.isSearchFocused

        Scaffold(
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        actionColor = MaterialTheme.colorScheme.tertiary,
                        shape = RoundedCornerShape(16.dp),
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail && !isPlayerExpanded && !isFocusedSearchOpen) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding(),
                        ) {
                            val activeTrack = playbackState.currentTrack
                            if (activeTrack != null) {
                                MiniPlayerBar(
                                    track = activeTrack,
                                    isPlaying = playbackState.isPlaying,
                                    isBuffering = playbackState.isBuffering,
                                    progressFraction = playbackState.progressFraction,
                                    bloomPrimary = playbackState.bloomPrimary,
                                    bloomSecondary = playbackState.bloomSecondary,
                                    onExpand = {
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                        viewModel.setPlayerExpanded(true)
                                    },
                                    onTogglePlayPause = viewModel::togglePlayPause,
                                    onSkipNext = viewModel::skipNext,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                            AuralisBottomNavBar(
                                selectedTab = selectedTab,
                                onSelectTab = viewModel::selectTab,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    AuralisNavRail(
                        selectedTab = selectedTab,
                        onSelectTab = viewModel::selectTab,
                        modifier = Modifier.fillMaxHeight(),
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .padding(
                            top = innerPadding.calculateTopPadding(),
                            bottom = if (useRail) 0.dp else innerPadding.calculateBottomPadding(),
                        ),
                ) {
                    val contentBottomPadding = PaddingValues(
                        bottom = if (useRail) {
                            if (playbackState.currentTrack != null) 96.dp else 16.dp
                        } else {
                            0.dp
                        },
                    )

                    when (selectedTab) {
                        AuralisTab.ONLINE -> OnlineScreen(
                            state = onlineState,
                            activeQueueCount = activeQueueCount,
                            currentTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            likedTrackIds = likedTrackIds,
                            bottomContentPadding = contentBottomPadding,
                            onOpenFocusedSearch = viewModel::openFocusedSearch,
                            onCloseFocusedSearch = viewModel::closeFocusedSearch,
                            onQueryChange = viewModel::onSearchQueryChange,
                            onFillSearchQuery = viewModel::fillSearchQuery,
                            onClearSearchInput = viewModel::clearSearchInputOnly,
                            onSearchSubmit = viewModel::submitSearch,
                            onClearSearch = viewModel::clearSearch,
                            onRemoveHistoryItem = viewModel::removeSearchHistoryItem,
                            onClearHistory = viewModel::clearSearchHistory,
                            onOpenRecentItem = viewModel::openRecentMediaItem,
                            onRetry = {
                                if (onlineState.isShowingSearch) {
                                    viewModel.submitSearch(onlineState.activeSearchQuery)
                                } else {
                                    viewModel.loadTrending()
                                }
                            },
                            onRefreshFeed = viewModel::refreshFeed,
                            onPlayTrack = viewModel::playTrack,
                            onToggleLike = viewModel::toggleLike,
                            onDownloadClick = viewModel::requestDownload,
                            onMoreClick = viewModel::openAddToPlaylistSheet,
                            onOpenAlbum = viewModel::openOnlineAlbum,
                            onCloseAlbum = viewModel::closeOnlineAlbum,
                            onDownloadFullAlbum = viewModel::requestDownloadFullAlbum,
                            onToggleSelectionMode = viewModel::toggleSelectionMode,
                            onToggleTrackSelected = viewModel::toggleTrackSelected,
                            onSelectAll = viewModel::selectAllDisplayedTracks,
                            onClearSelection = viewModel::clearSelection,
                            onDownloadSelected = viewModel::requestDownloadSelected,
                            onOpenDownloadQueue = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                viewModel.setDownloadQueueVisible(true)
                            },
                            onOpenSettings = { viewModel.setSettingsVisible(true) },
                        )

                        AuralisTab.OFFLINE -> OfflineScreen(
                            state = offlineState,
                            activeQueueCount = activeQueueCount,
                            currentTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            likedTrackIds = likedTrackIds,
                            bottomContentPadding = contentBottomPadding,
                            onRequestPermission = {
                                audioPermissionLauncher.launch(viewModel.requiredAudioPermission())
                            },
                            onScanClick = viewModel::scanLibrary,
                            onFilterChange = viewModel::selectOfflineFilter,
                            onSelectArtist = viewModel::selectArtist,
                            onSelectAlbum = viewModel::selectAlbum,
                            onSelectPlaylist = viewModel::selectPlaylist,
                            onCreatePlaylist = viewModel::createPlaylist,
                            onDeletePlaylist = viewModel::deletePlaylist,
                            onPlayTrack = viewModel::playTrack,
                            onToggleLike = viewModel::toggleLike,
                            onDownloadClick = viewModel::requestDownload,
                            onMoreTrackClick = viewModel::openAddToPlaylistSheet,
                            onRemoveFromPlaylist = viewModel::removeTrackFromActivePlaylist,
                            onGoToOnline = { viewModel.selectTab(AuralisTab.ONLINE) },
                            onOpenDownloadQueue = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                viewModel.setDownloadQueueVisible(true)
                            },
                            onOpenSettings = { viewModel.setSettingsVisible(true) },
                        )
                    }

                    if (useRail && playbackState.currentTrack != null && !isPlayerExpanded) {
                        MiniPlayerBar(
                            track = playbackState.currentTrack!!,
                            isPlaying = playbackState.isPlaying,
                            isBuffering = playbackState.isBuffering,
                            progressFraction = playbackState.progressFraction,
                            bloomPrimary = playbackState.bloomPrimary,
                            bloomSecondary = playbackState.bloomSecondary,
                            onExpand = { viewModel.setPlayerExpanded(true) },
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 24.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }

        // Fullscreen Player Overlay
        AnimatedVisibility(
            visible = isPlayerExpanded && playbackState.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
        ) {
            val active = playbackState.currentTrack
            val remoteId = active?.remoteTrackId ?: active?.id?.removePrefix("online_").orEmpty()
            val isActiveLiked = active?.let { TrackValidators.likedKey(it) in likedTrackIds } == true
            FullPlayerScreen(
                state = playbackState,
                isLiked = isActiveLiked,
                downloadStatus = onlineState.downloadStatuses[remoteId] ?: DownloadStatus.Idle,
                isAlreadyDownloaded = remoteId in onlineState.downloadedRemoteIds,
                onDismiss = { viewModel.setPlayerExpanded(false) },
                onTogglePlayPause = viewModel::togglePlayPause,
                onToggleLike = viewModel::toggleLike,
                onSeekTo = viewModel::seekTo,
                onSkipNext = viewModel::skipNext,
                onSkipPrevious = viewModel::skipPrevious,
                onToggleShuffle = viewModel::toggleShuffle,
                onCycleRepeat = viewModel::cycleRepeatMode,
                onDownloadClick = viewModel::requestDownload,
                onSelectQueueIndex = viewModel::jumpToQueueIndex,
                onSetSleepTimer = viewModel::setSleepTimer,
                onRetryLyrics = viewModel::retryLyrics,
                onClearError = viewModel::clearPlaybackError,
            )
        }
    }

    if (pendingDownloadBatch.isNotEmpty()) {
        QualitySelectorSheet(
            track = pendingDownloadBatch.first(),
            initialQuality = preferences.defaultQuality,
            batchCount = pendingDownloadBatch.size,
            onDismiss = viewModel::dismissQualitySheet,
            onConfirm = { quality, rememberDefault ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.confirmDownloadBatch(pendingDownloadBatch, quality, rememberDefault)
            },
        )
    }

    if (isDownloadQueueVisible) {
        DownloadQueueSheet(
            items = downloadQueue,
            onCancelItem = viewModel::cancelQueueItem,
            onRetryItem = viewModel::retryQueueItem,
            onClearCompleted = viewModel::clearCompletedQueue,
            onClearFailedAndCancelled = viewModel::clearFailedAndCancelledQueue,
            onDismiss = { viewModel.setDownloadQueueVisible(false) },
        )
    }

    trackForPlaylist?.let { track ->
        val isTrackLiked = TrackValidators.likedKey(track) in likedTrackIds
        TrackOptionsSheet(
            track = track,
            isLiked = isTrackLiked,
            playlists = offlineState.playlists,
            onDismiss = viewModel::dismissAddToPlaylistSheet,
            onToggleLike = {
                viewModel.toggleLike(track)
                viewModel.dismissAddToPlaylistSheet()
            },
            onAddToPlaylist = { pl -> viewModel.addTrackToPlaylist(pl, track) },
            onDeleteDownload = if (track.isAppDownload) {
                {
                    viewModel.dismissAddToPlaylistSheet()
                    viewModel.deleteDownloadedTrack(track)
                }
            } else {
                null
            },
        )
    }

    if (isSettingsVisible) {
        SettingsSheet(
            preferences = preferences,
            manualUpdateState = manualUpdateCheckState,
            onCheckUpdatesClick = { viewModel.checkForUpdates(manual = true) },
            onConnectYouTubeClick = {
                viewModel.setSettingsVisible(false)
                viewModel.setYouTubeLoginVisible(true)
            },
            onDisconnectYouTubeClick = viewModel::disconnectYouTubeSession,
            onQualityChange = viewModel::setDefaultQuality,
            onDarkThemeChange = viewModel::setDarkThemeEnabled,
            onDismiss = { viewModel.setSettingsVisible(false) },
        )
    }

    if (isYouTubeLoginVisible) {
        YouTubeLoginDialog(
            onDismiss = { viewModel.setYouTubeLoginVisible(false) },
            onCookiesCaptured = viewModel::saveYouTubeSession,
        )
    }

    if (updateDialogState !is UpdateDialogState.Hidden) {
        UpdateAvailableDialog(
            state = updateDialogState,
            currentVersion = BuildConfig.VERSION_NAME,
            onUpdateNow = viewModel::startUpdateDownload,
            onInstallDownloaded = viewModel::retryInstallApk,
            onRemindLater = viewModel::dismissUpdateForSession,
            onSkipUpdate = viewModel::snoozeUpdate,
        )
    }
}

@Composable
private fun AuralisBottomNavBar(
    selectedTab: AuralisTab,
    onSelectTab: (AuralisTab) -> Unit,
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        windowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        NavigationBarItem(
            selected = selectedTab == AuralisTab.ONLINE,
            onClick = { onSelectTab(AuralisTab.ONLINE) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == AuralisTab.ONLINE) Icons.Rounded.TravelExplore else Icons.Outlined.TravelExplore,
                    contentDescription = stringResource(R.string.nav_online),
                )
            },
            label = { Text(stringResource(R.string.nav_online)) },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                selectedTextColor = MaterialTheme.colorScheme.tertiary,
                indicatorColor = MaterialTheme.colorScheme.primary,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            modifier = Modifier.testTag("nav_tab_online"),
        )
        NavigationBarItem(
            selected = selectedTab == AuralisTab.OFFLINE,
            onClick = { onSelectTab(AuralisTab.OFFLINE) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == AuralisTab.OFFLINE) Icons.Rounded.LibraryMusic else Icons.Outlined.LibraryMusic,
                    contentDescription = stringResource(R.string.nav_offline),
                )
            },
            label = { Text(stringResource(R.string.nav_offline)) },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                selectedTextColor = MaterialTheme.colorScheme.tertiary,
                indicatorColor = MaterialTheme.colorScheme.primary,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            modifier = Modifier.testTag("nav_tab_offline"),
        )
    }
}

@Composable
private fun AuralisNavRail(
    selectedTab: AuralisTab,
    onSelectTab: (AuralisTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier.padding(top = 12.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        NavigationRailItem(
            selected = selectedTab == AuralisTab.ONLINE,
            onClick = { onSelectTab(AuralisTab.ONLINE) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == AuralisTab.ONLINE) Icons.Rounded.TravelExplore else Icons.Outlined.TravelExplore,
                    contentDescription = stringResource(R.string.nav_online),
                )
            },
            label = { Text(stringResource(R.string.nav_online)) },
            colors = NavigationRailItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                indicatorColor = MaterialTheme.colorScheme.primary,
            ),
        )
        NavigationRailItem(
            selected = selectedTab == AuralisTab.OFFLINE,
            onClick = { onSelectTab(AuralisTab.OFFLINE) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == AuralisTab.OFFLINE) Icons.Rounded.LibraryMusic else Icons.Outlined.LibraryMusic,
                    contentDescription = stringResource(R.string.nav_offline),
                )
            },
            label = { Text(stringResource(R.string.nav_offline)) },
            colors = NavigationRailItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                indicatorColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackOptionsSheet(
    track: Track,
    isLiked: Boolean,
    playlists: List<PlaylistSummary>,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: (PlaylistSummary) -> Unit,
    onDeleteDownload: (() -> Unit)?,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleLike)
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isLiked) AuralisLike else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(if (isLiked) R.string.like_remove_label else R.string.like_add_label),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.playlist_add_track),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
            if (playlists.isEmpty()) {
                Text(
                    text = stringResource(R.string.empty_playlists_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                playlists.forEach { pl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAddToPlaylist(pl) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlaylistAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                        )
                        Text(
                            text = "${pl.name} (${pl.trackCount})",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            if (onDeleteDownload != null) {
                Spacer(Modifier.height(4.dp))
                AuralisSecondaryButton(
                    text = stringResource(R.string.delete_download),
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = onDeleteDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
