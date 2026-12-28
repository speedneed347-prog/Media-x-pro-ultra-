package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DiagnosticReportEntity::class,
        RepairHistoryEntity::class,
        EngineSnapshotEntity::class,
        DownloadJobEntity::class,
        DownloadedMediaEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        MediaBookmarkEntity::class,
        PlaybackHistoryEntity::class,
        FavoriteTrackEntity::class,
        SavedQueueItemEntity::class,
        EqCustomPresetEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class MediaXDatabase : RoomDatabase() {
    abstract fun mediaXDao(): MediaXDao
    abstract fun playerDao(): PlayerDao

    companion object {
        @Volatile
        private var instance: MediaXDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `downloaded_media` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `sourceUrl` TEXT NOT NULL,
                        `resolution` TEXT NOT NULL,
                        `formatLabel` TEXT NOT NULL,
                        `container` TEXT NOT NULL,
                        `filePath` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `sha256Hash` TEXT NOT NULL,
                        `thumbnailUrl` TEXT,
                        `exportedToPublic` INTEGER NOT NULL,
                        `downloadedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlists` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `mediaKind` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlist_items` (
                        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `playlistId` TEXT NOT NULL,
                        `mediaId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `subtitle` TEXT,
                        `artworkUrl` TEXT,
                        `isLocalFile` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId` ON `playlist_items` (`playlistId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_bookmarks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `mediaId` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `positionMs` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_bookmarks_mediaId` ON `media_bookmarks` (`mediaId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playback_history` (
                        `mediaId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `subtitle` TEXT,
                        `artworkUrl` TEXT,
                        `isLocalFile` INTEGER NOT NULL,
                        `mediaKind` TEXT NOT NULL,
                        `lastPositionMs` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `playCount` INTEGER NOT NULL,
                        `lastPlayedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mediaId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `favorite_tracks` (
                        `mediaId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `subtitle` TEXT,
                        `artworkUrl` TEXT,
                        `isLocalFile` INTEGER NOT NULL,
                        `mediaKind` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mediaId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `saved_queue_items` (
                        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `mediaId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `subtitle` TEXT,
                        `artworkUrl` TEXT,
                        `isLocalFile` INTEGER NOT NULL,
                        `mediaKind` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `eq_custom_presets` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `bandLevelsCsv` TEXT NOT NULL,
                        `preampMb` INTEGER NOT NULL,
                        `bassBoostStrength` INTEGER NOT NULL,
                        `virtualizerStrength` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        fun getInstance(context: Context): MediaXDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MediaXDatabase::class.java,
                    "mediax_local_telemetry.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
        }
    }
}
