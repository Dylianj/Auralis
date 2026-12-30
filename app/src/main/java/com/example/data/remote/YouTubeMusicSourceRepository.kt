package com.example.data.remote

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.domain.model.DownloadQuality
import com.example.domain.model.OnlineAlbum
import com.example.domain.model.OnlineAlbumDetail
import com.example.domain.model.StreamInfo
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.domain.repository.MusicSourceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal data class PlayerClientAttempt(
    val name: String,
    val shortLabel: String,
    val body: JSONObject,
    val userAgent: String,
    val includeWebCookies: Boolean,
    val headers: Map<String, String>,
)

/**
 * Sole online music source backed by YouTube Music InnerTube endpoints via OkHttp.
 *
 * Security & Reliability:
 * - Web cookies + SAPISIDHASH are sent ONLY to WEB_REMIX (/browse, /search, and last-resort WEB_REMIX /player).
 * - Mobile/VR/TV /player fallback clients NEVER receive web cookies.
 * - Sensitive headers (Cookie, Authorization, SAPISID, visitorData) are NEVER logged.
 */
class YouTubeMusicSourceRepository(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val preferencesRepository: UserPreferencesRepository,
) : MusicSourceRepository {

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var nextFeedContinuation: String? = null

    @Volatile
    private var feedRefreshCount: Int = 0

    private val seenFeedTrackIds = ConcurrentHashMap.newKeySet<String>()
    private val streamCache = ConcurrentHashMap<String, StreamInfo>()
    private val newPipeResolver = NewPipeAudioResolver(httpClient)

    override fun clearSessionCache() {
        cachedVisitorData = null
        nextFeedContinuation = null
        feedRefreshCount = 0
        seenFeedTrackIds.clear()
        streamCache.clear()
    }

    override suspend fun getTrending(limit: Int): Result<List<Track>> =
        fetchFeedInternal(limit = limit, useRefreshRotation = false)

    override suspend fun refreshFeed(limit: Int): Result<List<Track>> =
        fetchFeedInternal(limit = limit, useRefreshRotation = true)

    private suspend fun fetchFeedInternal(
        limit: Int,
        useRefreshRotation: Boolean,
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        try {
            val cookies = preferencesRepository.getDecryptedYouTubeCookies()
            val hasSession = !cookies.isNullOrBlank()
            val continuation = if (useRefreshRotation) nextFeedContinuation else null

            var responseJson: String? = null
            var tracks: List<Track> = emptyList()

            if (!continuation.isNullOrBlank()) {
                val contBody = buildWebRemixBody().apply {
                    put("continuation", continuation)
                }
                val encoded = URLEncoder.encode(continuation, StandardCharsets.UTF_8.name())
                val contJson = runCatching {
                    executeInnerTubePost(
                        endpoint = "browse",
                        querySuffix = "ctoken=$encoded&continuation=$encoded&type=next&prettyPrint=false",
                        bodyJson = contBody,
                        headers = buildWebRemixHeaders(cookies, cachedVisitorData),
                    )
                }.getOrNull()
                if (!contJson.isNullOrBlank()) {
                    InnerTubeParser.extractVisitorData(contJson)?.let { cachedVisitorData = it }
                    val contTracks = InnerTubeParser.parseBrowseFeed(contJson)
                    if (contTracks.isNotEmpty()) {
                        responseJson = contJson
                        tracks = contTracks
                    }
                }
            }

            if (tracks.isEmpty()) {
                val browseId = when {
                    hasSession -> "FEmusic_home"
                    useRefreshRotation && (feedRefreshCount % 2 == 1) -> "FEmusic_charts"
                    else -> "FEmusic_explore"
                }
                val bodyJson = buildWebRemixBody().apply { put("browseId", browseId) }
                val json = executeInnerTubePost(
                    endpoint = "browse",
                    querySuffix = "prettyPrint=false",
                    bodyJson = bodyJson,
                    headers = buildWebRemixHeaders(cookies, cachedVisitorData),
                )
                InnerTubeParser.extractVisitorData(json)?.let { cachedVisitorData = it }
                responseJson = json
                tracks = InnerTubeParser.parseBrowseFeed(json)

                if (tracks.isEmpty() && browseId != "FEmusic_charts") {
                    val chartsBody = buildWebRemixBody().apply { put("browseId", "FEmusic_charts") }
                    val chartsJson = executeInnerTubePost(
                        endpoint = "browse",
                        querySuffix = "prettyPrint=false",
                        bodyJson = chartsBody,
                        headers = buildWebRemixHeaders(cookies, cachedVisitorData),
                    )
                    InnerTubeParser.extractVisitorData(chartsJson)?.let { cachedVisitorData = it }
                    responseJson = chartsJson
                    tracks = InnerTubeParser.parseBrowseFeed(chartsJson)
                }
            }

            nextFeedContinuation = responseJson?.let { InnerTubeParser.extractContinuationToken(it) }

            val finalTracks = if (useRefreshRotation) {
                feedRefreshCount++
                InnerTubeParser.rotateFeedTracks(tracks, seenFeedTrackIds, feedRefreshCount)
            } else {
                tracks
            }.take(limit)

            seenFeedTrackIds.addAll(finalTracks.mapNotNull { it.remoteTrackId ?: it.id })
            Result.success(finalTracks)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            Result.failure(IOException("No se pudo conectar con YouTube Music: ${e.message ?: "error de red"}", e))
        } catch (e: Exception) {
            Result.failure(IOException("No se pudo procesar el feed de YouTube Music: ${e.message ?: "error de formato"}", e))
        }
    }

    override suspend fun search(query: String, limit: Int): Result<List<Track>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())
        try {
            val cookies = preferencesRepository.getDecryptedYouTubeCookies()
            val bodyJson = buildWebRemixBody().apply {
                put("query", clean)
                put("params", SEARCH_PARAMS_SONGS)
            }
            val json = executeInnerTubePost(
                endpoint = "search",
                querySuffix = "prettyPrint=false",
                bodyJson = bodyJson,
                headers = buildWebRemixHeaders(cookies, cachedVisitorData),
            )
            InnerTubeParser.extractVisitorData(json)?.let { cachedVisitorData = it }
            val parsed = InnerTubeParser.parseSearchTracks(json)
            val tracks = if (parsed.isNotEmpty()) {
                parsed
            } else {
                val generalBody = buildWebRemixBody().apply { put("query", clean) }
                val generalJson = executeInnerTubePost(
                    endpoint = "search",
                    querySuffix = "prettyPrint=false",
                    bodyJson = generalBody,
                    headers = buildWebRemixHeaders(cookies, cachedVisitorData),
                )
                InnerTubeParser.extractVisitorData(generalJson)?.let { cachedVisitorData = it }
                InnerTubeParser.parseSearchTracks(generalJson)
            }
            Result.success(tracks.take(limit))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            Result.failure(IOException("Error al buscar en YouTube Music: ${e.message ?: "sin conexión"}", e))
        } catch (e: Exception) {
            Result.failure(IOException("Respuesta inválida de YouTube Music al buscar: ${e.message ?: "error"}", e))
        }
    }

    override suspend fun searchAlbums(query: String, limit: Int): Result<List<OnlineAlbum>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())
        try {
            val cookies = preferencesRepository.getDecryptedYouTubeCookies()
            val bodyJson = buildWebRemixBody().apply {
                put("query", clean)
                put("params", SEARCH_PARAMS_ALBUMS)
            }
            val json = executeInnerTubePost(
                endpoint = "search",
                querySuffix = "prettyPrint=false",
                bodyJson = bodyJson,
                headers = buildWebRemixHeaders(cookies, cachedVisitorData),
            )
            InnerTubeParser.extractVisitorData(json)?.let { cachedVisitorData = it }
            val albums = InnerTubeParser.parseSearchAlbums(json)
            Result.success(albums.take(limit))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            Result.failure(IOException("Error al buscar álbumes en YouTube Music: ${e.message ?: "sin conexión"}", e))
        } catch (e: Exception) {
            Result.failure(IOException("No se pudieron interpretar los álbumes: ${e.message ?: "error"}", e))
        }
    }

    override suspend fun getAlbumTracks(albumId: String): Result<OnlineAlbumDetail> = withContext(Dispatchers.IO) {
        val cleanId = albumId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Identificador de álbum inválido."))
        }
        try {
            val cookies = preferencesRepository.getDecryptedYouTubeCookies()
            val bodyJson = buildWebRemixBody().apply { put("browseId", cleanId) }
            val json = executeInnerTubePost(
                endpoint = "browse",
                querySuffix = "prettyPrint=false",
                bodyJson = bodyJson,
                headers = buildWebRemixHeaders(cookies, cachedVisitorData),
            )
            InnerTubeParser.extractVisitorData(json)?.let { cachedVisitorData = it }
            val detail = InnerTubeParser.parseAlbumDetail(json, fallbackAlbumId = cleanId)
            if (detail.tracks.isEmpty()) {
                return@withContext Result.failure(IOException("El álbum no devolvió pistas reproducibles."))
            }
            Result.success(detail)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            Result.failure(IOException("No se pudo cargar el álbum: ${e.message ?: "error de red"}", e))
        } catch (e: Exception) {
            Result.failure(IOException("Error al leer las pistas del álbum: ${e.message ?: "error"}", e))
        }
    }

    override suspend fun getStreamInfo(
        trackId: String,
        preferredQuality: DownloadQuality,
    ): Result<StreamInfo> = withContext(Dispatchers.IO) {
        val videoId = trackId.removePrefix("online_").trim()
        if (videoId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Identificador de video inválido."))
        }
        val cacheKey = "${videoId}_${preferredQuality.id}"
        streamCache[cacheKey]?.let { return@withContext Result.success(it) }

        try {
            // 1. Primary: NewPipeExtractor (OkHttp-backed)
            val newPipeResult = newPipeResolver.resolveAudioStream(videoId, preferredQuality)
            newPipeResult.onSuccess { streamInfo ->
                streamCache[cacheKey] = streamInfo
                return@withContext Result.success(streamInfo)
            }
            val newPipeFailure = newPipeResult.exceptionOrNull()?.message?.let { compactReason(it) }

            // 2. Fallback: InnerTube /player client chain with fresh visitorData & diagnostics
            val visitorData = ensureFreshVisitorData()
            val cookies = preferencesRepository.getDecryptedYouTubeCookies()
            val attempts = buildPlayerFallbackAttempts(videoId, visitorData, cookies)

            val result = executePlayerFallbackChain(
                videoId = videoId,
                preferredQuality = preferredQuality,
                attempts = attempts,
                postCall = { attempt ->
                    executeInnerTubePost(
                        endpoint = "player",
                        querySuffix = "prettyPrint=false",
                        bodyJson = attempt.body,
                        headers = attempt.headers,
                    )
                },
                leadingDiagnostic = newPipeFailure?.let { "NP: $it" },
            )
            result.onSuccess { streamInfo -> streamCache[cacheKey] = streamInfo }
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(IOException("No se pudo extraer el audio de YouTube Music: ${e.message ?: "error"}", e))
        }
    }

    private suspend fun ensureFreshVisitorData(): String? {
        cachedVisitorData?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            val json = executeInnerTubePost(
                endpoint = "visitor_id",
                querySuffix = "prettyPrint=false",
                bodyJson = buildWebRemixBody(),
                headers = mapOf(
                    "User-Agent" to WEB_USER_AGENT,
                    "Origin" to YTM_ORIGIN,
                    "Referer" to "$YTM_ORIGIN/",
                    "X-YouTube-Client-Name" to "67",
                    "X-YouTube-Client-Version" to WEB_REMIX_VERSION,
                ),
            )
            InnerTubeParser.extractVisitorData(json)?.also { cachedVisitorData = it }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun downloadTrack(
        track: Track,
        quality: DownloadQuality,
        onProgress: suspend (progressPercent: Int) -> Unit,
    ): Result<Track> = withContext(Dispatchers.IO) {
        val remoteId = (track.remoteTrackId ?: track.id.removePrefix("online_")).trim()
        if (remoteId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("ID de pista inválido."))
        }

        val normalizedAlbum = TrackValidators.normalizeAlbumName(track.album)
        var attempt = 0
        var lastError: Throwable? = null

        while (attempt < 2) {
            attempt++
            if (attempt > 1) {
                streamCache.remove("${remoteId}_${quality.id}")
            }
            val streamInfo = getStreamInfo(remoteId, quality).getOrElse { error ->
                return@withContext Result.failure(error)
            }
            val safeTitle = TrackValidators.sanitizeFileName(track.title, "pista")
            val safeArtist = TrackValidators.sanitizeFileName(track.artist, "artista")
            val fileName = "${safeArtist} - ${safeTitle}_${quality.shortLabel}.${streamInfo.fileExtension}"
            val relativePath = "${Environment.DIRECTORY_MUSIC}/$DOWNLOAD_FOLDER_NAME/"

            var createdUri: Uri? = null
            var legacyFile: File? = null

            try {
                val requestBuilder = Request.Builder()
                    .url(streamInfo.streamUrl)
                    .header("Accept", "audio/*,*/*;q=0.8")
                if (streamInfo.userAgent.isNotBlank()) {
                    requestBuilder.header("User-Agent", streamInfo.userAgent)
                }
                streamInfo.headers.forEach { (key, value) ->
                    if (!key.equals("Content-Type", ignoreCase = true) &&
                        !key.equals("User-Agent", ignoreCase = true)
                    ) {
                        requestBuilder.header(key, value)
                    }
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    if ((response.code == 403 || response.code == 410) && attempt < 2) {
                        lastError = IOException("El enlace de audio expiró o fue rechazado (HTTP ${response.code}).")
                        return@use
                    }
                    if (!response.isSuccessful) {
                        throw IOException("El servidor devolvió HTTP ${response.code} al descargar.")
                    }
                    val body = response.body ?: throw IOException("Flujo de audio vacío.")
                    val totalBytes = body.contentLength()
                    val mimeType = body.contentType()?.toString()
                        ?.takeIf { it.startsWith("audio/") }
                        ?: streamInfo.mimeType

                    val outputStream: OutputStream
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                            put(MediaStore.Audio.Media.TITLE, track.title)
                            put(MediaStore.Audio.Media.ARTIST, track.artist)
                            put(MediaStore.Audio.Media.ALBUM, normalizedAlbum)
                            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
                            put(MediaStore.Audio.Media.IS_MUSIC, 1)
                            put(MediaStore.Audio.Media.IS_PENDING, 1)
                            if (track.durationMs > 0L) {
                                put(MediaStore.Audio.Media.DURATION, track.durationMs)
                            }
                        }
                        val uri = context.contentResolver.insert(
                            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                            values,
                        ) ?: throw IOException("No se pudo crear el archivo en Music/$DOWNLOAD_FOLDER_NAME/.")
                        createdUri = uri
                        outputStream = context.contentResolver.openOutputStream(uri)
                            ?: throw IOException("No se pudo abrir el destino en MediaStore.")
                    } else {
                        @Suppress("DEPRECATION")
                        val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                        val targetDir = File(musicDir, DOWNLOAD_FOLDER_NAME)
                        if (!targetDir.exists() && !targetDir.mkdirs()) {
                            throw IOException("No se pudo crear la carpeta Music/$DOWNLOAD_FOLDER_NAME.")
                        }
                        val file = File(targetDir, fileName)
                        legacyFile = file
                        outputStream = FileOutputStream(file)
                    }

                    var bytesReadTotal = 0L
                    var lastReportedProgress = -1
                    outputStream.use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                                bytesReadTotal += read
                                if (totalBytes > 0L) {
                                    val percent = ((bytesReadTotal * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                    if (percent != lastReportedProgress && (percent - lastReportedProgress >= 2 || percent == 99)) {
                                        lastReportedProgress = percent
                                        onProgress(percent)
                                    }
                                }
                            }
                            out.flush()
                        }
                    }

                    val finalUriString = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val uri = requireNotNull(createdUri)
                        context.contentResolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                            null,
                            null,
                        )
                        uri.toString()
                    } else {
                        val file = requireNotNull(legacyFile)
                        val values = ContentValues().apply {
                            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                            put(MediaStore.Audio.Media.TITLE, track.title)
                            put(MediaStore.Audio.Media.ARTIST, track.artist)
                            put(MediaStore.Audio.Media.ALBUM, normalizedAlbum)
                            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                            put(MediaStore.Audio.Media.IS_MUSIC, 1)
                            put(MediaStore.Audio.Media.SIZE, bytesReadTotal)
                            @Suppress("DEPRECATION")
                            put(MediaStore.Audio.Media.DATA, file.absolutePath)
                        }
                        val inserted = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                        inserted?.toString() ?: Uri.fromFile(file).toString()
                    }

                    onProgress(100)
                    return@withContext Result.success(
                        track.copy(
                            id = "dl_$remoteId",
                            remoteTrackId = remoteId,
                            album = normalizedAlbum,
                            contentUri = finalUriString,
                            sourceType = TrackSourceType.APP_DOWNLOAD,
                            qualityKbps = quality.bitrateKbps,
                            relativePath = relativePath,
                            fileSizeBytes = bytesReadTotal,
                            mimeType = mimeType,
                            addedAtUtcMs = System.currentTimeMillis(),
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                cleanupPartial(createdUri, legacyFile)
                throw ce
            } catch (e: Exception) {
                cleanupPartial(createdUri, legacyFile)
                lastError = e
                break
            }
        }
        Result.failure(lastError ?: IOException("No se pudo descargar la canción de YouTube Music."))
    }

    private fun executeInnerTubePost(
        endpoint: String,
        querySuffix: String,
        bodyJson: JSONObject,
        headers: Map<String, String>,
    ): String {
        val url = "$BASE_URL/$endpoint?$querySuffix"
        val requestBody = bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder()
            .url(url)
            .post(requestBody)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
        headers.forEach { (key, value) ->
            if (value.isNotBlank()) builder.header(key, value)
        }

        httpClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("InnerTube devolvió HTTP ${response.code} en $endpoint.")
            }
            return response.body?.string().orEmpty()
        }
    }

    private fun buildWebRemixHeaders(cookies: String?, visitorData: String?): Map<String, String> {
        val headers = mutableMapOf(
            "User-Agent" to WEB_USER_AGENT,
            "Origin" to YTM_ORIGIN,
            "Referer" to "$YTM_ORIGIN/",
            "X-Origin" to YTM_ORIGIN,
            "X-YouTube-Client-Name" to "67",
            "X-YouTube-Client-Version" to WEB_REMIX_VERSION,
        )
        if (!visitorData.isNullOrBlank()) {
            headers["X-Goog-Visitor-Id"] = visitorData
        }
        if (!cookies.isNullOrBlank()) {
            headers["Cookie"] = cookies
            headers["X-Goog-AuthUser"] = "0"
            InnerTubeParser.extractSapisid(cookies)?.let { sapisid ->
                headers["Authorization"] = InnerTubeParser.buildSapisidHash(sapisid, YTM_ORIGIN)
            }
        }
        return headers
    }

    private fun buildWebRemixBody(): JSONObject {
        val locale = Locale.getDefault()
        return JSONObject().put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", WEB_REMIX_VERSION)
                    .put("hl", locale.language.ifBlank { "es" })
                    .put("gl", locale.country.ifBlank { "US" }),
            ),
        )
    }

    private fun cleanupPartial(uri: Uri?, file: File?) {
        if (uri != null) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
        if (file != null && file.exists()) {
            runCatching { file.delete() }
        }
    }

    companion object {
        const val DOWNLOAD_FOLDER_NAME = "Auralis"
        private const val YTM_ORIGIN = "https://music.youtube.com"
        private const val BASE_URL = "$YTM_ORIGIN/youtubei/v1"
        private const val WEB_REMIX_VERSION = "1.20250401.01.00"
        private const val SEARCH_PARAMS_SONGS = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D"
        private const val SEARCH_PARAMS_ALBUMS = "EgWKAQIYAWoKEAMQBBAJEAoQBQ%3D%3D"

        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val ANDROID_VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        const val TVHTML5_USER_AGENT =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        const val IOS_USER_AGENT =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        const val ANDROID_MUSIC_USER_AGENT =
            "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14; en_US; Pixel 8 Build/AP2A.240905.003; Cronet/129.0.6668.50) gzip"

        const val DEFAULT_SIGNATURE_TIMESTAMP = 20073
        private const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun generateCpn(random: java.util.Random = java.util.Random()): String {
            return buildString(16) {
                repeat(16) {
                    append(CPN_ALPHABET[random.nextInt(CPN_ALPHABET.length)])
                }
            }
        }

        private fun buildPlaybackContext(signatureTimestamp: Int = DEFAULT_SIGNATURE_TIMESTAMP): JSONObject {
            return JSONObject().put(
                "contentPlaybackContext",
                JSONObject()
                    .put("signatureTimestamp", signatureTimestamp)
                    .put("html5Preference", "HTML5_PREF_WANTS"),
            )
        }

        internal fun compactReason(raw: String): String {
            val clean = raw.replace(Regex("\\s+"), " ").trim()
            return if (clean.length <= 48) clean else clean.take(45) + "…"
        }

        /**
         * Builds the ordered /player fallback chain:
         * 1. ANDROID_VR 1.60.19 (no cookies, fresh visitorData, cpn, signatureTimestamp)
         * 2. TVHTML5_SIMPLY_EMBEDDED_PLAYER 2.0 (no cookies, thirdParty embedUrl, fresh visitorData)
         * 3. IOS 20.10.4 (no cookies, fresh visitorData)
         * 4. ANDROID_MUSIC 7.29.52 (no cookies, fresh visitorData)
         * 5. WEB_REMIX authenticated (ONLY when session cookies exist)
         */
        internal fun buildPlayerFallbackAttempts(
            videoId: String,
            visitorData: String?,
            cookies: String?,
            locale: Locale = Locale.getDefault(),
            signatureTimestamp: Int = DEFAULT_SIGNATURE_TIMESTAMP,
        ): List<PlayerClientAttempt> {
            val hl = locale.language.ifBlank { "es" }
            val gl = locale.country.ifBlank { "US" }
            val list = mutableListOf<PlayerClientAttempt>()

            // 1. ANDROID_VR 1.60.19 (NO cookies)
            val vrHeaders = mutableMapOf(
                "User-Agent" to ANDROID_VR_USER_AGENT,
                "X-YouTube-Client-Name" to "28",
                "X-YouTube-Client-Version" to "1.60.19",
            )
            if (!visitorData.isNullOrBlank()) vrHeaders["X-Goog-Visitor-Id"] = visitorData
            val vrClient = JSONObject()
                .put("clientName", "ANDROID_VR")
                .put("clientVersion", "1.60.19")
                .put("deviceMake", "Oculus")
                .put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32)
                .put("osName", "Android")
                .put("osVersion", "12L")
                .put("hl", hl)
                .put("gl", gl)
            if (!visitorData.isNullOrBlank()) vrClient.put("visitorData", visitorData)
            list += PlayerClientAttempt(
                name = "ANDROID_VR",
                shortLabel = "VR",
                body = JSONObject()
                    .put("videoId", videoId)
                    .put("cpn", generateCpn())
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                    .put("playbackContext", buildPlaybackContext(signatureTimestamp))
                    .put("context", JSONObject().put("client", vrClient)),
                userAgent = ANDROID_VR_USER_AGENT,
                includeWebCookies = false,
                headers = vrHeaders,
            )

            // 2. TVHTML5_SIMPLY_EMBEDDED_PLAYER 2.0 (NO cookies)
            val tvHeaders = mutableMapOf(
                "User-Agent" to TVHTML5_USER_AGENT,
                "X-YouTube-Client-Name" to "85",
                "X-YouTube-Client-Version" to "2.0",
            )
            if (!visitorData.isNullOrBlank()) tvHeaders["X-Goog-Visitor-Id"] = visitorData
            val tvClient = JSONObject()
                .put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")
                .put("clientVersion", "2.0")
                .put("hl", hl)
                .put("gl", gl)
            if (!visitorData.isNullOrBlank()) tvClient.put("visitorData", visitorData)
            val tvContext = JSONObject()
                .put("client", tvClient)
                .put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
            list += PlayerClientAttempt(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                shortLabel = "TV",
                body = JSONObject()
                    .put("videoId", videoId)
                    .put("cpn", generateCpn())
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                    .put("playbackContext", buildPlaybackContext(signatureTimestamp))
                    .put("context", tvContext),
                userAgent = TVHTML5_USER_AGENT,
                includeWebCookies = false,
                headers = tvHeaders,
            )

            // 3. IOS 20.10.4 (NO cookies)
            val iosHeaders = mutableMapOf(
                "User-Agent" to IOS_USER_AGENT,
                "X-YouTube-Client-Name" to "5",
                "X-YouTube-Client-Version" to "20.10.4",
            )
            if (!visitorData.isNullOrBlank()) iosHeaders["X-Goog-Visitor-Id"] = visitorData
            val iosClient = JSONObject()
                .put("clientName", "IOS")
                .put("clientVersion", "20.10.4")
                .put("deviceMake", "Apple")
                .put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone")
                .put("osVersion", "18.3.2.22D82")
                .put("hl", hl)
                .put("gl", gl)
            if (!visitorData.isNullOrBlank()) iosClient.put("visitorData", visitorData)
            list += PlayerClientAttempt(
                name = "IOS",
                shortLabel = "IOS",
                body = JSONObject()
                    .put("videoId", videoId)
                    .put("cpn", generateCpn())
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                    .put("playbackContext", buildPlaybackContext(signatureTimestamp))
                    .put("context", JSONObject().put("client", iosClient)),
                userAgent = IOS_USER_AGENT,
                includeWebCookies = false,
                headers = iosHeaders,
            )

            // 4. ANDROID_MUSIC 7.29.52 (NO cookies)
            val musicHeaders = mutableMapOf(
                "User-Agent" to ANDROID_MUSIC_USER_AGENT,
                "X-YouTube-Client-Name" to "21",
                "X-YouTube-Client-Version" to "7.29.52",
            )
            if (!visitorData.isNullOrBlank()) musicHeaders["X-Goog-Visitor-Id"] = visitorData
            val musicClient = JSONObject()
                .put("clientName", "ANDROID_MUSIC")
                .put("clientVersion", "7.29.52")
                .put("androidSdkVersion", 34)
                .put("osName", "Android")
                .put("osVersion", "14")
                .put("hl", hl)
                .put("gl", gl)
            if (!visitorData.isNullOrBlank()) musicClient.put("visitorData", visitorData)
            list += PlayerClientAttempt(
                name = "ANDROID_MUSIC",
                shortLabel = "MUSIC",
                body = JSONObject()
                    .put("videoId", videoId)
                    .put("cpn", generateCpn())
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                    .put("playbackContext", buildPlaybackContext(signatureTimestamp))
                    .put("context", JSONObject().put("client", musicClient)),
                userAgent = ANDROID_MUSIC_USER_AGENT,
                includeWebCookies = false,
                headers = musicHeaders,
            )

            // 5. WEB_REMIX authenticated (ONLY when session cookies exist)
            if (!cookies.isNullOrBlank()) {
                val webHeaders = mutableMapOf(
                    "User-Agent" to WEB_USER_AGENT,
                    "Origin" to YTM_ORIGIN,
                    "Referer" to "$YTM_ORIGIN/",
                    "X-Origin" to YTM_ORIGIN,
                    "X-YouTube-Client-Name" to "67",
                    "X-YouTube-Client-Version" to WEB_REMIX_VERSION,
                    "Cookie" to cookies,
                    "X-Goog-AuthUser" to "0",
                )
                if (!visitorData.isNullOrBlank()) webHeaders["X-Goog-Visitor-Id"] = visitorData
                InnerTubeParser.extractSapisid(cookies)?.let { sapisid ->
                    webHeaders["Authorization"] = InnerTubeParser.buildSapisidHash(sapisid, YTM_ORIGIN)
                }
                val webClient = JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", WEB_REMIX_VERSION)
                    .put("hl", hl)
                    .put("gl", gl)
                if (!visitorData.isNullOrBlank()) webClient.put("visitorData", visitorData)
                list += PlayerClientAttempt(
                    name = "WEB_REMIX",
                    shortLabel = "WEB",
                    body = JSONObject()
                        .put("videoId", videoId)
                        .put("cpn", generateCpn())
                        .put("contentCheckOk", true)
                        .put("racyCheckOk", true)
                        .put("playbackContext", buildPlaybackContext(signatureTimestamp))
                        .put("context", JSONObject().put("client", webClient)),
                    userAgent = WEB_USER_AGENT,
                    includeWebCookies = true,
                    headers = webHeaders,
                )
            }

            return list
        }

        internal fun executePlayerFallbackChain(
            videoId: String,
            preferredQuality: DownloadQuality,
            attempts: List<PlayerClientAttempt>,
            postCall: (PlayerClientAttempt) -> String,
            leadingDiagnostic: String? = null,
        ): Result<StreamInfo> {
            val diagnostics = mutableListOf<String>()
            if (!leadingDiagnostic.isNullOrBlank()) {
                diagnostics += leadingDiagnostic
            }
            for (attempt in attempts) {
                try {
                    val json = postCall(attempt)
                    val playabilityError = InnerTubeParser.extractPlayabilityError(json)
                    if (playabilityError != null) {
                        diagnostics += "${attempt.shortLabel}: ${compactReason(playabilityError)}"
                        continue
                    }
                    val playbackHeaders = if (attempt.includeWebCookies) {
                        attempt.headers.filterKeys {
                            it.equals("Origin", ignoreCase = true) ||
                                it.equals("Referer", ignoreCase = true) ||
                                it.equals("Cookie", ignoreCase = true)
                        }
                    } else {
                        emptyMap()
                    }
                    val stream = InnerTubeParser.parsePlayerStream(
                        jsonString = json,
                        videoId = videoId,
                        preferredQuality = preferredQuality,
                        userAgent = attempt.userAgent,
                        headers = playbackHeaders,
                    )
                    if (stream != null) {
                        return Result.success(stream)
                    }
                    diagnostics += "${attempt.shortLabel}: SIN_URL_DIRECTA"
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: IOException) {
                    diagnostics += "${attempt.shortLabel}: ${compactReason(e.message ?: "error_red")}"
                }
            }
            val summary = if (diagnostics.isNotEmpty()) {
                diagnostics.joinToString(" | ")
            } else {
                "YouTube Music no devolvió un flujo de audio reproducible."
            }
            return Result.failure(IOException(summary))
        }
    }
}
