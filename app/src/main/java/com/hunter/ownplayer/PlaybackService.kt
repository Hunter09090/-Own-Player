package com.hunter.ownplayer

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private lateinit var trackSelector: DefaultTrackSelector\n    private var audioSessionIdValue: Int = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        trackSelector = DefaultTrackSelector(this)
        val player = ExoPlayer.Builder(this).setTrackSelector(trackSelector).build()\n        audioSessionIdValue = player.audioSessionId
        mediaSession = MediaSession.Builder(this, player).build()
        try {
            equalizer = Equalizer(0, player.audioSessionId).apply { enabled = true }
            bassBoost = BassBoost(0, player.audioSessionId).apply { enabled = true }
        } catch (_: Exception) {
            equalizer = null
            bassBoost = null
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    fun audioSessionId(): Int = audioSessionIdValue\n\n    fun setBassStrength(value: Int) {
        try { bassBoost?.setStrength(value.coerceIn(0, 1000).toShort()) } catch (_: Exception) { }
    }

    fun setEqualizerBand(band: Short, value: Int) {
        try {
            val eq = equalizer ?: return
            val range = eq.bandLevelRange
            eq.setBandLevel(band, value.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
        } catch (_: Exception) { }
    }

    fun equalizerBandCount(): Int = try { equalizer?.numberOfBands?.toInt() ?: 0 } catch (_: Exception) { 0 }
    fun equalizerBandRange(): IntArray = try { equalizer?.bandLevelRange?.map { it.toInt() }?.toIntArray() ?: intArrayOf(-1500, 1500) } catch (_: Exception) { intArrayOf(-1500, 1500) }
    fun equalizerBandFrequency(band: Short): Int = try { equalizer?.getCenterFreq(band)?.div(1000) ?: 0 } catch (_: Exception) { 0 }
    fun setEqualizerEnabled(enabled: Boolean) { try { equalizer?.enabled = enabled } catch (_: Exception) { } }

    override fun onDestroy() {
        try { equalizer?.release(); bassBoost?.release() } catch (_: Exception) { }
        mediaSession?.run { player.release(); release() }
        mediaSession = null
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: PlaybackService? = null
            private set
    }
}
