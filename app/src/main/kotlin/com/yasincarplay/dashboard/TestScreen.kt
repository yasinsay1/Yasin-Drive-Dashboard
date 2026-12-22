package com.yasincarplay.dashboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate

/** Black car surface with the test title centred in the area the host leaves visible. */
class TestScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {

    private var container: SurfaceContainer? = null
    private var visibleArea: Rect? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onGetTemplate(): Template {
        val redraw = Action.Builder()
            .setTitle(carContext.getString(R.string.action_redraw))
            .setOnClickListener(::draw)
            .build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(redraw).build())
            .build()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        container = surfaceContainer
        draw()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = Rect(visibleArea)
        draw()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        container = null
        visibleArea = null
    }

    private fun draw() {
        val surface = container?.surface ?: return
        if (!surface.isValid) return
        val canvas = surface.lockCanvas(null)
        try {
            render(canvas)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private fun render(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val area = visibleArea?.takeUnless { it.isEmpty } ?: Rect(0, 0, canvas.width, canvas.height)
        val title = carContext.getString(R.string.test_title)

        // Largest size that fits 90% of the visible width and a fifth of its height.
        textPaint.textSize = area.height() / 5f
        val maxWidth = area.width() * 0.9f
        val width = textPaint.measureText(title)
        if (width > maxWidth) textPaint.textSize *= maxWidth / width

        val baseline = area.exactCenterY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(title, area.exactCenterX(), baseline, textPaint)
    }
}
