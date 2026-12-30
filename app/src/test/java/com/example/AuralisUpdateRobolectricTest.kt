package com.example

import com.example.data.update.GitHubUpdateRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuralisUpdateRobolectricTest {

    @Test
    fun `parseLatestReleaseJson extracts apk asset metadata when present`() {
        val json = """
            {
              "tag_name": "v1.10.2",
              "body": "**Cambios**\n- Mejora en descargas",
              "html_url": "https://github.com/Dylianj/Auralis/releases/tag/v1.10.2",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/Dylianj/Auralis/releases/download/v1.10.2/checksums.txt",
                  "size": 128
                },
                {
                  "name": "Auralis-v1.10.2.apk",
                  "browser_download_url": "https://github.com/Dylianj/Auralis/releases/download/v1.10.2/Auralis-v1.10.2.apk",
                  "size": 15728640
                }
              ]
            }
        """.trimIndent()

        val release = GitHubUpdateRepository.parseLatestReleaseJson(json)
        assertNotNull(release)
        assertEquals("v1.10.2", release!!.tagName)
        assertEquals("1.10.2", release.versionName)
        assertEquals("https://github.com/Dylianj/Auralis/releases/tag/v1.10.2", release.htmlUrl)
        assertEquals(
            "https://github.com/Dylianj/Auralis/releases/download/v1.10.2/Auralis-v1.10.2.apk",
            release.apkDownloadUrl,
        )
        assertEquals(15_728_640L, release.apkSizeBytes)
    }

    @Test
    fun `parseLatestReleaseJson returns null apk url when no apk asset exists`() {
        val json = """
            {
              "tag_name": "v1.0.5",
              "body": "Solo notas del release",
              "html_url": "https://github.com/Dylianj/Auralis/releases/tag/v1.0.5",
              "assets": [
                {
                  "name": "source.tar.gz",
                  "browser_download_url": "https://github.com/Dylianj/Auralis/releases/download/v1.0.5/source.tar.gz",
                  "size": 2048
                }
              ]
            }
        """.trimIndent()

        val release = GitHubUpdateRepository.parseLatestReleaseJson(json)
        assertNotNull(release)
        assertEquals("1.0.5", release!!.versionName)
        assertNull(release.apkDownloadUrl)
        assertEquals(0L, release.apkSizeBytes)
        assertEquals("https://github.com/Dylianj/Auralis/releases/tag/v1.0.5", release.htmlUrl)
    }

    @Test
    fun `parseLatestReleaseJson returns null for blank or invalid json`() {
        assertNull(GitHubUpdateRepository.parseLatestReleaseJson(""))
        assertNull(GitHubUpdateRepository.parseLatestReleaseJson("{not-json"))
        assertNull(GitHubUpdateRepository.parseLatestReleaseJson("""{"body":"missing tag"}"""))
    }
}
