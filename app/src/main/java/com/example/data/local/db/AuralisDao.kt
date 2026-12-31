package com.example.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AuralisDao {

    // Search History
    @Query("SELECT * FROM search_history ORDER BY searchedAtUtcMs DESC LIMIT :limit")
    fun observeSearchHistory(limit: Int = 15): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSearchHistory(entry: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE query = :query")
    suspend fun deleteSearchHistory(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()

    // Downloaded Tracks
    @Query("SELECT * FROM downloaded_tracks ORDER BY downloadedAtUtcMs DESC")
    fun observeDownloadedTracks(): Flow<List<DownloadedTrackEntity>>

    @Query("SELECT * FROM downloaded_tracks ORDER BY downloadedAtUtcMs DESC")
    suspend fun getAllDownloadedTracks(): List<DownloadedTrackEntity>

    @Query("SELECT * FROM downloaded_tracks WHERE remoteTrackId = :remoteTrackId LIMIT 1")
    suspend fun getDownloadedByRemoteId(remoteTrackId: String): DownloadedTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownloadedTrack(entity: DownloadedTrackEntity)

    @Query("DELETE FROM downloaded_tracks WHERE remoteTrackId = :remoteTrackId")
    suspend fun deleteDownloadedTrack(remoteTrackId: String)

    @Query("DELETE FROM downloaded_tracks WHERE mediaStoreUri = :uri")
    suspend fun deleteDownloadedByUri(uri: String)

    // Download Queue (v2)
    @Query("SELECT * FROM download_queue ORDER BY createdAtEpochMs DESC, id DESC")
    fun observeDownloadQueue(): Flow<List<DownloadQueueEntity>>

    @Query("SELECT * FROM download_queue WHERE status = 'PENDING' ORDER BY createdAtEpochMs ASC, id ASC LIMIT 1")
    suspend fun getNextPendingQueueItem(): DownloadQueueEntity?

    @Query("SELECT * FROM download_queue WHERE id = :id LIMIT 1")
    suspend fun getQueueItemById(id: Long): DownloadQueueEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQueueItem(item: DownloadQueueEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQueueItems(items: List<DownloadQueueEntity>): List<Long>

    @Query("UPDATE download_queue SET status = :status, progress = :progress, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateQueueProgress(id: Long, status: String, progress: Int, errorMessage: String?)

    @Query("UPDATE download_queue SET status = :status, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateQueueStatus(id: Long, status: String, errorMessage: String?)

    @Query("UPDATE download_queue SET status = 'PENDING', progress = 0, errorMessage = NULL WHERE id = :id AND status IN ('FAILED', 'CANCELLED')")
    suspend fun resetQueueItemToPending(id: Long)

    @Query("UPDATE download_queue SET status = 'PENDING', progress = 0 WHERE status = 'DOWNLOADING'")
    suspend fun resetInterruptedDownloadsToPending()

    @Query("DELETE FROM download_queue WHERE status = 'COMPLETED'")
    suspend fun clearCompletedQueueItems()

    @Query("DELETE FROM download_queue WHERE status IN ('FAILED', 'CANCELLED')")
    suspend fun clearFailedAndCancelledQueueItems()

    @Query("DELETE FROM download_queue WHERE id = :id")
    suspend fun deleteQueueItem(id: Long)

    // Playlists
    @Query("SELECT * FROM playlists ORDER BY createdAtUtcMs DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_tracks ORDER BY addedAtUtcMs DESC")
    fun observeAllPlaylistTracks(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY addedAtUtcMs ASC")
    fun observeTracksForPlaylist(playlistId: Long): Flow<List<PlaylistTrackCrossRef>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistTrack(crossRef: PlaylistTrackCrossRef)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackUri = :trackUri")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackUri: String)

    // Lyrics Cache
    @Query("SELECT * FROM lyrics_cache WHERE trackKey = :trackKey LIMIT 1")
    suspend fun getCachedLyrics(trackKey: String): LyricsCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLyrics(entity: LyricsCacheEntity)

    // Liked Tracks (v3)
    @Query("SELECT * FROM liked_tracks ORDER BY likedAtEpochMs DESC")
    fun observeLikedTracks(): Flow<List<LikedTrackEntity>>

    @Query("SELECT trackId FROM liked_tracks")
    fun observeLikedTrackIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLikedTrack(entity: LikedTrackEntity)

    @Query("DELETE FROM liked_tracks WHERE trackId = :trackId")
    suspend fun deleteLikedTrack(trackId: String)

    // Recent Items (v4) for Focused Search carousel
    @Query("SELECT * FROM recent_items ORDER BY viewedAtEpochMs DESC LIMIT :limit")
    fun observeRecentItems(limit: Int = 15): Flow<List<RecentItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecentItem(entity: RecentItemEntity)

    @Query("DELETE FROM recent_items")
    suspend fun clearRecentItems()
}
