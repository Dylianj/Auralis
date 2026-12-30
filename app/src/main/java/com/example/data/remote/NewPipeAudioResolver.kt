package com.example.data.remote

import com.example.domain.model.DownloadQuality
import com.example.domain.model.StreamInfo
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.io.IOException
import kotlin.math.abs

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
                ?: return Result.failure(IOException("Sin flujo de audio directo."))

            val streamUrl = chosen.content.orEmpty()
            if (!streamUrl.startsWith("https://")) {
                return Result.failure(IOException("URL de audio inválida."))
            }

            val mediaFormat = chosen.format
            val mimeType = mediaFormat?.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mp4"
            val fileExt = when (mediaFormat) {
                MediaFormat.M4A -> "m4a"
                MediaFormat.WEBMA, MediaFormat.WEBMA_OPUS, MediaFormat.OPUS -> "webm"
                MediaFormat.MP3 -> "mp3"
                else -> mediaFormat?.suffix?.takeIf { it.isNotBlank() } ?: "m4a"
            }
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
            val progressive = streams.filter { stream ->
                val content = stream.content.orEmpty()
                content.startsWith("https://") &&
                    (stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP || stream.deliveryMethod == null)
            }
            if (progressive.isEmpty()) return null

            val isPreferredCodec: (AudioStream) -> Boolean = { s ->
                s.format == MediaFormat.M4A ||
                    s.format == MediaFormat.WEBMA_OPUS ||
                    s.format == MediaFormat.OPUS ||
                    s.format == MediaFormat.WEBMA
            }

            return when (preferredQuality) {
                DownloadQuality.BEST -> progressive.maxWithOrNull(
                    compareBy<AudioStream> { isPreferredCodec(it) }
                        .thenBy { it.averageBitrate },
                )
                DownloadQuality.HIGH,
                DownloadQuality.STANDARD,
                -> {
                    val target = preferredQuality.bitrateKbps
                    val underCap = progressive.filter { it.averageBitrate in 1..target }
                    if (underCap.isNotEmpty()) {
                        underCap.maxWithOrNull(
                            compareBy<AudioStream> { isPreferredCodec(it) }
                                .thenBy { it.averageBitrate },
                        )
                    } else {
                        progressive.minWithOrNull(
                            compareBy<AudioStream> { !isPreferredCodec(it) }
                                .thenBy { abs(it.averageBitrate - target) },
                        )
                    }
                }
            }
        }
    }
}
