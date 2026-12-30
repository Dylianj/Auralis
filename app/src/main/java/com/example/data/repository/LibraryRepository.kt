package com.example.data.repository

import com.example.data.local.db.AuralisDao
import com.example.data.local.db.DownloadedTrackEntity
import com.example.data.local.db.PlaylistEntity
import com.example.data.local.db.PlaylistTrackCrossRef
import com.example.data.local.db.SearchHistoryEntity
import com.example.data.local.media.MediaStoreAudioScanner
import com.example.domain.model.DownloadMatchInfo
import com.example.domain.model.PlaylistSummary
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

    fun observeAppDownloads(): Flow<List<Track>> =
        dao.observeDownloadedTracks().map { list -> list.map { it.toDomainTrack() } }

    fun observeDownloadedRemoteIds(): Flow<Set<String>> =
        dao.observeDownloadedTracks().map { list -> list.map { it.remoteTrackId }.toSet() }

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

        val byUri = registered.associate { entity ->
            entity.mediaStoreUri to entity.toMatchInfo()
        }
        val byKey = mutableMapOf<String, DownloadMatchInfo>()
        registered.forEach { entity ->
            byKey[entity.trackKey] = entity.toMatchInfo()
            byKey["${entity.relativePath}/${entity.title}".lowercase()] = entity.toMatchInfo()
        }

        return scannedResult.fold(
            onSuccess = { scanned ->
                val merged = TrackValidators.mergeLibraryTracks(
                    scannedMediaStoreTracks = scanned,
                    registeredDownloads = byKey,
                    registeredByUri = byUri,
                )
                val existingUris = scanned.map { it.contentUri }.toSet()
                val unregisteredFallback = registered
                    .filter { it.mediaStoreUri !in existingUris }
                    .map { it.toDomainTrack() }
                Result.success((merged + unregisteredFallback).sortedByDescending { it.addedAtUtcMs })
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
    )
}
