package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe registry mapping resolved stream URLs to the exact User-Agent and headers
 * required by the InnerTube client that issued them (prevents HTTP 403 on playback).
 * Never logs header or cookie values.
 */
object PlaybackHeaderRegistry {

    data class StreamRequestConfig(
        val userAgent: String,
        val headers: Map<String, String> = emptyMap(),
    )

    private val urlConfigs = ConcurrentHashMap<String, StreamRequestConfig>()

    @Volatile
    private var lastConfig: StreamRequestConfig = StreamRequestConfig(userAgent = "")

    fun register(streamUrl: String, userAgent: String, headers: Map<String, String>) {
        if (streamUrl.isBlank()) return
        val cfg = StreamRequestConfig(userAgent = userAgent, headers = headers)
        urlConfigs[streamUrl] = cfg
        lastConfig = cfg
    }

    fun clear() {
        urlConfigs.clear()
        lastConfig = StreamRequestConfig(userAgent = "")
    }

    fun resolve(url: String?): StreamRequestConfig {
        if (url != null) {
            urlConfigs[url]?.let { return it }
        }
        return lastConfig
    }

    @OptIn(UnstableApi::class)
    fun createDataSourceFactory(): DataSource.Factory {
        return DataSource.Factory {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
            val cfg = lastConfig
            if (cfg.userAgent.isNotBlank()) {
                httpFactory.setUserAgent(cfg.userAgent)
            }
            if (cfg.headers.isNotEmpty()) {
                httpFactory.setDefaultRequestProperties(cfg.headers)
            }
            httpFactory.createDataSource()
        }
    }
}
