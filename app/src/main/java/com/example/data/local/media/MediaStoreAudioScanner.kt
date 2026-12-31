package com.example.data.local.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scans device audio files stored under the public Music/ directory using MediaStore.
 */
class MediaStoreAudioScanner(private val context: Context) {

    fun requiredAudioPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            requiredAudioPermission(),
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun scanMusicDirectory(): Result<List<Track>> = withContext(Dispatchers.IO) {
        if (!hasAudioPermission()) {
            return@withContext Result.failure(
                SecurityException("Permiso de acceso a audio no concedido."),
            )
        }
        runCatching {
            val tracks = mutableListOf<Track>()
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }

            val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.RELATIVE_PATH
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Audio.Media.DATA
            }

            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                pathColumn,
            )

            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            val albumArtBaseUri = Uri.parse("content://media/external/audio/albumart")

            context.contentResolver.query(
                collection,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val displayNameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val titleIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateAddedIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val pathIdx = cursor.getColumnIndexOrThrow(pathColumn)

                while (cursor.moveToNext()) {
                    val rawPath = cursor.getString(pathIdx).orEmpty()
                    val normalizedPath = rawPath.replace('\\', '/')
                    val inMusicFolder = normalizedPath.contains("Music", ignoreCase = true)
                    if (!inMusicFolder) continue

                    val id = cursor.getLong(idIdx)
                    val displayName = if (displayNameIdx >= 0) {
                        cursor.getString(displayNameIdx)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val contentUri = ContentUris.withAppendedId(collection, id).toString()
                    val title = cursor.getString(titleIdx)?.takeIf { it.isNotBlank() } ?: "Sin título"
                    val rawArtist = cursor.getString(artistIdx).orEmpty()
                    val artist = if (rawArtist.isBlank() || rawArtist == "<unknown>") "Artista desconocido" else rawArtist
                    val rawAlbum = cursor.getString(albumIdx).orEmpty()
                    val album = if (rawAlbum.isBlank() || rawAlbum == "<unknown>") "Álbum desconocido" else rawAlbum
                    val albumId = cursor.getLong(albumIdIdx)
                    val durationMs = cursor.getLong(durationIdx).coerceAtLeast(0L)
                    val dateAddedSeconds = cursor.getLong(dateAddedIdx)
                    val sizeBytes = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    val mimeType = cursor.getString(mimeIdx) ?: "audio/mpeg"
                    val artworkUri = if (albumId > 0L) {
                        ContentUris.withAppendedId(albumArtBaseUri, albumId).toString()
                    } else {
                        null
                    }
                    val sourceType = if (normalizedPath.contains("Music/Auralis", ignoreCase = true)) {
                        TrackSourceType.APP_DOWNLOAD
                    } else {
                        TrackSourceType.LOCAL_EXTERNAL
                    }

                    tracks += Track(
                        id = "ms_$id",
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = durationMs,
                        artworkUrl = artworkUri,
                        contentUri = contentUri,
                        sourceType = sourceType,
                        addedAtUtcMs = if (dateAddedSeconds > 0L) dateAddedSeconds * 1000L else System.currentTimeMillis(),
                        relativePath = normalizedPath,
                        fileSizeBytes = sizeBytes,
                        mimeType = mimeType,
                        mediaStoreId = id,
                        displayName = displayName,
                    )
                }
            }
            tracks
        }
    }

    suspend fun deleteMediaUri(uriString: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.delete(uri, null, null) > 0
        }
    }
}
