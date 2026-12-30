package com.example.domain.model

import kotlin.math.abs

sealed interface QueueNavAction {
    data object RestartCurrent : QueueNavAction
    data class PlayIndex(val index: Int) : QueueNavAction
    data object StopAtEnd : QueueNavAction
}

/**
 * Pure Kotlin queue navigation logic shared by PlaybackController and unit tests.
 */
object PlaybackQueueNavigator {
    const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L

    fun resolvePreviousAction(
        currentIndex: Int,
        queueSize: Int,
        positionMs: Long,
        repeatMode: RepeatModeOption,
    ): QueueNavAction {
        if (queueSize <= 0 || currentIndex < 0) return QueueNavAction.RestartCurrent
        if (positionMs > PREVIOUS_RESTART_THRESHOLD_MS) return QueueNavAction.RestartCurrent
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
        randomIndexProvider: (bound: Int) -> Int = { bound -> kotlin.random.Random.nextInt(bound) },
    ): QueueNavAction {
        if (queueSize <= 0 || currentIndex < 0) return QueueNavAction.StopAtEnd
        if (autoAdvance && repeatMode == RepeatModeOption.ONE) {
            return QueueNavAction.RestartCurrent
        }
        if (shuffleEnabled && queueSize > 1) {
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
    ): Int? {
        if (queueSize <= 1 || currentIndex < 0 || shuffleEnabled) return null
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
