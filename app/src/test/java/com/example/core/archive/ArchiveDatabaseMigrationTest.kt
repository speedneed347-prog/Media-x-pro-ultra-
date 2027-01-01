package com.example.core.archive

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MediaXDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ArchiveDatabaseMigrationTest {

    @Test
    fun `migration 3 to 4 preserves existing downloaded_media rows and creates archive tables`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_3_4.db"
        context.deleteDatabase(dbName)

        val callback = object : SupportSQLiteOpenHelper.Callback(3) {
            override fun onCreate(db: SupportSQLiteDatabase) {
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
                db.execSQL(
                    """
                    INSERT INTO `downloaded_media` VALUES (
                        'dl_1',
                        'Existing Video',
                        'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
                        '1080p',
                        'MP4 1080p',
                        'mp4',
                        '/data/user/0/com.aistudio.mediax.kpxvqr/files/v.mp4',
                        1234567,
                        'abc123',
                        NULL,
                        0,
                        1700000000000
                    )
                    """.trimIndent(),
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build(),
        )

        val db = helper.writableDatabase
        try {
            // Apply the real production migration 3 -> 4
            MediaXDatabase.MIGRATION_3_4.migrate(db)

            // 1. Existing downloaded_media row must be untouched
            db.query("SELECT id, title, container FROM downloaded_media").use { cursor ->
                assertTrue("Expected existing downloaded_media row to survive migration", cursor.moveToFirst())
                assertEquals("dl_1", cursor.getString(0))
                assertEquals("Existing Video", cursor.getString(1))
                assertEquals("mp4", cursor.getString(2))
            }

            // 2. All 5 new Audio Archive tables must exist
            val expectedTables = setOf(
                "archived_channels",
                "archived_tracks",
                "archive_jobs",
                "offline_tracks",
                "archive_sync_state",
            )
            val foundTables = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type='table'").use { cursor ->
                while (cursor.moveToNext()) {
                    foundTables.add(cursor.getString(0))
                }
            }
            expectedTables.forEach { table ->
                assertTrue("Missing archive table after MIGRATION_3_4: $table", table in foundTables)
            }

            // 3. Indexes must exist
            val foundIndexes = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type='index'").use { cursor ->
                while (cursor.moveToNext()) {
                    foundIndexes.add(cursor.getString(0))
                }
            }
            assertTrue("index_archived_tracks_channelId" in foundIndexes)
            assertTrue("index_archived_tracks_archiveStatus" in foundIndexes)
            assertTrue("index_archive_jobs_state" in foundIndexes)
            assertTrue("index_archive_jobs_channelId" in foundIndexes)
            assertTrue("index_offline_tracks_channelId" in foundIndexes)
        } finally {
            db.close()
            helper.close()
            context.deleteDatabase(dbName)
        }
    }
}
