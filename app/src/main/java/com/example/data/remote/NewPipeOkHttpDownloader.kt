package com.example.data.remote

import okhttp3.OkHttpClient
import okhttp3.Request as OkHttpRequest
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

/**
 * OkHttp-backed [Downloader] for NewPipeExtractor.
 * Never logs headers, cookies, or authorization tokens.
 */
class NewPipeOkHttpDownloader(
    private val httpClient: OkHttpClient,
    private val defaultUserAgent: String = DEFAULT_USER_AGENT,
) : Downloader() {

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val url = request.url()
        val data = request.dataToSend()
        val headers = request.headers()

        val body = when {
            data != null -> data.toRequestBody(null)
            method.equals("POST", ignoreCase = true) -> ByteArray(0).toRequestBody(null)
            else -> null
        }

        val okBuilder = OkHttpRequest.Builder()
            .url(url)
            .method(method, body)

        var hasUserAgent = false
        for ((name, values) in headers) {
            if (name.equals("User-Agent", ignoreCase = true)) {
                hasUserAgent = true
            }
            if (values.size == 1) {
                okBuilder.header(name, values.first())
            } else {
                okBuilder.removeHeader(name)
                for (v in values) {
                    okBuilder.addHeader(name, v)
                }
            }
        }
        if (!hasUserAgent) {
            okBuilder.header("User-Agent", defaultUserAgent)
        }

        httpClient.newCall(okBuilder.build()).execute().use { okResponse ->
            val responseCode = okResponse.code
            val latestUrl = okResponse.request.url.toString()
            if (responseCode == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", latestUrl)
            }
            val responseBody = okResponse.body?.string().orEmpty()
            return Response(
                responseCode,
                okResponse.message,
                okResponse.headers.toMultimap(),
                responseBody,
                latestUrl,
            )
        }
    }

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    }
}
