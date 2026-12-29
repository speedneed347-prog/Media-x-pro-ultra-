package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.extractor.PlaylistAudioFormat
import com.example.core.extractor.PlaylistAudioQuality
import com.example.core.extractor.PlaylistAudioSettings
import com.example.core.extractor.PlaylistAudioSettingsStore
import com.example.core.extractor.PlaylistDownloadBehavior
import com.example.core.extractor.PlaylistMaxItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaylistAudioSettingsTest {

    @Test
    fun defaultsAreDisabledWithSensibleAudioOptions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PlaylistAudioSettingsStore(context)
        val defaults = store.read()
        assertFalse(defaults.enabled)
        assertEquals(PlaylistAudioFormat.MP3, defaults.format)
        assertEquals(PlaylistAudioQuality.KBPS_320, defaults.quality)
        assertEquals(PlaylistMaxItems.ALL, defaults.maxItems)
        assertEquals(PlaylistDownloadBehavior.PREVIEW_FIRST, defaults.behavior)
        assertTrue(defaults.embedThumbnail)
        assertTrue(defaults.embedMetadata)
        assertTrue(defaults.createSubfolder)
        assertTrue(defaults.skipExisting)
        assertTrue(defaults.numberFilenames)
    }

    @Test
    fun writeAndReadRoundTripsAllFieldsAndUpdatesSummary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PlaylistAudioSettingsStore(context)
        val updated = PlaylistAudioSettings(
            enabled = true,
            format = PlaylistAudioFormat.OPUS,
            quality = PlaylistAudioQuality.KBPS_192,
            maxItems = PlaylistMaxItems.LIMIT_25,
            behavior = PlaylistDownloadBehavior.AUTO_DOWNLOAD,
            embedThumbnail = false,
            embedMetadata = true,
            createSubfolder = false,
            skipExisting = false,
            numberFilenames = true,
        )
        store.write(updated)

        val reloaded = PlaylistAudioSettingsStore(context).read()
        assertEquals(updated, reloaded)
        assertEquals("Opus • 192 kbps • max 25", reloaded.shortSummary())

        val flacSummary = reloaded.copy(format = PlaylistAudioFormat.FLAC, maxItems = PlaylistMaxItems.ALL).shortSummary()
        assertEquals("FLAC • all tracks", flacSummary)
    }
}
