package com.opentune.playback

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.opentune.data.ma.MaRemote
import java.util.concurrent.CopyOnWriteArraySet

/**
 * What the media session shows the system (the notification, the lock screen, the Now Bar, the car): while a
 * Music Assistant speaker is being controlled it reports the speaker's state, playing or paused and how far in,
 * rather than the phone's own player, which sits idle then. The service itself keeps using the real player.
 */
@OptIn(UnstableApi::class)
internal class SpeakerAwarePlayer(private val base: Player) : ForwardingPlayer(base) {
    private val listeners = CopyOnWriteArraySet<Player.Listener>()
    private val handler = Handler(base.applicationLooper)

    private fun remote() = MaRemote.now.value?.takeIf { it.song != null || it.title.isNotEmpty() }

    override fun addListener(listener: Player.Listener) { listeners.add(listener); super.addListener(listener) }
    override fun removeListener(listener: Player.Listener) { listeners.remove(listener); super.removeListener(listener) }

    override fun getPlaybackState(): Int = if (remote() != null) Player.STATE_READY else super.getPlaybackState()
    override fun getPlayWhenReady(): Boolean = remote()?.playing ?: super.getPlayWhenReady()
    override fun isPlaying(): Boolean = remote()?.playing ?: super.isPlaying()
    override fun getCurrentPosition(): Long = remote()?.let { MaRemote.positionNow() } ?: super.getCurrentPosition()
    override fun getContentPosition(): Long = remote()?.let { MaRemote.positionNow() } ?: super.getContentPosition()
    override fun getDuration(): Long = remote()?.durationMs?.takeIf { it > 0 } ?: super.getDuration()
    override fun getContentDuration(): Long = remote()?.durationMs?.takeIf { it > 0 } ?: super.getContentDuration()
    override fun getBufferedPosition(): Long = remote()?.durationMs?.takeIf { it > 0 } ?: super.getBufferedPosition()
    override fun getContentBufferedPosition(): Long = remote()?.durationMs?.takeIf { it > 0 } ?: super.getContentBufferedPosition()

    // A seek from the lock screen, the notification or the car moves the speaker, not the idle phone player.
    override fun seekTo(positionMs: Long) { if (remote() != null) MaRemote.seekSoon(positionMs) else super.seekTo(positionMs) }
    override fun seekBack() { if (remote() != null) MaRemote.seekSoon(((MaRemote.positionNow() ?: 0L) - seekBackIncrement).coerceAtLeast(0L)) else super.seekBack() }
    override fun seekForward() { if (remote() != null) MaRemote.seekSoon((MaRemote.positionNow() ?: 0L) + seekForwardIncrement) else super.seekForward() }

    /** The speaker started, stopped, or paused or resumed: tells the session so it updates what the system shows. */
    fun speakerChanged() {
        handler.post {
            val flags = FlagSet.Builder()
                .addAll(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)
                .build()
            for (l in listeners) {
                l.onPlaybackStateChanged(playbackState)
                l.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                l.onIsPlayingChanged(isPlaying)
                l.onEvents(this, Player.Events(flags))
            }
        }
    }
}
