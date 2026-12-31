package com.example.domain.model

import kotlin.math.abs

sealed interface QueueNavAction {
    data object RestartCurrent : QueueNavAction
    data class PlayIndex(val index: Int) : QueueNavAction
    data object StopAtEnd : QueueNavAction
}

/**
 * Immutable queue state separating [originalQueue] from [activeQueue] (the visible and navigated order).
 * Mirrors YouTube Music shuffle behavior:
 * - Turning shuffle ON keeps the current song playing at index 0 and permutes the rest.
 * - Next/Previous strictly traverse [activeQueue] indices without re-shuffling.
 * - Turning shuffle OFF restores [originalQueue] at the exact index of the currently playing song.
 */
data class PlaybackQueueState(
    val originalQueue: List<Track> = emptyList(),
    val activeQueue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val shuffleEnabled: Boolean = false,
    val lastShuffledIds: List<String> = emptyList(),
) {
    val currentTrack: Track?
        get() = activeQueue.getOrNull(currentIndex)
}

/**
 * Pure Kotlin queue navigation logic shared by PlaybackController and unit tests.
 */
object PlaybackQueueNavigator {
    const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L
    const val ENDED_POSITION_TOLERANCE_MS = 2_500L
    const val MAX_CONSECUTIVE_FAILURES = 3

    /**
     * Reorders [sourceList] so that [selected] is placed at index 0,
     * followed by the remaining tracks in their original order.
     */
    fun buildQueueStartingWith(selected: Track, sourceList: List<Track>): List<Track> {
        if (sourceList.isEmpty()) return listOf(selected)
        val idx = sourceList.indexOfFirst { it.id == selected.id }
        if (idx < 0) return listOf(selected) + sourceList
        if (idx == 0) return sourceList
        val picked = sourceList[idx]
        val rest = sourceList.filterIndexed { i, _ -> i != idx }
        return listOf(picked) + rest
    }

    /**
     * Builds initial [PlaybackQueueState] with [selected] at index 0.
     * If [shuffleEnabled] is true, [activeQueue] pins [selected] at 0 and shuffles the remaining tracks.
     */
    fun startQueue(
        selected: Track,
        sourceList: List<Track>,
        shuffleEnabled: Boolean,
        random: kotlin.random.Random = kotlin.random.Random.Default,
    ): PlaybackQueueState {
        val original = buildQueueStartingWith(selected, sourceList)
        if (!shuffleEnabled || original.size <= 1) {
            return PlaybackQueueState(
                originalQueue = original,
                activeQueue = original,
                currentIndex = 0,
                shuffleEnabled = shuffleEnabled,
                lastShuffledIds = emptyList(),
            )
        }
        val first = original.first()
        val remaining = original.drop(1).toMutableList()
        remaining.shuffle(random)
        val active = listOf(first) + remaining
        return PlaybackQueueState(
            originalQueue = original,
            activeQueue = active,
            currentIndex = 0,
            shuffleEnabled = true,
            lastShuffledIds = active.map { it.id },
        )
    }

    /**
     * Toggles shuffle without interrupting or changing the currently playing track:
     * - OFF -> ON: pins currentTrack at index 0 of activeQueue and generates a fresh permutation
     *   (guaranteed distinct from [state.lastShuffledIds] whenever queue size > 2).
     * - ON -> OFF: restores activeQueue = originalQueue at the index of currentTrack.
     */
    fun toggleShuffle(
        state: PlaybackQueueState,
        random: kotlin.random.Random = kotlin.random.Random.Default,
    ): PlaybackQueueState {
        val nextEnabled = !state.shuffleEnabled
        val current = state.currentTrack
        if (current == null || state.originalQueue.isEmpty()) {
            return state.copy(shuffleEnabled = nextEnabled)
        }
        if (nextEnabled) {
            val remaining = state.originalQueue.filterNot { it.id == current.id }
            if (remaining.isEmpty()) {
                return state.copy(
                    activeQueue = listOf(current),
                    currentIndex = 0,
                    shuffleEnabled = true,
                    lastShuffledIds = listOf(current.id),
                )
            }
            var shuffled = remaining.toMutableList().apply { shuffle(random) }.toList()
            if (remaining.size >= 2 && state.lastShuffledIds.isNotEmpty()) {
                var attempts = 0
                while (attempts < 6 && (listOf(current.id) + shuffled.map { it.id }) == state.lastShuffledIds) {
                    shuffled = remaining.toMutableList().apply { shuffle(random) }.toList()
                    attempts++
                }
                if ((listOf(current.id) + shuffled.map { it.id }) == state.lastShuffledIds) {
                    shuffled = shuffled.drop(1) + shuffled.first()
                }
            }
            val newActive = listOf(current) + shuffled
            return state.copy(
                activeQueue = newActive,
                currentIndex = 0,
                shuffleEnabled = true,
                lastShuffledIds = newActive.map { it.id },
            )
        } else {
            val restoredIndex = state.originalQueue.indexOfFirst { it.id == current.id }
                .takeIf { it >= 0 } ?: 0
            return state.copy(
                activeQueue = state.originalQueue,
                currentIndex = restoredIndex,
                shuffleEnabled = false,
            )
        }
    }

    /**
     * Replaces a track (e.g., once its online stream URL is resolved) in both queues without disturbing order.
     */
    fun replaceTrack(state: PlaybackQueueState, updatedTrack: Track): PlaybackQueueState {
        val updatedOriginal = state.originalQueue.map { if (it.id == updatedTrack.id) updatedTrack else it }
        val updatedActive = state.activeQueue.map { if (it.id == updatedTrack.id) updatedTrack else it }
        return state.copy(originalQueue = updatedOriginal, activeQueue = updatedActive)
    }

    /**
     * Advances strictly along [PlaybackQueueState.activeQueue] indices without altering [activeQueue].
     */
    fun navigateNext(
        state: PlaybackQueueState,
        repeatMode: RepeatModeOption,
        autoAdvance: Boolean,
    ): QueueNavAction {
        val size = state.activeQueue.size
        if (size <= 0 || state.currentIndex !in 0 until size) return QueueNavAction.StopAtEnd
        if (autoAdvance && repeatMode == RepeatModeOption.ONE) {
            return QueueNavAction.RestartCurrent
        }
        return when {
            state.currentIndex + 1 < size -> QueueNavAction.PlayIndex(state.currentIndex + 1)
            repeatMode == RepeatModeOption.ALL -> QueueNavAction.PlayIndex(0)
            else -> QueueNavAction.StopAtEnd
        }
    }

    /**
     * Steps backward strictly along [PlaybackQueueState.activeQueue] indices without altering [activeQueue].
     */
    fun navigatePrevious(
        state: PlaybackQueueState,
        positionMs: Long,
        repeatMode: RepeatModeOption,
    ): QueueNavAction {
        val size = state.activeQueue.size
        if (size <= 0 || state.currentIndex !in 0 until size) return QueueNavAction.RestartCurrent
        if (positionMs > PREVIOUS_RESTART_THRESHOLD_MS) return QueueNavAction.RestartCurrent
        return when {
            state.currentIndex > 0 -> QueueNavAction.PlayIndex(state.currentIndex - 1)
            repeatMode == RepeatModeOption.ALL -> QueueNavAction.PlayIndex(size - 1)
            else -> QueueNavAction.RestartCurrent
        }
    }

    /**
     * Resolves the next index to prefetch from [PlaybackQueueState.activeQueue].
     */
    fun resolvePrefetchIndex(
        state: PlaybackQueueState,
        repeatMode: RepeatModeOption,
    ): Int? {
        val size = state.activeQueue.size
        if (size <= 1 || state.currentIndex !in 0 until size) return null
        return when {
            state.currentIndex + 1 < size -> state.currentIndex + 1
            repeatMode == RepeatModeOption.ALL -> 0
            else -> null
        }
    }

    /**
     * Creates a deterministic shuffled order of queue indices with [currentIndex] pinned at position 0.
     */
    fun buildShuffledOrder(
        queueSize: Int,
        currentIndex: Int,
        random: kotlin.random.Random = kotlin.random.Random.Default,
    ): List<Int> {
        if (queueSize <= 0) return emptyList()
        val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)
        val remaining = (0 until queueSize).filter { it != safeCurrent }.toMutableList()
        remaining.shuffle(random)
        return listOf(safeCurrent) + remaining
    }

    /**
     * Guards STATE_ENDED auto-advance so focus changes, transient errors, or background resumes
     * cannot skip tracks prematurely.
     */
    fun shouldAutoAdvanceOnEnded(
        hasPlayedCurrentTrack: Boolean,
        durationMs: Long,
        positionMs: Long,
        toleranceMs: Long = ENDED_POSITION_TOLERANCE_MS,
    ): Boolean {
        if (!hasPlayedCurrentTrack || durationMs <= 0L) return false
        val threshold = (durationMs - toleranceMs).coerceAtLeast(0L)
        return positionMs >= threshold
    }

    fun shouldAutoSkipAfterFailure(
        queueSize: Int,
        consecutiveFailures: Int,
    ): Boolean {
        return queueSize > 1 && consecutiveFailures < MAX_CONSECUTIVE_FAILURES
    }

    fun resolvePreviousAction(
        currentIndex: Int,
        queueSize: Int,
        positionMs: Long,
        repeatMode: RepeatModeOption,
        shuffleOrder: List<Int> = emptyList(),
        shuffledPosition: Int = -1,
    ): QueueNavAction {
        if (queueSize <= 0 || currentIndex < 0) return QueueNavAction.RestartCurrent
        if (positionMs > PREVIOUS_RESTART_THRESHOLD_MS) return QueueNavAction.RestartCurrent
        if (shuffleOrder.isNotEmpty() && shuffledPosition in shuffleOrder.indices) {
            return when {
                shuffledPosition > 0 -> QueueNavAction.PlayIndex(shuffleOrder[shuffledPosition - 1])
                repeatMode == RepeatModeOption.ALL -> QueueNavAction.PlayIndex(shuffleOrder.last())
                else -> QueueNavAction.RestartCurrent
            }
        }
        return when {
            currentIndex > 0 -> QueueNavAction.PlayIndex(currentIndex - 1)
            repeatMode == RepeatModeOption.ALL -> QueueNavAction.PlayIndex(queueSize - 1)
            else -> QueueNavAction.RestartCurrent
        }
    }

    fun resolveNextAction(
        currentIndex: Int,
        queueSize: Int,
        repeatMode: RepeatModeOption,
        shuffleEnabled: Boolean,
        autoAdvance: Boolean,
        shuffleOrder: List<Int> = emptyList(),
        shuffledPosition: Int = -1,
        randomIndexProvider: (bound: Int) -> Int = { bound -> kotlin.random.Random.nextInt(bound) },
    ): QueueNavAction {
        if (queueSize <= 0 || currentIndex < 0) return QueueNavAction.StopAtEnd
        if (autoAdvance && repeatMode == RepeatModeOption.ONE) {
            return QueueNavAction.RestartCurrent
        }
        if (shuffleEnabled && queueSize > 1) {
            if (shuffleOrder.size == queueSize && shuffledPosition in shuffleOrder.indices) {
                return when {
                    shuffledPosition + 1 < shuffleOrder.size ->
                        QueueNavAction.PlayIndex(shuffleOrder[shuffledPosition + 1])
                    repeatMode == RepeatModeOption.ALL ->
                        QueueNavAction.PlayIndex(shuffleOrder.first())
                    else -> QueueNavAction.StopAtEnd
                }
            }
            var candidate = randomIndexProvider(queueSize).coerceIn(0, queueSize - 1)
            if (candidate == currentIndex) {
                candidate = (candidate + 1) % queueSize
            }
            return QueueNavAction.PlayIndex(candidate)
        }
        return when {
            currentIndex + 1 < queueSize -> QueueNavAction.PlayIndex(currentIndex + 1)
            repeatMode == RepeatModeOption.ALL -> QueueNavAction.PlayIndex(0)
            else -> QueueNavAction.StopAtEnd
        }
    }

    fun resolvePrefetchIndex(
        currentIndex: Int,
        queueSize: Int,
        repeatMode: RepeatModeOption,
        shuffleEnabled: Boolean,
        shuffleOrder: List<Int> = emptyList(),
        shuffledPosition: Int = -1,
    ): Int? {
        if (queueSize <= 1 || currentIndex < 0) return null
        if (shuffleEnabled) {
            if (shuffleOrder.size != queueSize || shuffledPosition !in shuffleOrder.indices) return null
            return when {
                shuffledPosition + 1 < shuffleOrder.size -> shuffleOrder[shuffledPosition + 1]
                repeatMode == RepeatModeOption.ALL -> shuffleOrder.first()
                else -> null
            }
        }
        return when {
            currentIndex + 1 < queueSize -> currentIndex + 1
            repeatMode == RepeatModeOption.ALL -> 0
            else -> null
        }
    }
}

data class AudioStreamCandidate<T>(
    val payload: T,
    val bitrateKbps: Int,
    val isM4a: Boolean,
    val isOpusOrWebm: Boolean,
)

/**
 * Pure Kotlin stream quality selector that NEVER rejects a track because available bitrates
 * are lower/higher than the requested target. Prioritizes M4A/MP4 for Android/MediaStore
 * compatibility, with seamless fallback to Opus/WebM.
 */
object StreamQualitySelector {
    fun <T> selectBest(
        candidates: List<AudioStreamCandidate<T>>,
        preferredQuality: DownloadQuality,
    ): T? {
        if (candidates.isEmpty()) return null
        val chosen = when (preferredQuality) {
            DownloadQuality.BEST -> candidates.maxWithOrNull(
                compareBy<AudioStreamCandidate<T>> { it.isM4a }
                    .thenBy { it.isOpusOrWebm }
                    .thenBy { it.bitrateKbps },
            )
            DownloadQuality.HIGH,
            DownloadQuality.STANDARD,
            -> {
                val target = preferredQuality.bitrateKbps
                candidates.minWithOrNull(
                    compareBy<AudioStreamCandidate<T>> { abs(it.bitrateKbps - target) > 40 }
                        .thenBy { !it.isM4a }
                        .thenBy { !it.isOpusOrWebm }
                        .thenBy { abs(it.bitrateKbps - target) },
                )
            }
        }
        return chosen?.payload
    }
}

/**
 * Plans sequential HTTP Range download chunks to avoid googlevideo throttling.
 */
object DownloadChunkPlanner {
    const val DEFAULT_CHUNK_SIZE_BYTES = 2L * 1024L * 1024L // 2 MB
    const val IO_BUFFER_SIZE_BYTES = 65_536 // 64 KB

    fun planRanges(
        totalBytes: Long,
        chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
    ): List<LongRange> {
        if (totalBytes <= 0L) return emptyList()
        val safeChunk = chunkSizeBytes.coerceAtLeast(1L)
        val ranges = mutableListOf<LongRange>()
        var start = 0L
        while (start < totalBytes) {
            val end = (start + safeChunk - 1L).coerceAtMost(totalBytes - 1L)
            ranges += start..end
            start = end + 1L
        }
        return ranges
    }
}

/**
 * Maps real HTTP/stream MIME types to compatible Android/MediaStore MIME type and file extension.
 */
fun resolveAudioMimeAndExtension(
    rawMimeType: String?,
    fallbackExtension: String = "m4a",
): Pair<String, String> {
    val cleanMime = rawMimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return when {
        cleanMime.contains("mp4") || cleanMime.contains("m4a") || cleanMime.contains("aac") ->
            "audio/mp4" to "m4a"
        cleanMime.contains("webm") || cleanMime.contains("opus") ->
            "audio/webm" to "webm"
        cleanMime.contains("mpeg") || cleanMime.contains("mp3") ->
            "audio/mpeg" to "mp3"
        cleanMime.contains("ogg") ->
            "audio/ogg" to "ogg"
        cleanMime.contains("flac") ->
            "audio/flac" to "flac"
        else -> {
            val ext = fallbackExtension.trim().lowercase().removePrefix(".").ifBlank { "m4a" }
            val mime = when (ext) {
                "webm", "opus" -> "audio/webm"
                "mp3" -> "audio/mpeg"
                "ogg" -> "audio/ogg"
                "flac" -> "audio/flac"
                else -> "audio/mp4"
            }
            mime to ext
        }
    }
}
