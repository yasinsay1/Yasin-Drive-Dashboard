package com.yasincarplay.dashboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Colours and building blocks of the car cockpit look: black, anthracite and brushed metal. */
object Cockpit {
    val black = Color.rgb(6, 7, 9)
    val anthracite = Color.rgb(24, 26, 31)
    val graphite = Color.rgb(40, 43, 50)
    val metal = Color.rgb(150, 156, 168)
    val silver = Color.rgb(214, 218, 226)
    val dim = Color.rgb(128, 133, 144)
    val red = Color.rgb(232, 52, 52)
    val green = Color.rgb(76, 201, 120)

    fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun Context.shape(colors: IntArray, radius: Int, stroke: Int) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), stroke)
        }

    /** A flat dark surface with a thin metal edge. */
    fun Context.panel(radius: Int = 14): Drawable = shape(intArrayOf(anthracite, black), radius, graphite)

    /** A raised button: a bright upper edge over a darker body reads as metal. */
    fun Context.metalButton(active: Boolean = false, radius: Int = 12): Drawable {
        val body = shape(
            if (active) intArrayOf(Color.rgb(150, 34, 38), Color.rgb(74, 14, 18))
            else intArrayOf(Color.rgb(62, 66, 76), Color.rgb(22, 24, 29)),
            radius, if (active) red else metal
        )
        return RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), body, null)
    }

    /** The brushed-aluminium strip behind the media controls. */
    fun Context.metalBar(): Drawable = LayerDrawable(
        arrayOf(
            shape(intArrayOf(silver, Color.rgb(70, 74, 84), Color.rgb(108, 113, 125)), 18, silver),
            shape(intArrayOf(Color.rgb(46, 49, 57), Color.rgb(14, 15, 19)), 16, graphite)
        )
    ).apply { setLayerInset(1, dp(2), dp(3), dp(2), dp(2)) }

    fun Context.text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    fun Context.iconButton(icon: Int, description: String, round: Boolean, action: () -> Unit) =
        ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = description
            tag = description
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(if (round) 16 else 12)
            setPadding(pad, pad, pad, pad)
            background = metalButton(radius = if (round) 100 else 14)
            setOnClickListener { action() }
        }

    /** One entry of the left menu: icon and name on a metal key. */
    fun Context.menuKey(icon: Int, name: String, action: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), 0, dp(6), 0)
        background = metalButton()
        tag = "menu:$name"
        isClickable = true
        isFocusable = true
        contentDescription = name
        addView(ImageView(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(silver)
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(text(13f, Color.WHITE, true).apply {
            text = name
            maxLines = 2
            setPadding(dp(10), 0, 0, 0)
        })
        setOnClickListener { action() }
    }
}
