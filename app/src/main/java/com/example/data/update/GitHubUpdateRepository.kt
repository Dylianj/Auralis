package com.example.data.update

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Queries GitHub Releases for newer APKs and downloads release assets into cacheDir/updates/.
 */
class GitHubUpdateRepository(
    private val context: Context,
    private val httpClient: OkHttpClient,
) {

    suspend fun fetchLatestRelease(): Result<GitHubReleaseInfo> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(GitHubUpdateConfig.LATEST_RELEASE_URL)
                .header("Accept", GitHubUpdateConfig.ACCEPT_HEADER)
                .header("User-Agent", GitHubUpdateConfig.USER_AGENT)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    val listRelease = fetchFirstPublishedRelease()
                    if (listRelease != null) {
                        return@withContext Result.success(listRelease)
                    }
                    return@withContext Result.failure(
                        IOException("No se encontraron lanzamientos publicados en GitHub."),
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("GitHub devolvió HTTP ${response.code} al comprobar actualizaciones."),
                    )
                }
                val body = response.body?.string().orEmpty()
                val release = parseLatestReleaseJson(body)
                    ?: return@withContext Result.failure(
                        IOException("La respuesta de GitHub Releases no contiene una versión válida."),
                    )
                Result.success(release)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            Result.failure(IOException("No se pudo conectar con GitHub: ${e.message ?: "error de red"}", e))
        } catch (e: Exception) {
            Result.failure(IOException("Error al leer la información de actualización: ${e.message ?: "error"}", e))
        }
    }

    private fun fetchFirstPublishedRelease(): GitHubReleaseInfo? {
        val listUrl = "https://api.github.com/repos/${GitHubUpdateConfig.OWNER}/${GitHubUpdateConfig.REPO}/releases?per_page=5"
        val req = Request.Builder()
            .url(listUrl)
            .header("Accept", GitHubUpdateConfig.ACCEPT_HEADER)
            .header("User-Agent", GitHubUpdateConfig.USER_AGENT)
            .get()
            .build()
        return httpClient.newCall(req).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            val array = runCatching { org.json.JSONArray(body) }.getOrNull() ?: return null
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optBoolean("draft", false)) continue
                parseLatestReleaseJson(item.toString())?.let { return it }
            }
            null
        }
    }

    suspend fun downloadApk(
        downloadUrl: String,
        onProgress: suspend (Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!downloadUrl.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("URL de descarga inválida."))
        }
        val updatesDir = File(context.cacheDir, GitHubUpdateConfig.UPDATES_CACHE_DIR)
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return@withContext Result.failure(IOException("No se pudo crear el directorio temporal de actualización."))
        }
        val targetFile = File(updatesDir, GitHubUpdateConfig.APK_FILE_NAME)
        val tempFile = File(updatesDir, "${GitHubUpdateConfig.APK_FILE_NAME}.part")
        if (tempFile.exists()) tempFile.delete()

        try {
            val request = Request.Builder()
                .url(downloadUrl)
                .header("Accept", "application/vnd.android.package-archive,application/octet-stream,*/*")
                .header("User-Agent", GitHubUpdateConfig.USER_AGENT)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Error HTTP ${response.code} al descargar el APK.")
                }
                val body = response.body ?: throw IOException("El archivo APK está vacío.")
                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastProgress = -1

                FileOutputStream(tempFile).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                if (pct != lastProgress) {
                                    lastProgress = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        out.flush()
                    }
                }

                if (downloaded <= 0L) {
                    throw IOException("La descarga del APK finalizó sin datos.")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(100)
                Result.success(targetFile)
            }
        } catch (ce: CancellationException) {
            if (tempFile.exists()) tempFile.delete()
            throw ce
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            Result.failure(IOException(e.message ?: "No se pudo descargar la actualización.", e))
        }
    }

    companion object {
        fun parseLatestReleaseJson(jsonString: String): GitHubReleaseInfo? {
            if (jsonString.isBlank()) return null
            val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
            val tagName = root.optString("tag_name").trim()
            if (tagName.isEmpty()) return null
            val versionName = VersionComparator.normalize(tagName)
            if (versionName.isEmpty()) return null

            val body = root.optString("body").orEmpty()
            val htmlUrl = root.optString("html_url").trim()
                .ifEmpty { "https://github.com/${GitHubUpdateConfig.OWNER}/${GitHubUpdateConfig.REPO}/releases/latest" }

            var apkUrl: String? = null
            var apkSize = 0L
            val assets = root.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name").trim()
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val url = asset.optString("browser_download_url").trim()
                        if (url.startsWith("https://")) {
                            apkUrl = url
                            apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                            break
                        }
                    }
                }
            }

            return GitHubReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                changelog = body,
                htmlUrl = htmlUrl,
                apkDownloadUrl = apkUrl,
                apkSizeBytes = apkSize,
            )
        }
    }
}
