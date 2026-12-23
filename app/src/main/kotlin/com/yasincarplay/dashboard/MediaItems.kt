package com.yasincarplay.dashboard

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

fun folder(id: String, title: String, art: String = ""): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtworkUri(art.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .setIsBrowsable(true)
            .setIsPlayable(false)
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
            .setArtist(subtitle)
            .setArtworkUri(art.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()
    )
    .build()
