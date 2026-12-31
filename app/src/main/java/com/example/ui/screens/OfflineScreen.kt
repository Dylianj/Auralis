package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.OfflineFilter
import com.example.domain.model.PlaylistSummary
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.ui.OfflineUiState
import com.example.ui.components.AuralisFilterChip
import com.example.ui.components.AuralisPrimaryButton
import com.example.ui.components.AuralisSecondaryButton
import com.example.ui.components.EmptyStateView
import com.example.ui.components.StatusBanner
import com.example.ui.components.TrackArtwork
import com.example.ui.components.TrackCard
import com.example.ui.util.TimeFormat

@Composable
fun OfflineScreen(
    state: OfflineUiState,
    activeQueueCount: Int,
    currentTrackId: String?,
    isPlaying: Boolean,
    likedTrackIds: Set<String>,
    bottomContentPadding: PaddingValues,
    onRequestPermission: () -> Unit,
    onScanClick: () -> Unit,
    onFilterChange: (OfflineFilter) -> Unit,
    onSelectArtist: (String?) -> Unit,
    onSelectAlbum: (String?) -> Unit,
    onSelectPlaylist: (PlaylistSummary?) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (PlaylistSummary) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit,
    onDownloadClick: (Track) -> Unit,
    onMoreTrackClick: (Track) -> Unit,
    onRemoveFromPlaylist: (Track) -> Unit,
    onGoToOnline: () -> Unit,
    onOpenDownloadQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

    val hasDrillDown = state.selectedArtist != null || state.selectedAlbum != null || state.selectedPlaylist != null
    BackHandler(enabled = hasDrillDown) {
        when {
            state.selectedArtist != null -> onSelectArtist(null)
            state.selectedAlbum != null -> onSelectAlbum(null)
            state.selectedPlaylist != null -> onSelectPlaylist(null)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = bottomContentPadding.calculateBottomPadding() + 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.offline_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DownloadQueueBadgeButton(
                        activeCount = activeQueueCount,
                        onClick = onOpenDownloadQueue,
                        testTag = "offline_queue_btn",
                    )
                    Surface(
                        onClick = if (state.hasAudioPermission) onScanClick else onRequestPermission,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("offline_scan_btn"),
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.isScanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.scan_library),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = onOpenSettings,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("offline_settings_btn"),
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

        if (!state.hasAudioPermission) {
            item(key = "permission_banner") {
                StatusBanner(
                    icon = Icons.Rounded.FolderOpen,
                    title = stringResource(R.string.permission_banner_title),
                    message = stringResource(R.string.permission_banner_body),
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    actionLabel = stringResource(R.string.permission_grant_action),
                    onAction = onRequestPermission,
                    actionTestTag = "grant_audio_permission_btn",
                )
            }
        }

        if (state.errorMessage != null) {
            item(key = "error_banner") {
                StatusBanner(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "No se pudo escanear la biblioteca",
                    message = state.errorMessage,
                    accentColor = MaterialTheme.colorScheme.error,
                    actionLabel = stringResource(R.string.retry),
                    onAction = onScanClick,
                )
            }
        }

        item(key = "filters") {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_all),
                        selected = state.filter == OfflineFilter.ALL,
                        onClick = { onFilterChange(OfflineFilter.ALL) },
                        testTag = "filter_all",
                    )
                }
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_liked),
                        selected = state.filter == OfflineFilter.LIKED,
                        onClick = { onFilterChange(OfflineFilter.LIKED) },
                        testTag = "filter_liked",
                    )
                }
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_downloaded),
                        selected = state.filter == OfflineFilter.DOWNLOADED,
                        onClick = { onFilterChange(OfflineFilter.DOWNLOADED) },
                        testTag = "filter_downloaded",
                    )
                }
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_local),
                        selected = state.filter == OfflineFilter.LOCAL,
                        onClick = { onFilterChange(OfflineFilter.LOCAL) },
                        testTag = "filter_local",
                    )
                }
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_artists),
                        selected = state.filter == OfflineFilter.ARTISTS,
                        onClick = { onFilterChange(OfflineFilter.ARTISTS) },
                        testTag = "filter_artists",
                    )
                }
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_albums),
                        selected = state.filter == OfflineFilter.ALBUMS,
                        onClick = { onFilterChange(OfflineFilter.ALBUMS) },
                        testTag = "filter_albums",
                    )
                }
                item {
                    AuralisFilterChip(
                        label = stringResource(R.string.filter_playlists),
                        selected = state.filter == OfflineFilter.PLAYLISTS,
                        onClick = { onFilterChange(OfflineFilter.PLAYLISTS) },
                        testTag = "filter_playlists",
                    )
                }
            }
        }

        when (state.filter) {
            OfflineFilter.ALL -> {
                val list = state.allTracks
                if (list.isEmpty()) {
                    item(key = "empty_all") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_offline,
                            title = stringResource(R.string.empty_offline_title),
                            body = stringResource(R.string.empty_offline_body),
                            actionLabel = stringResource(R.string.nav_online),
                            onAction = onGoToOnline,
                            actionTestTag = "offline_go_online_btn",
                        )
                    }
                } else {
                    items(list, key = { it.id + it.contentUri }) { track ->
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = TrackValidators.likedKey(track) in likedTrackIds,
                            onToggleLike = { onToggleLike(track) },
                            onPlay = { onPlayTrack(track, list) },
                            onMoreClick = { onMoreTrackClick(track) },
                        )
                    }
                }
            }

            OfflineFilter.LIKED -> {
                val list = state.likedTracks
                if (list.isEmpty()) {
                    item(key = "empty_liked") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_downloads,
                            title = stringResource(R.string.empty_liked_title),
                            body = stringResource(R.string.empty_liked_body),
                            actionLabel = stringResource(R.string.nav_online),
                            onAction = onGoToOnline,
                            actionTestTag = "liked_go_online_btn",
                        )
                    }
                } else {
                    items(list, key = { "liked_${it.id}_${it.contentUri}" }) { track ->
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = true,
                            onToggleLike = { onToggleLike(track) },
                            onDownloadClick = if (track.sourceType == TrackSourceType.ONLINE) ({ onDownloadClick(track) }) else null,
                            onPlay = { onPlayTrack(track, list) },
                            onMoreClick = { onMoreTrackClick(track) },
                            testTag = "liked_track_${track.id}",
                        )
                    }
                }
            }

            OfflineFilter.DOWNLOADED -> {
                val list = state.downloadedTracks
                if (list.isEmpty()) {
                    item(key = "empty_downloads") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_downloads,
                            title = stringResource(R.string.empty_downloads_title),
                            body = stringResource(R.string.empty_downloads_body),
                            actionLabel = stringResource(R.string.nav_online),
                            onAction = onGoToOnline,
                            actionTestTag = "downloads_go_online_btn",
                        )
                    }
                } else {
                    items(list, key = { it.id + it.contentUri }) { track ->
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = TrackValidators.likedKey(track) in likedTrackIds,
                            onToggleLike = { onToggleLike(track) },
                            onPlay = { onPlayTrack(track, list) },
                            onMoreClick = { onMoreTrackClick(track) },
                        )
                    }
                }
            }

            OfflineFilter.LOCAL -> {
                val list = state.localTracks
                if (list.isEmpty()) {
                    item(key = "empty_local") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_offline,
                            title = stringResource(R.string.empty_offline_title),
                            body = stringResource(R.string.empty_offline_body),
                            actionLabel = if (state.hasAudioPermission) stringResource(R.string.scan_library) else stringResource(R.string.permission_grant_action),
                            onAction = if (state.hasAudioPermission) onScanClick else onRequestPermission,
                        )
                    }
                } else {
                    items(list, key = { it.id + it.contentUri }) { track ->
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = TrackValidators.likedKey(track) in likedTrackIds,
                            onToggleLike = { onToggleLike(track) },
                            onPlay = { onPlayTrack(track, list) },
                            onMoreClick = { onMoreTrackClick(track) },
                        )
                    }
                }
            }

            OfflineFilter.ARTISTS -> {
                val activeArtist = state.selectedArtist
                if (activeArtist != null) {
                    val tracks = state.artists.firstOrNull { it.name == activeArtist }?.tracks.orEmpty()
                    item(key = "artist_back") {
                        DrillDownHeader(
                            title = activeArtist,
                            subtitle = stringResource(R.string.songs_count_format, tracks.size),
                            onBack = { onSelectArtist(null) },
                        )
                    }
                    items(tracks, key = { it.id + it.contentUri }) { track ->
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = TrackValidators.likedKey(track) in likedTrackIds,
                            onToggleLike = { onToggleLike(track) },
                            onPlay = { onPlayTrack(track, tracks) },
                            onMoreClick = { onMoreTrackClick(track) },
                        )
                    }
                } else if (state.artists.isEmpty()) {
                    item(key = "empty_artists") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_offline,
                            title = stringResource(R.string.empty_offline_title),
                            body = stringResource(R.string.empty_offline_body),
                        )
                    }
                } else {
                    items(state.artists, key = { it.name }) { group ->
                        GroupCard(
                            title = group.name,
                            subtitle = stringResource(R.string.songs_count_format, group.tracks.size),
                            artworkUrl = group.artworkUrl,
                            placeholderIcon = Icons.Rounded.Person,
                            onClick = { onSelectArtist(group.name) },
                        )
                    }
                }
            }

            OfflineFilter.ALBUMS -> {
                val activeAlbum = state.selectedAlbum
                if (activeAlbum != null) {
                    val album = state.albums.firstOrNull { it.name == activeAlbum }
                    val tracks = album?.tracks.orEmpty()
                    item(key = "album_back") {
                        DrillDownHeader(
                            title = activeAlbum,
                            subtitle = album?.artist ?: "",
                            onBack = { onSelectAlbum(null) },
                        )
                    }
                    items(tracks, key = { it.id + it.contentUri }) { track ->
                        TrackCard(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isPlaying = isPlaying && track.id == currentTrackId,
                            isLiked = TrackValidators.likedKey(track) in likedTrackIds,
                            onToggleLike = { onToggleLike(track) },
                            onPlay = { onPlayTrack(track, tracks) },
                            onMoreClick = { onMoreTrackClick(track) },
                        )
                    }
                } else if (state.albums.isEmpty()) {
                    item(key = "empty_albums") {
                        EmptyStateView(
                            imageRes = R.drawable.img_empty_offline,
                            title = stringResource(R.string.empty_offline_title),
                            body = stringResource(R.string.empty_offline_body),
                        )
                    }
                } else {
                    items(state.albums, key = { it.name + it.artist }) { group ->
                        GroupCard(
                            title = group.name,
                            subtitle = "${group.artist} · ${stringResource(R.string.songs_count_format, group.tracks.size)}",
                            artworkUrl = group.artworkUrl,
                            placeholderIcon = Icons.Rounded.Album,
                            onClick = { onSelectAlbum(group.name) },
                        )
                    }
                }
            }

            OfflineFilter.PLAYLISTS -> {
                val activePlaylist = state.selectedPlaylist
                if (activePlaylist != null) {
                    item(key = "pl_back") {
                        DrillDownHeader(
                            title = activePlaylist.name,
                            subtitle = "${stringResource(R.string.songs_count_format, state.selectedPlaylistTracks.size)} · ${TimeFormat.formatEpochDate(activePlaylist.createdAtUtcMs)}",
                            onBack = { onSelectPlaylist(null) },
                            trailingAction = {
                                IconButton(onClick = { onDeletePlaylist(activePlaylist) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.playlist_delete),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            },
                        )
                    }
                    if (state.selectedPlaylistTracks.isEmpty()) {
                        item(key = "pl_empty") {
                            EmptyStateView(
                                imageRes = R.drawable.img_empty_downloads,
                                title = "Playlist vacía",
                                body = "Usa el menú de opciones (⋮) en cualquier canción para agregarla aquí.",
                            )
                        }
                    } else {
                        items(state.selectedPlaylistTracks, key = { it.id + it.contentUri }) { track ->
                            TrackCard(
                                track = track,
                                isCurrent = track.id == currentTrackId,
                                isPlaying = isPlaying && track.id == currentTrackId,
                                isLiked = TrackValidators.likedKey(track) in likedTrackIds,
                                onToggleLike = { onToggleLike(track) },
                                onPlay = { onPlayTrack(track, state.selectedPlaylistTracks) },
                                onMoreClick = { onRemoveFromPlaylist(track) },
                            )
                        }
                    }
                } else {
                    item(key = "create_pl_btn") {
                        AuralisPrimaryButton(
                            text = stringResource(R.string.create_playlist),
                            icon = Icons.Rounded.Add,
                            onClick = { showCreatePlaylistDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "create_playlist_btn",
                        )
                    }
                    if (state.playlists.isEmpty()) {
                        item(key = "empty_playlists") {
                            EmptyStateView(
                                imageRes = R.drawable.img_empty_downloads,
                                title = stringResource(R.string.empty_playlists_title),
                                body = stringResource(R.string.empty_playlists_body),
                            )
                        }
                    } else {
                        items(state.playlists, key = { it.id }) { pl ->
                            GroupCard(
                                title = pl.name,
                                subtitle = "${stringResource(R.string.songs_count_format, pl.trackCount)} · ${TimeFormat.formatEpochDate(pl.createdAtUtcMs)}",
                                artworkUrl = pl.coverArtworkUrl,
                                placeholderIcon = Icons.Rounded.QueueMusic,
                                onClick = { onSelectPlaylist(pl) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylistDialog = false },
            onConfirm = { name ->
                onCreatePlaylist(name)
                showCreatePlaylistDialog = false
            },
        )
    }
}

@Composable
private fun DrillDownHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.cd_back),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingAction?.invoke()
    }
}

@Composable
private fun GroupCard(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    placeholderIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!artworkUrl.isNullOrBlank()) {
                TrackArtwork(
                    artworkUrl = artworkUrl,
                    contentDescription = title,
                    modifier = Modifier.size(52.dp),
                    shape = RoundedCornerShape(14.dp),
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = placeholderIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                text = stringResource(R.string.create_playlist),
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = { Text(stringResource(R.string.playlist_name_label)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("playlist_name_input"),
            )
        },
        dismissButton = {
            AuralisSecondaryButton(
                text = stringResource(R.string.cancel),
                onClick = onDismiss,
            )
        },
        confirmButton = {
            AuralisPrimaryButton(
                text = stringResource(R.string.playlist_create_confirm),
                enabled = name.trim().isNotEmpty(),
                onClick = { onConfirm(name.trim()) },
                testTag = "playlist_confirm_btn",
            )
        },
    )
}
