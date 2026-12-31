package com.example.data.remote

import com.example.domain.model.AudioStreamCandidate
import com.example.domain.model.DownloadQuality
import com.example.domain.model.OnlineAlbum
import com.example.domain.model.OnlineAlbumDetail
import com.example.domain.model.StreamInfo
import com.example.domain.model.StreamQualitySelector
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.domain.model.resolveAudioMimeAndExtension
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Pure Kotlin parser for YouTube Music InnerTube JSON responses.
 * Kept isolated from Android/OkHttp so it can be unit-tested deterministically without network access.
 */
object InnerTubeParser {

    private val durationRegex = Regex("^(\\d+):(\\d{2})(?::(\\d{2}))?$")
    private val thumbSizeRegex = Regex("=w\\d+-h\\d+[^&?]*")

    fun extractVisitorData(jsonString: String): String? {
        if (jsonString.isBlank()) return null
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
        return root.optJSONObject("responseContext")
            ?.optString("visitorData")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun extractContinuationToken(jsonString: String): String? {
        if (jsonString.isBlank()) return null
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
        return findContinuationToken(root)
    }

    private fun findContinuationToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("nextContinuationData")
                    ?.optString("continuation")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { return it }

                node.optJSONObject("reloadContinuationData")
                    ?.optString("continuation")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { return it }

                node.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { return it }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findContinuationToken(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findContinuationToken(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    /**
     * Returns null when playabilityStatus is OK (or absent); otherwise returns an error description.
     */
    fun extractPlayabilityError(jsonString: String): String? {
        val root = runCatching { JSONObject(jsonString) }.getOrNull()
            ?: return "Respuesta JSON inválida de /player."
        val playability = root.optJSONObject("playabilityStatus") ?: return null
        val status = playability.optString("status").trim()
        if (status.isEmpty() || status.equals("OK", ignoreCase = true)) {
            return null
        }
        val reason = playability.optString("reason").trim()
        return if (reason.isNotEmpty()) reason else "Estado no reproducible: $status"
    }

    fun rotateFeedTracks(
        newTracks: List<Track>,
        previousIds: Set<String>,
        refreshCount: Int,
    ): List<Track> {
        if (newTracks.isEmpty()) return emptyList()
        val unique = newTracks.distinctBy { it.remoteTrackId ?: it.id }
        val unseen = unique.filter { (it.remoteTrackId ?: it.id) !in previousIds }
        if (unseen.isNotEmpty()) {
            val seen = unique.filter { (it.remoteTrackId ?: it.id) in previousIds }
            return unseen + seen
        }
        if (unique.size <= 1) return unique
        val shift = ((refreshCount.coerceAtLeast(1) * 5) % unique.size).let {
            if (it == 0) 1 else it
        }
        return unique.drop(shift) + unique.take(shift)
    }

    fun parseSearchSuggestions(jsonString: String, limit: Int = 8): List<String> {
        if (jsonString.isBlank()) return emptyList()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return emptyList()
        val items = mutableListOf<JSONObject>()
        collectRenderers(root, "searchSuggestionRenderer", items)
        val historyItems = mutableListOf<JSONObject>()
        collectRenderers(root, "historySuggestionRenderer", historyItems)

        val results = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        fun extractFrom(renderers: List<JSONObject>) {
            for (renderer in renderers) {
                val queryText = renderer.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("searchEndpoint")
                    ?.optString("query")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: readRunsText(renderer.optJSONObject("suggestion")).trim().takeIf { it.isNotEmpty() }
                    ?: continue
                val key = queryText.lowercase()
                if (seen.add(key)) {
                    results += queryText
                    if (results.size >= limit) return
                }
            }
        }

        extractFrom(items)
        if (results.size < limit) extractFrom(historyItems)
        return results
    }

    fun parseSearchTracks(jsonString: String): List<Track> {
        val root = JSONObject(jsonString)
        val items = mutableListOf<JSONObject>()
        collectRenderers(root, "musicResponsiveListItemRenderer", items)
        val result = mutableListOf<Track>()
        val seenIds = mutableSetOf<String>()

        for (item in items) {
            val track = parseResponsiveTrackItem(item, fallbackAlbum = null, fallbackAlbumId = null, fallbackArt = null)
                ?: continue
            val key = track.remoteTrackId ?: track.id
            if (seenIds.add(key)) {
                result += track
            }
        }
        return result
    }

    fun parseSearchAlbums(jsonString: String): List<OnlineAlbum> {
        val root = JSONObject(jsonString)
        val responsive = mutableListOf<JSONObject>()
        collectRenderers(root, "musicResponsiveListItemRenderer", responsive)
        val twoRow = mutableListOf<JSONObject>()
        collectRenderers(root, "musicTwoRowItemRenderer", twoRow)

        val result = mutableListOf<OnlineAlbum>()
        val seenIds = mutableSetOf<String>()

        for (item in responsive) {
            val navBrowseId = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                .orEmpty()
            if (!navBrowseId.startsWith("MPREb_")) continue
            if (!seenIds.add(navBrowseId)) continue

            val title = readFlexColumnText(item, 0).ifBlank { continue }
            val metaRuns = readFlexColumnRuns(item, 1)
            val artist = metaRuns.firstOrNull { it.looksLikeArtist() } ?: metaRuns.getOrNull(2).orEmpty().ifBlank {
                metaRuns.firstOrNull().orEmpty().ifBlank { "Artista desconocido" }
            }
            val year = metaRuns.firstOrNull { it.matches(Regex("\\d{4}")) }
            val art = upscaleArtworkUrl(extractBestThumbnailUrl(item))

            result += OnlineAlbum(
                id = navBrowseId,
                title = title,
                artist = artist,
                year = year,
                artworkUrl = art,
            )
        }

        for (item in twoRow) {
            val navBrowseId = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                .orEmpty()
            if (!navBrowseId.startsWith("MPREb_")) continue
            if (!seenIds.add(navBrowseId)) continue

            val title = readRunsText(item.optJSONObject("title")).ifBlank { continue }
            val subRuns = readRunsList(item.optJSONObject("subtitle"))
            val artist = subRuns.firstOrNull { it.looksLikeArtist() } ?: "Artista desconocido"
            val year = subRuns.firstOrNull { it.matches(Regex("\\d{4}")) }
            val art = upscaleArtworkUrl(extractBestThumbnailUrl(item))

            result += OnlineAlbum(
                id = navBrowseId,
                title = title,
                artist = artist,
                year = year,
                artworkUrl = art,
            )
        }
        return result
    }

    fun parseBrowseFeed(jsonString: String): List<Track> {
        val root = JSONObject(jsonString)
        val result = mutableListOf<Track>()
        val seenIds = mutableSetOf<String>()

        val responsiveItems = mutableListOf<JSONObject>()
        collectRenderers(root, "musicResponsiveListItemRenderer", responsiveItems)
        for (item in responsiveItems) {
            val track = parseResponsiveTrackItem(item, null, null, null) ?: continue
            val key = track.remoteTrackId ?: track.id
            if (seenIds.add(key)) result += track
        }

        val twoRowItems = mutableListOf<JSONObject>()
        collectRenderers(root, "musicTwoRowItemRenderer", twoRowItems)
        for (item in twoRowItems) {
            val videoId = extractTwoRowVideoId(item) ?: continue
            if (!seenIds.add(videoId)) continue

            val title = readRunsText(item.optJSONObject("title")).ifBlank { "Sin título" }
            val subRuns = readRunsList(item.optJSONObject("subtitle"))
            val artist = subRuns.firstOrNull { it.looksLikeArtist() } ?: "YouTube Music"
            val art = upscaleArtworkUrl(extractBestThumbnailUrl(item))

            result += Track(
                id = "online_$videoId",
                remoteTrackId = videoId,
                title = title,
                artist = artist,
                album = TrackValidators.DEFAULT_SINGLES_ALBUM,
                durationMs = 0L,
                artworkUrl = art,
                contentUri = "",
                sourceType = TrackSourceType.ONLINE,
            )
        }
        return result
    }

    private fun extractTwoRowVideoId(item: JSONObject): String? {
        item.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        val overlayContainers = listOfNotNull(
            item.optJSONObject("thumbnailOverlay"),
            item.optJSONObject("overlay"),
        )
        for (container in overlayContainers) {
            container.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        return null
    }

    fun parseAlbumDetail(jsonString: String, fallbackAlbumId: String): OnlineAlbumDetail {
        val root = JSONObject(jsonString)
        val header = root.optJSONObject("header")?.let { h ->
            h.optJSONObject("musicResponsiveHeaderRenderer")
                ?: h.optJSONObject("musicDetailHeaderRenderer")
        } ?: findFirstRenderer(root, "musicResponsiveHeaderRenderer")
            ?: findFirstRenderer(root, "musicDetailHeaderRenderer")

        val albumTitle = readRunsText(header?.optJSONObject("title"))
            .ifBlank { TrackValidators.DEFAULT_SINGLES_ALBUM }

        val straplineRuns = readRunsList(header?.optJSONObject("straplineTextOne"))
        val subtitleRuns = readRunsList(header?.optJSONObject("subtitle"))
        val albumArtist = straplineRuns.firstOrNull { it.looksLikeArtist() }
            ?: subtitleRuns.firstOrNull { it.looksLikeArtist() }
            ?: "Artista desconocido"
        val year = subtitleRuns.firstOrNull { it.matches(Regex("\\d{4}")) }
        val albumArtwork = upscaleArtworkUrl(extractBestThumbnailUrl(header))

        val items = mutableListOf<JSONObject>()
        collectRenderers(root, "musicResponsiveListItemRenderer", items)
        val tracks = mutableListOf<Track>()
        val seenIds = mutableSetOf<String>()

        for (item in items) {
            val track = parseResponsiveTrackItem(
                item = item,
                fallbackAlbum = albumTitle,
                fallbackAlbumId = fallbackAlbumId,
                fallbackArt = albumArtwork,
            ) ?: continue
            val key = track.remoteTrackId ?: track.id
            if (seenIds.add(key)) {
                tracks += track.copy(
                    artist = if (track.artist == "Artista desconocido") albumArtist else track.artist,
                )
            }
        }

        val album = OnlineAlbum(
            id = fallbackAlbumId,
            title = albumTitle,
            artist = albumArtist,
            year = year,
            artworkUrl = albumArtwork ?: tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
            trackCount = tracks.size,
        )
        return OnlineAlbumDetail(album = album, tracks = tracks)
    }

    fun parsePlayerStream(
        jsonString: String,
        videoId: String,
        preferredQuality: DownloadQuality,
        userAgent: String = "",
        headers: Map<String, String> = emptyMap(),
    ): StreamInfo? {
        if (extractPlayabilityError(jsonString) != null) return null
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
        val streamingData = root.optJSONObject("streamingData") ?: return null

        data class Candidate(
            val url: String,
            val mimeType: String,
            val bitrateBps: Int,
            val isM4a: Boolean,
            val isOpus: Boolean,
            val isAudioOnly: Boolean,
        )

        val candidates = mutableListOf<Candidate>()
        fun collectFormats(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url").takeIf { it.startsWith("https://") } ?: continue
                val rawMime = obj.optString("mimeType").lowercase()
                val mimeBase = rawMime.substringBefore(";").trim().ifBlank { "audio/mp4" }
                val isAudioOnly = rawMime.startsWith("audio/")
                val isM4a = mimeBase.contains("mp4") || rawMime.contains("mp4a")
                val isOpus = rawMime.contains("opus") || mimeBase.contains("webm")
                val bitrate = obj.optInt("averageBitrate", obj.optInt("bitrate", 0))
                candidates += Candidate(
                    url = url,
                    mimeType = mimeBase,
                    bitrateBps = bitrate,
                    isM4a = isM4a,
                    isOpus = isOpus,
                    isAudioOnly = isAudioOnly,
                )
            }
        }

        collectFormats(streamingData.optJSONArray("adaptiveFormats"))
        val audioOnly = candidates.filter { it.isAudioOnly }
        val pool = if (audioOnly.isNotEmpty()) {
            audioOnly
        } else {
            collectFormats(streamingData.optJSONArray("formats"))
            candidates
        }
        if (pool.isEmpty()) return null

        val selectorCandidates = pool.map { c ->
            AudioStreamCandidate(
                payload = c,
                bitrateKbps = (c.bitrateBps / 1000).coerceAtLeast(0),
                isM4a = c.isM4a,
                isOpusOrWebm = c.isOpus,
            )
        }
        val chosen = StreamQualitySelector.selectBest(selectorCandidates, preferredQuality) ?: return null
        val fallbackExt = when {
            chosen.isOpus -> "webm"
            chosen.isM4a -> "m4a"
            chosen.mimeType.contains("mpeg") -> "mp3"
            else -> "m4a"
        }
        val (normalizedMime, ext) = resolveAudioMimeAndExtension(chosen.mimeType, fallbackExt)

        return StreamInfo(
            trackId = videoId,
            streamUrl = chosen.url,
            mimeType = normalizedMime,
            bitrateKbps = if (chosen.bitrateBps > 0) (chosen.bitrateBps / 1000) else preferredQuality.bitrateKbps,
            fileExtension = ext,
            userAgent = userAgent,
            headers = headers,
        )
    }

    fun parseDurationTextToMs(raw: String): Long {
        val match = durationRegex.matchEntire(raw.trim()) ?: return 0L
        val first = match.groupValues[1].toLongOrNull() ?: return 0L
        val second = match.groupValues[2].toLongOrNull() ?: return 0L
        val thirdStr = match.groupValues[3]
        val totalSeconds = if (thirdStr.isNotEmpty()) {
            val third = thirdStr.toLongOrNull() ?: 0L
            (first * 3600L) + (second * 60L) + third
        } else {
            (first * 60L) + second
        }
        return totalSeconds * 1000L
    }

    fun upscaleArtworkUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val httpsUrl = when {
            url.startsWith("https://") -> url
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") -> "https://" + url.removePrefix("http://")
            else -> return null
        }
        return if (httpsUrl.contains("googleusercontent.com") || httpsUrl.contains("ggpht.com")) {
            httpsUrl.replace(thumbSizeRegex, "=w544-h544-l90-rj")
        } else {
            httpsUrl
        }
    }

    fun extractSapisid(cookieHeader: String): String? {
        val pairs = cookieHeader.split(";")
        var fallback: String? = null
        for (pair in pairs) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val name = pair.substring(0, idx).trim()
            val value = pair.substring(idx + 1).trim()
            if (value.isEmpty()) continue
            if (name == "SAPISID") return value
            if (name == "__Secure-3PAPISID" || name == "__Secure-1PAPISID") {
                fallback = value
            }
        }
        return fallback
    }

    fun buildSapisidHash(
        sapisid: String,
        origin: String = "https://music.youtube.com",
        timestampSec: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val payload = "$timestampSec $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(payload.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${timestampSec}_$hex"
    }

    private fun parseResponsiveTrackItem(
        item: JSONObject,
        fallbackAlbum: String?,
        fallbackAlbumId: String?,
        fallbackArt: String?,
    ): Track? {
        val videoId = extractVideoId(item) ?: return null
        val title = readFlexColumnText(item, 0).ifBlank { return null }
        val metaColumn = item.optJSONArray("flexColumns")
            ?.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
        val runs = metaColumn?.optJSONArray("runs")

        var artist = "Artista desconocido"
        var album = fallbackAlbum.orEmpty()
        var albumId = fallbackAlbumId
        var durationMs = 0L

        if (runs != null) {
            for (i in 0 until runs.length()) {
                val runObj = runs.optJSONObject(i) ?: continue
                val text = runObj.optString("text").trim()
                if (text.isEmpty() || text == "•" || text == "·" || text == "&" || text == ",") continue

                val browseEndpoint = runObj.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                val browseId = browseEndpoint?.optString("browseId").orEmpty()
                val pageType = browseEndpoint
                    ?.optJSONObject("browseEndpointContextSupportedConfigs")
                    ?.optJSONObject("browseEndpointContextMusicConfig")
                    ?.optString("pageType")
                    .orEmpty()

                when {
                    durationRegex.matches(text) -> durationMs = parseDurationTextToMs(text)
                    browseId.startsWith("MPREb_") || pageType == "MUSIC_PAGE_TYPE_ALBUM" -> {
                        album = text
                        albumId = browseId.ifBlank { albumId }
                    }
                    pageType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC") -> {
                        if (artist == "Artista desconocido") artist = text
                    }
                    text.looksLikeArtist() && artist == "Artista desconocido" -> {
                        artist = text
                    }
                }
            }
        }

        if (durationMs == 0L) {
            val fixedCols = item.optJSONArray("fixedColumns")
            if (fixedCols != null && fixedCols.length() > 0) {
                val fixedText = readRunsText(
                    fixedCols.optJSONObject(0)
                        ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                        ?.optJSONObject("text"),
                )
                durationMs = parseDurationTextToMs(fixedText)
            }
        }

        val artworkUrl = upscaleArtworkUrl(extractBestThumbnailUrl(item))
            ?: fallbackArt

        return Track(
            id = "online_$videoId",
            remoteTrackId = videoId,
            title = title,
            artist = artist,
            album = TrackValidators.normalizeAlbumName(album),
            albumId = albumId,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            contentUri = "",
            sourceType = TrackSourceType.ONLINE,
        )
    }

    private fun extractVideoId(item: JSONObject): String? {
        item.optJSONObject("playlistItemData")?.optString("videoId")
            ?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }

        item.optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }

        val flex0Runs = item.optJSONArray("flexColumns")
            ?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")
        if (flex0Runs != null) {
            for (i in 0 until flex0Runs.length()) {
                val vid = flex0Runs.optJSONObject(i)
                    ?.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("watchEndpoint")
                    ?.optString("videoId")
                    ?.trim()
                if (!vid.isNullOrEmpty()) return vid
            }
        }
        return null
    }

    private fun readFlexColumnText(item: JSONObject, index: Int): String {
        val textObj = item.optJSONArray("flexColumns")
            ?.optJSONObject(index)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
        return readRunsText(textObj)
    }

    private fun readFlexColumnRuns(item: JSONObject, index: Int): List<String> {
        val textObj = item.optJSONArray("flexColumns")
            ?.optJSONObject(index)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
        return readRunsList(textObj)
    }

    private fun readRunsText(textObj: JSONObject?): String {
        if (textObj == null) return ""
        val simple = textObj.optString("simpleText")
        if (simple.isNotBlank()) return simple.trim()
        return readRunsList(textObj).joinToString("").trim()
    }

    private fun readRunsList(textObj: JSONObject?): List<String> {
        val runs = textObj?.optJSONArray("runs") ?: return emptyList()
        val list = ArrayList<String>(runs.length())
        for (i in 0 until runs.length()) {
            val t = runs.optJSONObject(i)?.optString("text").orEmpty()
            if (t.isNotEmpty()) list += t
        }
        return list
    }

    /**
     * Checks all thumbnail containers used by YouTube Music InnerTube items:
     * `thumbnail`, `thumbnailRenderer`, `musicThumbnailRenderer`, and `croppedSquareThumbnailRenderer`.
     */
    internal fun extractBestThumbnailUrl(item: JSONObject?): String? {
        if (item == null) return null
        val candidates = listOfNotNull(
            item.optJSONObject("thumbnail"),
            item.optJSONObject("thumbnailRenderer"),
            item,
        )
        for (container in candidates) {
            extractFromThumbnailHolder(container)?.let { return it }
            extractFromThumbnailHolder(container.optJSONObject("musicThumbnailRenderer"))?.let { return it }
            extractFromThumbnailHolder(container.optJSONObject("croppedSquareThumbnailRenderer"))?.let { return it }
            extractFromThumbnailHolder(container.optJSONObject("musicAnimatedThumbnailRenderer")?.optJSONObject("backupRenderer"))?.let { return it }
        }
        return null
    }

    private fun extractFromThumbnailHolder(holder: JSONObject?): String? {
        if (holder == null) return null
        val thumbs = holder.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: holder.optJSONArray("thumbnails")
            ?: return null
        if (thumbs.length() == 0) return null
        return (thumbs.length() - 1 downTo 0)
            .asSequence()
            .mapNotNull { thumbs.optJSONObject(it)?.optString("url")?.trim()?.takeIf { u -> u.isNotEmpty() } }
            .firstOrNull()
    }

    private fun String.looksLikeArtist(): Boolean {
        val t = trim()
        if (t.isEmpty()) return false
        if (t == "•" || t == "·" || t == "," || t == "&") return false
        if (durationRegex.matches(t)) return false
        if (t.matches(Regex("\\d{4}"))) return false
        val ignoredTypes = setOf("song", "canción", "video", "vídeo", "album", "álbum", "single", "sencillo", "ep", "playlist", "artist", "artista")
        if (t.lowercase() in ignoredTypes) return false
        if (t.contains("views", ignoreCase = true) || t.contains("vistas", ignoreCase = true) || t.contains("plays", ignoreCase = true)) return false
        return true
    }

    private fun findFirstRenderer(node: Any?, targetKey: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.has(targetKey)) return node.optJSONObject(targetKey)
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findFirstRenderer(node.opt(keys.next()), targetKey)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findFirstRenderer(node.opt(i), targetKey)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun collectRenderers(node: Any?, targetKey: String, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                if (node.has(targetKey)) {
                    node.optJSONObject(targetKey)?.let { out += it }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectRenderers(node.opt(keys.next()), targetKey, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectRenderers(node.opt(i), targetKey, out)
                }
            }
        }
    }
}
