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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    private var localCheckJob: Job? = null
    private var lastTrackKeyForExtras: String? = null

    private var lastPlayerErrorWasRetried = false
    private var hasPlayedCurrentTrack = false
    private var consecutiveFailures = 0
    private var shuffledOrder: List<Int> = emptyList()
    private var shuffledPosition: Int = -1

    private val retriedTrackIds = mutableSetOf<String>()

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val trackRegistry = mutableMapOf<String, Track>()

    private val transportDelegate = object : AuralisPlaybackService.TransportDelegate {
        override fun hasNext(): Boolean {
            val s = _state.value
            if (s.queue.isEmpty() || s.currentIndex < 0) return false
            val action = PlaybackQueueNavigator.resolveNextAction(
                currentIndex = s.currentIndex,
                queueSize = s.queue.size,
                repeatMode = s.repeatMode,
                shuffleEnabled = s.shuffleEnabled,
                autoAdvance = false,
                shuffleOrder = shuffledOrder,
                shuffledPosition = shuffledPosition,
            )
            return action !is QueueNavAction.StopAtEnd
        }

        override fun hasPrevious(): Boolean {
            return _state.value.currentTrack != null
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
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    errorMessage = if (isPlaying) null else it.errorMessage,
                )
            }
            if (isPlaying) {
                hasPlayedCurrentTrack = true
                lastPlayerErrorWasRetried = false
                consecutiveFailures = 0
                startPositionPolling()
            } else {
                stopPositionPolling()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val controller = mediaController
            val reportedDuration = controller?.duration?.takeIf { d -> d > 0L }
                ?: _state.value.durationMs
            val reportedPosition = controller?.currentPosition?.coerceAtLeast(0L)
                ?: _state.value.positionMs

            _state.update {
                it.copy(
                    isBuffering = buffering ||
                        (streamResolveJob?.isActive == true) ||
                        (localCheckJob?.isActive == true),
                    durationMs = reportedDuration,
                    positionMs = reportedPosition,
                )
            }

            if (playbackState == Player.STATE_ENDED &&
                streamResolveJob?.isActive != true &&
                localCheckJob?.isActive != true &&
                !lastPlayerErrorWasRetried
            ) {
                val shouldAdvance = PlaybackQueueNavigator.shouldAutoAdvanceOnEnded(
                    hasPlayedCurrentTrack = hasPlayedCurrentTrack,
                    durationMs = reportedDuration,
                    positionMs = reportedPosition,
                )
                if (!shouldAdvance) return

                val s = _state.value
                if (s.repeatMode == RepeatModeOption.ONE) {
                    hasPlayedCurrentTrack = false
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
                    keepShuffleOrder = true,
                )
                return
            }

            lastPlayerErrorWasRetried = false
            val fallbackMessage = if (current?.hasLocalUri == true) {
                "El archivo \"${current.title}\" ya no existe o no se puede leer."
            } else {
                "No se pudo reproducir \"${current?.title.orEmpty()}\": ${error.localizedMessage ?: "error de audio"}"
            }
            handlePlaybackFailure(failedTrack = current, errorMessage = fallbackMessage)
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

    /**
     * Starts playback from any list, placing [track] at index 0 followed by the remaining tracks.
     */
    fun playTrack(track: Track, queue: List<Track> = listOf(track)) {
        val reorderedQueue = PlaybackQueueNavigator.buildQueueStartingWith(track, queue)
        consecutiveFailures = 0
        if (_state.value.shuffleEnabled) {
            shuffledOrder = PlaybackQueueNavigator.buildShuffledOrder(
                queueSize = reorderedQueue.size,
                currentIndex = 0,
            )
            shuffledPosition = 0
        } else {
            shuffledOrder = emptyList()
            shuffledPosition = -1
        }
        playTrackInternal(
            track = reorderedQueue.first(),
            queue = reorderedQueue,
            skipPrimaryResolver = false,
            isRetry = false,
            keepShuffleOrder = true,
        )
    }

    private fun playTrackInternal(
        track: Track,
        queue: List<Track>,
        skipPrimaryResolver: Boolean,
        isRetry: Boolean,
        keepShuffleOrder: Boolean,
    ) {
        val effectiveQueue = if (queue.isEmpty()) listOf(track) else queue
        val startIndex = effectiveQueue.indexOfFirst { it.id == track.id }
            .takeIf { it >= 0 } ?: 0
        effectiveQueue.forEach { trackRegistry[it.id] = it }

        if (!isRetry) {
            retriedTrackIds.clear()
            lastPlayerErrorWasRetried = false
        }
        hasPlayedCurrentTrack = false

        if (!keepShuffleOrder && _state.value.shuffleEnabled) {
            syncShufflePointerToIndex(effectiveQueue.size, startIndex)
        }

        val target = effectiveQueue[startIndex]

        // Local / downloaded tracks MUST bypass YouTubeMusicSourceRepository and be verified first
        if (target.hasLocalUri || target.sourceType != TrackSourceType.ONLINE) {
            streamResolveJob?.cancel()
            localCheckJob?.cancel()
            prefetchJob?.cancel()

            if (target.contentUri.isBlank()) {
                handlePlaybackFailure(
                    failedTrack = target,
                    errorMessage = "El archivo \"${target.title}\" ya no existe o no tiene una ruta válida.",
                )
                return
            }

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

            localCheckJob = scope.launch {
                try {
                    val readable = withContext(Dispatchers.IO) {
                        verifyLocalUriReadable(target.contentUri)
                    }
                    if (!readable) {
                        handlePlaybackFailure(
                            failedTrack = target,
                            errorMessage = "El archivo \"${target.title}\" fue movido o borrado del dispositivo.",
                        )
                        return@launch
                    }
                    dispatchQueue(effectiveQueue, startIndex)
                    prefetchNextTrack(effectiveQueue, startIndex)
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
            return
        }

        val needsRemoteResolve = target.contentUri.isBlank() || skipPrimaryResolver
        if (needsRemoteResolve) {
            streamResolveJob?.cancel()
            localCheckJob?.cancel()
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
                            if (!isRetry && retriedTrackIds.add(target.id)) {
                                musicSourceRepository.invalidateStreamCache(remoteId)
                                playTrackInternal(
                                    track = target.copy(contentUri = ""),
                                    queue = effectiveQueue,
                                    skipPrimaryResolver = true,
                                    isRetry = true,
                                    keepShuffleOrder = true,
                                )
                            } else {
                                handlePlaybackFailure(
                                    failedTrack = target,
                                    errorMessage = error.message ?: "No se pudo obtener el audio de \"${target.title}\".",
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
        localCheckJob?.cancel()
        dispatchQueue(effectiveQueue, startIndex)
        prefetchNextTrack(effectiveQueue, startIndex)
    }

    private fun verifyLocalUriReadable(uriString: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun handlePlaybackFailure(failedTrack: Track?, errorMessage: String) {
        val currentQueue = _state.value.queue
        consecutiveFailures++
        val shouldSkip = PlaybackQueueNavigator.shouldAutoSkipAfterFailure(
            queueSize = currentQueue.size,
            consecutiveFailures = consecutiveFailures,
        )
        if (shouldSkip) {
            val title = failedTrack?.title ?: "esta pista"
            _notices.tryEmit("No se pudo reproducir $title, pasando a la siguiente")
            _state.update { it.copy(isPlaying = false, isBuffering = false, errorMessage = null) }
            skipNext(autoAdvance = false, resetFailureCounter = false)
        } else {
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = errorMessage,
                )
            }
        }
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

        // Keep ExoPlayer focused on the active track while PlaybackController owns
        // the full queue, deterministic shuffleOrder, and retry/auto-skip logic.
        applyRepeatModeToPlayer(controller, _state.value.repeatMode)
        controller.shuffleModeEnabled = false
        controller.setMediaItems(listOf(active.toMediaItem()), 0, 0L)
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
        consecutiveFailures = 0
        jumpToQueueIndexInternal(index, keepShufflePointer = false)
    }

    private fun jumpToQueueIndexInternal(index: Int, keepShufflePointer: Boolean) {
        val queue = _state.value.queue
        val track = queue.getOrNull(index) ?: return
        if (!keepShufflePointer && _state.value.shuffleEnabled) {
            syncShufflePointerToIndex(queue.size, index)
        }
        val target = if (track.sourceType == TrackSourceType.ONLINE) track.copy(contentUri = "") else track
        playTrackInternal(
            track = target,
            queue = queue,
            skipPrimaryResolver = false,
            isRetry = false,
            keepShuffleOrder = true,
        )
    }

    private fun syncShufflePointerToIndex(queueSize: Int, index: Int) {
        val existingPos = shuffledOrder.indexOf(index)
        if (shuffledOrder.size == queueSize && existingPos >= 0) {
            shuffledPosition = existingPos
        } else {
            shuffledOrder = PlaybackQueueNavigator.buildShuffledOrder(queueSize, index)
            shuffledPosition = 0
        }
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
        skipNext(autoAdvance = autoAdvance, resetFailureCounter = !autoAdvance)
    }

    private fun skipNext(autoAdvance: Boolean, resetFailureCounter: Boolean) {
        if (resetFailureCounter) consecutiveFailures = 0
        val s = _state.value
        if (s.shuffleEnabled && s.queue.isNotEmpty() && shuffledOrder.size != s.queue.size) {
            syncShufflePointerToIndex(s.queue.size, s.currentIndex.coerceAtLeast(0))
        }
        val action = PlaybackQueueNavigator.resolveNextAction(
            currentIndex = s.currentIndex,
            queueSize = s.queue.size,
            repeatMode = s.repeatMode,
            shuffleEnabled = s.shuffleEnabled,
            autoAdvance = autoAdvance,
            shuffleOrder = shuffledOrder,
            shuffledPosition = shuffledPosition,
        )
        when (action) {
            QueueNavAction.RestartCurrent -> {
                hasPlayedCurrentTrack = false
                mediaController?.seekTo(0L)
                mediaController?.play()
                _state.update { it.copy(positionMs = 0L, errorMessage = null) }
            }
            is QueueNavAction.PlayIndex -> {
                if (s.shuffleEnabled && shuffledOrder.size == s.queue.size) {
                    val nextPos = shuffledOrder.indexOf(action.index)
                    if (nextPos >= 0) shuffledPosition = nextPos
                }
                jumpToQueueIndexInternal(action.index, keepShufflePointer = true)
            }
            QueueNavAction.StopAtEnd -> {
                if (autoAdvance) {
                    _state.update { it.copy(isPlaying = false, isBuffering = false) }
                }
            }
        }
    }

    fun skipPrevious() {
        consecutiveFailures = 0
        val s = _state.value
        if (s.shuffleEnabled && s.queue.isNotEmpty() && shuffledOrder.size != s.queue.size) {
            syncShufflePointerToIndex(s.queue.size, s.currentIndex.coerceAtLeast(0))
        }
        val currentPos = mediaController?.currentPosition?.coerceAtLeast(0L) ?: s.positionMs
        val action = PlaybackQueueNavigator.resolvePreviousAction(
            currentIndex = s.currentIndex,
            queueSize = s.queue.size,
            positionMs = currentPos,
            repeatMode = s.repeatMode,
            shuffleOrder = if (s.shuffleEnabled) shuffledOrder else emptyList(),
            shuffledPosition = if (s.shuffleEnabled) shuffledPosition else -1,
        )
        when (action) {
            QueueNavAction.RestartCurrent -> {
                hasPlayedCurrentTrack = false
                mediaController?.seekTo(0L)
                _state.update { it.copy(positionMs = 0L, errorMessage = null) }
            }
            is QueueNavAction.PlayIndex -> {
                if (s.shuffleEnabled && shuffledOrder.size == s.queue.size) {
                    val prevPos = shuffledOrder.indexOf(action.index)
                    if (prevPos >= 0) shuffledPosition = prevPos
                }
                jumpToQueueIndexInternal(action.index, keepShufflePointer = true)
            }
            QueueNavAction.StopAtEnd -> Unit
        }
    }

    fun toggleShuffle() {
        val s = _state.value
        val next = !s.shuffleEnabled
        if (next) {
            shuffledOrder = PlaybackQueueNavigator.buildShuffledOrder(
                queueSize = s.queue.size,
                currentIndex = s.currentIndex.coerceAtLeast(0),
            )
            shuffledPosition = if (shuffledOrder.isNotEmpty()) 0 else -1
        } else {
            shuffledOrder = emptyList()
            shuffledPosition = -1
        }
        mediaController?.shuffleModeEnabled = false
        _state.update { it.copy(shuffleEnabled = next) }
        scope.launch { preferencesRepository.setShuffleEnabled(next) }
        if (s.queue.isNotEmpty() && s.currentIndex >= 0) {
            prefetchNextTrack(s.queue, s.currentIndex)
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
        localCheckJob?.cancel()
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
            shuffleOrder = shuffledOrder,
            shuffledPosition = shuffledPosition,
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
        val existingState = _state.value

        val shouldRestoreQueue = existingState.queue.isEmpty() && controller.mediaItemCount > 0
        val restoredQueue = if (shouldRestoreQueue) {
            (0 until controller.mediaItemCount).mapNotNull { i ->
                val mi = controller.getMediaItemAt(i)
                trackRegistry[mi.mediaId] ?: mi.toFallbackTrack()
            }
        } else {
            existingState.queue
        }

        val active = if (shouldRestoreQueue) {
            item?.let { trackRegistry[it.mediaId] ?: it.toFallbackTrack() }
        } else {
            existingState.currentTrack ?: item?.let { trackRegistry[it.mediaId] ?: it.toFallbackTrack() }
        }

        val resolvedIndex = if (shouldRestoreQueue) {
            controller.currentMediaItemIndex.coerceAtLeast(0)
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
