package com.example.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Offline-first Room database (v2).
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
    ],
    version = 2,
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

        fun create(context: Context): AuralisDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AuralisDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}
