package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.db.AuralisDatabase
import com.example.data.local.db.DownloadQueueEntity
import com.example.data.local.db.SearchHistoryEntity
import com.example.data.remote.InnerTubeParser
import com.example.data.remote.YouTubeMusicSourceRepository
import com.example.domain.model.DownloadQuality
import com.example.domain.model.Track
import com.example.domain.model.TrackSourceType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuralisInnerTubeAndMigrationTest {

    @Test
    fun `MIGRATION_1_2 creates download_queue and preserves downloaded_tracks album`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_${System.nanoTime()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `downloaded_tracks` (
                                `remoteTrackId` TEXT NOT NULL PRIMARY KEY,
                                `trackKey` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `artist` TEXT NOT NULL,
                                `album` TEXT NOT NULL,
                                `durationMs` INTEGER NOT NULL,
                                `artworkUrl` TEXT,
                                `mediaStoreUri` TEXT NOT NULL,
                                `relativePath` TEXT NOT NULL,
                                `fileName` TEXT NOT NULL,
                                `qualityKbps` INTEGER NOT NULL,
                                `fileSizeBytes` INTEGER NOT NULL,
                                `mimeType` TEXT NOT NULL,
                                `downloadedAtUtcMs` INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `downloaded_tracks` VALUES (
                                'vid1', 'luna::echo', 'Echo', 'Luna', 'Nightfall', 180000,
                                'https://img/cover.jpg', 'content://media/1', 'Music/Auralis/',
                                'Echo.m4a', 192, 4096000, 'audio/mp4', 1700000000000
                            )
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )

        val db = helper.writableDatabase
        AuralisDatabase.MIGRATION_1_2.migrate(db)

        // Verify downloaded_tracks.album preserved
        db.query("SELECT album, title FROM downloaded_tracks WHERE remoteTrackId = 'vid1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Nightfall", cursor.getString(0))
            assertEquals("Echo", cursor.getString(1))
        }

        // Verify download_queue accepts inserts with all required columns
        db.execSQL(
            """
            INSERT INTO `download_queue` (
                `trackId`, `title`, `artist`, `album`, `artworkUrl`,
                `qualityKbps`, `status`, `progress`, `errorMessage`, `createdAtEpochMs`
            ) VALUES (
                'vid2', 'Aurora', 'Sol', 'Dawn', NULL,
                320, 'PENDING', 0, NULL, 1700000001000
            )
            """.trimIndent(),
        )
        db.query("SELECT trackId, album, status, progress, qualityKbps FROM download_queue").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("vid2", cursor.getString(0))
            assertEquals("Dawn", cursor.getString(1))
            assertEquals("PENDING", cursor.getString(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals(320, cursor.getInt(4))
        }

        helper.close()
        SQLiteDatabase.deleteDatabase(context.getDatabasePath(dbName))
    }

    @Test
    fun `InnerTubeParser extracts search tracks with albumId high-res art and duration`() {
        val sampleJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": { "videoId": "dQw4w9WgXcQ" },
                                  "flexColumns": [
                                    {
                                      "musicResponsiveListItemFlexColumnRenderer": {
                                        "text": { "runs": [{ "text": "Midnight City" }] }
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemFlexColumnRenderer": {
                                        "text": {
                                          "runs": [
                                            {
                                              "text": "M83",
                                              "navigationEndpoint": {
                                                "browseEndpoint": {
                                                  "browseId": "UCartist123",
                                                  "browseEndpointContextSupportedConfigs": {
                                                    "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                                  }
                                                }
                                              }
                                            },
                                            { "text": " • " },
                                            {
                                              "text": "Hurry Up, We're Dreaming",
                                              "navigationEndpoint": {
                                                "browseEndpoint": {
                                                  "browseId": "MPREb_album99",
                                                  "browseEndpointContextSupportedConfigs": {
                                                    "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                                  }
                                                }
                                              }
                                            },
                                            { "text": " • " },
                                            { "text": "4:03" }
                                          ]
                                        }
                                      }
                                    }
                                  ],
                                  "thumbnail": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": {
                                        "thumbnails": [
                                          { "url": "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj" }
                                        ]
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val tracks = InnerTubeParser.parseSearchTracks(sampleJson)
        assertEquals(1, tracks.size)
        val t = tracks[0]
        assertEquals("dQw4w9WgXcQ", t.remoteTrackId)
        assertEquals("Midnight City", t.title)
        assertEquals("M83", t.artist)
        assertEquals("Hurry Up, We're Dreaming", t.album)
        assertEquals("MPREb_album99", t.albumId)
        assertEquals(243_000L, t.durationMs)
        assertTrue(t.artworkUrl!!.contains("=w544-h544"))
    }

    @Test
    fun `InnerTubeParser extracts album detail and inherits album metadata`() {
        val sampleAlbumJson = """
            {
              "header": {
                "musicResponsiveHeaderRenderer": {
                  "title": { "runs": [{ "text": "After Hours" }] },
                  "subtitle": { "runs": [{ "text": "Álbum" }, { "text": " • " }, { "text": "2020" }] },
                  "straplineTextOne": { "runs": [{ "text": "The Weeknd" }] },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": {
                        "thumbnails": [{ "url": "https://lh3.googleusercontent.com/alb=w120-h120-l90-rj" }]
                      }
                    }
                  }
                }
              },
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": { "videoId": "trk_01" },
                              "flexColumns": [
                                {
                                  "musicResponsiveListItemFlexColumnRenderer": {
                                    "text": { "runs": [{ "text": "Blinding Lights" }] }
                                  }
                                }
                              ],
                              "fixedColumns": [
                                {
                                  "musicResponsiveListItemFixedColumnRenderer": {
                                    "text": { "runs": [{ "text": "3:20" }] }
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val detail = InnerTubeParser.parseAlbumDetail(sampleAlbumJson, "MPREb_after_hours")
        assertEquals("After Hours", detail.album.title)
        assertEquals("The Weeknd", detail.album.artist)
        assertEquals("2020", detail.album.year)
        assertEquals(1, detail.tracks.size)
        assertEquals("Blinding Lights", detail.tracks[0].title)
        assertEquals("After Hours", detail.tracks[0].album)
        assertEquals("MPREb_after_hours", detail.tracks[0].albumId)
        assertEquals(200_000L, detail.tracks[0].durationMs)
    }

    @Test
    fun `InnerTubeParser selects best adaptive audio stream according to quality`() {
        val playerJson = """
            {
              "streamingData": {
                "adaptiveFormats": [
                  { "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 128000, "url": "https://rr1.googlevideo.com/m4a_128" },
                  { "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 165000, "url": "https://rr1.googlevideo.com/opus_165" },
                  { "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 256000, "url": "https://rr1.googlevideo.com/m4a_256" }
                ]
              }
            }
        """.trimIndent()

        val standard = InnerTubeParser.parsePlayerStream(playerJson, "vid_x", DownloadQuality.STANDARD)
        assertNotNull(standard)
        assertEquals("https://rr1.googlevideo.com/m4a_128", standard!!.streamUrl)
        assertEquals("m4a", standard.fileExtension)

        val high = InnerTubeParser.parsePlayerStream(playerJson, "vid_x", DownloadQuality.HIGH)
        assertNotNull(high)
        assertEquals("https://rr1.googlevideo.com/m4a_128", high!!.streamUrl)
        assertEquals("m4a", high.fileExtension)

        val best = InnerTubeParser.parsePlayerStream(playerJson, "vid_x", DownloadQuality.BEST)
        assertNotNull(best)
        assertEquals("https://rr1.googlevideo.com/m4a_256", best!!.streamUrl)
        assertEquals("m4a", best.fileExtension)
    }

    @Test
    fun `buildPlayerFallbackAttempts separates auth and enforces exact client order`() {
        val noCookies = YouTubeMusicSourceRepository.buildPlayerFallbackAttempts(
            videoId = "abc123",
            visitorData = "VISITOR_FRESH_99",
            cookies = null,
        )
        assertEquals(
            listOf("ANDROID_VR", "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "IOS", "ANDROID_MUSIC"),
            noCookies.map { it.name },
        )
        for (attempt in noCookies) {
            assertFalse(attempt.includeWebCookies)
            assertNull(attempt.headers["Cookie"])
            assertNull(attempt.headers["Authorization"])
            assertEquals("VISITOR_FRESH_99", attempt.headers["X-Goog-Visitor-Id"])
            assertEquals(16, attempt.body.getString("cpn").length)
            assertTrue(attempt.body.getBoolean("contentCheckOk"))
            assertTrue(attempt.body.getBoolean("racyCheckOk"))
            assertTrue(
                attempt.body
                    .getJSONObject("playbackContext")
                    .getJSONObject("contentPlaybackContext")
                    .getInt("signatureTimestamp") > 0,
            )
        }
        assertEquals("1.60.19", noCookies[0].body.getJSONObject("context").getJSONObject("client").getString("clientVersion"))
        assertEquals("2.0", noCookies[1].body.getJSONObject("context").getJSONObject("client").getString("clientVersion"))
        assertEquals("20.10.4", noCookies[2].body.getJSONObject("context").getJSONObject("client").getString("clientVersion"))
        assertEquals("7.29.52", noCookies[3].body.getJSONObject("context").getJSONObject("client").getString("clientVersion"))
        val tvEmbedUrl = noCookies[1].body
            .getJSONObject("context")
            .getJSONObject("thirdParty")
            .getString("embedUrl")
        assertEquals("https://www.youtube.com/", tvEmbedUrl)

        val withCookies = YouTubeMusicSourceRepository.buildPlayerFallbackAttempts(
            videoId = "abc123",
            visitorData = "VISITOR_FRESH_99",
            cookies = "SAPISID=tok123; SID=s1",
        )
        assertEquals(
            listOf("ANDROID_VR", "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "IOS", "ANDROID_MUSIC", "WEB_REMIX"),
            withCookies.map { it.name },
        )
        // Mobile/VR/TV/Music still must NEVER carry web cookies
        assertNull(withCookies[0].headers["Cookie"])
        assertNull(withCookies[1].headers["Cookie"])
        assertNull(withCookies[2].headers["Cookie"])
        assertNull(withCookies[3].headers["Cookie"])
        // Last resort WEB_REMIX carries web headers + SAPISIDHASH
        assertTrue(withCookies[4].includeWebCookies)
        assertEquals("SAPISID=tok123; SID=s1", withCookies[4].headers["Cookie"])
        assertTrue(withCookies[4].headers["Authorization"]!!.startsWith("SAPISIDHASH "))
        assertEquals("0", withCookies[4].headers["X-Goog-AuthUser"])
        assertEquals("VISITOR_FRESH_99", withCookies[4].headers["X-Goog-Visitor-Id"])
    }

    @Test
    fun `executePlayerFallbackChain returns compact summary when all clients fail`() {
        val attempts = YouTubeMusicSourceRepository.buildPlayerFallbackAttempts(
            videoId = "vid_blocked",
            visitorData = "VISITOR_1",
            cookies = "SAPISID=tok; SID=s1",
        )
        val result = YouTubeMusicSourceRepository.executePlayerFallbackChain(
            videoId = "vid_blocked",
            preferredQuality = DownloadQuality.HIGH,
            leadingDiagnostic = "NP: bot check",
            attempts = attempts,
            postCall = { attempt ->
                when (attempt.name) {
                    "ANDROID_VR" -> """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you're not a bot"}}"""
                    "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"Video unavailable"}}"""
                    "IOS" -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[]}}"""
                    "ANDROID_MUSIC" -> """{"playabilityStatus":{"status":"ERROR","reason":"Client rejected"}}"""
                    else -> """{"playabilityStatus":{"status":"ERROR","reason":"The page needs to be reloaded."}}"""
                }
            },
        )
        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("Missing NP: $message", message.contains("NP: bot check"))
        assertTrue("Missing VR: $message", message.contains("VR: Sign in to confirm"))
        assertTrue("Missing TV: $message", message.contains("TV: Video unavailable"))
        assertTrue("Missing IOS: $message", message.contains("IOS: SIN_URL_DIRECTA"))
        assertTrue("Missing MUSIC: $message", message.contains("MUSIC: Client rejected"))
        assertTrue("Missing WEB: $message", message.contains("WEB: The page needs to be reloaded."))
        assertTrue("Expected compact pipe-separated format: $message", message.contains(" | "))
    }

    @Test
    fun `executePlayerFallbackChain recovers from reload error and returns matching userAgent`() {
        val attempts = YouTubeMusicSourceRepository.buildPlayerFallbackAttempts(
            videoId = "vid_fallback",
            visitorData = "VISITOR_1",
            cookies = null,
        )
        val calledClients = mutableListOf<String>()
        val result = YouTubeMusicSourceRepository.executePlayerFallbackChain(
            videoId = "vid_fallback",
            preferredQuality = DownloadQuality.HIGH,
            attempts = attempts,
            postCall = { attempt ->
                calledClients += attempt.name
                if (attempt.name == "ANDROID_VR") {
                    """
                    {
                      "playabilityStatus": {
                        "status": "ERROR",
                        "reason": "The page needs to be reloaded."
                      }
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "playabilityStatus": { "status": "OK" },
                      "streamingData": {
                        "adaptiveFormats": [
                          {
                            "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                            "bitrate": 160000,
                            "url": "https://rr2.googlevideo.com/tv_audio_160"
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                }
            },
        )
        assertTrue(result.isSuccess)
        assertEquals(listOf("ANDROID_VR", "TVHTML5_SIMPLY_EMBEDDED_PLAYER"), calledClients)
        val stream = result.getOrThrow()
        assertEquals("https://rr2.googlevideo.com/tv_audio_160", stream.streamUrl)
        assertEquals(YouTubeMusicSourceRepository.TVHTML5_USER_AGENT, stream.userAgent)
    }

    @Test
    fun `parseSearchAlbums extracts covers from thumbnail thumbnailRenderer and croppedSquareThumbnailRenderer`() {
        val json = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_1" } },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album One" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist A" }, { "text": " • " }, { "text": "2024" }] } } }
                                    ],
                                    "thumbnail": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/one=w60-h60-l90-rj" }] }
                                      }
                                    }
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_2" } },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album Two" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist B" }, { "text": " • " }, { "text": "2023" }] } } }
                                    ],
                                    "thumbnailRenderer": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/two=w120-h120-l90-rj" }] }
                                      }
                                    }
                                  }
                                },
                                {
                                  "musicTwoRowItemRenderer": {
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_3" } },
                                    "title": { "runs": [{ "text": "Album Three" }] },
                                    "subtitle": { "runs": [{ "text": "Artist C" }, { "text": " • " }, { "text": "2022" }] },
                                    "thumbnailRenderer": {
                                      "croppedSquareThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/three=w226-h226-l90-rj" }] }
                                      }
                                    }
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val albums = InnerTubeParser.parseSearchAlbums(json)
        assertEquals(3, albums.size)
        assertEquals("https://lh3.googleusercontent.com/one=w544-h544-l90-rj", albums[0].artworkUrl)
        assertEquals("https://lh3.googleusercontent.com/two=w544-h544-l90-rj", albums[1].artworkUrl)
        assertEquals("https://lh3.googleusercontent.com/three=w544-h544-l90-rj", albums[2].artworkUrl)
    }

    @Test
    fun `extractVisitorData extractContinuationToken and rotateFeedTracks behave correctly`() {
        val nextContJson = """
            {
              "responseContext": { "visitorData": "CgtfdGVzdF92aXNpdG9y" },
              "continuations": [{ "nextContinuationData": { "continuation": "TOKEN_NEXT_1" } }]
            }
        """.trimIndent()
        assertEquals("CgtfdGVzdF92aXNpdG9y", InnerTubeParser.extractVisitorData(nextContJson))
        assertEquals("TOKEN_NEXT_1", InnerTubeParser.extractContinuationToken(nextContJson))

        val cmdContJson = """
            {
              "continuationItemRenderer": {
                "continuationEndpoint": {
                  "continuationCommand": { "token": "TOKEN_CMD_2" }
                }
              }
            }
        """.trimIndent()
        assertEquals("TOKEN_CMD_2", InnerTubeParser.extractContinuationToken(cmdContJson))

        val tracks = (1..4).map { idx ->
            Track(
                id = "online_v$idx",
                remoteTrackId = "v$idx",
                title = "Track $idx",
                artist = "Artist",
                durationMs = 180_000L,
                contentUri = "",
                sourceType = TrackSourceType.ONLINE,
            )
        }
        val unseenFirst = InnerTubeParser.rotateFeedTracks(
            newTracks = tracks,
            previousIds = setOf("v1", "v2"),
            refreshCount = 1,
        )
        assertEquals(listOf("v3", "v4", "v1", "v2"), unseenFirst.map { it.remoteTrackId })

        val allSeenRotated = InnerTubeParser.rotateFeedTracks(
            newTracks = tracks,
            previousIds = setOf("v1", "v2", "v3", "v4"),
            refreshCount = 1,
        )
        assertEquals(listOf("v2", "v3", "v4", "v1"), allSeenRotated.map { it.remoteTrackId })
    }

    @Test
    fun `MIGRATION_2_3 creates liked_tracks adds mediaStoreId and preserves existing rows`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v2_v3_test_${System.nanoTime()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `downloaded_tracks` (
                                `remoteTrackId` TEXT NOT NULL PRIMARY KEY,
                                `trackKey` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `artist` TEXT NOT NULL,
                                `album` TEXT NOT NULL,
                                `durationMs` INTEGER NOT NULL,
                                `artworkUrl` TEXT,
                                `mediaStoreUri` TEXT NOT NULL,
                                `relativePath` TEXT NOT NULL,
                                `fileName` TEXT NOT NULL,
                                `qualityKbps` INTEGER NOT NULL,
                                `fileSizeBytes` INTEGER NOT NULL,
                                `mimeType` TEXT NOT NULL,
                                `downloadedAtUtcMs` INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE `download_queue` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `trackId` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `artist` TEXT NOT NULL,
                                `album` TEXT NOT NULL,
                                `artworkUrl` TEXT,
                                `qualityKbps` INTEGER NOT NULL,
                                `status` TEXT NOT NULL,
                                `progress` INTEGER NOT NULL,
                                `errorMessage` TEXT,
                                `createdAtEpochMs` INTEGER NOT NULL,
                                `durationMs` INTEGER NOT NULL DEFAULT 0,
                                `streamUrl` TEXT NOT NULL DEFAULT '',
                                `sourceProvider` TEXT NOT NULL DEFAULT 'youtube_music'
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `downloaded_tracks` VALUES (
                                'vid1', 'luna::echo', 'Echo', 'Luna', 'Nightfall', 180000,
                                'https://img/cover.jpg', 'content://media/1', 'Music/Auralis/',
                                'Luna - Echo.m4a', 256, 4096000, 'audio/mp4', 1700000000000
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `download_queue` (
                                `trackId`, `title`, `artist`, `album`, `artworkUrl`,
                                `qualityKbps`, `status`, `progress`, `errorMessage`, `createdAtEpochMs`
                            ) VALUES (
                                'vid2', 'Aurora', 'Sol', 'Dawn', NULL,
                                128, 'PENDING', 0, NULL, 1700000001000
                            )
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )

        val db = helper.writableDatabase
        AuralisDatabase.MIGRATION_2_3.migrate(db)

        // Verify downloaded_tracks preserved and nullable mediaStoreId added
        db.query("SELECT title, mediaStoreId FROM downloaded_tracks WHERE remoteTrackId = 'vid1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Echo", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }

        // Verify download_queue preserved
        db.query("SELECT trackId, status FROM download_queue WHERE trackId = 'vid2'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("vid2", cursor.getString(0))
            assertEquals("PENDING", cursor.getString(1))
        }

        // Verify liked_tracks accepts insert and query
        db.execSQL(
            """
            INSERT INTO `liked_tracks` (
                `trackId`, `title`, `artist`, `album`, `artworkUrl`,
                `durationMs`, `localUri`, `isAuralisDownload`, `likedAtEpochMs`
            ) VALUES (
                'vid1', 'Echo', 'Luna', 'Nightfall', 'https://img/cover.jpg',
                180000, 'content://media/1', 1, 1700000005000
            )
            """.trimIndent(),
        )
        db.query("SELECT trackId, isAuralisDownload, likedAtEpochMs FROM liked_tracks").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("vid1", cursor.getString(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals(1700000005000L, cursor.getLong(2))
        }

        helper.close()
        SQLiteDatabase.deleteDatabase(context.getDatabasePath(dbName))
    }

    @Test
    fun `parseSearchSuggestions extracts unique suggestions and respects limit`() {
        val json = """
            {
              "contents": [{
                "searchSuggestionsSectionRenderer": {
                  "contents": [
                    {
                      "searchSuggestionRenderer": {
                        "suggestion": { "runs": [{ "text": "midnight " }, { "text": "city" }] },
                        "navigationEndpoint": { "searchEndpoint": { "query": "midnight city" } }
                      }
                    },
                    {
                      "searchSuggestionRenderer": {
                        "suggestion": { "runs": [{ "text": "Midnight City" }] }
                      }
                    },
                    {
                      "searchSuggestionRenderer": {
                        "suggestion": { "runs": [{ "text": "midnight sky" }] }
                      }
                    },
                    {
                      "historySuggestionRenderer": {
                        "suggestion": { "runs": [{ "text": "midnight memories" }] }
                      }
                    },
                    {
                      "historySuggestionRenderer": {
                        "suggestion": { "runs": [{ "text": "midnight train" }] }
                      }
                    }
                  ]
                }
              }]
            }
        """.trimIndent()

        val suggestions = InnerTubeParser.parseSearchSuggestions(json, limit = 3)
        assertEquals(
            listOf("midnight city", "midnight sky", "midnight memories"),
            suggestions,
        )
        assertTrue(InnerTubeParser.parseSearchSuggestions("").isEmpty())
    }

    @Test
    fun `MIGRATION_3_4 creates recent_items and preserves existing v3 tables`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v3_v4_test_${System.nanoTime()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `liked_tracks` (
                                `trackId` TEXT NOT NULL PRIMARY KEY,
                                `title` TEXT NOT NULL,
                                `artist` TEXT NOT NULL,
                                `album` TEXT NOT NULL,
                                `artworkUrl` TEXT,
                                `durationMs` INTEGER NOT NULL,
                                `localUri` TEXT,
                                `isAuralisDownload` INTEGER NOT NULL,
                                `likedAtEpochMs` INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            INSERT INTO `liked_tracks` VALUES (
                                'vid_like_1', 'Nocturne', 'Luna', 'Night', NULL, 200000, NULL, 0, 1700000010000
                            )
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )

        val db = helper.writableDatabase
        AuralisDatabase.MIGRATION_3_4.migrate(db)

        // Existing v3 table preserved
        db.query("SELECT trackId, title FROM liked_tracks WHERE trackId = 'vid_like_1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("vid_like_1", cursor.getString(0))
            assertEquals("Nocturne", cursor.getString(1))
        }

        // New v4 recent_items table accepts insert and query
        db.execSQL(
            """
            INSERT INTO `recent_items` (
                `itemId`, `itemType`, `title`, `artist`, `album`,
                `artworkUrl`, `durationMs`, `contentUri`, `sourceType`, `viewedAtEpochMs`
            ) VALUES (
                'track:vid_1', 'TRACK', 'Midnight City', 'M83', 'Hurry Up',
                'https://img/cover.jpg', 243000, '', 'ONLINE', 1700000099000
            )
            """.trimIndent(),
        )
        db.query("SELECT itemId, itemType, title, viewedAtEpochMs FROM recent_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("track:vid_1", cursor.getString(0))
            assertEquals("TRACK", cursor.getString(1))
            assertEquals("Midnight City", cursor.getString(2))
            assertEquals(1700000099000L, cursor.getLong(3))
        }

        helper.close()
        SQLiteDatabase.deleteDatabase(context.getDatabasePath(dbName))
    }

    @Test
    fun `AuralisDao clearFailedAndCancelledQueueItems removes only FAILED and CANCELLED`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AuralisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.auralisDao()
            dao.insertQueueItems(
                listOf(
                    DownloadQueueEntity(0, "t_pending", "Pending", "A", "Alb", null, 128, "PENDING", 0, null, 1L),
                    DownloadQueueEntity(0, "t_dl", "Downloading", "A", "Alb", null, 128, "DOWNLOADING", 50, null, 2L),
                    DownloadQueueEntity(0, "t_done", "Completed", "A", "Alb", null, 128, "COMPLETED", 100, null, 3L),
                    DownloadQueueEntity(0, "t_fail", "Failed", "A", "Alb", null, 128, "FAILED", 15, "Error", 4L),
                    DownloadQueueEntity(0, "t_cancel", "Cancelled", "A", "Alb", null, 128, "CANCELLED", 0, null, 5L),
                ),
            )

            dao.clearFailedAndCancelledQueueItems()

            val remaining = dao.observeDownloadQueue().first()
            assertEquals(
                setOf("t_pending", "t_dl", "t_done"),
                remaining.map { it.trackId }.toSet(),
            )
            assertTrue(remaining.none { it.status == "FAILED" || it.status == "CANCELLED" })
        } finally {
            db.close()
        }
    }

    @Test
    fun `AuralisDao search history supports individual deletion and full clear`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AuralisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.auralisDao()
            dao.upsertSearchHistory(SearchHistoryEntity("daft punk", 1_000L))
            dao.upsertSearchHistory(SearchHistoryEntity("m83", 2_000L))
            dao.upsertSearchHistory(SearchHistoryEntity("the weeknd", 3_000L))

            // Delete a single entry
            dao.deleteSearchHistory("m83")
            val afterSingleDelete = dao.observeSearchHistory().first()
            assertEquals(listOf("the weeknd", "daft punk"), afterSingleDelete.map { it.query })

            // Clear all entries
            dao.clearSearchHistory()
            val afterClearAll = dao.observeSearchHistory().first()
            assertTrue(afterClearAll.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `parseBrowseFeed extracts twoRow items with watchEndpoint inside thumbnailOverlay`() {
        val json = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicCarouselShelfRenderer": {
                              "contents": [{
                                "musicTwoRowItemRenderer": {
                                  "title": { "runs": [{ "text": "Overlay Hit" }] },
                                  "subtitle": { "runs": [{ "text": "Canción" }, { "text": " • " }, { "text": "Synth Artist" }] },
                                  "thumbnailOverlay": {
                                    "musicItemThumbnailOverlayRenderer": {
                                      "content": {
                                        "musicPlayButtonRenderer": {
                                          "playNavigationEndpoint": {
                                            "watchEndpoint": { "videoId": "ovl_vid_999" }
                                          }
                                        }
                                      }
                                    }
                                  },
                                  "thumbnailRenderer": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": {
                                        "thumbnails": [{ "url": "https://lh3.googleusercontent.com/ovl=w226-h226-l90-rj" }]
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val tracks = InnerTubeParser.parseBrowseFeed(json)
        assertEquals(1, tracks.size)
        assertEquals("ovl_vid_999", tracks[0].remoteTrackId)
        assertEquals("Overlay Hit", tracks[0].title)
        assertEquals("Synth Artist", tracks[0].artist)
        assertTrue(tracks[0].artworkUrl!!.contains("=w544-h544"))
    }
}


