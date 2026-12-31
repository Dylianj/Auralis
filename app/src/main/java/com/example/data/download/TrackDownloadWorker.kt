package com.example.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.AuralisApplication
import com.example.R
import com.example.data.local.db.DownloadQueueEntity
import com.example.data.local.db.DownloadedTrackEntity
import com.example.domain.model.DownloadQuality
import com.example.domain.model.DownloadQueueItem
import com.example.domain.model.DownloadQueueState
import com.example.domain.model.DownloadStatus
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Serial queue processor: downloads strictly ONE item at a time from Room `download_queue`
 * to prevent throttling and keep progress/status synchronized in real time.
 */
class TrackDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as AuralisApplication).container
        val dao = container.dao
        ensureChannel()
        dao.resetInterruptedDownloadsToPending()

        var processedCount = 0

        while (!isStopped) {
            val item = dao.getNextPendingQueueItem() ?: break
            processedCount++
            val quality = DownloadQuality.fromBitrateKbps(item.qualityKbps)
            val notificationId = QUEUE_NOTIFICATION_ID

            dao.updateQueueProgress(
                id = item.id,
                status = DownloadQueueState.DOWNLOADING.name,
                progress = 0,
                errorMessage = null,
            )
            trySetForeground(notificationId, item.title, 0, quality)

            val source = container.musicSourceRepository
            val normalizedAlbum = TrackValidators.normalizeAlbumName(item.album)

            val track = Track(
                id = "online_${item.trackId}",
                remoteTrackId = item.trackId,
                title = item.title,
                artist = item.artist,
                album = normalizedAlbum,
                durationMs = item.durationMs,
                artworkUrl = item.artworkUrl,
                contentUri = item.streamUrl,
                sourceType = TrackSourceType.ONLINE,
            )

            try {
                val result = source.downloadTrack(
                    track = track,
                    quality = quality,
                    onProgress = { percent ->
                        if (isStopped) throw CancellationException("Worker detenido")
                        val fresh = dao.getQueueItemById(item.id)
                        if (fresh?.status == DownloadQueueState.CANCELLED.name) {
                            throw CancellationException("Descarga cancelada por el usuario")
                        }
                        dao.updateQueueProgress(
                            id = item.id,
                            status = DownloadQueueState.DOWNLOADING.name,
                            progress = percent.coerceIn(0, 100),
                            errorMessage = null,
                        )
                        updateNotification(notificationId, item.title, percent, quality)
                    },
                )

                val latest = dao.getQueueItemById(item.id)
                if (latest?.status == DownloadQueueState.CANCELLED.name) {
                    continue
                }

                result.fold(
                    onSuccess = { downloaded ->
                        val finalAlbum = TrackValidators.normalizeAlbumName(downloaded.album.ifBlank { normalizedAlbum })
                        val realFileName = downloaded.displayName?.takeIf { it.isNotBlank() } ?: downloaded.title
                        val resolvedMediaStoreId = downloaded.mediaStoreId
                            ?: TrackValidators.extractTrailingMediaStoreId(downloaded.contentUri)
                        val entity = DownloadedTrackEntity(
                            remoteTrackId = item.trackId,
                            trackKey = TrackValidators.buildTrackKey(downloaded.artist, downloaded.title),
                            title = downloaded.title,
                            artist = downloaded.artist,
                            album = finalAlbum,
                            durationMs = downloaded.durationMs,
                            artworkUrl = downloaded.artworkUrl,
                            mediaStoreUri = downloaded.contentUri,
                            relativePath = downloaded.relativePath.orEmpty(),
                            fileName = realFileName,
                            qualityKbps = downloaded.qualityKbps ?: quality.bitrateKbps,
                            fileSizeBytes = downloaded.fileSizeBytes,
                            mimeType = downloaded.mimeType,
                            downloadedAtUtcMs = downloaded.addedAtUtcMs,
                            mediaStoreId = resolvedMediaStoreId,
                        )
                        dao.upsertDownloadedTrack(entity)
                        dao.updateQueueProgress(
                            id = item.id,
                            status = DownloadQueueState.COMPLETED.name,
                            progress = 100,
                            errorMessage = null,
                        )
                        postFinalNotification(
                            notificationId = (item.id % 40_000L).toInt() + 10_000,
                            title = applicationContext.getString(R.string.download_notif_done, item.title),
                            body = "$finalAlbum · Music/Auralis/ (${quality.shortLabel})",
                            isError = false,
                        )
                    },
                    onFailure = { error ->
                        val msg = error.message ?: "Error al descargar la pista"
                        dao.updateQueueProgress(
                            id = item.id,
                            status = DownloadQueueState.FAILED.name,
                            progress = 0,
                            errorMessage = msg,
                        )
                        postFinalNotification(
                            notificationId = (item.id % 40_000L).toInt() + 10_000,
                            title = applicationContext.getString(R.string.download_notif_error, item.title),
                            body = msg,
                            isError = true,
                        )
                    },
                )
            } catch (ce: CancellationException) {
                val fresh = dao.getQueueItemById(item.id)
                if (fresh?.status == DownloadQueueState.CANCELLED.name) {
                    continue
                }
                if (isStopped) {
                    dao.updateQueueProgress(
                        id = item.id,
                        status = DownloadQueueState.PENDING.name,
                        progress = 0,
                        errorMessage = null,
                    )
                    throw ce
                }
                dao.updateQueueProgress(
                    id = item.id,
                    status = DownloadQueueState.CANCELLED.name,
                    progress = 0,
                    errorMessage = "Cancelada",
                )
            } catch (e: Exception) {
                val msg = e.message ?: "Error inesperado durante la descarga."
                dao.updateQueueProgress(
                    id = item.id,
                    status = DownloadQueueState.FAILED.name,
                    progress = 0,
                    errorMessage = msg,
                )
            }
        }

        return Result.success(workDataOf("processed_count" to processedCount))
    }

    private fun ensureChannel() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = applicationContext.getString(R.string.download_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildProgressNotification(
        title: String,
        progress: Int,
        quality: DownloadQuality,
    ) = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(applicationContext.getString(R.string.download_notif_title, title))
        .setContentText("${quality.shortLabel} · $progress%")
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
        .build()

    private suspend fun trySetForeground(
        notificationId: Int,
        title: String,
        progress: Int,
        quality: DownloadQuality,
    ) {
        val notification = buildProgressNotification(title, progress, quality)
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
        runCatching { setForeground(info) }
    }

    private fun updateNotification(
        notificationId: Int,
        title: String,
        progress: Int,
        quality: DownloadQuality,
    ) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            manager.notify(notificationId, buildProgressNotification(title, progress, quality))
        }
    }

    private fun postFinalNotification(
        notificationId: Int,
        title: String,
        body: String,
        isError: Boolean,
    ) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(
                if (isError) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done,
            )
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(notificationId, notification) }
    }

    companion object {
        const val CHANNEL_ID = "auralis_downloads"
        const val UNIQUE_QUEUE_WORK_NAME = "auralis_serial_download_queue"
        private const val QUEUE_NOTIFICATION_ID = 2042
    }
}

class TrackDownloadScheduler(
    private val context: Context,
    private val dao: com.example.data.local.db.AuralisDao,
) {
    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

    fun observeQueue(): Flow<List<DownloadQueueItem>> =
        dao.observeDownloadQueue().map { list ->
            list.map { entity ->
                DownloadQueueItem(
                    id = entity.id,
                    trackId = entity.trackId,
                    title = entity.title,
                    artist = entity.artist,
                    album = entity.album,
                    artworkUrl = entity.artworkUrl,
                    qualityKbps = entity.qualityKbps,
                    status = DownloadQueueState.fromName(entity.status),
                    progress = entity.progress,
                    errorMessage = entity.errorMessage,
                    createdAtEpochMs = entity.createdAtEpochMs,
                    durationMs = entity.durationMs,
                    streamUrl = entity.streamUrl,
                    sourceProvider = entity.sourceProvider,
                )
            }
        }

    fun observeDownloadStatuses(): Flow<Map<String, DownloadStatus>> =
        observeQueue().map { items ->
            val map = mutableMapOf<String, DownloadStatus>()
            for (item in items) {
                if (item.trackId in map) continue
                val quality = DownloadQuality.fromBitrateKbps(item.qualityKbps)
                map[item.trackId] = when (item.status) {
                    DownloadQueueState.PENDING -> DownloadStatus.Enqueued(quality)
                    DownloadQueueState.DOWNLOADING -> DownloadStatus.Running(item.progress, quality)
                    DownloadQueueState.COMPLETED -> DownloadStatus.Completed("", quality)
                    DownloadQueueState.FAILED -> DownloadStatus.Failed(
                        item.errorMessage ?: "Error al descargar",
                        quality,
                    )
                    DownloadQueueState.CANCELLED -> DownloadStatus.Failed(
                        "Descarga cancelada",
                        quality,
                    )
                }
            }
            map
        }

    suspend fun enqueue(
        track: Track,
        quality: DownloadQuality,
    ) {
        enqueueBatch(listOf(track), quality)
    }

    suspend fun enqueueBatch(
        tracks: List<Track>,
        quality: DownloadQuality,
    ): Int {
        if (tracks.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val entities = tracks.mapIndexedNotNull { idx, track ->
            val remoteId = (track.remoteTrackId ?: track.id.removePrefix("online_")).trim()
            if (remoteId.isEmpty()) return@mapIndexedNotNull null
            DownloadQueueEntity(
                trackId = remoteId,
                title = track.title,
                artist = track.artist,
                album = TrackValidators.normalizeAlbumName(track.album),
                artworkUrl = track.artworkUrl,
                qualityKbps = quality.bitrateKbps,
                status = DownloadQueueState.PENDING.name,
                progress = 0,
                errorMessage = null,
                createdAtEpochMs = now + idx,
                durationMs = track.durationMs,
                streamUrl = track.contentUri,
                sourceProvider = "youtube_music",
            )
        }
        if (entities.isEmpty()) return 0
        dao.insertQueueItems(entities)
        kickQueueProcessor()
        return entities.size
    }

    suspend fun cancelItem(itemId: Long) {
        dao.updateQueueStatus(
            id = itemId,
            status = DownloadQueueState.CANCELLED.name,
            errorMessage = "Cancelada por el usuario",
        )
    }

    suspend fun retryItem(itemId: Long) {
        dao.resetQueueItemToPending(itemId)
        kickQueueProcessor()
    }

    suspend fun removeItem(itemId: Long) {
        dao.deleteQueueItem(itemId)
    }

    suspend fun clearCompleted() {
        dao.clearCompletedQueueItems()
    }

    suspend fun clearFailedAndCancelled() {
        dao.clearFailedAndCancelledQueueItems()
    }

    private fun kickQueueProcessor() {
        val request = OneTimeWorkRequestBuilder<TrackDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()

        workManager.enqueueUniqueWork(
            TrackDownloadWorker.UNIQUE_QUEUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }
}
