package com.tigorcopilot.aa.media

import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat

/**
 * Android Auto MediaBrowserService for driving-safe audio playback &
 * steering-wheel Next/Previous/Play-Pause controls on the Tigor XZ+.
 */
class CoPilotMediaService : MediaBrowserServiceCompat() {
    private lateinit var mediaSession: MediaSessionCompat

    override fun onCreate() {
        super.onCreate()
        mediaSession = MediaSessionCompat(this, "TigorCoPilotMedia").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { updateState(PlaybackStateCompat.STATE_PLAYING) }
                override fun onPause() { updateState(PlaybackStateCompat.STATE_PAUSED) }
                override fun onSkipToNext() { updateState(PlaybackStateCompat.STATE_PLAYING) }
                override fun onSkipToPrevious() { updateState(PlaybackStateCompat.STATE_PLAYING) }
            })
            isActive = true
        }
        sessionToken = mediaSession.sessionToken
        updateState(PlaybackStateCompat.STATE_PAUSED)
    }

    private fun updateState(state: Int) {
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(state, 0L, 1.0f)
                .build()
        )
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot {
        return BrowserRoot("TIGOR_MEDIA_ROOT", null)
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        val items = mutableListOf(
            makePlayable("drive_mix", "Highway Drive Audio Mix", "Driving-safe audio stream"),
            makePlayable("ai_brief", "Daily Car & Route Audio Brief", "Spoken telemetry & road summary")
        )
        result.sendResult(items)
    }

    private fun makePlayable(id: String, title: String, subtitle: String): MediaBrowserCompat.MediaItem {
        val desc = MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setSubtitle(subtitle)
            .build()
        return MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
    }

    override fun onDestroy() {
        mediaSession.release()
        super.onDestroy()
    }
}
