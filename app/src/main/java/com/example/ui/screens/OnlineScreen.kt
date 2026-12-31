package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.DownloadStatus
import com.example.domain.model.OnlineAlbum
import com.example.domain.model.RecentMediaItem
import com.example.domain.model.Track
import com.example.domain.model.TrackValidators
import com.example.ui.OnlineUiState
import com.example.ui.components.AuralisPrimaryButton
import com.example.ui.components.AuralisSecondaryButton
import com.example.ui.components.EmptyStateView
import com.example.ui.components.StatusBanner
import com.example.ui.components.TrackArtwork
import com.example.ui.components.TrackCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineScreen(
    state: OnlineUiState,
    activeQueueCount: Int,
    currentTrackId: String?,
    isPlaying: Boolean,
    likedTrackIds: Set<String>,
    bottomContentPadding: PaddingValues,
    onOpenFocusedSearch: () -> Unit,
    onCloseFocusedSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onFillSearchQuery: (String) -> Unit,
    onClearSearchInput: () -> Unit,
    onSearchSubmit: (String) -> Unit,
    onClearSearch: () -> Unit,
    onRemoveHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenRecentItem: (RecentMediaItem) -> Unit,
    onRetry: () -> Unit,
    onRefreshFeed: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit,
    onDownloadClick: (Track) -> Unit,
    onMoreClick: (Track) -> Unit,
    onOpenAlbum: (OnlineAlbum) -> Unit,
    onCloseAlbum: () -> Unit,
    onDownloadFullAlbum: () -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleTrackSelected: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onDownloadSelected: () -> Unit,
    onOpenDownloadQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    if (state.isSearchFocused) {
        FocusedSearchScreen(
            query = state.query,
            searchHistory = state.searchHistory,
            recentItems = state.recentItems,
            suggestions = state.searchSuggestions,
            onQueryChange = onQueryChange,
            onFillQuery = onFillSearchQuery,
            onClearInput = onClearSearchInput,
            onSearchSubmit = { q ->
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                onSearchSubmit(q)
            },
            onRemoveHistoryItem = onRemoveHistoryItem,
            onClearHistory = onClearHistory,
            onOpenRecentItem = { item ->
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                onOpenRecentItem(item)
            },
            onBack = {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                onCloseFocusedSearch()
            },
            modifier = modifier,
        )
        return
    }

    val tracks = state.displayedTracks
    val activeAlbum = state.selectedAlbum
    val isLoading = when {
        activeAlbum != null -> state.isLoadingAlbum
        state.isShowingSearch -> state.isSearching
        else -> state.isLoadingTrending
    }

    BackHandler(enabled = activeAlbum != null || state.isSelectionMode || state.isShowingSearch) {
        when {
            state.isSelectionMode -> onClearSelection()
            activeAlbum != null -> onCloseAlbum()
            state.isShowingSearch -> onClearSearch()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
    ) {
        val isPullRefreshing = when {
            activeAlbum != null -> state.isLoadingAlbum && state.selectedAlbumTracks.isNotEmpty()
            state.isShowingSearch -> state.isSearching && state.searchResults.isNotEmpty()
            else -> state.isRefreshingFeed
        }

        PullToRefreshBox(
            isRefreshing = isPullRefreshing,
            onRefresh = {
                when {
                    activeAlbum != null -> onOpenAlbum(activeAlbum)
                    state.isShowingSearch -> onSearchSubmit(state.activeSearchQuery)
                    else -> onRefreshFeed()
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("online_pull_to_refresh"),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 14.dp,
                    bottom = bottomContentPadding.calculateBottomPadding() + if (state.isSelectionMode) 96.dp else 20.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (activeAlbum != null) {
                    item(key = "album_detail_header") {
                        AlbumDetailHeader(
                            album = activeAlbum,
                            trackCount = state.selectedAlbumTracks.size,
                            isLoading = state.isLoadingAlbum,
                            onBack = onCloseAlbum,
                            onDownloadAll = onDownloadFullAlbum,
                            onToggleSelect = onToggleSelectionMode,
                            selectionActive = state.isSelectionMode,
                        )
                    }

                    if (state.albumErrorMessage != null) {
                        item(key = "album_error") {
                            StatusBanner(
                                icon = Icons.Rounded.CloudOff,
                                title = "No se pudo cargar el álbum",
                                message = state.albumErrorMessage,
                                accentColor = MaterialTheme.colorScheme.error,
                                actionLabel = stringResource(R.string.retry),
                                onAction = { onOpenAlbum(activeAlbum) },
                            )
                        }
                    }
                } else {
                    // Clean Header: ONLY "Explorar" title + action buttons
                    item(key = "header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.online_title),
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    onClick = onToggleSelectionMode,
                                    shape = CircleShape,
                                    color = if (state.isSelectionMode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    },
                                    modifier = Modifier.testTag("online_multiselect_btn"),
                                ) {
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Checklist,
                                            contentDescription = stringResource(R.string.multi_select_mode),
                                            tint = if (state.isSelectionMode) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                                DownloadQueueBadgeButton(
                                    activeCount = activeQueueCount,
                                    onClick = {
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                        onOpenDownloadQueue()
                                    },
                                    testTag = "online_queue_btn",
                                )
                                Surface(
                                    onClick = onOpenSettings,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.testTag("online_settings_btn"),
                                ) {
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Settings,
                                            contentDescription = stringResource(R.string.cd_open_settings),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Search Bar Pill -> opens full-screen YouTube Music-style focused search view
                    item(key = "search_bar") {
                        Surface(
                            onClick = onOpenFocusedSearch,
                            shape = RoundedCornerShape(26.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("online_search_input"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (state.isShowingSearch) {
                                    IconButton(
                                        onClick = onClearSearch,
                                        modifier = Modifier.testTag("online_search_back"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = stringResource(R.string.cd_back),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.tertiary,
                                        )
                                    }
                                }
                                Text(
                                    text = if (state.isShowingSearch) {
                                        state.activeSearchQuery
                                    } else {
                                        stringResource(R.string.search_placeholder)
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (state.isShowingSearch) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                )
                                if (state.isShowingSearch) {
                                    IconButton(
                                        onClick = onClearSearch,
                                        modifier = Modifier.testTag("online_search_clear"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.search_clear),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Albums carousel when searching
                    if (state.isShowingSearch && state.searchAlbums.isNotEmpty()) {
                        item(key = "albums_carousel") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Album,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.albums_section_title),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(state.searchAlbums, key = { it.id }) { album ->
                                        OnlineAlbumCard(
                                            album = album,
                                            onClick = { onOpenAlbum(album) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "section_header") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isShowingSearch) Icons.Rounded.Search else Icons.Rounded.TrendingUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = when {
                                    state.isShowingSearch -> "${stringResource(R.string.search_results_title)} · \"${state.activeSearchQuery}\""
                                    state.hasYouTubeSession -> stringResource(R.string.personal_feed_title)
                                    else -> stringResource(R.string.trending_title)
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (state.errorMessage != null) {
                        item(key = "error_banner") {
                            StatusBanner(
                                icon = Icons.Rounded.CloudOff,
                                title = stringResource(R.string.online_error_title),
                                message = state.errorMessage,
                                accentColor = MaterialTheme.colorScheme.error,
                                actionLabel = stringResource(R.string.retry),
                                onAction = onRetry,
                                actionTestTag = "online_retry_btn",
                            )
                        }
                    }
                }

                if (isLoading && tracks.isEmpty()) {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else if (!isLoading && tracks.isEmpty() && state.errorMessage == null && state.albumErrorMessage == null) {
                    item(key = "empty") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_offline,
                            title = stringResource(R.string.online_empty_title),
                            body = stringResource(R.string.online_empty_body),
                            actionLabel = if (state.isShowingSearch) stringResource(R.string.trending_title) else stringResource(R.string.retry),
                            onAction = {
                                if (activeAlbum != null) onOpenAlbum(activeAlbum)
                                else if (state.isShowingSearch) onClearSearch()
                                else onRetry()
                            },
                            actionTestTag = "online_empty_action_btn",
                        )
                    }
                } else {
                    items(tracks, key = { it.id }) { track ->
                        val remoteId = track.remoteTrackId ?: track.id.removePrefix("online_")
                        val downloadStatus = state.downloadStatuses[remoteId] ?: DownloadStatus.Idle
                        val isDownloaded = remoteId in state.downloadedRemoteIds
                        val isLiked = TrackValidators.likedKey(track) in likedTrackIds
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = isLiked,
                            downloadStatus = downloadStatus,
                            isAlreadyDownloaded = isDownloaded,
                            selectionMode = state.isSelectionMode,
                            isSelected = track.id in state.selectedTrackIds,
                            onToggleSelect = { onToggleTrackSelected(track.id) },
                            onToggleLike = { onToggleLike(track) },
                            onPlay = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onPlayTrack(track, tracks)
                            },
                            onDownloadClick = if (!state.isSelectionMode) ({ onDownloadClick(track) }) else null,
                            onMoreClick = if (!state.isSelectionMode) ({ onMoreClick(track) }) else null,
                            testTag = "online_track_${track.id}",
                        )
                    }
                }
            }
        }

        // Contextual Multi-Select Action Bar
        AnimatedVisibility(
            visible = state.isSelectionMode,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = bottomContentPadding.calculateBottomPadding() + 12.dp,
                ),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                shadowElevation = 10.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AuralisSecondaryButton(
                        text = stringResource(R.string.select_all),
                        onClick = onSelectAll,
                        testTag = "multiselect_all_btn",
                    )
                    AuralisPrimaryButton(
                        text = stringResource(R.string.download_selected_format, state.selectedTrackIds.size),
                        icon = Icons.Rounded.Download,
                        enabled = state.selectedTrackIds.isNotEmpty(),
                        onClick = onDownloadSelected,
                        modifier = Modifier.weight(1f),
                        testTag = "multiselect_download_btn",
                    )
                    IconButton(onClick = onClearSelection) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusedSearchScreen(
    query: String,
    searchHistory: List<String>,
    recentItems: List<RecentMediaItem>,
    suggestions: List<String>,
    onQueryChange: (String) -> Unit,
    onFillQuery: (String) -> Unit,
    onClearInput: () -> Unit,
    onSearchSubmit: (String) -> Unit,
    onRemoveHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenRecentItem: (RecentMediaItem) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = query, selection = TextRange(query.length)))
    }

    LaunchedEffect(query) {
        if (textFieldValue.text != query) {
            textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    BackHandler(enabled = true, onBack = onBack)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .testTag("focused_search_screen"),
    ) {
        // Focused Search Header: ← + Auto-focused TextField + X
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("focused_search_back"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }

            OutlinedTextField(
                value = textFieldValue,
                onValueChange = { updated ->
                    textFieldValue = updated
                    onQueryChange(updated.text)
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .testTag("focused_search_input"),
                placeholder = {
                    Text(
                        text = stringResource(R.string.search_placeholder),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = {
                    if (textFieldValue.text.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                textFieldValue = TextFieldValue("")
                                onClearInput()
                                focusRequester.requestFocus()
                            },
                            modifier = Modifier.testTag("focused_search_clear"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.search_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    cursorColor = MaterialTheme.colorScheme.tertiary,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { onSearchSubmit(textFieldValue.text) },
                ),
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            if (query.isBlank()) {
                // Header: "Búsquedas recientes" + "Borrar todo"
                if (recentItems.isNotEmpty() || searchHistory.isNotEmpty()) {
                    item(key = "recents_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.recent_searches),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            if (searchHistory.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(onClick = onClearHistory)
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("clear_search_history"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.clear_history),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                            }
                        }
                    }
                }

                // Horizontal carousel of recently played/viewed tracks & albums
                if (recentItems.isNotEmpty()) {
                    item(key = "recent_items_carousel") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.testTag("recent_items_carousel"),
                        ) {
                            items(recentItems, key = { it.itemId }) { recent ->
                                Column(
                                    modifier = Modifier
                                        .width(104.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onOpenRecentItem(recent) }
                                        .testTag("recent_carousel_item_${recent.itemId}"),
                                    horizontalAlignment = Alignment.Start,
                                ) {
                                    TrackArtwork(
                                        artworkUrl = recent.artworkUrl,
                                        contentDescription = recent.title,
                                        modifier = Modifier.size(104.dp),
                                        shape = RoundedCornerShape(14.dp),
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = recent.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // Vertical list of recent search queries (Clock | Text | X | ↖)
                items(searchHistory, key = { "hist_$it" }) { queryItem ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSearchSubmit(queryItem) }
                            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                            .testTag("history_row_$queryItem"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = queryItem,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onRemoveHistoryItem(queryItem) },
                            modifier = Modifier.testTag("delete_history_$queryItem"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_delete_search_item),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                onFillQuery(queryItem)
                                focusRequester.requestFocus()
                            },
                            modifier = Modifier.testTag("fill_history_$queryItem"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NorthWest,
                                contentDescription = stringResource(R.string.cd_fill_search),
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            } else {
                // Live suggestions with direct search on tap + ↖ arrow to fill without searching
                itemsIndexed(suggestions, key = { idx, s -> "sug_${idx}_$s" }) { idx, suggestion ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSearchSubmit(suggestion) }
                            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                            .testTag("search_suggestion_$idx"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = suggestion,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                onFillQuery(suggestion)
                                focusRequester.requestFocus()
                            },
                            modifier = Modifier.testTag("fill_suggestion_$idx"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NorthWest,
                                contentDescription = stringResource(R.string.cd_fill_search),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineAlbumCard(
    album: OnlineAlbum,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .width(148.dp)
            .clickable(onClick = onClick)
            .testTag("online_album_${album.id}"),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            TrackArtwork(
                artworkUrl = album.artworkUrl,
                contentDescription = album.title,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp),
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = album.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(album.artist, album.year).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AlbumDetailHeader(
    album: OnlineAlbum,
    trackCount: Int,
    isLoading: Boolean,
    onBack: () -> Unit,
    onDownloadAll: () -> Unit,
    onToggleSelect: () -> Unit,
    selectionActive: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("album_back_btn")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Surface(
                onClick = onToggleSelect,
                shape = CircleShape,
                color = if (selectionActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ) {
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Checklist,
                        contentDescription = stringResource(R.string.multi_select_mode),
                        tint = if (selectionActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TrackArtwork(
                artworkUrl = album.artworkUrl,
                contentDescription = album.title,
                modifier = Modifier.size(96.dp),
                shape = RoundedCornerShape(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = listOfNotNull(
                        album.artist,
                        album.year,
                        if (trackCount > 0) stringResource(R.string.songs_count_format, trackCount) else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        AuralisPrimaryButton(
            text = stringResource(R.string.download_full_album),
            icon = Icons.Rounded.Download,
            enabled = trackCount > 0 && !isLoading,
            onClick = onDownloadAll,
            modifier = Modifier.fillMaxWidth(),
            testTag = "download_full_album_btn",
        )
    }
}
