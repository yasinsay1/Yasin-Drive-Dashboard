package com.yasincarplay.dashboard

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService

/** Exists so the user can grant access to other apps' media sessions. Reads no notifications. */
class ExternalMediaListener : NotificationListenerService()

object ExternalMedia {
    const val SPOTIFY = "com.spotify.music"
    const val YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"

    /** Null when access is not granted or that app has no active session. */
    fun controller(context: Context, packageName: String): MediaController? = try {
        context.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(context, ExternalMediaListener::class.java))
            .firstOrNull { it.packageName == packageName }
    } catch (_: SecurityException) {
        null
    }

    fun describe(controller: MediaController): String {
        val metadata = controller.metadata ?: return ""
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        return listOf(title, artist).filter { it.isNotBlank() }.joinToString(" • ")
    }

    fun cover(controller: MediaController): Bitmap? = controller.metadata?.let {
        it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
    }

    fun isPlaying(controller: MediaController) = controller.playbackState?.state == PlaybackState.STATE_PLAYING
}
