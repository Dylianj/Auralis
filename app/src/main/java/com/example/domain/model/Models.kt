package com.example.domain.model

enum class TrackSourceType {
    ONLINE,
    APP_DOWNLOAD,
    LOCAL_EXTERNAL,
}

enum class DownloadQuality(
    val id: String,
    val bitrateKbps: Int,
    val label: String,
    val shortLabel: String,
) {
    BEST(id = "best", bitrateKbps = 256, label = "Alta (Mejor disponible)", shortLabel = "Alta"),
    HIGH(id = "high", bitrateKbps = 128, label = "Media (~128 kbps)", shortLabel = "128k"),
    STANDARD(id = "standard", bitrateKbps = 64, label = "Ahorro (~64 kbps)", shortLabel = "64k");

    companion object {
        fun fromId(id: String?): DownloadQuality =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BEST

        fun fromBitrateKbps(kbps: Int): DownloadQuality = when {
            kbps >= 192 -> BEST
            kbps >= 96 -> HIGH
            else -> STANDARD
        }
    }
}

enum class DownloadQueueState {
    PENDING,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isActiveOrPending: Boolean
        get() = this == PENDING || this == DOWNLOADING

    val canCancel: Boolean
        get() = this == PENDING || this == DOWNLOADING

    val canRetry: Boolean
        get() = this == FAILED || this == CANCELLED

    companion object {
        fun fromName(raw: String?): DownloadQueueState =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING

        fun isValidTransition(from: DownloadQueueState, to: DownloadQueueState): Boolean {
            if (from == to) return true
            return when (from) {
                PENDING -> to == DOWNLOADING || to == CANCELLED || to == FAILED
                DOWNLOADING -> to == COMPLETED || to == FAILED || to == CANCELLED || to == PENDING
                COMPLETED -> false
                FAILED -> to == PENDING || to == CANCELLED
                CANCELLED -> to == PENDING
            }
        }

        fun filterRetainedAfterClearingFailedAndCancelled(items: List<DownloadQueueItem>): List<DownloadQueueItem> =
            items.filterNot { it.status == FAILED || it.status == CANCELLED }
    }
}

data class DownloadQueueItem(
    val id: Long,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String? = null,
    val qualityKbps: Int,
    val status: DownloadQueueState,
    val progress: Int,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
    val durationMs: Long = 0L,
    val streamUrl: String = "",
    val sourceProvider: String = "youtube_music",
) {
    fun toTrack(): Track = Track(
        id = "online_$trackId",
        remoteTrackId = trackId,
        title = title,
        artist = artist,
        album = TrackValidators.normalizeAlbumName(album),
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        contentUri = streamUrl,
        sourceType = TrackSourceType.ONLINE,
        qualityKbps = qualityKbps,
    )
}

enum class RepeatModeOption {
    OFF,
    ALL,
    ONE;

    fun next(): RepeatModeOption = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }
}

enum class OfflineFilter {
    ALL,
    LIKED,
    DOWNLOADED,
    LOCAL,
    ARTISTS,
    ALBUMS,
    PLAYLISTS,
}

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val albumId: String? = null,
    val durationMs: Long,
    val artworkUrl: String? = null,
    val contentUri: String,
    val sourceType: TrackSourceType,
    val addedAtUtcMs: Long = System.currentTimeMillis(),
    val qualityKbps: Int? = null,
    val remoteTrackId: String? = null,
    val relativePath: String? = null,
    val fileSizeBytes: Long = 0L,
    val mimeType: String = "audio/mpeg",
    val playCount: Long = 0L,
    val mediaStoreId: Long? = null,
    val displayName: String? = null,
) {
    val isOffline: Boolean
        get() = sourceType == TrackSourceType.APP_DOWNLOAD || sourceType == TrackSourceType.LOCAL_EXTERNAL

    val isAppDownload: Boolean
        get() = sourceType == TrackSourceType.APP_DOWNLOAD

    val hasLocalUri: Boolean
        get() = isOffline && (contentUri.startsWith("content://") || contentUri.startsWith("file://"))
}

data class OnlineAlbum(
    val id: String,
    val title: String,
    val artist: String,
    val year: String? = null,
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
)

data class OnlineAlbumDetail(
    val album: OnlineAlbum,
    val tracks: List<Track>,
)

enum class RecentItemType {
    TRACK,
    ALBUM,
}

data class RecentMediaItem(
    val itemId: String,
    val itemType: RecentItemType,
    val title: String,
    val artist: String,
    val album: String = "",
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    val contentUri: String = "",
    val sourceType: TrackSourceType = TrackSourceType.ONLINE,
    val viewedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun toTrack(): Track {
        val rawId = itemId.removePrefix("track_")
        val isOnline = sourceType == TrackSourceType.ONLINE
        val remoteId = when {
            isOnline -> rawId.removePrefix("online_")
            sourceType == TrackSourceType.APP_DOWNLOAD -> rawId.removePrefix("dl_")
            else -> null
        }
        return Track(
            id = rawId,
            remoteTrackId = remoteId,
            title = title,
            artist = artist,
            album = TrackValidators.normalizeAlbumName(album),
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            contentUri = contentUri,
            sourceType = sourceType,
            addedAtUtcMs = viewedAtEpochMs,
        )
    }

    fun toOnlineAlbum(): OnlineAlbum = OnlineAlbum(
        id = itemId.removePrefix("album_"),
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
    )
}

data class StreamInfo(
    val trackId: String,
    val streamUrl: String,
    val mimeType: String,
    val bitrateKbps: Int,
    val fileExtension: String = "mp3",
    val userAgent: String = "",
    val headers: Map<String, String> = emptyMap(),
)

data class LyricsData(
    val trackKey: String,
    val title: String,
    val artist: String,
    val plainLyrics: String,
    val syncedLyrics: String? = null,
    val fetchedAtUtcMs: Long = System.currentTimeMillis(),
)

data class SyncedLyricLine(
    val timestampMs: Long,
    val text: String,
)

sealed interface DownloadStatus {
    data object Idle : DownloadStatus
    data class Enqueued(val quality: DownloadQuality) : DownloadStatus
    data class Running(val progressPercent: Int, val quality: DownloadQuality) : DownloadStatus
    data class Completed(val localUri: String, val quality: DownloadQuality) : DownloadStatus
    data class Failed(val message: String, val quality: DownloadQuality) : DownloadStatus
}

data class PlaylistSummary(
    val id: Long,
    val name: String,
    val createdAtUtcMs: Long,
    val trackCount: Int,
    val coverArtworkUrl: String? = null,
)

data class ArtistGroup(
    val name: String,
    val tracks: List<Track>,
    val artworkUrl: String? = null,
)

data class AlbumGroup(
    val name: String,
    val artist: String,
    val tracks: List<Track>,
    val artworkUrl: String? = null,
)

object TrackValidators {
    const val DEFAULT_SINGLES_ALBUM = "Sencillos"
    private val illegalFileChars = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")

    fun normalizeAlbumName(raw: String?): String {
        val cleaned = raw?.trim().orEmpty()
        return when {
            cleaned.isEmpty() -> DEFAULT_SINGLES_ALBUM
            cleaned.equals("<unknown>", ignoreCase = true) -> DEFAULT_SINGLES_ALBUM
            cleaned.equals("Álbum desconocido", ignoreCase = true) -> DEFAULT_SINGLES_ALBUM
            else -> cleaned
        }
    }

    fun groupTracksByAlbum(tracks: List<Track>): List<AlbumGroup> {
        return tracks
            .groupBy { normalizeAlbumName(it.album) }
            .map { (albumName, members) ->
                val sortedTracks = members.sortedByDescending { it.addedAtUtcMs }
                val primaryArtist = sortedTracks
                    .map { it.artist.trim() }
                    .filter { it.isNotEmpty() }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key
                    ?: "Artista desconocido"
                AlbumGroup(
                    name = albumName,
                    artist = if (albumName == DEFAULT_SINGLES_ALBUM && sortedTracks.map { it.artist }.distinct().size > 1) {
                        "Varios artistas"
                    } else {
                        primaryArtist
                    },
                    tracks = sortedTracks,
                    artworkUrl = sortedTracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                )
            }
            .sortedWith(
                compareBy<AlbumGroup> { it.name == DEFAULT_SINGLES_ALBUM }
                    .thenBy { it.name.lowercase() },
            )
    }

    fun sanitizeFileName(raw: String, fallback: String = "auralis_track"): String {
        val cleaned = raw
            .replace(illegalFileChars, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
        return cleaned.ifBlank { fallback }
    }

    fun buildTrackKey(artist: String, title: String): String {
        return "${normalizeForMatch(artist)}::${normalizeForMatch(title)}"
    }

    fun normalizeForMatch(raw: String?): String {
        return raw.orEmpty()
            .trim()
            .lowercase()
            .replace(Regex("\\s+"), " ")
    }

    fun normalizeFileNameKey(raw: String?): String {
        val clean = raw.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .lowercase()
        return clean
    }

    fun extractTrailingMediaStoreId(uriString: String?): Long? {
        val clean = uriString?.trim().orEmpty()
        if (!clean.startsWith("content://")) return null
        val tail = clean.substringAfterLast('/')
        return tail.toLongOrNull()?.takeIf { it > 0L }
    }

    fun likedKey(track: Track): String {
        return track.remoteTrackId?.trim()?.takeIf { it.isNotEmpty() }
            ?: track.id.removePrefix("online_").removePrefix("dl_").takeIf {
                track.id.startsWith("online_") || track.id.startsWith("dl_")
            }
            ?: track.id
    }

    fun isValidPlaylistName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.length in 1..60
    }

    fun parseLrc(syncedLyrics: String?): List<SyncedLyricLine> {
        if (syncedLyrics.isNullOrBlank()) return emptyList()
        val lineRegex = Regex("\\[(\\d{2}):(\\d{2})(?:\\.(\\d{1,3}))?](.*)")
        val result = mutableListOf<SyncedLyricLine>()
        for (rawLine in syncedLyrics.lines()) {
            val match = lineRegex.find(rawLine.trim()) ?: continue
            val minutes = match.groupValues[1].toLongOrNull() ?: continue
            val seconds = match.groupValues[2].toLongOrNull() ?: continue
            val fracRaw = match.groupValues[3]
            val millis = when (fracRaw.length) {
                0 -> 0L
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                else -> fracRaw.take(3).toLongOrNull() ?: 0L
            }
            val text = match.groupValues[4].trim()
            if (text.isNotEmpty()) {
                result += SyncedLyricLine(
                    timestampMs = (minutes * 60_000L) + (seconds * 1_000L) + millis,
                    text = text,
                )
            }
        }
        return result.sortedBy { it.timestampMs }
    }

    fun mergeLibraryTracks(
        scannedMediaStoreTracks: List<Track>,
        registeredDownloads: Map<String, DownloadMatchInfo>,
        registeredByUri: Map<String, DownloadMatchInfo>,
    ): List<Track> {
        val allRegistered = (registeredByUri.values + registeredDownloads.values)
            .distinctBy { it.remoteTrackId ?: it.mediaStoreUri }
        return mergeAndDeduplicateLibrary(
            scannedMediaStoreTracks = scannedMediaStoreTracks,
            registeredDownloads = allRegistered,
        )
    }

    /**
     * Strictly merges MediaStore scanned tracks with Room `downloaded_tracks`,
     * preventing duplicate entries (one with Room artwork and one without) by matching:
     * 1. mediaStoreId (explicit or extracted trailing numeric ID from content:// URI)
     * 2. exact contentUri / mediaStoreUri
     * 3. displayName / fileName (case-insensitive)
     * 4. normalized (artist + title) trackKey
     */
    fun mergeAndDeduplicateLibrary(
        scannedMediaStoreTracks: List<Track>,
        registeredDownloads: List<DownloadMatchInfo>,
    ): List<Track> {
        val byMediaStoreId = mutableMapOf<Long, DownloadMatchInfo>()
        val byUri = mutableMapOf<String, DownloadMatchInfo>()
        val byFileName = mutableMapOf<String, DownloadMatchInfo>()
        val byTrackKey = mutableMapOf<String, DownloadMatchInfo>()
        val byPathTitle = mutableMapOf<String, DownloadMatchInfo>()

        for (info in registeredDownloads) {
            val id = info.mediaStoreId ?: extractTrailingMediaStoreId(info.mediaStoreUri)
            if (id != null && id !in byMediaStoreId) byMediaStoreId[id] = info
            if (info.mediaStoreUri.isNotBlank() && info.mediaStoreUri !in byUri) {
                byUri[info.mediaStoreUri] = info
            }
            val fnKey = normalizeFileNameKey(info.fileName)
            if (fnKey.isNotEmpty() && fnKey !in byFileName) byFileName[fnKey] = info
            val tk = buildTrackKey(info.artist, info.title)
            if (tk != "::" && tk !in byTrackKey) byTrackKey[tk] = info
            if (info.relativePath.isNotBlank() && info.title.isNotBlank()) {
                val ptKey = "${info.relativePath.trimEnd('/', '\\')}/${info.title}".lowercase()
                if (ptKey !in byPathTitle) byPathTitle[ptKey] = info
            }
        }

        val matchedRemoteIds = mutableSetOf<String>()
        val merged = mutableListOf<Track>()

        for (scanned in scannedMediaStoreTracks) {
            val scannedId = scanned.mediaStoreId ?: extractTrailingMediaStoreId(scanned.contentUri)
            val scannedFileKey = normalizeFileNameKey(scanned.displayName)
            val scannedPathTitle = scanned.relativePath
                ?.trimEnd('/', '\\')
                ?.takeIf { it.isNotEmpty() }
                ?.let { "$it/${scanned.title}".lowercase() }
            val scannedTrackKey = buildTrackKey(scanned.artist, scanned.title)

            val match = (scannedId?.let { byMediaStoreId[it] })
                ?: byUri[scanned.contentUri]
                ?: scannedFileKey.takeIf { it.isNotEmpty() }?.let { byFileName[it] }
                ?: scannedPathTitle?.let { byPathTitle[it] }
                ?: byTrackKey[scannedTrackKey]

            if (match != null) {
                match.remoteTrackId?.let { matchedRemoteIds += it }
                val effectiveArtwork = match.artworkUrl?.takeIf { it.isNotBlank() } ?: scanned.artworkUrl
                merged += scanned.copy(
                    id = match.remoteTrackId?.let { "dl_$it" } ?: scanned.id,
                    title = match.title.ifBlank { scanned.title },
                    artist = match.artist.ifBlank { scanned.artist },
                    album = normalizeAlbumName(match.album.ifBlank { scanned.album }),
                    artworkUrl = effectiveArtwork,
                    sourceType = TrackSourceType.APP_DOWNLOAD,
                    qualityKbps = match.qualityKbps,
                    remoteTrackId = match.remoteTrackId,
                    addedAtUtcMs = match.downloadedAtUtcMs,
                    mediaStoreId = scannedId ?: match.mediaStoreId,
                    displayName = scanned.displayName ?: match.fileName.takeIf { it.isNotBlank() },
                )
            } else {
                val inferredAppDir = scanned.relativePath
                    ?.replace('\\', '/')
                    ?.contains("Music/Auralis", ignoreCase = true) == true
                merged += scanned.copy(
                    album = normalizeAlbumName(scanned.album),
                    sourceType = if (inferredAppDir) TrackSourceType.APP_DOWNLOAD else TrackSourceType.LOCAL_EXTERNAL,
                    mediaStoreId = scannedId,
                )
            }
        }

        // Only add Room records that did NOT match any scanned MediaStore track
        for (info in registeredDownloads) {
            val remoteId = info.remoteTrackId
            if (remoteId != null && remoteId in matchedRemoteIds) continue
            val fallbackId = info.mediaStoreId ?: extractTrailingMediaStoreId(info.mediaStoreUri)
            merged += Track(
                id = remoteId?.let { "dl_$it" } ?: "dl_${info.mediaStoreUri.hashCode()}",
                remoteTrackId = remoteId,
                title = info.title,
                artist = info.artist,
                album = normalizeAlbumName(info.album),
                durationMs = info.durationMs,
                artworkUrl = info.artworkUrl,
                contentUri = info.mediaStoreUri,
                sourceType = TrackSourceType.APP_DOWNLOAD,
                addedAtUtcMs = info.downloadedAtUtcMs,
                qualityKbps = info.qualityKbps,
                relativePath = info.relativePath,
                fileSizeBytes = info.fileSizeBytes,
                mimeType = info.mimeType,
                mediaStoreId = fallbackId,
                displayName = info.fileName.takeIf { it.isNotBlank() },
            )
        }

        // Final strict deduplication preferring items with artwork & APP_DOWNLOAD badge
        val prioritized = merged.sortedWith(
            compareByDescending<Track> { it.sourceType == TrackSourceType.APP_DOWNLOAD }
                .thenByDescending { !it.artworkUrl.isNullOrBlank() }
                .thenByDescending { it.addedAtUtcMs },
        )
        val seenIds = mutableSetOf<Long>()
        val seenUris = mutableSetOf<String>()
        val seenAppTrackKeys = mutableSetOf<String>()
        val seenFileNames = mutableSetOf<String>()
        val deduped = mutableListOf<Track>()

        for (track in prioritized) {
            val mId = track.mediaStoreId ?: extractTrailingMediaStoreId(track.contentUri)
            val fnKey = normalizeFileNameKey(track.displayName)
            val tk = buildTrackKey(track.artist, track.title)
            val isDuplicateId = mId != null && mId in seenIds
            val isDuplicateUri = track.contentUri.isNotBlank() && track.contentUri in seenUris
            val isDuplicateAppKey = track.sourceType == TrackSourceType.APP_DOWNLOAD && tk != "::" && tk in seenAppTrackKeys
            val isDuplicateFileName = fnKey.isNotEmpty() && fnKey in seenFileNames
            if (isDuplicateId || isDuplicateUri || isDuplicateAppKey || isDuplicateFileName) {
                continue
            }
            if (mId != null) seenIds += mId
            if (track.contentUri.isNotBlank()) seenUris += track.contentUri
            if (track.sourceType == TrackSourceType.APP_DOWNLOAD && tk != "::") seenAppTrackKeys += tk
            if (fnKey.isNotEmpty()) seenFileNames += fnKey
            deduped += track
        }

        return deduped.sortedByDescending { it.addedAtUtcMs }
    }
}

data class DownloadMatchInfo(
    val remoteTrackId: String?,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val mediaStoreUri: String,
    val relativePath: String,
    val qualityKbps: Int,
    val downloadedAtUtcMs: Long,
    val fileName: String = "",
    val mediaStoreId: Long? = null,
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val mimeType: String = "audio/mp4",
)
