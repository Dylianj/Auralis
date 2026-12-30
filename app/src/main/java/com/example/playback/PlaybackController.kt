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
import com.example.domain.model.PlaybackQueueNavigator
import com.example.domain.model.QueueNavAction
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
    private var prefetchJob: Job? = null
    private var lastTrackKeyForExtras: String? = null
    private var lastPlayerErrorWasRetried = false

    private val retriedTrackIds = mutableSetOf<String>()

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val trackRegistry = mutableMapOf<String, Track>()

    private val transportDelegate = object : AuralisPlaybackService.TransportDelegate {
        override fun hasNext(): Boolean {
            val s = _state.value
            if (s.queue.isEmpty() || s.currentIndex < 0) return false
            return s.currentIndex + 1 < s.queue.size ||
                s.repeatMode == RepeatModeOption.ALL ||
                (s.shuffleEnabled && s.queue.size > 1)
        }

        override fun hasPrevious(): Boolean {
            val s = _state.value
            return s.currentTrack != null
        }

        override fun onSkipNext(): Boolean {
            if (_state.value.queue.isEmpty()) return false
            skipNext(autoAdvance = false)
            return true
        }

        override fun onSkipPrevious(): Boolean {
            if (_state.value.queue.isEmpty()) return false
            skipPrevious()
            return true
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying, errorMessage = if (isPlaying) null else it.errorMessage) }
            if (isPlaying) {
                lastPlayerErrorWasRetried = false
                startPositionPolling()
            } else {
                stopPositionPolling()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val controller = mediaController
            _state.update {
                it.copy(
                    isBuffering = buffering || (streamResolveJob?.isActive == true),
                    durationMs = controller?.duration?.takeIf { d -> d > 0L } ?: it.durationMs,
                    positionMs = controller?.currentPosition?.coerceAtLeast(0L) ?: it.positionMs,
                )
            }
            if (playbackState == Player.STATE_ENDED && streamResolveJob?.isActive != true && !lastPlayerErrorWasRetried) {
                val s = _state.value
                if (s.repeatMode == RepeatModeOption.ONE) {
                    controller?.seekTo(0L)
                    controller?.play()
                    _state.update { it.copy(positionMs = 0L) }
                } else {
                    skipNext(autoAdvance = true)
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncCurrentMediaItem()
        }

        override fun onPlayerError(error: PlaybackException) {
            val current = _state.value.currentTrack
            val currentQueue = _state.value.queue
            val isRecoverableIoOrSourceError =
                error.errorCode in 2000..2999 ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

            if (current != null &&
                current.sourceType == TrackSourceType.ONLINE &&
                isRecoverableIoOrSourceError &&
                retriedTrackIds.add(current.id)
            ) {
                lastPlayerErrorWasRetried = true
                val remoteId = current.remoteTrackId ?: current.id.removePrefix("online_")
                musicSourceRepository.invalidateStreamCache(remoteId)
                playTrackInternal(
                    track = current.copy(contentUri = ""),
                    queue = currentQueue.ifEmpty { listOf(current) },
                    skipPrimaryResolver = true,
                    isRetry = true,
                )
                return
            }

            lastPlayerErrorWasRetried = false
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "No se pudo reproducir esta pista: ${error.localizedMessage ?: "error de audio"}",
                )
            }
        }
    }

    fun connect() {
        AuralisPlaybackService.transportDelegate = transportDelegate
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
            applyRepeatModeToPlayer(controller, prefs.repeatMode)
            // Queue shuffle & REPEAT_MODE_ALL are driven by PlaybackQueueNavigator
            // so online and offline queues behave identically.
            controller.shuffleModeEnabled = false
            _state.update {
                it.copy(
                    shuffleEnabled = prefs.shuffleEnabled,
                    repeatMode = prefs.repeatMode,
                )
            }
        }
    }

    private fun applyRepeatModeToPlayer(controller: MediaController, mode: RepeatModeOption) {
        controller.repeatMode = if (mode == RepeatModeOption.ONE) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    fun playTrack(track: Track, queue: List<Track> = listOf(track)) {
        playTrackInternal(
            track = track,
            queue = queue,
            skipPrimaryResolver = false,
            isRetry = false,
        )
    }

    private fun playTrackInternal(
        track: Track,
        queue: List<Track>,
        skipPrimaryResolver: Boolean,
        isRetry: Boolean,
    ) {
        val effectiveQueue = if (queue.isEmpty()) listOf(track) else queue
        val startIndex = effectiveQueue.indexOfFirst { it.id == track.id }
            .takeIf { it >= 0 } ?: 0
        effectiveQueue.forEach { trackRegistry[it.id] = it }

        if (!isRetry) {
            retriedTrackIds.clear()
            lastPlayerErrorWasRetried = false
        }

        val target = effectiveQueue[startIndex]
        val needsRemoteResolve = target.sourceType == TrackSourceType.ONLINE &&
            (target.contentUri.isBlank() || skipPrimaryResolver)

        if (needsRemoteResolve) {
            streamResolveJob?.cancel()
            prefetchJob?.cancel()
            _state.update {
                it.copy(
                    currentTrack = target,
                    queue = effectiveQueue,
                    currentIndex = startIndex,
                    durationMs = target.durationMs,
                    positionMs = 0L,
                    isBuffering = true,
                    errorMessage = null,
                )
            }
            triggerTrackExtras(target)
            streamResolveJob = scope.launch {
                try {
                    val quality = preferencesRepository.preferencesFlow.first().defaultQuality
                    val remoteId = target.remoteTrackId ?: target.id.removePrefix("online_")
                    val streamResult = musicSourceRepository.getStreamInfo(
                        trackId = remoteId,
                        preferredQuality = quality,
                        skipPrimaryResolver = skipPrimaryResolver,
                    )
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
                            lastPlayerErrorWasRetried = false
                            dispatchQueue(updatedQueue, startIndex)
                            prefetchNextTrack(updatedQueue, startIndex)
                        },
                        onFailure = { error ->
                            lastPlayerErrorWasRetried = false
                            _state.update {
                                it.copy(
                                    isBuffering = false,
                                    isPlaying = false,
                                    errorMessage = error.message ?: "No se pudo obtener el audio de esta canción.",
                                )
                            }
                        },
                    )
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
            return
        }

        streamResolveJob?.cancel()
        dispatchQueue(effectiveQueue, startIndex)
        prefetchNextTrack(effectiveQueue, startIndex)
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
        val active = queue.getOrNull(startIndex) ?: return
        if (active.contentUri.isBlank()) return

        // Keep ExoPlayer focused on the active online track while PlaybackController owns
        // the full queue (avoiding stale/empty URIs and single-item loop traps).
        // For pure offline queues where every item has a local URI, pass all items so
        // gapless transitions work seamlessly.
        val allOfflinePlayable = queue.all {
            it.sourceType != TrackSourceType.ONLINE && it.contentUri.isNotBlank()
        }
        val playerQueue = if (allOfflinePlayable) queue else listOf(active)
        val playerStartIndex = if (allOfflinePlayable) startIndex else 0

        applyRepeatModeToPlayer(controller, _state.value.repeatMode)
        controller.shuffleModeEnabled = false
        controller.setMediaItems(playerQueue.map { it.toMediaItem() }, playerStartIndex, 0L)
        controller.prepare()
        controller.play()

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
        val queue = _state.value.queue
        val track = queue.getOrNull(index) ?: return
        val controller = mediaController
        val allOfflinePlayable = queue.all {
            it.sourceType != TrackSourceType.ONLINE && it.contentUri.isNotBlank()
        }
        if (allOfflinePlayable && controller != null && controller.mediaItemCount == queue.size && index in 0 until controller.mediaItemCount) {
            controller.seekToDefaultPosition(index)
            controller.play()
            _state.update {
                it.copy(
                    currentTrack = track,
                    currentIndex = index,
                    positionMs = 0L,
                    durationMs = track.durationMs,
                    errorMessage = null,
                )
            }
            triggerTrackExtras(track)
            return
        }
        val target = if (track.sourceType == TrackSourceType.ONLINE) track.copy(contentUri = "") else track
        playTrackInternal(target, queue, skipPrimaryResolver = false, isRetry = false)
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

    fun skipNext(autoAdvance: Boolean = false) {
        val s = _state.value
        val action = PlaybackQueueNavigator.resolveNextAction(
            currentIndex = s.currentIndex,
            queueSize = s.queue.size,
            repeatMode = s.repeatMode,
            shuffleEnabled = s.shuffleEnabled,
            autoAdvance = autoAdvance,
        )
        when (action) {
            QueueNavAction.RestartCurrent -> {
                mediaController?.seekTo(0L)
                mediaController?.play()
                _state.update { it.copy(positionMs = 0L, errorMessage = null) }
            }
            is QueueNavAction.PlayIndex -> {
                jumpToQueueIndex(action.index)
            }
            QueueNavAction.StopAtEnd -> {
                if (autoAdvance) {
                    _state.update { it.copy(isPlaying = false, isBuffering = false) }
                }
            }
        }
    }

    fun skipPrevious() {
        val s = _state.value
        val currentPos = mediaController?.currentPosition?.coerceAtLeast(0L) ?: s.positionMs
        val action = PlaybackQueueNavigator.resolvePreviousAction(
            currentIndex = s.currentIndex,
            queueSize = s.queue.size,
            positionMs = currentPos,
            repeatMode = s.repeatMode,
        )
        when (action) {
            QueueNavAction.RestartCurrent -> {
                mediaController?.seekTo(0L)
                _state.update { it.copy(positionMs = 0L, errorMessage = null) }
            }
            is QueueNavAction.PlayIndex -> {
                jumpToQueueIndex(action.index)
            }
            QueueNavAction.StopAtEnd -> Unit
        }
    }

    fun toggleShuffle() {
        val next = !_state.value.shuffleEnabled
        mediaController?.shuffleModeEnabled = false
        _state.update { it.copy(shuffleEnabled = next) }
        scope.launch { preferencesRepository.setShuffleEnabled(next) }
        val s = _state.value
        if (!next && s.queue.isNotEmpty() && s.currentIndex >= 0) {
            prefetchNextTrack(s.queue, s.currentIndex)
        } else {
            prefetchJob?.cancel()
        }
    }

    fun cycleRepeatMode() {
        val next = _state.value.repeatMode.next()
        mediaController?.let { applyRepeatModeToPlayer(it, next) }
        _state.update { it.copy(repeatMode = next) }
        scope.launch { preferencesRepository.setRepeatMode(next) }
        val s = _state.value
        if (s.queue.isNotEmpty() && s.currentIndex >= 0) {
            prefetchNextTrack(s.queue, s.currentIndex)
        }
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
        if (AuralisPlaybackService.transportDelegate === transportDelegate) {
            AuralisPlaybackService.transportDelegate = null
        }
        stopPositionPolling()
        streamResolveJob?.cancel()
        prefetchJob?.cancel()
        sleepTimerJob?.cancel()
        paletteJob?.cancel()
        lyricsJob?.cancel()
        mediaController?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
    }

    private fun prefetchNextTrack(queue: List<Track>, currentIndex: Int) {
        val s = _state.value
        val nextIndex = PlaybackQueueNavigator.resolvePrefetchIndex(
            currentIndex = currentIndex,
            queueSize = queue.size,
            repeatMode = s.repeatMode,
            shuffleEnabled = s.shuffleEnabled,
        ) ?: return
        val nextTrack = queue.getOrNull(nextIndex) ?: return
        if (nextTrack.sourceType != TrackSourceType.ONLINE) return

        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            try {
                val quality = preferencesRepository.preferencesFlow.first().defaultQuality
                val remoteId = nextTrack.remoteTrackId ?: nextTrack.id.removePrefix("online_")
                musicSourceRepository.getStreamInfo(
                    trackId = remoteId,
                    preferredQuality = quality,
                    skipPrimaryResolver = false,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Non-blocking prefetch failure must never disrupt current playback UI.
            }
        }
    }

    private fun syncCurrentMediaItem() {
        val controller = mediaController ?: return
        val item = controller.currentMediaItem
        val controllerIndex = controller.currentMediaItemIndex
        val existingState = _state.value

        val shouldRestoreQueue = existingState.queue.isEmpty() && controller.mediaItemCount > 0
        val matchesOfflineQueue = existingState.queue.isNotEmpty() &&
            controller.mediaItemCount == existingState.queue.size &&
            existingState.queue.all { it.sourceType != TrackSourceType.ONLINE }

        val restoredQueue = if (shouldRestoreQueue || matchesOfflineQueue) {
            (0 until controller.mediaItemCount).mapNotNull { i ->
                val mi = controller.getMediaItemAt(i)
                trackRegistry[mi.mediaId] ?: mi.toFallbackTrack()
            }
        } else {
            existingState.queue
        }

        val active = if (matchesOfflineQueue || shouldRestoreQueue) {
            item?.let { trackRegistry[it.mediaId] ?: it.toFallbackTrack() }
        } else {
            existingState.currentTrack ?: item?.let { trackRegistry[it.mediaId] ?: it.toFallbackTrack() }
        }

        val resolvedIndex = if (matchesOfflineQueue || shouldRestoreQueue) {
            if (controllerIndex >= 0) controllerIndex else existingState.currentIndex
        } else {
            existingState.currentIndex
        }

        _state.update {
            it.copy(
                currentTrack = active ?: it.currentTrack,
                queue = restoredQueue,
                currentIndex = resolvedIndex,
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
