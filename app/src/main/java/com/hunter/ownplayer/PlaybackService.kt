package com.hunter.ownplayer

import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Playback service. Optional audio effects are deliberately not initialized
 * during service startup: some device audio effect implementations are unstable.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var audioSessionIdValue: Int = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        try {
            val selector = DefaultTrackSelector(this)
            val player = ExoPlayer.Builder(this)
                .setTrackSelector(selector)
                .build()
            audioSessionIdValue = player.audioSessionId
            mediaSession = MediaSession.Builder(this, player).build()
        } catch (error: Exception) {
            Log.e("OwnPlayer", "Unable to initialize playback service", error)
            try {
                mediaSession?.run {
                    player.release()
                    release()
                }
            } catch (_: Exception) { }
            mediaSession = null
            instance = null
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    fun audioSessionId(): Int = audioSessionIdValue

    override fun onDestroy() {
        try {
            mediaSession?.run {
                player.release()
                release()
            }
        } catch (error: Exception) {
            Log.w("OwnPlayer", "Error while releasing playback service", error)
        }
        mediaSession = null
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: PlaybackService? = null
            private set
    }
}
