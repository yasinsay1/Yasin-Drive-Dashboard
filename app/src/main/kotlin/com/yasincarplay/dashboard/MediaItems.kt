package com.yasincarplay.dashboard

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants

private const val ART = "art"

@OptIn(UnstableApi::class)
fun folder(id: String, title: String, art: Uri? = null, grid: Boolean = false): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtworkUri(art)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .setExtras(Bundle().apply {
                if (grid) {
                    putInt(
                        MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                        MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
                    )
                }
            })
            .build()
    )
    .build()

/**
 * The address is repeated in requestMetadata because controllers do not transfer the item URI.
 * [progress] adds the "partly heard" bar the car shows on podcast episodes.
 */
@OptIn(UnstableApi::class)
fun Track.toMediaItem(progress: Progress? = null): MediaItem {
    val podcast = id.startsWith("pod:")
    val extras = Bundle().apply {
        putString(ART, art)
        if (podcast) {
            val status = when {
                progress == null -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED
                progress.finished -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
                else -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED
            }
            putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, status)
            if (progress != null) putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, progress.fraction)
        }
    }
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(url)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(url)).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setStation(title)
                .setSubtitle(subtitle)
                .setArtist(subtitle)
                .setArtworkUri(Art.uri(art, podcast))
                .setExtras(extras)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(
                    if (podcast) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
                    else MediaMetadata.MEDIA_TYPE_RADIO_STATION
                )
                .build()
        )
        .build()
}

/** The reverse of [toMediaItem], used for favourites and for resuming. Null without an address. */
fun MediaItem.toTrack(): Track? {
    val url = requestMetadata.mediaUri ?: localConfiguration?.uri ?: return null
    return Track(
        mediaId,
        mediaMetadata.title?.toString().orEmpty(),
        mediaMetadata.subtitle?.toString().orEmpty(),
        url.toString(),
        mediaMetadata.extras?.getString(ART).orEmpty()
    )
}
