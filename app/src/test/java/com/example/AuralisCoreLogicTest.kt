package com.example

import androidx.compose.ui.graphics.Color
import com.example.data.remote.InnerTubeParser
import com.example.data.update.GitHubUpdateConfig
import com.example.data.update.VersionComparator
import com.example.data.update.cleanChangelogMarkdown
import com.example.data.update.shouldShowUpdatePrompt
import com.example.domain.model.AudioStreamCandidate
import com.example.domain.model.DownloadChunkPlanner
import com.example.domain.model.DownloadMatchInfo
import com.example.domain.model.DownloadQuality
import com.example.domain.model.DownloadQueueItem
import com.example.domain.model.DownloadQueueState
import com.example.domain.model.PlaybackQueueNavigator
import com.example.domain.model.QueueNavAction
import com.example.domain.model.RepeatModeOption
import com.example.domain.model.StreamQualitySelector
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import com.example.domain.model.TrackValidators
import com.example.domain.model.resolveAudioMimeAndExtension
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
        assertEquals(DownloadQuality.BEST, DownloadQuality.fromId("unknown"))

        // Legacy and current bitrate mapping
        assertEquals(DownloadQuality.BEST, DownloadQuality.fromBitrateKbps(320))
        assertEquals(DownloadQuality.BEST, DownloadQuality.fromBitrateKbps(256))
        assertEquals(DownloadQuality.BEST, DownloadQuality.fromBitrateKbps(192))
        assertEquals(DownloadQuality.HIGH, DownloadQuality.fromBitrateKbps(128))
        assertEquals(DownloadQuality.STANDARD, DownloadQuality.fromBitrateKbps(64))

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

    @Test
    fun `PlaybackQueueNavigator handles previous threshold next wrap repeat one and shuffle`() {
        // Previous > 3s restarts current
        assertEquals(
            QueueNavAction.RestartCurrent,
            PlaybackQueueNavigator.resolvePreviousAction(
                currentIndex = 2,
                queueSize = 4,
                positionMs = 3_500L,
                repeatMode = RepeatModeOption.OFF,
            ),
        )
        // Previous <= 3s goes back
        assertEquals(
            QueueNavAction.PlayIndex(1),
            PlaybackQueueNavigator.resolvePreviousAction(
                currentIndex = 2,
                queueSize = 4,
                positionMs = 3_000L,
                repeatMode = RepeatModeOption.OFF,
            ),
        )
        // Previous at index 0 wraps to last only when RepeatMode.ALL
        assertEquals(
            QueueNavAction.RestartCurrent,
            PlaybackQueueNavigator.resolvePreviousAction(
                currentIndex = 0,
                queueSize = 4,
                positionMs = 500L,
                repeatMode = RepeatModeOption.OFF,
            ),
        )
        assertEquals(
            QueueNavAction.PlayIndex(3),
            PlaybackQueueNavigator.resolvePreviousAction(
                currentIndex = 0,
                queueSize = 4,
                positionMs = 500L,
                repeatMode = RepeatModeOption.ALL,
            ),
        )

        // Next / STATE_ENDED across RepeatMode OFF, ONE, ALL
        assertEquals(
            QueueNavAction.PlayIndex(1),
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = 0,
                queueSize = 3,
                repeatMode = RepeatModeOption.OFF,
                shuffleEnabled = false,
                autoAdvance = true,
            ),
        )
        assertEquals(
            QueueNavAction.StopAtEnd,
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = 2,
                queueSize = 3,
                repeatMode = RepeatModeOption.OFF,
                shuffleEnabled = false,
                autoAdvance = true,
            ),
        )
        assertEquals(
            QueueNavAction.PlayIndex(0),
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = 2,
                queueSize = 3,
                repeatMode = RepeatModeOption.ALL,
                shuffleEnabled = false,
                autoAdvance = true,
            ),
        )
        assertEquals(
            QueueNavAction.RestartCurrent,
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = 1,
                queueSize = 3,
                repeatMode = RepeatModeOption.ONE,
                shuffleEnabled = false,
                autoAdvance = true,
            ),
        )
        // Manual skipNext on RepeatMode.ONE still advances to next track
        assertEquals(
            QueueNavAction.PlayIndex(2),
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = 1,
                queueSize = 3,
                repeatMode = RepeatModeOption.ONE,
                shuffleEnabled = false,
                autoAdvance = false,
            ),
        )
        // Shuffle avoids repeating current index when queueSize > 1
        assertEquals(
            QueueNavAction.PlayIndex(2),
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = 1,
                queueSize = 3,
                repeatMode = RepeatModeOption.OFF,
                shuffleEnabled = true,
                autoAdvance = false,
                randomIndexProvider = { 1 },
            ),
        )

        // Prefetch index
        assertEquals(
            1,
            PlaybackQueueNavigator.resolvePrefetchIndex(0, 3, RepeatModeOption.OFF, shuffleEnabled = false),
        )
        assertEquals(
            0,
            PlaybackQueueNavigator.resolvePrefetchIndex(2, 3, RepeatModeOption.ALL, shuffleEnabled = false),
        )
        assertEquals(
            null,
            PlaybackQueueNavigator.resolvePrefetchIndex(2, 3, RepeatModeOption.OFF, shuffleEnabled = false),
        )
        assertEquals(
            null,
            PlaybackQueueNavigator.resolvePrefetchIndex(0, 3, RepeatModeOption.ALL, shuffleEnabled = true),
        )
    }

    @Test
    fun `StreamQualitySelector never rejects lower bitrates and prefers M4A`() {
        val lowerBitrateOnly = listOf(
            AudioStreamCandidate("webm_160", bitrateKbps = 160, isM4a = false, isOpusOrWebm = true),
            AudioStreamCandidate("m4a_128", bitrateKbps = 128, isM4a = true, isOpusOrWebm = false),
        )
        // BEST (256k target) still succeeds and prioritizes M4A compatibility
        assertEquals("m4a_128", StreamQualitySelector.selectBest(lowerBitrateOnly, DownloadQuality.BEST))
        // HIGH (~128k) selects M4A 128
        assertEquals("m4a_128", StreamQualitySelector.selectBest(lowerBitrateOnly, DownloadQuality.HIGH))
        // STANDARD (~64k) falls back to closest available without rejecting
        assertEquals("m4a_128", StreamQualitySelector.selectBest(lowerBitrateOnly, DownloadQuality.STANDARD))

        // Falls back cleanly to Opus/WebM when no M4A exists
        val opusOnly = listOf(
            AudioStreamCandidate("opus_64", bitrateKbps = 64, isM4a = false, isOpusOrWebm = true),
            AudioStreamCandidate("opus_160", bitrateKbps = 160, isM4a = false, isOpusOrWebm = true),
        )
        assertEquals("opus_160", StreamQualitySelector.selectBest(opusOnly, DownloadQuality.BEST))
        assertEquals("opus_64", StreamQualitySelector.selectBest(opusOnly, DownloadQuality.STANDARD))
    }

    @Test
    fun `DownloadChunkPlanner calculates contiguous byte ranges cleanly`() {
        assertTrue(DownloadChunkPlanner.planRanges(0L).isEmpty())
        assertTrue(DownloadChunkPlanner.planRanges(-10L).isEmpty())

        val single = DownloadChunkPlanner.planRanges(1_000L, chunkSizeBytes = 2_000L)
        assertEquals(listOf(0L..999L), single)

        val exact = DownloadChunkPlanner.planRanges(4_000L, chunkSizeBytes = 2_000L)
        assertEquals(listOf(0L..1_999L, 2_000L..3_999L), exact)

        val remainder = DownloadChunkPlanner.planRanges(5_500L, chunkSizeBytes = 2_000L)
        assertEquals(listOf(0L..1_999L, 2_000L..3_999L, 4_000L..5_499L), remainder)
    }

    @Test
    fun `resolveAudioMimeAndExtension maps real container formats accurately`() {
        assertEquals("audio/mp4" to "m4a", resolveAudioMimeAndExtension("""audio/mp4; codecs="mp4a.40.2""""))
        assertEquals("audio/webm" to "webm", resolveAudioMimeAndExtension("""audio/webm; codecs="opus""""))
        assertEquals("audio/mpeg" to "mp3", resolveAudioMimeAndExtension("audio/mpeg"))
        assertEquals("audio/webm" to "webm", resolveAudioMimeAndExtension(null, fallbackExtension = "webm"))
        assertEquals("audio/mp4" to "m4a", resolveAudioMimeAndExtension("application/octet-stream"))
    }

    @Test
    fun `buildQueueStartingWith places selected track at index 0 keeping rest ordered`() {
        val tracks = (1..4).map { i ->
            Track(
                id = "t$i",
                title = "Song $i",
                artist = "Artist",
                durationMs = 180_000L,
                contentUri = "",
                sourceType = TrackSourceType.ONLINE,
            )
        }
        val queue = PlaybackQueueNavigator.buildQueueStartingWith(tracks[2], tracks)
        assertEquals(listOf("t3", "t1", "t2", "t4"), queue.map { it.id })

        val external = Track(
            id = "ext",
            title = "External",
            artist = "Artist",
            durationMs = 100_000L,
            contentUri = "",
            sourceType = TrackSourceType.ONLINE,
        )
        val queueWithExternal = PlaybackQueueNavigator.buildQueueStartingWith(external, tracks)
        assertEquals(listOf("ext", "t1", "t2", "t3", "t4"), queueWithExternal.map { it.id })
    }

    @Test
    fun `deterministic shuffle pins current track at 0 and navigates back to exact previous`() {
        val order = PlaybackQueueNavigator.buildShuffledOrder(
            queueSize = 5,
            currentIndex = 2,
            random = kotlin.random.Random(seed = 42),
        )
        assertEquals(5, order.size)
        assertEquals(2, order[0])
        assertEquals((0..4).toSet(), order.toSet())

        // Advance pos 0 -> 1 -> 2
        val firstNext = PlaybackQueueNavigator.resolveNextAction(
            currentIndex = order[0],
            queueSize = 5,
            repeatMode = RepeatModeOption.OFF,
            shuffleEnabled = true,
            autoAdvance = false,
            shuffleOrder = order,
            shuffledPosition = 0,
        )
        assertEquals(QueueNavAction.PlayIndex(order[1]), firstNext)

        val secondNext = PlaybackQueueNavigator.resolveNextAction(
            currentIndex = order[1],
            queueSize = 5,
            repeatMode = RepeatModeOption.OFF,
            shuffleEnabled = true,
            autoAdvance = false,
            shuffleOrder = order,
            shuffledPosition = 1,
        )
        assertEquals(QueueNavAction.PlayIndex(order[2]), secondNext)

        // Back from pos 2 -> exact track at pos 1, then back from pos 1 -> exact track at pos 0
        val backFromTwo = PlaybackQueueNavigator.resolvePreviousAction(
            currentIndex = order[2],
            queueSize = 5,
            positionMs = 1_000L,
            repeatMode = RepeatModeOption.OFF,
            shuffleOrder = order,
            shuffledPosition = 2,
        )
        assertEquals(QueueNavAction.PlayIndex(order[1]), backFromTwo)

        val backFromOne = PlaybackQueueNavigator.resolvePreviousAction(
            currentIndex = order[1],
            queueSize = 5,
            positionMs = 500L,
            repeatMode = RepeatModeOption.OFF,
            shuffleOrder = order,
            shuffledPosition = 1,
        )
        assertEquals(QueueNavAction.PlayIndex(order[0]), backFromOne)

        // Stop at end when RepeatMode.OFF, wrap when RepeatMode.ALL
        assertEquals(
            QueueNavAction.StopAtEnd,
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = order.last(),
                queueSize = 5,
                repeatMode = RepeatModeOption.OFF,
                shuffleEnabled = true,
                autoAdvance = true,
                shuffleOrder = order,
                shuffledPosition = 4,
            ),
        )
        assertEquals(
            QueueNavAction.PlayIndex(order.first()),
            PlaybackQueueNavigator.resolveNextAction(
                currentIndex = order.last(),
                queueSize = 5,
                repeatMode = RepeatModeOption.ALL,
                shuffleEnabled = true,
                autoAdvance = true,
                shuffleOrder = order,
                shuffledPosition = 4,
            ),
        )
    }

    @Test
    fun `shouldAutoAdvanceOnEnded and shouldAutoSkipAfterFailure guard transitions`() {
        assertFalse(PlaybackQueueNavigator.shouldAutoAdvanceOnEnded(hasPlayedCurrentTrack = false, durationMs = 180_000L, positionMs = 180_000L))
        assertFalse(PlaybackQueueNavigator.shouldAutoAdvanceOnEnded(hasPlayedCurrentTrack = true, durationMs = 0L, positionMs = 0L))
        assertFalse(PlaybackQueueNavigator.shouldAutoAdvanceOnEnded(hasPlayedCurrentTrack = true, durationMs = 180_000L, positionMs = 176_000L))
        assertTrue(PlaybackQueueNavigator.shouldAutoAdvanceOnEnded(hasPlayedCurrentTrack = true, durationMs = 180_000L, positionMs = 177_500L))
        assertTrue(PlaybackQueueNavigator.shouldAutoAdvanceOnEnded(hasPlayedCurrentTrack = true, durationMs = 180_000L, positionMs = 180_000L))

        assertFalse(PlaybackQueueNavigator.shouldAutoSkipAfterFailure(queueSize = 1, consecutiveFailures = 0))
        assertTrue(PlaybackQueueNavigator.shouldAutoSkipAfterFailure(queueSize = 5, consecutiveFailures = 0))
        assertTrue(PlaybackQueueNavigator.shouldAutoSkipAfterFailure(queueSize = 5, consecutiveFailures = 2))
        assertFalse(PlaybackQueueNavigator.shouldAutoSkipAfterFailure(queueSize = 5, consecutiveFailures = 3))
    }

    @Test
    fun `mergeAndDeduplicateLibrary collapses duplicates by mediaStoreId uri fileName and key`() {
        val roomArt = "https://img.example.com/highres.jpg"
        val scannedById = Track(
            id = "ms_77",
            title = "Echoes",
            artist = "Unknown Artist",
            album = "",
            durationMs = 200_000L,
            artworkUrl = null,
            contentUri = "content://media/external/audio/media/77",
            sourceType = TrackSourceType.LOCAL_EXTERNAL,
            relativePath = "Music/Auralis/",
            mediaStoreId = 77L,
            displayName = "OtherName.m4a",
            addedAtUtcMs = 1_000L,
        )
        val downloadById = DownloadMatchInfo(
            remoteTrackId = "vid_id",
            title = "Echoes",
            artist = "Luna",
            album = "Night",
            artworkUrl = roomArt,
            mediaStoreUri = "content://media/external_primary/audio/media/77",
            relativePath = "Music/Auralis/",
            qualityKbps = 256,
            downloadedAtUtcMs = 5_000L,
            fileName = "Luna - Echoes.m4a",
            mediaStoreId = 77L,
        )
        val res1 = TrackValidators.mergeAndDeduplicateLibrary(listOf(scannedById), listOf(downloadById))
        assertEquals(1, res1.size)
        assertEquals(TrackSourceType.APP_DOWNLOAD, res1[0].sourceType)
        assertEquals(roomArt, res1[0].artworkUrl)
        assertEquals("content://media/external/audio/media/77", res1[0].contentUri)

        // Match by displayName when URIs differ
        val scannedByName = scannedById.copy(
            id = "ms_88",
            mediaStoreId = 88L,
            contentUri = "content://media/external/audio/media/88",
            displayName = "sol - dawn.m4a",
            title = "Dawn Track",
            artist = "Someone",
        )
        val downloadByName = downloadById.copy(
            remoteTrackId = "vid_name",
            title = "Dawn",
            artist = "Sol",
            mediaStoreUri = "content://media/external/audio/media/999",
            mediaStoreId = null,
            fileName = "Sol - Dawn.m4a",
        )
        val res2 = TrackValidators.mergeAndDeduplicateLibrary(listOf(scannedByName), listOf(downloadByName))
        assertEquals(1, res2.size)
        assertEquals(TrackSourceType.APP_DOWNLOAD, res2[0].sourceType)
        assertEquals(roomArt, res2[0].artworkUrl)

        // Match by normalized (artist + title)
        val scannedByKey = scannedById.copy(
            id = "ms_99",
            mediaStoreId = 99L,
            contentUri = "content://media/external/audio/media/99",
            displayName = "renamed_file.m4a",
            title = "  Star   Light ",
            artist = "NOVA ",
        )
        val downloadByKey = downloadById.copy(
            remoteTrackId = "vid_key",
            title = "Star Light",
            artist = "Nova",
            mediaStoreUri = "content://media/external/audio/media/1234",
            mediaStoreId = null,
            fileName = "different.m4a",
        )
        val res3 = TrackValidators.mergeAndDeduplicateLibrary(listOf(scannedByKey), listOf(downloadByKey))
        assertEquals(1, res3.size)
        assertEquals(TrackSourceType.APP_DOWNLOAD, res3[0].sourceType)
        assertEquals(roomArt, res3[0].artworkUrl)
    }

    @Test
    fun `youtube music style shuffle preserves active track navigates activeQueue restores original and reshuffles freshly`() {
        val tracks = (1..6).map { i ->
            Track(
                id = "t$i",
                title = "Song $i",
                artist = "Artist $i",
                durationMs = 180_000L,
                contentUri = "",
                sourceType = TrackSourceType.ONLINE,
            )
        }
        // Start queue with t3 selected -> originalQueue = [t3, t1, t2, t4, t5, t6]
        val initial = PlaybackQueueNavigator.startQueue(
            selected = tracks[2],
            sourceList = tracks,
            shuffleEnabled = false,
        )
        assertEquals(listOf("t3", "t1", "t2", "t4", "t5", "t6"), initial.originalQueue.map { it.id })
        assertEquals(initial.originalQueue, initial.activeQueue)
        assertEquals(0, initial.currentIndex)

        // Advance linearly to index 2 ("t2")
        val atTwo = initial.copy(currentIndex = 2)
        assertEquals("t2", atTwo.currentTrack?.id)

        // OFF -> ON: current track ("t2") stays active at index 0; rest are permuted
        val shuffledFirst = PlaybackQueueNavigator.toggleShuffle(
            state = atTwo,
            random = kotlin.random.Random(seed = 101),
        )
        assertTrue(shuffledFirst.shuffleEnabled)
        assertEquals(0, shuffledFirst.currentIndex)
        assertEquals("t2", shuffledFirst.currentTrack?.id)
        assertEquals(atTwo.originalQueue, shuffledFirst.originalQueue)
        assertEquals(atTwo.originalQueue.map { it.id }.toSet(), shuffledFirst.activeQueue.map { it.id }.toSet())

        val frozenOrder = shuffledFirst.activeQueue.map { it.id }

        // Next and Previous strictly traverse activeQueue without modifying it
        val next1 = PlaybackQueueNavigator.navigateNext(shuffledFirst, RepeatModeOption.OFF, autoAdvance = false)
        assertEquals(QueueNavAction.PlayIndex(1), next1)
        val afterNext1 = shuffledFirst.copy(currentIndex = 1)
        assertEquals(frozenOrder, afterNext1.activeQueue.map { it.id })

        val next2 = PlaybackQueueNavigator.navigateNext(afterNext1, RepeatModeOption.OFF, autoAdvance = false)
        assertEquals(QueueNavAction.PlayIndex(2), next2)
        val afterNext2 = afterNext1.copy(currentIndex = 2)
        assertEquals(frozenOrder, afterNext2.activeQueue.map { it.id })

        val back1 = PlaybackQueueNavigator.navigatePrevious(afterNext2, positionMs = 500L, RepeatModeOption.OFF)
        assertEquals(QueueNavAction.PlayIndex(1), back1)
        val back0 = PlaybackQueueNavigator.navigatePrevious(afterNext1, positionMs = 500L, RepeatModeOption.OFF)
        assertEquals(QueueNavAction.PlayIndex(0), back0)

        // Prefetch uses activeQueue order
        assertEquals(1, PlaybackQueueNavigator.resolvePrefetchIndex(shuffledFirst, RepeatModeOption.OFF))

        // ON -> OFF while on activeQueue[2]: restores originalQueue at that track's exact index
        val playingTrackId = afterNext2.currentTrack!!.id
        val restored = PlaybackQueueNavigator.toggleShuffle(afterNext2)
        assertFalse(restored.shuffleEnabled)
        assertEquals(initial.originalQueue, restored.activeQueue)
        assertEquals(playingTrackId, restored.currentTrack?.id)
        assertEquals(
            initial.originalQueue.indexOfFirst { it.id == playingTrackId },
            restored.currentIndex,
        )

        // OFF -> ON again from index 0 ("t2"): generates a distinct fresh permutation without changing playing track
        val restoredAtT2 = restored.copy(currentIndex = initial.originalQueue.indexOfFirst { it.id == "t2" })
        val shuffledSecond = PlaybackQueueNavigator.toggleShuffle(
            state = restoredAtT2,
            random = kotlin.random.Random(seed = 101), // even with same seed, must differ from lastShuffledIds
        )
        assertTrue(shuffledSecond.shuffleEnabled)
        assertEquals(0, shuffledSecond.currentIndex)
        assertEquals("t2", shuffledSecond.currentTrack?.id)
        assertEquals(frozenOrder.toSet(), shuffledSecond.activeQueue.map { it.id }.toSet())
        assertFalse(
            "Expected fresh distinct permutation on re-enabling shuffle",
            shuffledSecond.activeQueue.map { it.id } == frozenOrder,
        )
    }

    @Test
    fun `selective download queue cleanup removes only failed and cancelled items`() {
        val items = listOf(
            DownloadQueueItem(1, "v1", "Pending", "A", "Alb", null, 128, DownloadQueueState.PENDING, 0, null, 1L),
            DownloadQueueItem(2, "v2", "Downloading", "A", "Alb", null, 128, DownloadQueueState.DOWNLOADING, 45, null, 2L),
            DownloadQueueItem(3, "v3", "Completed", "A", "Alb", null, 128, DownloadQueueState.COMPLETED, 100, null, 3L),
            DownloadQueueItem(4, "v4", "Failed", "A", "Alb", null, 128, DownloadQueueState.FAILED, 10, "Net err", 4L),
            DownloadQueueItem(5, "v5", "Cancelled", "A", "Alb", null, 128, DownloadQueueState.CANCELLED, 0, null, 5L),
        )
        val retained = DownloadQueueState.filterRetainedAfterClearingFailedAndCancelled(items)
        assertEquals(listOf("v1", "v2", "v3"), retained.map { it.trackId })
        assertTrue(retained.none { it.status == DownloadQueueState.FAILED || it.status == DownloadQueueState.CANCELLED })
    }

    @Test
    fun `VersionComparator compares BuildConfig versionName against v-prefixed GitHub tag`() {
        assertTrue(VersionComparator.isNewer("1.1.5", "v1.1.6"))
        assertFalse(VersionComparator.isNewer("1.1.6", "v1.1.6"))
        assertFalse(VersionComparator.isNewer("1.1.7", "v1.1.6"))
    }
}


