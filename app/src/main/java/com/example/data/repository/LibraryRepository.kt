package com.example.data.repository

import com.example.data.local.db.AuralisDao
import com.example.data.local.db.DownloadedTrackEntity
import com.example.data.local.db.LikedTrackEntity
import com.example.data.local.db.PlaylistEntity
import com.example.data.local.db.PlaylistTrackCrossRef
import com.example.data.local.db.RecentItemEntity
import com.example.data.local.db.SearchHistoryEntity
import com.example.data.local.media.MediaStoreAudioScanner
import com.example.domain.model.DownloadMatchInfo
import com.example.domain.model.OnlineAlbum
import com.example.domain.model.PlaylistSummary
import com.example.domain.model.RecentItemType
import com.example.domain.model.RecentMediaItem
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class LibraryRepository(
    private val dao: AuralisDao,
    private val mediaStoreScanner: MediaStoreAudioScanner,
) {

    fun observeSearchHistory(): Flow<List<String>> =
        dao.observeSearchHistory(limit = 15).map { list -> list.map { it.query } }

    suspend fun recordSearchQuery(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        dao.upsertSearchHistory(SearchHistoryEntity(query = clean, searchedAtUtcMs = System.currentTimeMillis()))
    }

    suspend fun removeSearchQuery(query: String) {
        dao.deleteSearchHistory(query)
    }

    suspend fun clearSearchHistory() {
        dao.clearSearchHistory()
    }

    fun observeRecentItems(limit: Int = 15): Flow<List<RecentMediaItem>> =
        dao.observeRecentItems(limit).map { list ->
            list.map { entity ->
                RecentMediaItem(
                    itemId = entity.itemId,
                    itemType = runCatching { RecentItemType.valueOf(entity.itemType) }
                        .getOrDefault(RecentItemType.TRACK),
                    title = entity.title,
                    artist = entity.artist,
                    album = entity.album,
                    artworkUrl = entity.artworkUrl,
                    durationMs = entity.durationMs,
                    contentUri = entity.contentUri,
                    sourceType = runCatching { TrackSourceType.valueOf(entity.sourceType) }
                        .getOrDefault(TrackSourceType.ONLINE),
                    viewedAtEpochMs = entity.viewedAtEpochMs,
                )
            }
        }

    suspend fun recordRecentTrack(track: Track) {
        if (track.title.isBlank()) return
        dao.upsertRecentItem(
            RecentItemEntity(
                itemId = "track_${track.id}",
                itemType = RecentItemType.TRACK.name,
                title = track.title,
                artist = track.artist,
                album = TrackValidators.normalizeAlbumName(track.album),
                artworkUrl = track.artworkUrl,
                durationMs = track.durationMs,
                contentUri = if (track.hasLocalUri) track.contentUri else "",
                sourceType = track.sourceType.name,
                viewedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun recordRecentAlbum(album: OnlineAlbum) {
        if (album.id.isBlank() || album.title.isBlank()) return
        dao.upsertRecentItem(
            RecentItemEntity(
                itemId = "album_${album.id}",
                itemType = RecentItemType.ALBUM.name,
                title = album.title,
                artist = album.artist,
                album = album.title,
                artworkUrl = album.artworkUrl,
                durationMs = 0L,
                contentUri = "",
                sourceType = TrackSourceType.ONLINE.name,
                viewedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    fun observeAppDownloads(): Flow<List<Track>> =
        dao.observeDownloadedTracks().map { list -> list.map { it.toDomainTrack() } }

    fun observeDownloadedRemoteIds(): Flow<Set<String>> =
        dao.observeDownloadedTracks().map { list -> list.map { it.remoteTrackId }.toSet() }

    fun observeLikedTracks(): Flow<List<Track>> =
        dao.observeLikedTracks().map { list -> list.map { it.toDomainTrack() } }

    fun observeLikedTrackIds(): Flow<Set<String>> =
        dao.observeLikedTrackIds().map { it.toSet() }

    suspend fun toggleLike(track: Track, currentlyLiked: Boolean): Boolean {
        val key = TrackValidators.likedKey(track)
        if (currentlyLiked) {
            dao.deleteLikedTrack(key)
            return false
        }
        val localUri = if (track.hasLocalUri) track.contentUri else ""
        dao.upsertLikedTrack(
            LikedTrackEntity(
                trackId = key,
                title = track.title,
                artist = track.artist,
                album = TrackValidators.normalizeAlbumName(track.album),
                artworkUrl = track.artworkUrl,
                durationMs = track.durationMs,
                localUri = localUri,
                isAuralisDownload = track.isAppDownload,
                likedAtEpochMs = System.currentTimeMillis(),
            ),
        )
        return true
    }

    fun observePlaylists(): Flow<List<PlaylistSummary>> =
        combine(
            dao.observePlaylists(),
            dao.observeAllPlaylistTracks(),
        ) { playlists, refs ->
            val grouped = refs.groupBy { it.playlistId }
            playlists.map { pl ->
                val members = grouped[pl.id].orEmpty()
                PlaylistSummary(
                    id = pl.id,
                    name = pl.name,
                    createdAtUtcMs = pl.createdAtUtcMs,
                    trackCount = members.size,
                    coverArtworkUrl = members.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                )
            }
        }

    fun observePlaylistTracks(playlistId: Long): Flow<List<Track>> =
        dao.observeTracksForPlaylist(playlistId).map { list ->
            list.map { ref ->
                Track(
                    id = "pl_${playlistId}_${ref.trackUri.hashCode()}",
                    title = ref.title,
                    artist = ref.artist,
                    album = ref.album,
                    durationMs = ref.durationMs,
                    artworkUrl = ref.artworkUrl,
                    contentUri = ref.trackUri,
                    sourceType = if (ref.isAppDownload) TrackSourceType.APP_DOWNLOAD else TrackSourceType.LOCAL_EXTERNAL,
                    addedAtUtcMs = ref.addedAtUtcMs,
                )
            }
        }

    suspend fun createPlaylist(name: String): Result<Long> {
        val clean = name.trim()
        if (!TrackValidators.isValidPlaylistName(clean)) {
            return Result.failure(IllegalArgumentException("Ingresa un nombre válido (1–60 caracteres)."))
        }
        return runCatching {
            dao.insertPlaylist(PlaylistEntity(name = clean, createdAtUtcMs = System.currentTimeMillis()))
        }
    }

    suspend fun deletePlaylist(playlistId: Long) {
        dao.deletePlaylist(playlistId)
    }

    suspend fun addTrackToPlaylist(playlistId: Long, track: Track) {
        dao.upsertPlaylistTrack(
            PlaylistTrackCrossRef(
                playlistId = playlistId,
                trackUri = track.contentUri,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                artworkUrl = track.artworkUrl,
                isAppDownload = track.isAppDownload,
                addedAtUtcMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackUri: String) {
        dao.removeTrackFromPlaylist(playlistId, trackUri)
    }

    fun hasAudioPermission(): Boolean = mediaStoreScanner.hasAudioPermission()

    fun requiredAudioPermission(): String = mediaStoreScanner.requiredAudioPermission()

    suspend fun scanAndMergeLibrary(): Result<List<Track>> {
        val scannedResult = mediaStoreScanner.scanMusicDirectory()
        val registered = dao.getAllDownloadedTracks()
        val registeredInfos = registered.map { it.toMatchInfo() }

        return scannedResult.fold(
            onSuccess = { scanned ->
                val merged = TrackValidators.mergeAndDeduplicateLibrary(
                    scannedMediaStoreTracks = scanned,
                    registeredDownloads = registeredInfos,
                )
                Result.success(merged)
            },
            onFailure = { error ->
                Result.failure(error)
            },
        )
    }

    suspend fun deleteDownloadedTrack(track: Track): Result<Unit> {
        return runCatching {
            if (track.contentUri.startsWith("content://")) {
                mediaStoreScanner.deleteMediaUri(track.contentUri)
            }
            if (!track.remoteTrackId.isNullOrBlank()) {
                dao.deleteDownloadedTrack(track.remoteTrackId)
            } else {
                dao.deleteDownloadedByUri(track.contentUri)
            }
        }
    }

    private fun DownloadedTrackEntity.toDomainTrack(): Track = Track(
        id = "dl_$remoteTrackId",
        remoteTrackId = remoteTrackId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        contentUri = mediaStoreUri,
        sourceType = TrackSourceType.APP_DOWNLOAD,
        addedAtUtcMs = downloadedAtUtcMs,
        qualityKbps = qualityKbps,
        relativePath = relativePath,
        fileSizeBytes = fileSizeBytes,
        mimeType = mimeType,
        mediaStoreId = mediaStoreId ?: TrackValidators.extractTrailingMediaStoreId(mediaStoreUri),
        displayName = fileName.takeIf { it.isNotBlank() },
    )

    private fun DownloadedTrackEntity.toMatchInfo(): DownloadMatchInfo = DownloadMatchInfo(
        remoteTrackId = remoteTrackId,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = artworkUrl,
        mediaStoreUri = mediaStoreUri,
        relativePath = relativePath,
        qualityKbps = qualityKbps,
        downloadedAtUtcMs = downloadedAtUtcMs,
        fileName = fileName,
        mediaStoreId = mediaStoreId ?: TrackValidators.extractTrailingMediaStoreId(mediaStoreUri),
        durationMs = durationMs,
        fileSizeBytes = fileSizeBytes,
        mimeType = mimeType,
    )

    private fun LikedTrackEntity.toDomainTrack(): Track {
        val isLocal = localUri.startsWith("content://") || localUri.startsWith("file://")
        val source = when {
            isLocal && isAuralisDownload -> TrackSourceType.APP_DOWNLOAD
            isLocal -> TrackSourceType.LOCAL_EXTERNAL
            else -> TrackSourceType.ONLINE
        }
        val id = when (source) {
            TrackSourceType.APP_DOWNLOAD -> if (trackId.startsWith("dl_")) trackId else "dl_$trackId"
            TrackSourceType.ONLINE -> if (trackId.startsWith("online_")) trackId else "online_$trackId"
            TrackSourceType.LOCAL_EXTERNAL -> trackId
        }
        return Track(
            id = id,
            remoteTrackId = if (source == TrackSourceType.LOCAL_EXTERNAL) null else trackId,
            title = title,
            artist = artist,
            album = TrackValidators.normalizeAlbumName(album),
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            contentUri = if (isLocal) localUri else "",
            sourceType = source,
            addedAtUtcMs = likedAtEpochMs,
            mediaStoreId = if (isLocal) TrackValidators.extractTrailingMediaStoreId(localUri) else null,
        )
    }
}
