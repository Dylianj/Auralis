package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.prefs.UserPreferences
import com.example.data.update.GitHubReleaseInfo
import com.example.data.update.GitHubUpdateConfig
import com.example.data.update.ManualUpdateCheckState
import com.example.data.update.UpdateDialogState
import com.example.data.update.VersionComparator
import com.example.data.update.shouldShowUpdatePrompt
import com.example.di.AppContainer
import com.example.domain.model.AlbumGroup
import com.example.domain.model.ArtistGroup
import com.example.domain.model.DownloadQuality
import com.example.domain.model.DownloadQueueItem
import com.example.domain.model.DownloadStatus
import com.example.domain.model.OfflineFilter
import com.example.domain.model.OnlineAlbum
import com.example.domain.model.PlaylistSummary
import com.example.domain.model.RecentItemType
import com.example.domain.model.RecentMediaItem
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.playback.PlaybackHeaderRegistry
import com.example.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuralisTab {
    ONLINE,
    OFFLINE,
}

data class OnlineUiState(
    val query: String = "",
    val activeSearchQuery: String = "",
    val isSearchFocused: Boolean = false,
    val trendingTracks: List<Track> = emptyList(),
    val searchResults: List<Track> = emptyList(),
    val searchAlbums: List<OnlineAlbum> = emptyList(),
    val selectedAlbum: OnlineAlbum? = null,
    val selectedAlbumTracks: List<Track> = emptyList(),
    val isLoadingAlbum: Boolean = false,
    val albumErrorMessage: String? = null,
    val isSelectionMode: Boolean = false,
    val selectedTrackIds: Set<String> = emptySet(),
    val searchHistory: List<String> = emptyList(),
    val recentItems: List<RecentMediaItem> = emptyList(),
    val searchSuggestions: List<String> = emptyList(),
    val isLoadingTrending: Boolean = false,
    val isRefreshingFeed: Boolean = false,
    val isSearching: Boolean = false,
    val errorMessage: String? = null,
    val downloadStatuses: Map<String, DownloadStatus> = emptyMap(),
    val downloadedRemoteIds: Set<String> = emptySet(),
    val hasYouTubeSession: Boolean = false,
) {
    val isShowingSearch: Boolean
        get() = activeSearchQuery.isNotBlank()

    val displayedTracks: List<Track>
        get() = if (selectedAlbum != null) {
            selectedAlbumTracks
        } else if (isShowingSearch) {
            searchResults
        } else {
            trendingTracks
        }
}

data class OfflineUiState(
    val filter: OfflineFilter = OfflineFilter.ALL,
    val allTracks: List<Track> = emptyList(),
    val likedTracks: List<Track> = emptyList(),
    val playlists: List<PlaylistSummary> = emptyList(),
    val selectedArtist: String? = null,
    val selectedAlbum: String? = null,
    val selectedPlaylist: PlaylistSummary? = null,
    val selectedPlaylistTracks: List<Track> = emptyList(),
    val hasAudioPermission: Boolean = false,
    val isScanning: Boolean = false,
    val errorMessage: String? = null,
) {
    val downloadedTracks: List<Track>
        get() = allTracks.filter { it.sourceType == TrackSourceType.APP_DOWNLOAD }

    val localTracks: List<Track>
        get() = allTracks.filter { it.sourceType == TrackSourceType.LOCAL_EXTERNAL }

    val artists: List<ArtistGroup>
        get() = allTracks
            .groupBy { it.artist.ifBlank { "Artista desconocido" } }
            .map { (name, tracks) ->
                ArtistGroup(
                    name = name,
                    tracks = tracks,
                    artworkUrl = tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                )
            }
            .sortedBy { it.name.lowercase() }

    val albums: List<AlbumGroup>
        get() = TrackValidators.groupTracksByAlbum(allTracks)
}

class AuralisViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _selectedTab = MutableStateFlow(AuralisTab.ONLINE)
    val selectedTab: StateFlow<AuralisTab> = _selectedTab.asStateFlow()

    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    private val _isSettingsVisible = MutableStateFlow(false)
    val isSettingsVisible: StateFlow<Boolean> = _isSettingsVisible.asStateFlow()

    private val _isYouTubeLoginVisible = MutableStateFlow(false)
    val isYouTubeLoginVisible: StateFlow<Boolean> = _isYouTubeLoginVisible.asStateFlow()

    private val _isDownloadQueueVisible = MutableStateFlow(false)
    val isDownloadQueueVisible: StateFlow<Boolean> = _isDownloadQueueVisible.asStateFlow()

    private val _pendingDownloadBatch = MutableStateFlow<List<Track>>(emptyList())
    val pendingDownloadBatch: StateFlow<List<Track>> = _pendingDownloadBatch.asStateFlow()

    private val _trackForPlaylistSheet = MutableStateFlow<Track?>(null)
    val trackForPlaylistSheet: StateFlow<Track?> = _trackForPlaylistSheet.asStateFlow()

    val downloadQueue: StateFlow<List<DownloadQueueItem>> = container.downloadScheduler.observeQueue()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    val preferences: StateFlow<UserPreferences> = container.preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = UserPreferences(),
        )

    private val _onlineRaw = MutableStateFlow(OnlineUiState())
    private val searchHistoryAndRecentsFlow = combine(
        container.libraryRepository.observeSearchHistory(),
        container.libraryRepository.observeRecentItems(),
    ) { history, recents -> history to recents }

    val onlineState: StateFlow<OnlineUiState> = combine(
        _onlineRaw,
        searchHistoryAndRecentsFlow,
        container.downloadScheduler.observeDownloadStatuses(),
        container.libraryRepository.observeDownloadedRemoteIds(),
        preferences,
    ) { raw, (history, recents), statuses, downloadedIds, prefs ->
        raw.copy(
            searchHistory = history,
            recentItems = recents,
            downloadStatuses = statuses,
            downloadedRemoteIds = downloadedIds,
            hasYouTubeSession = prefs.hasYouTubeSession,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = OnlineUiState(),
    )

    private val _offlineRaw = MutableStateFlow(
        OfflineUiState(hasAudioPermission = container.libraryRepository.hasAudioPermission()),
    )
    private var playlistTracksJob: Job? = null
    private var searchJob: Job? = null
    private var suggestionsJob: Job? = null
    private var albumJob: Job? = null
    private var feedLoadJob: Job? = null
    private var updateCheckJob: Job? = null

    val likedTrackIds: StateFlow<Set<String>> = container.libraryRepository.observeLikedTrackIds()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptySet(),
        )

    val offlineState: StateFlow<OfflineUiState> = combine(
        _offlineRaw,
        container.libraryRepository.observePlaylists(),
        container.libraryRepository.observeAppDownloads(),
        container.libraryRepository.observeLikedTracks(),
    ) { raw, playlists, dbDownloads, liked ->
        val mergedTracks = if (raw.hasAudioPermission) {
            raw.allTracks
        } else {
            dbDownloads
        }
        val activePlaylist = raw.selectedPlaylist?.let { selected ->
            playlists.firstOrNull { it.id == selected.id }
        }
        raw.copy(
            allTracks = mergedTracks,
            likedTracks = liked,
            playlists = playlists,
            selectedPlaylist = activePlaylist,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = OfflineUiState(hasAudioPermission = container.libraryRepository.hasAudioPermission()),
    )

    val playbackState: StateFlow<PlaybackUiState> = container.playbackController.state

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbar: SharedFlow<String> = _snackbar.asSharedFlow()

    sealed interface UpdateActionEvent {
        data class InstallApk(val release: GitHubReleaseInfo, val apkPath: String) : UpdateActionEvent
        data class OpenBrowser(val url: String) : UpdateActionEvent
    }

    private val _updateDialogState = MutableStateFlow<UpdateDialogState>(UpdateDialogState.Hidden)
    val updateDialogState: StateFlow<UpdateDialogState> = _updateDialogState.asStateFlow()

    private val _manualUpdateCheckState = MutableStateFlow<ManualUpdateCheckState>(ManualUpdateCheckState.Idle)
    val manualUpdateCheckState: StateFlow<ManualUpdateCheckState> = _manualUpdateCheckState.asStateFlow()

    private val _updateEvents = MutableSharedFlow<UpdateActionEvent>(extraBufferCapacity = 2)
    val updateEvents: SharedFlow<UpdateActionEvent> = _updateEvents.asSharedFlow()

    private var sessionDismissedVersion: String? = null
    private var updateDownloadJob: Job? = null

    init {
        container.playbackController.connect()
        viewModelScope.launch {
            container.preferencesRepository.removeLegacySourcePreference()
            // Wait for real persisted session state from DataStore before loading the initial feed
            container.preferencesRepository.preferencesFlow.first()
            loadInitialFeed()
        }
        refreshAudioPermissionAndScan()
        observeCompletedDownloadsForRescan()
        observePlaybackNotices()
        checkForUpdates(manual = false)
    }

    private fun observePlaybackNotices() {
        viewModelScope.launch {
            container.playbackController.notices.collect { message ->
                _snackbar.emit(message)
            }
        }
    }

    private fun observeCompletedDownloadsForRescan() {
        var previousCompleted = emptySet<String>()
        viewModelScope.launch {
            container.downloadScheduler.observeDownloadStatuses().collect { statuses ->
                val completedNow = statuses
                    .filterValues { it is DownloadStatus.Completed }
                    .keys
                if (completedNow.any { it !in previousCompleted }) {
                    scanLibrary()
                }
                previousCompleted = completedNow
            }
        }
    }

    fun selectTab(tab: AuralisTab) {
        _selectedTab.value = tab
        if (tab == AuralisTab.OFFLINE) {
            refreshAudioPermissionAndScan()
        }
    }

    fun setPlayerExpanded(expanded: Boolean) {
        _isPlayerExpanded.value = expanded
    }

    fun setSettingsVisible(visible: Boolean) {
        _isSettingsVisible.value = visible
    }

    fun setDownloadQueueVisible(visible: Boolean) {
        _isDownloadQueueVisible.value = visible
    }

    fun setYouTubeLoginVisible(visible: Boolean) {
        _isYouTubeLoginVisible.value = visible
    }

    // Online Actions
    fun openFocusedSearch() {
        _onlineRaw.update { it.copy(isSearchFocused = true) }
        val current = _onlineRaw.value.query.trim()
        if (current.isNotEmpty()) {
            triggerLiveSuggestions(current)
        }
    }

    fun closeFocusedSearch() {
        suggestionsJob?.cancel()
        _onlineRaw.update { it.copy(isSearchFocused = false, searchSuggestions = emptyList()) }
    }

    fun clearSearchInputOnly() {
        suggestionsJob?.cancel()
        _onlineRaw.update { it.copy(query = "", searchSuggestions = emptyList()) }
    }

    fun fillSearchQuery(prefill: String) {
        val clean = prefill.trim()
        _onlineRaw.update { it.copy(query = clean, isSearchFocused = true) }
        triggerLiveSuggestions(clean)
    }

    fun onSearchQueryChange(newQuery: String) {
        _onlineRaw.update {
            it.copy(
                query = newQuery,
                activeSearchQuery = if (newQuery.isBlank() && !it.isSearchFocused) "" else it.activeSearchQuery,
                searchResults = if (newQuery.isBlank() && !it.isSearchFocused) emptyList() else it.searchResults,
                searchAlbums = if (newQuery.isBlank() && !it.isSearchFocused) emptyList() else it.searchAlbums,
                searchSuggestions = if (newQuery.isBlank()) emptyList() else it.searchSuggestions,
                errorMessage = if (newQuery.isBlank()) null else it.errorMessage,
                selectedAlbum = if (newQuery.isBlank() && !it.isSearchFocused) null else it.selectedAlbum,
                selectedAlbumTracks = if (newQuery.isBlank() && !it.isSearchFocused) emptyList() else it.selectedAlbumTracks,
                isSelectionMode = if (newQuery.isBlank()) false else it.isSelectionMode,
                selectedTrackIds = if (newQuery.isBlank()) emptySet() else it.selectedTrackIds,
            )
        }
        triggerLiveSuggestions(newQuery)
    }

    private fun triggerLiveSuggestions(rawQuery: String) {
        suggestionsJob?.cancel()
        val clean = rawQuery.trim()
        if (clean.isEmpty()) return
        suggestionsJob = viewModelScope.launch {
            delay(300L)
            try {
                val historyMatches = onlineState.value.searchHistory
                    .filter { it.contains(clean, ignoreCase = true) && !it.equals(clean, ignoreCase = true) }
                val remoteSuggestions = container.musicSourceRepository
                    .getSearchSuggestions(clean, limit = 8)
                    .getOrDefault(emptyList())
                val merged = (remoteSuggestions + historyMatches)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase() }
                    .take(8)
                if (_onlineRaw.value.query.trim().equals(clean, ignoreCase = true)) {
                    _onlineRaw.update { it.copy(searchSuggestions = merged) }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun submitSearch(rawQuery: String = _onlineRaw.value.query) {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) {
            clearSearch()
            return
        }
        suggestionsJob?.cancel()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _onlineRaw.update {
                it.copy(
                    query = clean,
                    activeSearchQuery = clean,
                    isSearchFocused = false,
                    searchSuggestions = emptyList(),
                    selectedAlbum = null,
                    selectedAlbumTracks = emptyList(),
                    isSelectionMode = false,
                    selectedTrackIds = emptySet(),
                    isSearching = true,
                    errorMessage = null,
                )
            }
            try {
                container.libraryRepository.recordSearchQuery(clean)
                val tracksResult = container.musicSourceRepository.search(clean)
                val albumsResult = container.musicSourceRepository.searchAlbums(clean)
                tracksResult.fold(
                    onSuccess = { tracks ->
                        _onlineRaw.update {
                            it.copy(
                                searchResults = tracks,
                                searchAlbums = albumsResult.getOrDefault(emptyList()),
                                isSearching = false,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        _onlineRaw.update {
                            it.copy(
                                searchAlbums = albumsResult.getOrDefault(emptyList()),
                                isSearching = false,
                                errorMessage = error.message ?: "No se pudo completar la búsqueda.",
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun clearSearch() {
        suggestionsJob?.cancel()
        searchJob?.cancel()
        albumJob?.cancel()
        _onlineRaw.update {
            it.copy(
                query = "",
                activeSearchQuery = "",
                isSearchFocused = false,
                searchResults = emptyList(),
                searchAlbums = emptyList(),
                searchSuggestions = emptyList(),
                selectedAlbum = null,
                selectedAlbumTracks = emptyList(),
                albumErrorMessage = null,
                isSelectionMode = false,
                selectedTrackIds = emptySet(),
                isSearching = false,
                errorMessage = null,
            )
        }
    }

    fun openRecentMediaItem(item: RecentMediaItem) {
        closeFocusedSearch()
        when (item.itemType) {
            RecentItemType.ALBUM -> openOnlineAlbum(item.toOnlineAlbum())
            RecentItemType.TRACK -> {
                val track = item.toTrack()
                playTrack(track, listOf(track))
            }
        }
    }

    fun openOnlineAlbum(album: OnlineAlbum) {
        albumJob?.cancel()
        _onlineRaw.update {
            it.copy(
                isSearchFocused = false,
                selectedAlbum = album,
                selectedAlbumTracks = emptyList(),
                isLoadingAlbum = true,
                albumErrorMessage = null,
                isSelectionMode = false,
                selectedTrackIds = emptySet(),
            )
        }
        viewModelScope.launch {
            container.libraryRepository.recordRecentAlbum(album)
        }
        albumJob = viewModelScope.launch {
            try {
                val result = container.musicSourceRepository.getAlbumTracks(album.id)
                result.fold(
                    onSuccess = { detail ->
                        container.libraryRepository.recordRecentAlbum(detail.album)
                        _onlineRaw.update {
                            it.copy(
                                selectedAlbum = detail.album,
                                selectedAlbumTracks = detail.tracks,
                                isLoadingAlbum = false,
                                albumErrorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        _onlineRaw.update {
                            it.copy(
                                isLoadingAlbum = false,
                                albumErrorMessage = error.message ?: "No se pudieron cargar las pistas del álbum.",
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun closeOnlineAlbum() {
        albumJob?.cancel()
        _onlineRaw.update {
            it.copy(
                selectedAlbum = null,
                selectedAlbumTracks = emptyList(),
                isLoadingAlbum = false,
                albumErrorMessage = null,
                isSelectionMode = false,
                selectedTrackIds = emptySet(),
            )
        }
    }

    fun loadInitialFeed() = loadTrending()

    fun loadTrending() {
        feedLoadJob?.cancel()
        feedLoadJob = viewModelScope.launch {
            _onlineRaw.update { it.copy(isLoadingTrending = true, errorMessage = null) }
            try {
                val result = container.musicSourceRepository.getTrending()
                result.fold(
                    onSuccess = { tracks ->
                        _onlineRaw.update {
                            it.copy(
                                trendingTracks = tracks,
                                isLoadingTrending = false,
                                isRefreshingFeed = false,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        _onlineRaw.update {
                            it.copy(
                                isLoadingTrending = false,
                                isRefreshingFeed = false,
                                errorMessage = error.message ?: "No se pudieron cargar las recomendaciones.",
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun refreshFeed() {
        viewModelScope.launch {
            _onlineRaw.update { it.copy(isRefreshingFeed = true, errorMessage = null) }
            try {
                val result = container.musicSourceRepository.refreshFeed()
                result.fold(
                    onSuccess = { tracks ->
                        _onlineRaw.update {
                            it.copy(
                                trendingTracks = tracks,
                                isLoadingTrending = false,
                                isRefreshingFeed = false,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        _onlineRaw.update {
                            it.copy(
                                isLoadingTrending = false,
                                isRefreshingFeed = false,
                                errorMessage = error.message ?: "No se pudieron actualizar las recomendaciones.",
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                _onlineRaw.update { it.copy(isRefreshingFeed = false) }
                throw ce
            }
        }
    }

    fun removeSearchHistoryItem(query: String) {
        viewModelScope.launch { container.libraryRepository.removeSearchQuery(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { container.libraryRepository.clearSearchHistory() }
    }

    // Multi-Select Actions
    fun toggleSelectionMode() {
        _onlineRaw.update {
            val next = !it.isSelectionMode
            it.copy(
                isSelectionMode = next,
                selectedTrackIds = if (!next) emptySet() else it.selectedTrackIds,
            )
        }
    }

    fun toggleTrackSelected(trackId: String) {
        _onlineRaw.update { current ->
            val updated = if (trackId in current.selectedTrackIds) {
                current.selectedTrackIds - trackId
            } else {
                current.selectedTrackIds + trackId
            }
            current.copy(
                isSelectionMode = updated.isNotEmpty() || current.isSelectionMode,
                selectedTrackIds = updated,
            )
        }
    }

    fun selectAllDisplayedTracks() {
        _onlineRaw.update { current ->
            val allIds = current.displayedTracks.map { it.id }.toSet()
            current.copy(
                isSelectionMode = allIds.isNotEmpty(),
                selectedTrackIds = allIds,
            )
        }
    }

    fun clearSelection() {
        _onlineRaw.update {
            it.copy(isSelectionMode = false, selectedTrackIds = emptySet())
        }
    }

    fun requestDownloadSelected() {
        val current = _onlineRaw.value
        val tracks = current.displayedTracks.filter { it.id in current.selectedTrackIds }
        if (tracks.isEmpty()) return
        _pendingDownloadBatch.value = tracks
    }

    fun requestDownloadFullAlbum() {
        val tracks = _onlineRaw.value.selectedAlbumTracks
        if (tracks.isEmpty()) return
        _pendingDownloadBatch.value = tracks
    }

    // Download & Queue Actions
    fun requestDownload(track: Track) {
        _pendingDownloadBatch.value = listOf(track)
    }

    fun dismissQualitySheet() {
        _pendingDownloadBatch.value = emptyList()
    }

    fun confirmDownloadBatch(tracks: List<Track>, quality: DownloadQuality, saveAsDefault: Boolean) {
        _pendingDownloadBatch.value = emptyList()
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            if (saveAsDefault) {
                container.preferencesRepository.setDefaultQuality(quality)
            }
            val count = container.downloadScheduler.enqueueBatch(tracks, quality)
            clearSelection()
            val msg = if (count == 1) {
                "En cola: ${tracks.first().title} (${quality.shortLabel})"
            } else {
                "$count canciones añadidas a la cola (${quality.shortLabel})"
            }
            _snackbar.emit(msg)
        }
    }

    fun cancelQueueItem(itemId: Long) {
        viewModelScope.launch { container.downloadScheduler.cancelItem(itemId) }
    }

    fun retryQueueItem(itemId: Long) {
        viewModelScope.launch { container.downloadScheduler.retryItem(itemId) }
    }

    fun clearCompletedQueue() {
        viewModelScope.launch { container.downloadScheduler.clearCompleted() }
    }

    fun clearFailedAndCancelledQueue() {
        viewModelScope.launch { container.downloadScheduler.clearFailedAndCancelled() }
    }

    // Offline Actions
    fun requiredAudioPermission(): String = container.libraryRepository.requiredAudioPermission()

    fun refreshAudioPermissionAndScan() {
        val granted = container.libraryRepository.hasAudioPermission()
        _offlineRaw.update { it.copy(hasAudioPermission = granted) }
        if (granted) {
            scanLibrary()
        }
    }

    fun onAudioPermissionResult(granted: Boolean) {
        _offlineRaw.update { it.copy(hasAudioPermission = granted, errorMessage = null) }
        if (granted) {
            scanLibrary()
        } else {
            _snackbar.tryEmit("Sin permiso solo verás las descargas registradas en Auralis.")
        }
    }

    fun scanLibrary() {
        if (!container.libraryRepository.hasAudioPermission()) return
        viewModelScope.launch {
            _offlineRaw.update { it.copy(isScanning = true, errorMessage = null) }
            try {
                val result = container.libraryRepository.scanAndMergeLibrary()
                result.fold(
                    onSuccess = { tracks ->
                        _offlineRaw.update {
                            it.copy(
                                allTracks = tracks,
                                isScanning = false,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        _offlineRaw.update {
                            it.copy(
                                isScanning = false,
                                errorMessage = error.message ?: "No se pudo escanear la carpeta Music/.",
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun selectOfflineFilter(filter: OfflineFilter) {
        _offlineRaw.update {
            it.copy(
                filter = filter,
                selectedArtist = null,
                selectedAlbum = null,
                selectedPlaylist = null,
                selectedPlaylistTracks = emptyList(),
            )
        }
    }

    fun selectArtist(artistName: String?) {
        _offlineRaw.update { it.copy(selectedArtist = artistName) }
    }

    fun selectAlbum(albumName: String?) {
        _offlineRaw.update { it.copy(selectedAlbum = albumName) }
    }

    fun selectPlaylist(playlist: PlaylistSummary?) {
        playlistTracksJob?.cancel()
        _offlineRaw.update {
            it.copy(selectedPlaylist = playlist, selectedPlaylistTracks = emptyList())
        }
        if (playlist != null) {
            playlistTracksJob = viewModelScope.launch {
                container.libraryRepository.observePlaylistTracks(playlist.id).collect { tracks ->
                    _offlineRaw.update { it.copy(selectedPlaylistTracks = tracks) }
                }
            }
        }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch {
            val result = container.libraryRepository.createPlaylist(name)
            result.fold(
                onSuccess = { _snackbar.emit("Playlist \"$name\" creada") },
                onFailure = { _snackbar.emit(it.message ?: "No se pudo crear la playlist") },
            )
        }
    }

    fun deletePlaylist(playlist: PlaylistSummary) {
        viewModelScope.launch {
            container.libraryRepository.deletePlaylist(playlist.id)
            if (_offlineRaw.value.selectedPlaylist?.id == playlist.id) {
                selectPlaylist(null)
            }
            _snackbar.emit("Playlist eliminada")
        }
    }

    fun openAddToPlaylistSheet(track: Track) {
        _trackForPlaylistSheet.value = track
    }

    fun dismissAddToPlaylistSheet() {
        _trackForPlaylistSheet.value = null
    }

    fun addTrackToPlaylist(playlist: PlaylistSummary, track: Track) {
        viewModelScope.launch {
            container.libraryRepository.addTrackToPlaylist(playlist.id, track)
            _trackForPlaylistSheet.value = null
            _snackbar.emit("Agregada a ${playlist.name}")
        }
    }

    fun removeTrackFromActivePlaylist(track: Track) {
        val active = _offlineRaw.value.selectedPlaylist ?: return
        viewModelScope.launch {
            container.libraryRepository.removeTrackFromPlaylist(active.id, track.contentUri)
        }
    }

    fun deleteDownloadedTrack(track: Track) {
        viewModelScope.launch {
            val result = container.libraryRepository.deleteDownloadedTrack(track)
            result.fold(
                onSuccess = {
                    _snackbar.emit("Descarga eliminada")
                    scanLibrary()
                },
                onFailure = {
                    _snackbar.emit(it.message ?: "No se pudo eliminar el archivo")
                },
            )
        }
    }

    fun toggleLike(track: Track) {
        val key = TrackValidators.likedKey(track)
        val currentlyLiked = key in likedTrackIds.value
        viewModelScope.launch {
            container.libraryRepository.toggleLike(track, currentlyLiked)
        }
    }

    // Playback Actions
    fun playTrack(track: Track, queue: List<Track>) {
        container.playbackController.playTrack(track, queue)
        viewModelScope.launch {
            container.libraryRepository.recordRecentTrack(track)
        }
    }

    fun jumpToQueueIndex(index: Int) {
        container.playbackController.jumpToQueueIndex(index)
    }

    fun togglePlayPause() = container.playbackController.togglePlayPause()

    fun seekTo(positionMs: Long) = container.playbackController.seekTo(positionMs)

    fun skipNext() = container.playbackController.skipNext()

    fun skipPrevious() = container.playbackController.skipPrevious()

    fun toggleShuffle() = container.playbackController.toggleShuffle()

    fun cycleRepeatMode() = container.playbackController.cycleRepeatMode()

    fun setSleepTimer(minutes: Int?) {
        container.playbackController.setSleepTimer(minutes)
        val message = if (minutes == null || minutes <= 0) {
            "Temporizador desactivado"
        } else {
            "La música se pausará en $minutes min"
        }
        _snackbar.tryEmit(message)
    }

    fun retryLyrics() = container.playbackController.retryLyrics()

    fun clearPlaybackError() = container.playbackController.clearError()

    // Preferences & Account
    fun saveYouTubeSession(cookies: String) {
        _isYouTubeLoginVisible.value = false
        viewModelScope.launch {
            val result = container.preferencesRepository.saveYouTubeCookies(cookies)
            result.fold(
                onSuccess = {
                    container.musicSourceRepository.clearSessionCache()
                    PlaybackHeaderRegistry.clear()
                    _snackbar.emit("Cuenta de YouTube Music conectada")
                    loadTrending()
                },
                onFailure = { error ->
                    _snackbar.emit(error.message ?: "No se pudo guardar la sesión")
                },
            )
        }
    }

    fun disconnectYouTubeSession() {
        viewModelScope.launch {
            container.preferencesRepository.clearYouTubeCookies()
            container.musicSourceRepository.clearSessionCache()
            PlaybackHeaderRegistry.clear()
            _snackbar.emit("Sesión de YouTube Music cerrada")
            loadTrending()
        }
    }

    fun setDefaultQuality(quality: DownloadQuality) {
        viewModelScope.launch { container.preferencesRepository.setDefaultQuality(quality) }
    }

    fun setDarkThemeEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferencesRepository.setDarkThemeEnabled(enabled) }
    }

    // Updates (GitHub Releases)
    fun checkForUpdates(manual: Boolean) {
        if (manual) {
            updateCheckJob?.cancel()
        } else if (updateCheckJob?.isActive == true) {
            return
        }
        updateCheckJob = viewModelScope.launch {
            if (manual) {
                _manualUpdateCheckState.value = ManualUpdateCheckState.Checking
            }
            try {
                // Always read persisted preferences (7-day snooze) before deciding to show dialog
                val prefs = container.preferencesRepository.preferencesFlow.first()
                var result = container.updateRepository.fetchLatestRelease()
                if (!manual && result.isFailure) {
                    delay(1_500L)
                    result = container.updateRepository.fetchLatestRelease()
                }
                result.fold(
                    onSuccess = { release ->
                        val currentVersion = BuildConfig.VERSION_NAME
                        val remoteTagOrVersion = release.tagName.ifBlank { release.versionName }
                        val isNewer = VersionComparator.isNewer(currentVersion, remoteTagOrVersion)
                        if (manual) {
                            if (isNewer) {
                                _manualUpdateCheckState.value = ManualUpdateCheckState.Idle
                                _isSettingsVisible.value = false
                                _updateDialogState.value = UpdateDialogState.Available(release)
                            } else {
                                _manualUpdateCheckState.value = ManualUpdateCheckState.UpToDate(currentVersion)
                            }
                        } else {
                            if (!isNewer) return@fold
                            if (sessionDismissedVersion != null &&
                                !VersionComparator.isNewer(sessionDismissedVersion!!, remoteTagOrVersion)
                            ) {
                                return@fold
                            }
                            val show = shouldShowUpdatePrompt(
                                currentVersion = currentVersion,
                                latestVersion = remoteTagOrVersion,
                                snoozedVersion = prefs.snoozedUpdateVersion,
                                snoozedUntilEpochMs = prefs.snoozedUntilEpochMs,
                                nowEpochMs = System.currentTimeMillis(),
                            )
                            if (show && _updateDialogState.value is UpdateDialogState.Hidden) {
                                _updateDialogState.value = UpdateDialogState.Available(release)
                            }
                        }
                    },
                    onFailure = { error ->
                        if (manual) {
                            _manualUpdateCheckState.value = ManualUpdateCheckState.Error(
                                error.message ?: "No se pudieron comprobar actualizaciones.",
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun dismissUpdateForSession() {
        val current = when (val state = _updateDialogState.value) {
            is UpdateDialogState.Available -> state.release.versionName
            is UpdateDialogState.PermissionRequired -> state.release.versionName
            is UpdateDialogState.Error -> state.release.versionName
            else -> null
        }
        if (current != null) {
            sessionDismissedVersion = current
        }
        _updateDialogState.value = UpdateDialogState.Hidden
    }

    fun snoozeUpdate(versionName: String) {
        _updateDialogState.value = UpdateDialogState.Hidden
        viewModelScope.launch {
            val untilMs = System.currentTimeMillis() + GitHubUpdateConfig.SNOOZE_DURATION_MS
            container.preferencesRepository.snoozeUpdate(versionName, untilMs)
            _snackbar.emit("No te recordaremos v$versionName durante 7 días.")
        }
    }

    fun startUpdateDownload(release: GitHubReleaseInfo) {
        val apkUrl = release.apkDownloadUrl
        if (apkUrl.isNullOrBlank()) {
            _updateDialogState.value = UpdateDialogState.Hidden
            _updateEvents.tryEmit(UpdateActionEvent.OpenBrowser(release.htmlUrl))
            return
        }
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _updateDialogState.value = UpdateDialogState.Downloading(release, progressPercent = 0)
            try {
                val result = container.updateRepository.downloadApk(
                    downloadUrl = apkUrl,
                    onProgress = { pct ->
                        _updateDialogState.value = UpdateDialogState.Downloading(release, pct)
                    },
                )
                result.fold(
                    onSuccess = { apkFile ->
                        _updateEvents.emit(UpdateActionEvent.InstallApk(release, apkFile.absolutePath))
                    },
                    onFailure = { error ->
                        _updateDialogState.value = UpdateDialogState.Error(
                            release = release,
                            message = error.message ?: "No se pudo descargar el APK.",
                        )
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun onInstallPermissionRequired(release: GitHubReleaseInfo, apkPath: String) {
        _updateDialogState.value = UpdateDialogState.PermissionRequired(release, apkPath)
    }

    fun retryInstallApk(release: GitHubReleaseInfo, apkPath: String) {
        _updateEvents.tryEmit(UpdateActionEvent.InstallApk(release, apkPath))
    }

    fun markUpdateInstallLaunched() {
        _updateDialogState.value = UpdateDialogState.Hidden
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(AuralisViewModel::class.java)) {
                return AuralisViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
