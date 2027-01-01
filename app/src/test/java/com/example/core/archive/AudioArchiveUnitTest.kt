package com.example.core.archive

import com.example.core.archive.ArchiveAudioProcessor.SourceProbe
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
class AudioArchiveUnitTest {

    @Test
    fun `youtube url detection handles standard music shorts youtu_be and rejects others`() {
        assertTrue(YouTubeMetadataHelper.isYouTubeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(YouTubeMetadataHelper.isYouTubeUrl("https://music.youtube.com/watch?v=abcDEF12345"))
        assertTrue(YouTubeMetadataHelper.isYouTubeUrl("https://youtu.be/abcDEF12345?si=test"))
        assertTrue(YouTubeMetadataHelper.isYouTubeUrl("https://m.youtube.com/shorts/xyz_1234567"))

        assertFalse(YouTubeMetadataHelper.isYouTubeUrl("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(YouTubeMetadataHelper.isYouTubeUrl("https://vimeo.com/123456789"))
        assertFalse(YouTubeMetadataHelper.isYouTubeUrl("https://notyoutube.com/watch?v=abcDEF12345"))
        assertFalse(YouTubeMetadataHelper.isYouTubeUrl(null))
        assertFalse(YouTubeMetadataHelper.isYouTubeUrl("   "))
    }

    @Test
    fun `video id extraction handles watch youtu_be shorts embed and live`() {
        assertEquals("dQw4w9WgXcQ", YouTubeMetadataHelper.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123"))
        assertEquals("abcDEF12345", YouTubeMetadataHelper.extractYouTubeVideoId("https://youtu.be/abcDEF12345?t=30"))
        assertEquals("xyz_1234567", YouTubeMetadataHelper.extractYouTubeVideoId("https://youtube.com/shorts/xyz_1234567"))
        assertEquals("embedId_999", YouTubeMetadataHelper.extractYouTubeVideoId("https://www.youtube.com/embed/embedId_999"))
        assertEquals("liveId_0001", YouTubeMetadataHelper.extractYouTubeVideoId("https://www.youtube.com/live/liveId_0001"))
        assertNull(YouTubeMetadataHelper.extractYouTubeVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTubeMetadataHelper.extractYouTubeVideoId("https://www.youtube.com/channel/UC123456"))
    }

    @Test
    fun `repository naming sanitizes special chars unicode length and collisions`() {
        assertEquals(
            "MediaX-Example-Music-Channel",
            YouTubeMetadataHelper.buildRepositoryName("Example Music Channel", "UC1234567890"),
        )
        assertEquals(
            "MediaX-Cafe-Beats-Official",
            YouTubeMetadataHelper.buildRepositoryName("Café Beats & Official!", "UCabcdef123"),
        )
        val blankFallback = YouTubeMetadataHelper.buildRepositoryName("   ", "UC987654")
        assertTrue("Expected MediaX-Channel- fallback, got $blankFallback", blankFallback.startsWith("MediaX-Channel-"))

        val collided = YouTubeMetadataHelper.buildRepositoryName("Example Music Channel", "UC123456", collisionSuffix = true)
        assertTrue(collided.startsWith("MediaX-Example-Music-Channel-"))
        assertTrue(collided.endsWith("123456"))

        val veryLong = "A".repeat(160)
        val capped = YouTubeMetadataHelper.buildRepositoryName(veryLong, "UC999999", collisionSuffix = true)
        assertTrue("Repo name exceeded GitHub 100 char limit: ${capped.length}", capped.length <= 100)
        assertFalse(capped.endsWith("-"))
        assertFalse(capped.endsWith("."))
    }

    @Test
    fun `track markdown metadata contains required fields and no secrets`() {
        val md = YouTubeMetadataHelper.buildTrackMarkdown(
            title = "Test Song",
            channelName = "Demo Channel",
            channelId = "UC1234",
            videoId = "vid_1234567",
            originalUrl = "https://www.youtube.com/watch?v=vid_1234567",
            durationSec = 215L,
            format = "m4a",
            codec = "AAC-LC",
            bitrateKbps = 96,
            fileSizeLabel = "2.5 MB",
            thumbnailRelPath = "thumbnails/vid_1234567.jpg",
            audioRelPath = "audio/vid_1234567.m4a",
            archiveDateIso = "2027-01-01T00:00:00Z",
        )
        assertTrue(md.contains("Title: Test Song"))
        assertTrue(md.contains("Channel Name: Demo Channel"))
        assertTrue(md.contains("Channel ID: UC1234"))
        assertTrue(md.contains("YouTube Video ID: vid_1234567"))
        assertTrue(md.contains("Audio Format: M4A"))
        assertTrue(md.contains("Bitrate: 96 kbps"))
        assertTrue(md.contains("Thumbnail: ../thumbnails/vid_1234567.jpg"))
        assertTrue(md.contains("Audio Path: ../audio/vid_1234567.m4a"))
        assertTrue(md.contains("Content Authorization: USER_CONFIRMED"))
        assertFalse(md.contains("ghp_"))
        assertFalse(md.contains("github_pat_"))
        assertFalse(md.contains("Authorization: Bearer"))
    }

    @Test
    fun `mergeLibraryIndexJson preserves existing tracks and deduplicates by videoId`() {
        val track1 = YouTubeMetadataHelper.LibraryTrackEntry(
            videoId = "vid_001",
            title = "First Song",
            audioFile = "audio/vid_001.m4a",
            thumbnail = "thumbnails/vid_001.jpg",
            metadata = "metadata/vid_001.md",
            durationSec = 180L,
            format = "m4a",
            bitrateKbps = 96,
        )
        val (json1, count1) = YouTubeMetadataHelper.mergeLibraryIndexJson(
            existingJson = null,
            channelId = "UC1",
            channelName = "Channel One",
            newTrack = track1,
        )
        assertEquals(1, count1)
        assertTrue(json1.contains("vid_001"))

        val track2 = track1.copy(videoId = "vid_002", title = "Second Song")
        val (json2, count2) = YouTubeMetadataHelper.mergeLibraryIndexJson(
            existingJson = json1,
            channelId = "UC1",
            channelName = "Channel One",
            newTrack = track2,
        )
        assertEquals(2, count2)
        assertTrue(json2.contains("First Song"))
        assertTrue(json2.contains("Second Song"))

        val track1Updated = track1.copy(title = "First Song Remastered", bitrateKbps = 128)
        val (json3, count3) = YouTubeMetadataHelper.mergeLibraryIndexJson(
            existingJson = json2,
            channelId = "UC1",
            channelName = "Channel One",
            newTrack = track1Updated,
        )
        assertEquals(2, count3)
        assertTrue(json3.contains("First Song Remastered"))
        assertTrue(json3.contains("Second Song"))
    }

    @Test
    fun `encoding presets default to efficient 96kbps AAC-LC and command selection is accurate`() {
        assertEquals(ArchiveQualityPreset.EFFICIENT, AudioArchiveSettings().qualityPreset)
        assertEquals(96, ArchiveQualityPreset.EFFICIENT.bitrateKbps)
        assertEquals("AAC-LC", ArchiveQualityPreset.EFFICIENT.codecLabel)

        val efficientAac = SourceProbe("aac", "mov,mp4,m4a", 200L, 96, 2)
        val opusWebm = SourceProbe("opus", "matroska,webm", 200L, 160, 2)
        val highAac = SourceProbe("aac", "m4a", 200L, 256, 2)

        assertTrue(ArchiveAudioProcessor.shouldStreamCopy(efficientAac, "m4a", ArchiveQualityPreset.EFFICIENT))
        assertFalse(ArchiveAudioProcessor.shouldStreamCopy(highAac, "m4a", ArchiveQualityPreset.EFFICIENT))
        assertTrue(ArchiveAudioProcessor.shouldStreamCopy(highAac, "m4a", ArchiveQualityPreset.ORIGINAL))
        assertFalse(ArchiveAudioProcessor.shouldStreamCopy(opusWebm, "webm", ArchiveQualityPreset.ORIGINAL))
        assertFalse(ArchiveAudioProcessor.shouldStreamCopy(null, "mp4", ArchiveQualityPreset.EFFICIENT))

        val copyCmd = ArchiveAudioProcessor.buildFfmpegCommand("/bin/ffmpeg", "/in.m4a", "/out.m4a", ArchiveQualityPreset.EFFICIENT, streamCopy = true)
        assertTrue(copyCmd.contains("-c:a"))
        assertTrue(copyCmd.contains("copy"))
        assertTrue(copyCmd.contains("-vn"))

        val encodeCmd = ArchiveAudioProcessor.buildFfmpegCommand("/bin/ffmpeg", "/in.mp4", "/out.m4a", ArchiveQualityPreset.EFFICIENT, streamCopy = false)
        assertTrue(encodeCmd.contains("aac_low"))
        assertTrue(encodeCmd.contains("96k"))
        assertTrue(encodeCmd.contains("+faststart"))
    }

    @Test
    fun `archive state transitions enforce completed terminal lock and retryability`() {
        assertTrue(ArchiveState.COMPLETED.isTerminal)
        assertFalse(ArchiveState.COMPLETED.isRetryable)
        assertFalse(ArchiveState.canTransition(ArchiveState.COMPLETED, ArchiveState.FAILED))
        assertFalse(ArchiveState.canTransition(ArchiveState.COMPLETED, ArchiveState.PENDING))

        assertTrue(ArchiveState.FAILED.isRetryable)
        assertTrue(ArchiveState.WAITING_FOR_NETWORK.isRetryable)
        assertTrue(ArchiveState.canTransition(ArchiveState.FAILED, ArchiveState.PENDING))
        assertTrue(ArchiveState.canTransition(ArchiveState.WAITING_FOR_NETWORK, ArchiveState.UPLOADING_AUDIO))
        assertTrue(ArchiveState.canTransition(ArchiveState.PENDING, ArchiveState.EXTRACTING))
    }

    @Test
    fun `backend url validation requires public https host`() {
        assertTrue(AudioArchiveSettings.isValidHttpsBackendUrl("https://us-central1-demo-proj.cloudfunctions.net/archiveApi"))
        assertFalse(AudioArchiveSettings.isValidHttpsBackendUrl("http://example.com/archiveApi"))
        assertFalse(AudioArchiveSettings.isValidHttpsBackendUrl("https://localhost:8443/archiveApi"))
        assertFalse(AudioArchiveSettings.isValidHttpsBackendUrl("https://192.168.1.5/archiveApi"))
        assertFalse(AudioArchiveSettings.isValidHttpsBackendUrl(""))
        assertNotNull(YouTubeMetadataHelper.buildRawGitHubUrl("owner", "MediaX-Demo", "audio/abc.m4a"))
    }
}
