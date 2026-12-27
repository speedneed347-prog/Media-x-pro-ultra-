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
    ],
    version = 2,
    exportSchema = false,
)
abstract class MediaXDatabase : RoomDatabase() {
    abstract fun mediaXDao(): MediaXDao

    companion object {
        @Volatile
        private var instance: MediaXDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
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

        fun getInstance(context: Context): MediaXDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MediaXDatabase::class.java,
                    "mediax_local_telemetry.db",
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
        }
    }
}
