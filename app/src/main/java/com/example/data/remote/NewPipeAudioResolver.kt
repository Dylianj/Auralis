package com.example.data.remote

import com.example.domain.model.AudioStreamCandidate
import com.example.domain.model.DownloadQuality
import com.example.domain.model.StreamInfo
import com.example.domain.model.StreamQualitySelector
import com.example.domain.model.resolveAudioMimeAndExtension
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.io.IOException

/**
 * Resolves playable audio stream URLs via NewPipeExtractor using the shared OkHttpClient.
 * Used exclusively by [YouTubeMusicSourceRepository.getStreamInfo]; search/browse/albums
 * continue using YouTube Music InnerTube directly.
 */
class NewPipeAudioResolver(
    private val httpClient: OkHttpClient,
) {
    private fun ensureInitialized() {
        if (NewPipe.getDownloader() == null) {
            synchronized(INIT_LOCK) {
                if (NewPipe.getDownloader() == null) {
                    NewPipe.init(NewPipeOkHttpDownloader(httpClient))
                }
            }
        }
    }

    fun resolveAudioStream(
        videoId: String,
        preferredQuality: DownloadQuality,
    ): Result<StreamInfo> {
        return try {
            ensureInitialized()
            val watchUrl = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(watchUrl)
            extractor.fetchPage()
            val streamInfo = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(extractor)
            val chosen = selectBestAudioStream(streamInfo.audioStreams, preferredQuality)
                ?: return Result.failure(IOException("Sin flujo de audio progresivo directo."))

            val streamUrl = chosen.content.orEmpty()
            if (!streamUrl.startsWith("https://")) {
                return Result.failure(IOException("URL de audio inválida."))
            }

            val mediaFormat = chosen.format
            val rawMime = mediaFormat?.mimeType
            val fallbackExt = when (mediaFormat) {
                MediaFormat.M4A -> "m4a"
                MediaFormat.WEBMA, MediaFormat.WEBMA_OPUS, MediaFormat.OPUS -> "webm"
                MediaFormat.MP3 -> "mp3"
                else -> mediaFormat?.suffix?.takeIf { it.isNotBlank() } ?: "m4a"
            }
            val (mimeType, fileExt) = resolveAudioMimeAndExtension(rawMime, fallbackExt)
            val bitrateKbps = chosen.averageBitrate.takeIf { it > 0 } ?: preferredQuality.bitrateKbps

            Result.success(
                StreamInfo(
                    trackId = videoId,
                    streamUrl = streamUrl,
                    mimeType = mimeType,
                    bitrateKbps = bitrateKbps,
                    fileExtension = fileExt,
                    userAgent = NewPipeOkHttpDownloader.DEFAULT_USER_AGENT,
                    headers = emptyMap(),
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val detail = e.message?.trim().takeIf { !it.isNullOrEmpty() } ?: e.javaClass.simpleName
            Result.failure(IOException(detail, e))
        }
    }

    companion object {
        private val INIT_LOCK = Any()

        internal fun selectBestAudioStream(
            streams: List<AudioStream>,
            preferredQuality: DownloadQuality,
        ): AudioStream? {
            // Strictly discard streams without direct HTTPS URL or non-PROGRESSIVE_HTTP delivery
            val progressive = streams.filter { stream ->
                val content = stream.content.orEmpty()
                content.startsWith("https://") && stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
            }
            if (progressive.isEmpty()) return null

            val candidates = progressive.map { stream ->
                val format = stream.format
                val isM4a = format == MediaFormat.M4A ||
                    format?.mimeType?.contains("mp4", ignoreCase = true) == true
                val isOpus = format == MediaFormat.WEBMA_OPUS ||
                    format == MediaFormat.OPUS ||
                    format == MediaFormat.WEBMA ||
                    format?.mimeType?.contains("webm", ignoreCase = true) == true ||
                    format?.mimeType?.contains("opus", ignoreCase = true) == true
                AudioStreamCandidate(
                    payload = stream,
                    bitrateKbps = stream.averageBitrate.coerceAtLeast(0),
                    isM4a = isM4a,
                    isOpusOrWebm = isOpus,
                )
            }
            return StreamQualitySelector.selectBest(candidates, preferredQuality)
        }
    }
}
