package com.yasincarplay.dashboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

/** Black screen with the test title centred and scaled to the width. */
class TestScreenView(context: Context) : View(context) {

    private val title = context.getString(R.string.test_title)

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        textPaint.textSize = h / 5f
        val maxWidth = w * 0.9f
        val textWidth = textPaint.measureText(title)
        if (textWidth > maxWidth) textPaint.textSize *= maxWidth / textWidth
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val baseline = height / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(title, width / 2f, baseline, textPaint)
    }
}
