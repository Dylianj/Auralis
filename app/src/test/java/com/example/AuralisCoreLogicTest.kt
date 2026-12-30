package com.example

import androidx.compose.ui.graphics.Color
import com.example.data.remote.InnerTubeParser
import com.example.data.update.GitHubUpdateConfig
import com.example.data.update.VersionComparator
import com.example.data.update.cleanChangelogMarkdown
import com.example.data.update.shouldShowUpdatePrompt
import com.example.domain.model.DownloadMatchInfo
import com.example.domain.model.DownloadQuality
import com.example.domain.model.DownloadQueueItem
import com.example.domain.model.DownloadQueueState
import com.example.domain.model.RepeatModeOption
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.ui.util.TimeFormat
import com.example.ui.util.bestOnColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class AuralisCoreLogicTest {

    @Test
    fun `formatDurationMs handles seconds minutes hours and negatives`() {
        assertEquals("0:00", TimeFormat.formatDurationMs(-5_000L))
        assertEquals("0:09", TimeFormat.formatDurationMs(9_200L))
        assertEquals("3:45", TimeFormat.formatDurationMs(225_000L))
        assertEquals("1:02:03", TimeFormat.formatDurationMs(3_723_000L))
    }

    @Test
    fun `formatEpochDateTime respects explicit TimeZone and Locale`() {
        val epochUtcMs = 1768440600000L
        val utcFormatted = TimeFormat.formatEpochDateTime(
            epochUtcMs = epochUtcMs,
            timeZone = TimeZone.getTimeZone("UTC"),
            locale = Locale.US,
        )
        val bogotaFormatted = TimeFormat.formatEpochDateTime(
            epochUtcMs = epochUtcMs,
            timeZone = TimeZone.getTimeZone("America/Bogota"),
            locale = Locale.US,
        )
        assertEquals("15 Jan 2026, 01:30", utcFormatted)
        assertEquals("14 Jan 2026, 20:30", bogotaFormatted)
    }

    @Test
    fun `sanitizeFileName strips illegal characters and enforces fallback`() {
        assertEquals("Artist Track Live", TrackValidators.sanitizeFileName("Artist/Track:*?\"<>| Live"))
        assertEquals("fallback", TrackValidators.sanitizeFileName("   ///  ", "fallback"))
        assertEquals(80, TrackValidators.sanitizeFileName("a".repeat(120)).length)
    }

    @Test
    fun `isValidPlaylistName validates boundaries`() {
        assertFalse(TrackValidators.isValidPlaylistName(""))
        assertFalse(TrackValidators.isValidPlaylistName("   "))
        assertTrue(TrackValidators.isValidPlaylistName("Noche Synthwave"))
        assertFalse(TrackValidators.isValidPlaylistName("x".repeat(61)))
    }

    @Test
    fun `parseLrc parses synced timestamps and sorts lines`() {
        val lrc = """
            [00:12.50] Segunda línea
            [00:03.200] Primera línea
            [00:25.00]
            [01:05.5] Línea final
        """.trimIndent()
        val parsed = TrackValidators.parseLrc(lrc)
        assertEquals(3, parsed.size)
        assertEquals(3_200L, parsed[0].timestampMs)
        assertEquals("Primera línea", parsed[0].text)
        assertEquals(12_500L, parsed[1].timestampMs)
        assertEquals(65_500L, parsed[2].timestampMs)
    }

    @Test
    fun `download queue state transitions and action flags are enforced`() {
        assertTrue(DownloadQueueState.isValidTransition(DownloadQueueState.PENDING, DownloadQueueState.DOWNLOADING))
        assertTrue(DownloadQueueState.isValidTransition(DownloadQueueState.PENDING, DownloadQueueState.CANCELLED))
        assertTrue(DownloadQueueState.isValidTransition(DownloadQueueState.DOWNLOADING, DownloadQueueState.COMPLETED))
        assertTrue(DownloadQueueState.isValidTransition(DownloadQueueState.DOWNLOADING, DownloadQueueState.FAILED))
        assertTrue(DownloadQueueState.isValidTransition(DownloadQueueState.FAILED, DownloadQueueState.PENDING))
        assertTrue(DownloadQueueState.isValidTransition(DownloadQueueState.CANCELLED, DownloadQueueState.PENDING))
        assertFalse(DownloadQueueState.isValidTransition(DownloadQueueState.COMPLETED, DownloadQueueState.PENDING))
        assertFalse(DownloadQueueState.isValidTransition(DownloadQueueState.COMPLETED, DownloadQueueState.CANCELLED))

        assertTrue(DownloadQueueState.PENDING.canCancel)
        assertTrue(DownloadQueueState.DOWNLOADING.canCancel)
        assertFalse(DownloadQueueState.COMPLETED.canCancel)
        assertTrue(DownloadQueueState.FAILED.canRetry)
        assertTrue(DownloadQueueState.CANCELLED.canRetry)
        assertFalse(DownloadQueueState.DOWNLOADING.canRetry)

        val item = DownloadQueueItem(
            id = 42L,
            trackId = "vid_123",
            title = "Starlight",
            artist = "Nova",
            album = "",
            qualityKbps = 192,
            status = DownloadQueueState.PENDING,
            progress = 0,
            createdAtEpochMs = 1_000L,
        )
        assertEquals("Sencillos", item.toTrack().album)
        assertEquals("youtube_music", item.sourceProvider)
    }

    @Test
    fun `groupTracksByAlbum groups automatically and falls back to Sencillos`() {
        val tracks = listOf(
            Track(
                id = "1",
                title = "Intro",
                artist = "Orion",
                album = "Cosmos",
                durationMs = 120_000L,
                artworkUrl = "https://img/cosmos.jpg",
                contentUri = "content://1",
                sourceType = TrackSourceType.APP_DOWNLOAD,
                addedAtUtcMs = 100L,
            ),
            Track(
                id = "2",
                title = "Nebula",
                artist = "Orion",
                album = "Cosmos",
                durationMs = 210_000L,
                artworkUrl = null,
                contentUri = "content://2",
                sourceType = TrackSourceType.LOCAL_EXTERNAL,
                addedAtUtcMs = 200L,
            ),
            Track(
                id = "3",
                title = "Loose Single A",
                artist = "Aria",
                album = "",
                durationMs = 180_000L,
                artworkUrl = "https://img/single.jpg",
                contentUri = "content://3",
                sourceType = TrackSourceType.APP_DOWNLOAD,
                addedAtUtcMs = 300L,
            ),
            Track(
                id = "4",
                title = "Loose Single B",
                artist = "Kairo",
                album = "<unknown>",
                durationMs = 190_000L,
                artworkUrl = null,
                contentUri = "content://4",
                sourceType = TrackSourceType.LOCAL_EXTERNAL,
                addedAtUtcMs = 400L,
            ),
        )

        val groups = TrackValidators.groupTracksByAlbum(tracks)
        assertEquals(2, groups.size)
        // Regular albums appear before Sencillos
        assertEquals("Cosmos", groups[0].name)
        assertEquals("Orion", groups[0].artist)
        assertEquals(2, groups[0].tracks.size)
        assertEquals("https://img/cosmos.jpg", groups[0].artworkUrl)

        assertEquals("Sencillos", groups[1].name)
        assertEquals("Varios artistas", groups[1].artist)
        assertEquals(2, groups[1].tracks.size)
        assertEquals("https://img/single.jpg", groups[1].artworkUrl)
    }

    @Test
    fun `mergeLibraryTracks distinguishes app downloads from external music files`() {
        val downloadedByUri = Track(
            id = "ms_1",
            title = "Midnight Echo",
            artist = "Luna",
            album = "Synth",
            durationMs = 180_000L,
            contentUri = "content://media/external/audio/media/1",
            sourceType = TrackSourceType.LOCAL_EXTERNAL,
            relativePath = "Music/Auralis/",
            addedAtUtcMs = 1_000L,
        )
        val externalMp3 = Track(
            id = "ms_2",
            title = "Road Trip",
            artist = "Varios",
            album = "",
            durationMs = 200_000L,
            contentUri = "content://media/external/audio/media/2",
            sourceType = TrackSourceType.LOCAL_EXTERNAL,
            relativePath = "Music/",
            addedAtUtcMs = 2_000L,
        )
        val match = DownloadMatchInfo(
            remoteTrackId = "aud_99",
            title = "Midnight Echo",
            artist = "Luna",
            album = "Synth",
            artworkUrl = "https://example.com/art.jpg",
            mediaStoreUri = downloadedByUri.contentUri,
            relativePath = "Music/Auralis/",
            qualityKbps = 320,
            downloadedAtUtcMs = 5_000L,
        )

        val merged = TrackValidators.mergeLibraryTracks(
            scannedMediaStoreTracks = listOf(downloadedByUri, externalMp3),
            registeredDownloads = mapOf(TrackValidators.buildTrackKey("Luna", "Midnight Echo") to match),
            registeredByUri = mapOf(downloadedByUri.contentUri to match),
        )

        val first = merged.first { it.id == "dl_aud_99" }
        assertEquals(TrackSourceType.APP_DOWNLOAD, first.sourceType)
        assertEquals("Synth", first.album)
        assertEquals(320, first.qualityKbps)

        val second = merged.first { it.id == "ms_2" }
        assertEquals(TrackSourceType.LOCAL_EXTERNAL, second.sourceType)
        assertEquals("Sencillos", second.album)
    }

    @Test
    fun `extractSapisid and buildSapisidHash generate deterministic header`() {
        val fakeCookie = "VISITOR_INFO1_LIVE=xyz; SAPISID=abc123token; SID=foo"
        val extracted = InnerTubeParser.extractSapisid(fakeCookie)
        assertEquals("abc123token", extracted)
        val header = InnerTubeParser.buildSapisidHash(extracted!!, "https://music.youtube.com", 1700000000L)
        assertNotNull(header)
        assertTrue(header.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals(63, header.length) // "SAPISIDHASH " (12) + 10 + "_" (1) + 40 hex = 63
    }

    @Test
    fun `download quality and repeat mode defaults are valid`() {
        assertEquals(DownloadQuality.STANDARD, DownloadQuality.fromId("standard"))
        assertEquals(DownloadQuality.BEST, DownloadQuality.fromId("BEST"))
        assertEquals(DownloadQuality.HIGH, DownloadQuality.fromId("unknown"))

        assertEquals(RepeatModeOption.ALL, RepeatModeOption.OFF.next())
        assertEquals(RepeatModeOption.ONE, RepeatModeOption.ALL.next())
        assertEquals(RepeatModeOption.OFF, RepeatModeOption.ONE.next())
    }

    @Test
    fun `bestOnColor selects readable contrast on bright and dark backgrounds`() {
        assertEquals(Color(0xFF10002B), bestOnColor(Color(0xFFFFFFFF)))
        assertEquals(Color.White, bestOnColor(Color(0xFF10002B)))
    }

    @Test
    fun `VersionComparator handles v prefix multi digit segments equal and older versions`() {
        assertTrue(VersionComparator.isNewer("1.0.0", "1.0.1"))
        assertTrue(VersionComparator.isNewer("v1.0.0", "1.0.1"))
        assertTrue(VersionComparator.isNewer("v1.9.0", "v1.10.0"))
        assertTrue(VersionComparator.isNewer("1.0.0", "v2.0"))
        assertTrue(VersionComparator.isNewer("1.2.0-beta.1", "1.2.0"))

        assertFalse(VersionComparator.isNewer("1.0.1", "1.0.1"))
        assertFalse(VersionComparator.isNewer("v1.10.0", "1.9.0"))
        assertFalse(VersionComparator.isNewer("2.0.0", "v1.9.9"))
        assertFalse(VersionComparator.isNewer("1.2.0", "1.2.0-rc.1"))
    }

    @Test
    fun `shouldShowUpdatePrompt enforces 7 day snooze and bypasses for newer version`() {
        val now = 1_700_000_000_000L
        val sevenDaysLater = now + GitHubUpdateConfig.SNOOZE_DURATION_MS

        // Hidden before 7 days for the same snoozed version
        assertFalse(
            shouldShowUpdatePrompt(
                currentVersion = "1.0.0",
                latestVersion = "1.1.0",
                snoozedVersion = "1.1.0",
                snoozedUntilEpochMs = sevenDaysLater,
                nowEpochMs = now + 1_000L,
            ),
        )

        // Visible once 7 days have passed
        assertTrue(
            shouldShowUpdatePrompt(
                currentVersion = "1.0.0",
                latestVersion = "1.1.0",
                snoozedVersion = "1.1.0",
                snoozedUntilEpochMs = sevenDaysLater,
                nowEpochMs = sevenDaysLater,
            ),
        )

        // Visible immediately when a strictly newer version arrives during snooze
        assertTrue(
            shouldShowUpdatePrompt(
                currentVersion = "1.0.0",
                latestVersion = "1.2.0",
                snoozedVersion = "1.1.0",
                snoozedUntilEpochMs = sevenDaysLater,
                nowEpochMs = now + 1_000L,
            ),
        )

        // Hidden when current version is already up to date
        assertFalse(
            shouldShowUpdatePrompt(
                currentVersion = "1.2.0",
                latestVersion = "1.2.0",
                snoozedVersion = null,
                snoozedUntilEpochMs = 0L,
                nowEpochMs = now,
            ),
        )
    }

    @Test
    fun `cleanChangelogMarkdown strips bold markers and headings`() {
        val raw = "## **Novedades**\n- **Audio:** Mejor extracción\n* Corrección menor"
        val cleaned = cleanChangelogMarkdown(raw)
        assertEquals("Novedades\n• Audio: Mejor extracción\n• Corrección menor", cleaned)
    }
}
