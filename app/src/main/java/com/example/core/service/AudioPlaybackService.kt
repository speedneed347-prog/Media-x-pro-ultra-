package com.example.core.service

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.MainActivity
import com.example.core.player.PlaybackController

/**
 * Android Media3 MediaSessionService activated EXCLUSIVELY when the user explicitly
 * enters "Play as Audio" / Audio Player mode.
 *
 * Reuses the exact same ExoPlayer owned by [PlaybackController]—never creates a
 * second player instance and never releases the shared player when returning to Video mode.
 */
class AudioPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val controller = PlaybackController.getInstance(this)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_AUDIO_PLAYER, true)
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaSession.Builder(this, controller.exoPlayer)
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        // Release ONLY the MediaSession; PlaybackController retains ownership of ExoPlayer.
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_AUDIO_PLAYER = "mediax_open_audio_player"
    }
}
