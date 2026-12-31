package com.example.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Offline-first Room database (v4).
 * Policy: NEVER use fallbackToDestructiveMigration(). Always increment [version]
 * and provide an explicit Migration (MIGRATION_X_Y) when altering schema.
 */
@Database(
    entities = [
        SearchHistoryEntity::class,
        DownloadedTrackEntity::class,
        DownloadQueueEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        LyricsCacheEntity::class,
        LikedTrackEntity::class,
        RecentItemEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AuralisDatabase : RoomDatabase() {
    abstract fun auralisDao(): AuralisDao

    companion object {
        private const val DB_NAME = "auralis.db"

        /**
         * Explicit migration v1 -> v2:
         * - Creates `download_queue` table + indices for persistent serial downloads.
         * - Preserves `downloaded_tracks.album` (adds it defensively only if missing on legacy schema).
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `download_queue` (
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
                    "CREATE INDEX IF NOT EXISTS `index_download_queue_trackId` ON `download_queue` (`trackId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_download_queue_status` ON `download_queue` (`status`)",
                )

                // Verify downloaded_tracks.album exists; preserve existing column untouched
                var hasAlbumColumn = false
                db.query("PRAGMA table_info(`downloaded_tracks`)").use { cursor ->
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIndex >= 0 && cursor.getString(nameIndex) == "album") {
                            hasAlbumColumn = true
                            break
                        }
                    }
                }
                if (!hasAlbumColumn) {
                    db.execSQL(
                        "ALTER TABLE `downloaded_tracks` ADD COLUMN `album` TEXT NOT NULL DEFAULT 'Sencillos'",
                    )
                }
            }
        }

        /**
         * Explicit migration v2 -> v3:
         * - Creates `liked_tracks` table for favorited songs.
         * - Adds nullable `mediaStoreId` column to `downloaded_tracks` for strict deduplication.
         * - Preserves all rows in `downloaded_tracks` and `download_queue`.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `liked_tracks` (
                        `trackId` TEXT NOT NULL PRIMARY KEY,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `album` TEXT NOT NULL,
                        `artworkUrl` TEXT,
                        `durationMs` INTEGER NOT NULL,
                        `localUri` TEXT NOT NULL,
                        `isAuralisDownload` INTEGER NOT NULL,
                        `likedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )

                var hasMediaStoreIdColumn = false
                db.query("PRAGMA table_info(`downloaded_tracks`)").use { cursor ->
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIndex >= 0 && cursor.getString(nameIndex) == "mediaStoreId") {
                            hasMediaStoreIdColumn = true
                            break
                        }
                    }
                }
                if (!hasMediaStoreIdColumn) {
                    db.execSQL(
                        "ALTER TABLE `downloaded_tracks` ADD COLUMN `mediaStoreId` INTEGER",
                    )
                }
            }
        }

        /**
         * Explicit migration v3 -> v4:
         * - Creates `recent_items` table for recent played/opened tracks and albums shown in search.
         * - Preserves all v3 tables untouched.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recent_items` (
                        `itemId` TEXT NOT NULL PRIMARY KEY,
                        `itemType` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `album` TEXT NOT NULL,
                        `artworkUrl` TEXT,
                        `durationMs` INTEGER NOT NULL,
                        `contentUri` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `viewedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        fun create(context: Context): AuralisDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AuralisDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
        }
    }
}
