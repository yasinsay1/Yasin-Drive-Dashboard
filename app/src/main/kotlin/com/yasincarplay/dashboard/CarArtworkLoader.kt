package com.yasincarplay.dashboard

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture

/**
 * Media3 would download a bitmap for every row before answering a browse request from the car.
 * Rows only need their URI (the car loads it itself); a bitmap is made just for what is playing.
 */
@OptIn(UnstableApi::class)
class CarArtworkLoader(context: Context, private val playing: () -> Uri?) : BitmapLoader {
    private val loader = DataSourceBitmapLoader(context)

    override fun supportsMimeType(mimeType: String) = loader.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = loader.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = loader.loadBitmap(uri)

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        val uri = metadata.artworkUri ?: return null
        return if (uri == playing()) loader.loadBitmap(uri) else null
    }
}
