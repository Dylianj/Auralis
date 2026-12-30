package com.example.data.remote

import com.example.data.local.db.AuralisDao
import com.example.data.local.db.LyricsCacheEntity
import com.example.domain.model.LyricsData
import com.example.domain.model.Track
import com.example.domain.model.TrackValidators
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Fetches real plain and synced lyrics from LRCLIB (HTTPS, no API key) and caches them in Room.
 */
class LrclibLyricsRepository(
    private val dao: AuralisDao,
    private val httpClient: OkHttpClient,
) {
    suspend fun getLyrics(track: Track): Result<LyricsData?> = withContext(Dispatchers.IO) {
        val trackKey = TrackValidators.buildTrackKey(track.artist, track.title)
        val cached = dao.getCachedLyrics(trackKey)
        if (cached != null) {
            return@withContext Result.success(
                LyricsData(
                    trackKey = cached.trackKey,
                    title = cached.title,
                    artist = cached.artist,
                    plainLyrics = cached.plainLyrics,
                    syncedLyrics = cached.syncedLyrics,
                    fetchedAtUtcMs = cached.fetchedAtUtcMs,
                ),
            )
        }

        try {
            val encodedTrack = URLEncoder.encode(track.title.trim(), StandardCharsets.UTF_8.name())
            val encodedArtist = URLEncoder.encode(track.artist.trim(), StandardCharsets.UTF_8.name())
            val durationSec = (track.durationMs / 1000L).takeIf { it > 0L }
            val getUrl = buildString {
                append("https://lrclib.net/api/get?track_name=")
                append(encodedTrack)
                append("&artist_name=")
                append(encodedArtist)
                if (durationSec != null) {
                    append("&duration=")
                    append(durationSec)
                }
            }

            val exactResult = requestSingleLyrics(getUrl)
            val resolvedJson = exactResult ?: requestSearchLyrics(
                "https://lrclib.net/api/search?track_name=$encodedTrack&artist_name=$encodedArtist",
            )

            if (resolvedJson == null) {
                return@withContext Result.success(null)
            }

            val plain = resolvedJson.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
            val synced = resolvedJson.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
            if (plain.isBlank() && synced.isNullOrBlank()) {
                return@withContext Result.success(null)
            }

            val now = System.currentTimeMillis()
            val entity = LyricsCacheEntity(
                trackKey = trackKey,
                title = track.title,
                artist = track.artist,
                plainLyrics = plain,
                syncedLyrics = synced,
                fetchedAtUtcMs = now,
            )
            dao.upsertLyrics(entity)

            Result.success(
                LyricsData(
                    trackKey = trackKey,
                    title = track.title,
                    artist = track.artist,
                    plainLyrics = plain,
                    syncedLyrics = synced,
                    fetchedAtUtcMs = now,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun requestSingleLyrics(url: String): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AuralisMusicPlayer/1.0")
            .header("Accept", "application/json")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            return if (body.isNotBlank()) JSONObject(body) else null
        }
    }

    private fun requestSearchLyrics(url: String): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AuralisMusicPlayer/1.0")
            .header("Accept", "application/json")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            val arr = JSONArray(body)
            return if (arr.length() > 0) arr.optJSONObject(0) else null
        }
    }
}
