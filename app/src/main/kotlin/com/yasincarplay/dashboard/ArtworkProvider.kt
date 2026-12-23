package com.yasincarplay.dashboard

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Station logos and podcast covers. Android Auto only shows artwork from local URIs, so every web
 * picture is offered as content://[Art.AUTHORITY]/<hash> and downloaded when first asked for.
 */
object Art {
    const val AUTHORITY = "com.yasincarplay.drive.art"
    const val RADIO = "placeholder-radio"
    const val PODCAST = "placeholder-podcast"
    private lateinit var context: Context

    fun init(context: Context) {
        this.context = context.applicationContext ?: context
    }

    private fun addresses() = context.getSharedPreferences("art", Context.MODE_PRIVATE)

    private fun hash(address: String) = MessageDigest.getInstance("SHA-1")
        .digest(address.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun contentUri(name: String): Uri = Uri.parse("content://$AUTHORITY/$name")

    fun uri(address: String, podcast: Boolean): Uri {
        if (!address.startsWith("http")) return contentUri(if (podcast) PODCAST else RADIO)
        val name = hash(address)
        // Only addresses registered here can be fetched, so other apps cannot use the provider as a proxy.
        if (!addresses().contains(name)) addresses().edit().putString(name, address).apply()
        return contentUri(name)
    }

    private fun folder() = File(context.cacheDir, "art").apply { mkdirs() }

    fun isCached(uri: Uri) = File(folder(), uri.lastPathSegment.orEmpty()).exists()

    /** The picture file for [name]; a drawn placeholder when it cannot be downloaded. */
    fun file(name: String): File {
        if (name == RADIO) return placeholder(RADIO, R.drawable.ic_radio)
        if (name == PODCAST) return placeholder(PODCAST, R.drawable.ic_podcast)
        val address = addresses().getString(name, null) ?: throw FileNotFoundException(name)
        val target = File(folder(), name)
        if (target.exists()) return target
        return runCatching { save(target, download(address)) }
            .getOrElse { placeholder(RADIO, R.drawable.ic_radio) }
    }

    private fun download(address: String): Bitmap {
        var url = URL(address)
        repeat(4) {
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 6_000
            connection.readTimeout = 8_000
            try {
                if (connection.responseCode in 300..399) {
                    url = URL(url, connection.getHeaderField("Location"))
                    require(url.protocol.startsWith("http"))
                } else {
                    val bytes = ByteArrayOutputStream()
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(16_384)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            require(bytes.size() + read <= MAX_BYTES) { "picture too large" }
                            bytes.write(buffer, 0, read)
                        }
                    }
                    return decode(bytes.toByteArray())
                }
            } finally {
                connection.disconnect()
            }
        }
        error("too many redirects")
    }

    private fun decode(data: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > SIZE * 2) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("not a picture")
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= SIZE) return bitmap
        return Bitmap.createScaledBitmap(bitmap, bitmap.width * SIZE / largest, bitmap.height * SIZE / largest, true)
    }

    private fun save(target: File, bitmap: Bitmap): File {
        val part = File.createTempFile("part", null, target.parentFile)
        part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(part.renameTo(target))
        return target
    }

    /** Anthracite tile with a metal ring, a red accent and the category icon. */
    private fun placeholder(name: String, icon: Int): File {
        val target = File(folder(), name)
        if (target.exists()) return target
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Cockpit.anthracite)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = SIZE * 0.035f
            color = Cockpit.metal
        }
        val middle = SIZE / 2f
        canvas.drawCircle(middle, middle, SIZE * 0.40f, paint)
        paint.color = Cockpit.red
        canvas.drawArc(SIZE * 0.10f, SIZE * 0.10f, SIZE * 0.90f, SIZE * 0.90f, 135f, 90f, false, paint)
        val drawable = context.getDrawable(icon)!!.mutate()
        drawable.setTint(Color.WHITE)
        val inset = (SIZE * 0.28f).toInt()
        drawable.setBounds(inset, inset, SIZE - inset, SIZE - inset)
        drawable.draw(canvas)
        return save(target, bitmap)
    }

    private const val SIZE = 320
    private const val MAX_BYTES = 4 * 1024 * 1024
}

class ArtworkProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        Art.init(context!!)
        return true
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        val file = Art.file(uri.lastPathSegment.orEmpty())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
