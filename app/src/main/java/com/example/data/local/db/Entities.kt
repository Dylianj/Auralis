package com.example.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAtUtcMs: Long,
)

@Entity(
    tableName = "downloaded_tracks",
    indices = [
        Index(value = ["mediaStoreUri"], unique = true),
        Index(value = ["trackKey"]),
    ],
)
data class DownloadedTrackEntity(
    @PrimaryKey val remoteTrackId: String,
    val trackKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val mediaStoreUri: String,
    val relativePath: String,
    val fileName: String,
    val qualityKbps: Int,
    val fileSizeBytes: Long,
    val mimeType: String,
    val downloadedAtUtcMs: Long,
    val mediaStoreId: Long? = null,
)

@Entity(
    tableName = "download_queue",
    indices = [
        Index(value = ["trackId"]),
        Index(value = ["status"]),
    ],
)
data class DownloadQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val qualityKbps: Int,
    val status: String,
    val progress: Int,
    val errorMessage: String?,
    val createdAtEpochMs: Long,
    val durationMs: Long = 0L,
    val streamUrl: String = "",
    val sourceProvider: String = "youtube_music",
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtUtcMs: Long,
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackUri"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["playlistId"])],
)
data class PlaylistTrackCrossRef(
    val playlistId: Long,
    val trackUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val isAppDownload: Boolean,
    val addedAtUtcMs: Long,
)

@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntity(
    @PrimaryKey val trackKey: String,
    val title: String,
    val artist: String,
    val plainLyrics: String,
    val syncedLyrics: String?,
    val fetchedAtUtcMs: Long,
)

@Entity(tableName = "liked_tracks")
data class LikedTrackEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val localUri: String,
    val isAuralisDownload: Boolean,
    val likedAtEpochMs: Long,
)

@Entity(tableName = "recent_items")
data class RecentItemEntity(
    @PrimaryKey val itemId: String,
    val itemType: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val contentUri: String,
    val sourceType: String,
    val viewedAtEpochMs: Long,
)

