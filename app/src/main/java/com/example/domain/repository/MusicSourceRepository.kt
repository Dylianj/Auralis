package com.example.domain.repository

import com.example.domain.model.DownloadQuality
import com.example.domain.model.OnlineAlbum
import com.example.domain.model.OnlineAlbumDetail
import com.example.domain.model.StreamInfo
import com.example.domain.model.Track

interface MusicSourceRepository {
    suspend fun getTrending(limit: Int = 25): Result<List<Track>>
    suspend fun refreshFeed(limit: Int = 25): Result<List<Track>> = getTrending(limit)
    suspend fun search(query: String, limit: Int = 30): Result<List<Track>>
    suspend fun getStreamInfo(
        trackId: String,
        preferredQuality: DownloadQuality,
        skipPrimaryResolver: Boolean = false,
    ): Result<StreamInfo>
    suspend fun downloadTrack(
        track: Track,
        quality: DownloadQuality,
        onProgress: suspend (progressPercent: Int) -> Unit,
    ): Result<Track>

    suspend fun getSearchSuggestions(query: String, limit: Int = 8): Result<List<String>> =
        Result.success(emptyList())

    suspend fun searchAlbums(query: String, limit: Int = 15): Result<List<OnlineAlbum>> =
        Result.success(emptyList())

    suspend fun getAlbumTracks(albumId: String): Result<OnlineAlbumDetail> =
        Result.failure(UnsupportedOperationException("Esta fuente no soporta detalle de álbumes."))

    fun invalidateStreamCache(trackId: String) = Unit

    fun clearSessionCache() = Unit
}
