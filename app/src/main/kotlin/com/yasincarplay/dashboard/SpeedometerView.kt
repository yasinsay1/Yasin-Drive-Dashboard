package com.yasincarplay.dashboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Round 0-240 km/h gauge. A null speed means there is no usable GPS fix. */
class SpeedometerView(context: Context) : View(context) {
    var speedKmh: Float? = null
        set(value) {
            field = value
            contentDescription = value?.let { "${it.roundToInt()} km/h" } ?: "GPS bekleniyor"
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) * 0.92f
        arc.set(cx - r, cy - r, cx + r, cy + r)

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = r * 0.09f
        paint.color = Color.rgb(48, 50, 56)
        canvas.drawArc(arc, 135f, 270f, false, paint)
        paint.color = Color.rgb(229, 57, 53)
        canvas.drawArc(arc, 135f, 270f * ((speedKmh ?: 0f) / MAX).coerceIn(0f, 1f), false, paint)

        paint.textAlign = Paint.Align.CENTER
        paint.strokeWidth = r * 0.012f
        for (mark in 0..MAX.toInt() step 20) {
            val angle = Math.toRadians(135.0 + 270.0 * mark / MAX)
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            paint.style = Paint.Style.STROKE
            paint.color = Color.LTGRAY
            canvas.drawLine(cx + c * r * 0.84f, cy + s * r * 0.84f, cx + c * r * 0.91f, cy + s * r * 0.91f, paint)
            paint.style = Paint.Style.FILL
            paint.textSize = r * 0.09f
            canvas.drawText(mark.toString(), cx + c * r * 0.71f, cy + s * r * 0.71f + r * 0.03f, paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = r * 0.42f
        canvas.drawText(speedKmh?.roundToInt()?.toString() ?: "--", cx, cy + r * 0.14f, paint)
        paint.typeface = Typeface.DEFAULT
        paint.textSize = r * 0.12f
        paint.color = Color.GRAY
        canvas.drawText(if (speedKmh == null) "GPS bekleniyor" else "km/h", cx, cy + r * 0.36f, paint)
    }

    private companion object {
        const val MAX = 240f
    }
}
