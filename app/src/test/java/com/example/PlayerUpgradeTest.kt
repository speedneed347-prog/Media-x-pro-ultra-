package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.player.AspectResizeMode
import com.example.core.player.EqPresetData
import com.example.core.player.PlayerMediaDetails
import com.example.core.player.PlayerMediaRequest
import com.example.core.player.PlayerOrientationPref
import com.example.core.player.SubtitleOffsetHelper
import com.example.core.player.VideoMetadataRepository
import com.example.data.local.MediaXDatabase
import com.example.data.repository.BookmarkRepository
import com.example.data.repository.PlayerSettingsRepository
import com.example.data.repository.PlaylistRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlayerUpgradeTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun subtitleOffset_shiftsPositiveNegativeAndClampsAtZero() {
        val sample = """
            1
            00:00:01,500 --> 00:00:03,200
            Hello world

            2
            00:01:59,800 --> 00:02:02,100
            Second line
        """.trimIndent()

        // No-op on 0ms
        assertEquals(sample, SubtitleOffsetHelper.shiftTimestamps(sample, 0L))

        // +1500ms shift
        val plus = SubtitleOffsetHelper.shiftTimestamps(sample, 1500L)
        assertTrue(plus.contains("00:00:03,000 --> 00:00:04,700"))
        assertTrue(plus.contains("00:02:01,300 --> 00:02:03,600"))

        // -2000ms shift clamps first cue start to 00:00:00,000
        val minus = SubtitleOffsetHelper.shiftTimestamps(sample, -2000L)
        assertTrue(minus.contains("00:00:00,000 --> 00:00:01,200"))
        assertTrue(minus.contains("00:01:57,800 --> 00:02:00,100"))
    }

    @Test
    fun ffprobeJsonParser_extractsContainerStreamsAndSubtitles() {
        val repo = VideoMetadataRepository(context)
        val raw = """
            {
              "format": {
                "format_long_name": "QuickTime / MOV",
                "duration": "125.5",
                "size": "10485760"
              },
              "streams": [
                {
                  "codec_type": "video",
                  "codec_long_name": "H.264 / AVC",
                  "width": 1920,
                  "height": 1080,
                  "avg_frame_rate": "30000/1001",
                  "bit_rate": "4500000"
                },
                {
                  "codec_type": "audio",
                  "codec_long_name": "AAC (Advanced Audio Coding)",
                  "channels": 2,
                  "channel_layout": "stereo",
                  "sample_rate": "48000",
                  "bit_rate": "192000"
                },
                { "codec_type": "subtitle" },
                { "codec_type": "subtitle" }
              ]
            }
        """.trimIndent()

        val parsed = repo.parseFfprobeJson(raw, PlayerMediaDetails())
        assertEquals("QuickTime / MOV", parsed.container)
        assertEquals("1920 × 1080", parsed.resolution)
        assertEquals("29.97 fps", parsed.frameRate)
        assertEquals("4500 kbps", parsed.videoBitrate)
        assertEquals("H.264 / AVC", parsed.videoCodec)
        assertEquals("2 ch (stereo)", parsed.audioChannels)
        assertEquals("48000 Hz", parsed.sampleRate)
        assertEquals("192 kbps", parsed.audioBitrate)
        assertEquals(2, parsed.subtitleCount)
        assertEquals("FFprobe", parsed.source)
    }

    @Test
    fun eqBuiltInPresets_has9PresetsAnd10BandsEach() {
        assertEquals(10, EqPresetData.FREQ_LABELS.size)
        assertEquals(10, EqPresetData.FREQ_HZ.size)
        assertEquals(9, EqPresetData.BUILT_IN.size)
        val expectedNames = listOf(
            "Flat", "Classical", "Club", "Dance",
            "Full Bass", "Full Bass and Treble", "Full Treble",
            "Headphones", "Custom",
        )
        assertEquals(expectedNames, EqPresetData.BUILT_IN.map { it.name })
        EqPresetData.BUILT_IN.forEach { preset ->
            assertEquals("Preset ${preset.name} must have 10 bands", 10, preset.bandLevelsMb.size)
        }
    }

    @Test
    fun playerSettingsRepository_persistsAndRestoresAllOptions() {
        val repo = PlayerSettingsRepository(context)
        repo.update {
            it.copy(
                defaultSpeed = 1.5f,
                doubleTapSeekSeconds = 15,
                controlTimeoutSeconds = 6,
                defaultOrientation = PlayerOrientationPref.LANDSCAPE,
                defaultAspectRatio = AspectResizeMode.FILL,
                pinchZoomEnabled = false,
                keepScreenOn = false,
                audioNotificationEnabled = false,
                pauseOnHeadphoneUnplug = false,
                defaultEqPresetName = "Classical",
                defaultBassBoost = 350,
            )
        }

        val reloaded = PlayerSettingsRepository(context).settings.value
        assertEquals(1.5f, reloaded.defaultSpeed, 0.001f)
        assertEquals(15, reloaded.doubleTapSeekSeconds)
        assertEquals(6, reloaded.controlTimeoutSeconds)
        assertEquals(PlayerOrientationPref.LANDSCAPE, reloaded.defaultOrientation)
        assertEquals(AspectResizeMode.FILL, reloaded.defaultAspectRatio)
        assertFalse(reloaded.pinchZoomEnabled)
        assertFalse(reloaded.keepScreenOn)
        assertFalse(reloaded.audioNotificationEnabled)
        assertFalse(reloaded.pauseOnHeadphoneUnplug)
        assertEquals("Classical", reloaded.defaultEqPresetName)
        assertEquals(350, reloaded.defaultBassBoost)
    }

    @Test
    fun roomMigration2To3_preservesDownloadedMediaAndCreatesPlayerTables() {
        val dbName = "migration_test_${System.nanoTime()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        MediaXDatabase.MIGRATION_1_2.migrate(db)
                        db.execSQL(
                            """
                            INSERT INTO downloaded_media
                            (id, title, sourceUrl, resolution, formatLabel, container, filePath, sizeBytes, sha256Hash, thumbnailUrl, exportedToPublic, downloadedAt)
                            VALUES ('m1', 'Keep Me', 'https://example.com', '1080p', 'MP4', 'mp4', '/tmp/a.mp4', 1234, 'abc', NULL, 0, 1000)
                            """.trimIndent(),
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        val rawDb = helper.writableDatabase
        MediaXDatabase.MIGRATION_2_3.migrate(rawDb)

        rawDb.query("SELECT id, title FROM downloaded_media").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("m1", c.getString(0))
            assertEquals("Keep Me", c.getString(1))
        }

        val expectedTables = listOf(
            "playlists",
            "playlist_items",
            "media_bookmarks",
            "playback_history",
            "favorite_tracks",
            "saved_queue_items",
            "eq_custom_presets",
        )
        expectedTables.forEach { table ->
            rawDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'").use { c ->
                assertTrue("Table $table should exist after MIGRATION_2_3", c.moveToFirst())
            }
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun playlistBookmarkQueueAndCustomEqCrud_workOnRoomDatabase() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val playlistRepo = PlaylistRepository(db.playerDao())
            val bookmarkRepo = BookmarkRepository(db.playerDao())

            val m1 = PlayerMediaRequest("id1", "Track One", Uri.parse("file:///tmp/1.mp4"), isLocalFile = true)
            val m2 = PlayerMediaRequest("id2", "Track Two", Uri.parse("file:///tmp/2.mp3"), isLocalFile = true, isAudioOnlySource = true)

            // Playlist CRUD
            val pl = playlistRepo.createPlaylist("Roadtrip", "AUDIO", listOf(m1))
            playlistRepo.addItemToPlaylist(pl.id, m2, durationMs = 240_000L)
            assertEquals(2, playlistRepo.getPlaylistRequests(pl.id).size)
            playlistRepo.renamePlaylist(pl.id, "Evening Mix")
            assertEquals("Evening Mix", playlistRepo.playlists.first().first().name)

            // Bookmarks CRUD
            val bmId = bookmarkRepo.addBookmark("id1", "Chorus", 45_000L)
            assertEquals("Chorus", bookmarkRepo.observeForMedia("id1").first().first().label)
            bookmarkRepo.renameBookmark(bmId, "Best Drop")
            assertEquals("Best Drop", bookmarkRepo.observeForMedia("id1").first().first().label)
            bookmarkRepo.deleteBookmark(bmId)
            assertTrue(bookmarkRepo.observeForMedia("id1").first().isEmpty())

            // Queue save/restore
            playlistRepo.saveQueue(listOf(m1, m2), "AUDIO")
            assertEquals(listOf("id1", "id2"), playlistRepo.restoreQueue().map { it.id })

            // Favorite & History
            playlistRepo.toggleFavorite(m1, isCurrentlyFavorite = false, mediaKind = "VIDEO", durationMs = 100_000L)
            assertTrue(playlistRepo.observeIsFavorite("id1").first())
            playlistRepo.recordHistory(m1, "VIDEO", 12_000L, 100_000L)
            assertEquals(1, playlistRepo.history.first().first().playCount)

            // Custom EQ preset CRUD
            val eq = playlistRepo.saveCustomEqPreset("Warm", listOf(200, 150, 50, 0, 0, 0, 0, -50, -100, -150), 100, 200, 150)
            playlistRepo.renameCustomEqPreset(eq.id, "Warm Studio")
            assertEquals("Warm Studio", playlistRepo.customEqPresets.first().first().name)
            playlistRepo.deleteCustomEqPreset(eq.id)
            assertTrue(playlistRepo.customEqPresets.first().isEmpty())
        } finally {
            db.close()
        }
    }
}
