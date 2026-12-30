package com.example.di

import android.content.Context
import com.example.data.download.TrackDownloadScheduler
import com.example.data.local.db.AuralisDao
import com.example.data.local.db.AuralisDatabase
import com.example.data.local.media.MediaStoreAudioScanner
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.LrclibLyricsRepository
import com.example.data.remote.YouTubeMusicSourceRepository
import com.example.data.repository.LibraryRepository
import com.example.data.update.GitHubUpdateRepository
import com.example.domain.repository.MusicSourceRepository
import com.example.playback.PlaybackController
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Manual dependency injection container for Auralis.
 * YouTube Music (InnerTube) is the sole online source implementation.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val database: AuralisDatabase by lazy {
        AuralisDatabase.create(appContext)
    }

    val dao: AuralisDao by lazy {
        database.auralisDao()
    }

    val preferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext)
    }

    val mediaStoreScanner: MediaStoreAudioScanner by lazy {
        MediaStoreAudioScanner(appContext)
    }

    val youtubeMusicSourceRepository: YouTubeMusicSourceRepository by lazy {
        YouTubeMusicSourceRepository(
            context = appContext,
            httpClient = okHttpClient,
            preferencesRepository = preferencesRepository,
        )
    }

    val musicSourceRepository: MusicSourceRepository
        get() = youtubeMusicSourceRepository

    val lyricsRepository: LrclibLyricsRepository by lazy {
        LrclibLyricsRepository(
            dao = dao,
            httpClient = okHttpClient,
        )
    }

    val libraryRepository: LibraryRepository by lazy {
        LibraryRepository(
            dao = dao,
            mediaStoreScanner = mediaStoreScanner,
        )
    }

    val downloadScheduler: TrackDownloadScheduler by lazy {
        TrackDownloadScheduler(
            context = appContext,
            dao = dao,
        )
    }

    val playbackController: PlaybackController by lazy {
        PlaybackController(
            context = appContext,
            preferencesRepository = preferencesRepository,
            lyricsRepository = lyricsRepository,
            musicSourceRepository = youtubeMusicSourceRepository,
        )
    }

    val updateRepository: GitHubUpdateRepository by lazy {
        GitHubUpdateRepository(
            context = appContext,
            httpClient = okHttpClient,
        )
    }
}
