package com.yasincarplay.dashboard

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants

@OptIn(UnstableApi::class)
fun folder(id: String, title: String, art: String = "", grid: Boolean = false): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtworkUri(art.takeIf { it.isNotBlank() }?.let(Uri::parse))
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

/** The address is repeated in requestMetadata because controllers do not transfer the item URI. */
fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(url)
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(url)).build())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setStation(title)
            .setSubtitle(subtitle)
            .setArtist(subtitle)
            .setArtworkUri(art.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(
                if (id.startsWith("pod:")) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
                else MediaMetadata.MEDIA_TYPE_RADIO_STATION
            )
            .build()
    )
    .build()

/** The reverse of [toMediaItem], used for favourites and for resuming. Null without an address. */
fun MediaItem.toTrack(): Track? {
    val url = requestMetadata.mediaUri ?: localConfiguration?.uri ?: return null
    return Track(
        mediaId,
        mediaMetadata.title?.toString().orEmpty(),
        mediaMetadata.subtitle?.toString().orEmpty(),
        url.toString(),
        mediaMetadata.artworkUri?.toString().orEmpty()
    )
}
