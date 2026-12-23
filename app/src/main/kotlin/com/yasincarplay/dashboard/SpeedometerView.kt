package com.yasincarplay.dashboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Round 0-240 km/h instrument with a metal bezel. A null speed means there is no usable GPS fix. */
class SpeedometerView(context: Context) : View(context) {
    var speedKmh: Float? = null
        set(value) {
            field = value
            contentDescription = value?.let { "${it.roundToInt()} km/h" } ?: "GPS bekleniyor"
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()
    private var bezel: Shader? = null
    private var face: Shader? = null
    private var cx = 0f
    private var cy = 0f
    private var r = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cx = w / 2f
        cy = h / 2f
        r = min(cx, cy) * 0.97f
        if (r <= 0f) return
        val light = Color.rgb(228, 231, 238)
        val dark = Color.rgb(48, 51, 60)
        bezel = SweepGradient(cx, cy, intArrayOf(dark, light, dark, light, dark), null)
            .apply { setLocalMatrix(Matrix().apply { setRotate(20f, cx, cy) }) }
        face = RadialGradient(cx, cy, r, intArrayOf(Color.rgb(36, 39, 46), Color.rgb(5, 6, 8)), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (r <= 0f) return
        paint.style = Paint.Style.FILL
        paint.shader = bezel
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = face
        canvas.drawCircle(cx, cy, r * 0.93f, paint)
        paint.shader = null

        val fraction = ((speedKmh ?: 0f) / MAX).coerceIn(0f, 1f)
        val ring = r * 0.85f
        arc.set(cx - ring, cy - ring, cx + ring, cy + ring)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = r * 0.07f
        paint.color = Color.rgb(46, 49, 57)
        canvas.drawArc(arc, START, SWEEP, false, paint)
        paint.color = Cockpit.red
        canvas.drawArc(arc, START, SWEEP * fraction, false, paint)

        paint.textAlign = Paint.Align.CENTER
        for (mark in 0..MAX.toInt() step 10) {
            val angle = Math.toRadians((START + SWEEP * mark / MAX).toDouble())
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            val major = mark % 20 == 0
            val inner = if (major) 0.70f else 0.74f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r * if (major) 0.018f else 0.008f
            paint.color = if (major) Cockpit.silver else Cockpit.dim
            canvas.drawLine(cx + c * r * inner, cy + s * r * inner, cx + c * r * 0.78f, cy + s * r * 0.78f, paint)
            if (mark % 40 == 0) {
                paint.style = Paint.Style.FILL
                paint.textSize = r * 0.10f
                canvas.drawText(mark.toString(), cx + c * r * 0.58f, cy + s * r * 0.58f + r * 0.035f, paint)
            }
        }

        // Needle: only the outer part, so it never crosses the digital read-out.
        val angle = Math.toRadians((START + SWEEP * fraction).toDouble())
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = r * 0.035f
        paint.color = Cockpit.red
        canvas.drawLine(
            cx + cos(angle).toFloat() * r * 0.46f, cy + sin(angle).toFloat() * r * 0.46f,
            cx + cos(angle).toFloat() * r * 0.80f, cy + sin(angle).toFloat() * r * 0.80f, paint
        )

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = r * 0.38f
        canvas.drawText(speedKmh?.roundToInt()?.toString() ?: "--", cx, cy + r * 0.12f, paint)
        paint.typeface = Typeface.DEFAULT
        paint.textSize = r * 0.11f
        paint.color = Cockpit.metal
        canvas.drawText(if (speedKmh == null) "GPS bekleniyor" else "km/h", cx, cy + r * 0.32f, paint)
    }

    private companion object {
        const val MAX = 240f
        const val START = 135f
        const val SWEEP = 270f
    }
}
