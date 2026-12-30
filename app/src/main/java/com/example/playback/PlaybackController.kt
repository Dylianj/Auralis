package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.LrclibLyricsRepository
import com.example.domain.model.LyricsData
import com.example.domain.model.RepeatModeOption
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.repository.MusicSourceRepository
import com.example.ui.theme.BloomFallbackPrimary
import com.example.ui.theme.BloomFallbackSecondary
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data object Loading : LyricsUiState
    data class Loaded(val lyrics: LyricsData) : LyricsUiState
    data object Empty : LyricsUiState
    data class Error(val message: String) : LyricsUiState
}

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeOption = RepeatModeOption.OFF,
    val sleepTimerRemainingMs: Long? = null,
    val bloomPrimary: Color = BloomFallbackPrimary,
    val bloomSecondary: Color = BloomFallbackSecondary,
    val lyricsState: LyricsUiState = LyricsUiState.Idle,
    val errorMessage: String? = null,
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

class PlaybackController(
    private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val lyricsRepository: LrclibLyricsRepository,
    private val musicSourceRepository: MusicSourceRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var positionPollJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var paletteJob: Job? = null
    private var lyricsJob: Job? = null
    private var streamResolveJob: Job? = null
    private var lastTrackKeyForExtras: String? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val trackRegistry = mutableMapOf<String, Track>()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying, errorMessage = if (isPlaying) null else it.errorMessage) }
            if (isPlaying) startPositionPolling() else stopPositionPolling()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val controller = mediaController
            _state.update {
                it.copy(
                    isBuffering = buffering,
                    durationMs = controller?.duration?.takeIf { d -> d > 0L } ?: it.durationMs,
                    positionMs = controller?.currentPosition?.coerceAtLeast(0L) ?: it.positionMs,
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncCurrentMediaItem()
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "No se pudo reproducir esta pista: ${error.localizedMessage ?: "error de audio"}",
                )
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            val mapped = when (repeatMode) {
                Player.REPEAT_MODE_ALL -> RepeatModeOption.ALL
                Player.REPEAT_MODE_ONE -> RepeatModeOption.ONE
                else -> RepeatModeOption.OFF
            }
            _state.update { it.copy(repeatMode = mapped) }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(
            context,
            ComponentName(context, AuralisPlaybackService::class.java),
        )
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { controller ->
                        mediaController = controller
                        controller.addListener(playerListener)
                        applySavedModes(controller)
                        syncCurrentMediaItem()
                    }
                    .onFailure { error ->
                        _state.update {
                            it.copy(errorMessage = "Servicio de reproducción no disponible: ${error.message}")
                        }
                    }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun applySavedModes(controller: MediaController) {
        scope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            controller.shuffleModeEnabled = prefs.shuffleEnabled
            controller.repeatMode = prefs.repeatMode.toMedia3RepeatMode()
            _state.update {
                it.copy(
                    shuffleEnabled = prefs.shuffleEnabled,
                    repeatMode = prefs.repeatMode,
                )
            }
        }
    }

    fun playTrack(track: Track, queue: List<Track> = listOf(track)) {
        val effectiveQueue = if (queue.isEmpty()) listOf(track) else queue
        val startIndex = effectiveQueue.indexOfFirst { it.id == track.id }
            .takeIf { it >= 0 } ?: 0
        effectiveQueue.forEach { trackRegistry[it.id] = it }

        val target = effectiveQueue[startIndex]
        if (target.sourceType == TrackSourceType.ONLINE && target.contentUri.isBlank()) {
            streamResolveJob?.cancel()
            _state.update {
                it.copy(
                    currentTrack = target,
                    queue = effectiveQueue,
                    currentIndex = startIndex,
                    isBuffering = true,
                    errorMessage = null,
                )
            }
            triggerTrackExtras(target)
            streamResolveJob = scope.launch {
                val quality = preferencesRepository.preferencesFlow.first().defaultQuality
                val remoteId = target.remoteTrackId ?: target.id.removePrefix("online_")
                val streamResult = musicSourceRepository.getStreamInfo(remoteId, quality)
                streamResult.fold(
                    onSuccess = { streamInfo ->
                        PlaybackHeaderRegistry.register(
                            streamUrl = streamInfo.streamUrl,
                            userAgent = streamInfo.userAgent,
                            headers = streamInfo.headers,
                        )
                        val resolvedTrack = target.copy(contentUri = streamInfo.streamUrl)
                        val updatedQueue = effectiveQueue.toMutableList().apply {
                            this[startIndex] = resolvedTrack
                        }
                        trackRegistry[resolvedTrack.id] = resolvedTrack
                        dispatchQueue(updatedQueue, startIndex)
                    },
                    onFailure = { error ->
                        _state.update {
                            it.copy(
                                isBuffering = false,
                                isPlaying = false,
                                errorMessage = error.message ?: "No se pudo obtener el audio de esta canción.",
                            )
                        }
                    },
                )
            }
            return
        }

        dispatchQueue(effectiveQueue, startIndex)
    }

    private fun dispatchQueue(effectiveQueue: List<Track>, startIndex: Int) {
        val controller = mediaController
        if (controller == null) {
            connect()
            _state.update {
                it.copy(
                    currentTrack = effectiveQueue[startIndex],
                    queue = effectiveQueue,
                    currentIndex = startIndex,
                    errorMessage = null,
                )
            }
            triggerTrackExtras(effectiveQueue[startIndex])
            scope.launch {
                repeat(20) {
                    delay(150L)
                    val ready = mediaController
                    if (ready != null) {
                        sendQueueToPlayer(ready, effectiveQueue, startIndex)
                        return@launch
                    }
                }
            }
            return
        }

        sendQueueToPlayer(controller, effectiveQueue, startIndex)
    }

    private fun sendQueueToPlayer(
        controller: MediaController,
        queue: List<Track>,
        startIndex: Int,
    ) {
        val playableItems = queue.mapNotNull { t ->
            if (t.contentUri.isNotBlank()) t else null
        }
        val safeQueue = if (playableItems.isNotEmpty()) playableItems else listOfNotNull(queue.getOrNull(startIndex)?.takeIf { it.contentUri.isNotBlank() })
        if (safeQueue.isEmpty()) return
        val targetId = queue[startIndex].id
        val safeIndex = safeQueue.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        val mediaItems = safeQueue.map { it.toMediaItem() }
        controller.setMediaItems(mediaItems, safeIndex, 0L)
        controller.prepare()
        controller.play()
        val active = safeQueue[safeIndex]
        _state.update {
            it.copy(
                currentTrack = active,
                queue = queue,
                currentIndex = startIndex,
                durationMs = active.durationMs,
                positionMs = 0L,
                isBuffering = true,
                errorMessage = null,
            )
        }
        triggerTrackExtras(active)
    }

    fun jumpToQueueIndex(index: Int) {
        val track = _state.value.queue.getOrNull(index) ?: return
        if (track.sourceType == TrackSourceType.ONLINE && track.contentUri.isBlank()) {
            playTrack(track, _state.value.queue)
            return
        }
        val controller = mediaController ?: return
        if (index !in 0 until controller.mediaItemCount) {
            playTrack(track, _state.value.queue)
            return
        }
        controller.seekToDefaultPosition(index)
        controller.play()
        syncCurrentMediaItem()
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.isPlaying) {
            controller.pause()
        } else {
            controller.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val safePos = positionMs.coerceAtLeast(0L)
        controller.seekTo(safePos)
        _state.update { it.copy(positionMs = safePos) }
    }

    fun skipNext() {
        val controller = mediaController ?: return
        if (controller.hasNextMediaItem()) {
            controller.seekToNextMediaItem()
            controller.play()
        }
    }

    fun skipPrevious() {
        val controller = mediaController ?: return
        if (controller.currentPosition > 3_000L) {
            controller.seekTo(0L)
        } else if (controller.hasPreviousMediaItem()) {
            controller.seekToPreviousMediaItem()
        } else {
            controller.seekTo(0L)
        }
    }

    fun toggleShuffle() {
        val next = !_state.value.shuffleEnabled
        mediaController?.shuffleModeEnabled = next
        _state.update { it.copy(shuffleEnabled = next) }
        scope.launch { preferencesRepository.setShuffleEnabled(next) }
    }

    fun cycleRepeatMode() {
        val next = _state.value.repeatMode.next()
        mediaController?.repeatMode = next.toMedia3RepeatMode()
        _state.update { it.copy(repeatMode = next) }
        scope.launch { preferencesRepository.setRepeatMode(next) }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingMs = null) }
            return
        }
        val endMs = System.currentTimeMillis() + (minutes * 60_000L)
        _state.update { it.copy(sleepTimerRemainingMs = minutes * 60_000L) }
        sleepTimerJob = scope.launch {
            while (isActive) {
                val remaining = (endMs - System.currentTimeMillis()).coerceAtLeast(0L)
                _state.update { it.copy(sleepTimerRemainingMs = remaining) }
                if (remaining <= 0L) {
                    mediaController?.pause()
                    _state.update { it.copy(sleepTimerRemainingMs = null) }
                    break
                }
                delay(1_000L)
            }
        }
    }

    fun retryLyrics() {
        val track = _state.value.currentTrack ?: return
        fetchLyrics(track)
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun release() {
        stopPositionPolling()
        streamResolveJob?.cancel()
        sleepTimerJob?.cancel()
        paletteJob?.cancel()
        lyricsJob?.cancel()
        mediaController?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
    }

    private fun syncCurrentMediaItem() {
        val controller = mediaController ?: return
        val item = controller.currentMediaItem
        val index = controller.currentMediaItemIndex
        val restoredQueue = (0 until controller.mediaItemCount).mapNotNull { i ->
            val mi = controller.getMediaItemAt(i)
            trackRegistry[mi.mediaId] ?: mi.toFallbackTrack()
        }
        val active = item?.let { trackRegistry[it.mediaId] ?: it.toFallbackTrack() }
        _state.update {
            it.copy(
                currentTrack = active ?: it.currentTrack,
                queue = if (restoredQueue.isNotEmpty()) restoredQueue else it.queue,
                currentIndex = if (index >= 0) index else it.currentIndex,
                isPlaying = controller.isPlaying,
                durationMs = controller.duration.takeIf { d -> d > 0L } ?: active?.durationMs ?: it.durationMs,
                positionMs = controller.currentPosition.coerceAtLeast(0L),
            )
        }
        if (active != null) {
            triggerTrackExtras(active)
        }
    }

    private fun triggerTrackExtras(track: Track) {
        val key = "${track.id}::${track.artworkUrl}"
        if (key == lastTrackKeyForExtras) return
        lastTrackKeyForExtras = key
        extractPaletteColors(track.artworkUrl)
        fetchLyrics(track)
    }

    private fun extractPaletteColors(artworkUrl: String?) {
        paletteJob?.cancel()
        if (artworkUrl.isNullOrBlank()) {
            _state.update {
                it.copy(bloomPrimary = BloomFallbackPrimary, bloomSecondary = BloomFallbackSecondary)
            }
            return
        }
        paletteJob = scope.launch {
            try {
                val (primary, secondary) = withContext(Dispatchers.IO) {
                    val request = ImageRequest.Builder(context)
                        .data(artworkUrl)
                        .allowHardware(false)
                        .size(160)
                        .build()
                    val result = context.imageLoader.execute(request)
                    val bitmap: Bitmap? = (result as? SuccessResult)?.drawable?.let { drawable ->
                        (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    }
                    if (bitmap == null) {
                        BloomFallbackPrimary to BloomFallbackSecondary
                    } else {
                        val palette = Palette.from(bitmap).generate()
                        val dominant = palette.getVibrantColor(
                            palette.getDominantColor(BloomFallbackPrimary.toArgbSafe()),
                        )
                        val muted = palette.getDarkVibrantColor(
                            palette.getMutedColor(BloomFallbackSecondary.toArgbSafe()),
                        )
                        Color(dominant) to Color(muted)
                    }
                }
                _state.update { it.copy(bloomPrimary = primary, bloomSecondary = secondary) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _state.update {
                    it.copy(bloomPrimary = BloomFallbackPrimary, bloomSecondary = BloomFallbackSecondary)
                }
            }
        }
    }

    private fun fetchLyrics(track: Track) {
        lyricsJob?.cancel()
        _state.update { it.copy(lyricsState = LyricsUiState.Loading) }
        lyricsJob = scope.launch {
            try {
                val result = lyricsRepository.getLyrics(track)
                result.fold(
                    onSuccess = { data ->
                        _state.update {
                            it.copy(
                                lyricsState = if (data == null) LyricsUiState.Empty else LyricsUiState.Loaded(data),
                            )
                        }
                    },
                    onFailure = { error ->
                        _state.update {
                            it.copy(
                                lyricsState = LyricsUiState.Error(
                                    error.message ?: "No se pudieron cargar las letras.",
                                ),
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    private fun startPositionPolling() {
        if (positionPollJob?.isActive == true) return
        positionPollJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null) {
                    _state.update {
                        it.copy(
                            positionMs = controller.currentPosition.coerceAtLeast(0L),
                            durationMs = controller.duration.takeIf { d -> d > 0L } ?: it.durationMs,
                        )
                    }
                }
                delay(450L)
            }
        }
    }

    private fun stopPositionPolling() {
        positionPollJob?.cancel()
        positionPollJob = null
    }

    private fun RepeatModeOption.toMedia3RepeatMode(): Int = when (this) {
        RepeatModeOption.OFF -> Player.REPEAT_MODE_OFF
        RepeatModeOption.ALL -> Player.REPEAT_MODE_ALL
        RepeatModeOption.ONE -> Player.REPEAT_MODE_ONE
    }

    private fun Track.toMediaItem(): MediaItem {
        val extras = Bundle().apply {
            putString("source_type", sourceType.name)
            putString("remote_id", remoteTrackId ?: "")
            putLong("duration_ms", durationMs)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(artworkUrl?.let { Uri.parse(it) })
            .setExtras(extras)
            .build()
        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(contentUri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun MediaItem.toFallbackTrack(): Track {
        val extras = mediaMetadata.extras
        val sourceName = extras?.getString("source_type")
        val source = runCatching { sourceName?.let { TrackSourceType.valueOf(it) } }.getOrNull()
            ?: TrackSourceType.ONLINE
        return Track(
            id = mediaId,
            remoteTrackId = extras?.getString("remote_id")?.takeIf { it.isNotBlank() },
            title = mediaMetadata.title?.toString().orEmpty().ifBlank { "Sin título" },
            artist = mediaMetadata.artist?.toString().orEmpty().ifBlank { "Artista desconocido" },
            album = mediaMetadata.albumTitle?.toString().orEmpty(),
            durationMs = extras?.getLong("duration_ms") ?: 0L,
            artworkUrl = mediaMetadata.artworkUri?.toString(),
            contentUri = localConfiguration?.uri?.toString().orEmpty(),
            sourceType = source,
        )
    }

    private fun Color.toArgbSafe(): Int {
        val a = (alpha * 255f + 0.5f).toInt()
        val r = (red * 255f + 0.5f).toInt()
        val g = (green * 255f + 0.5f).toInt()
        val b = (blue * 255f + 0.5f).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
