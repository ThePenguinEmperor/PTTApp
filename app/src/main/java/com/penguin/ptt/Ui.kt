package com.penguin.ptt

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import android.widget.FrameLayout

/** Shared colors and small view helpers for the app screens. */
object Ui {

    val BACKGROUND = Color.rgb(16, 20, 24)
    val CARD = Color.rgb(28, 34, 40)
    val MUTED = Color.rgb(140, 150, 160)
    val ACCENT = Color.rgb(79, 195, 247)
    val IDLE = Color.rgb(38, 120, 90)
    val LIVE = Color.rgb(211, 47, 47)

    // region helpers
    /** Converts dp to pixels. */
    fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    /** Filled shape: a rounded rectangle, or a circle when radius is negative. */
    fun shape(color: Int, radius: Float): GradientDrawable {
        val made = GradientDrawable()
        made.setColor(color)
        if (radius < 0) made.shape = GradientDrawable.OVAL else made.cornerRadius = radius
        return made
    }

    /** Wraps a screen so it stays clear of the status and navigation bars. */
    fun page(context: Context, content: View): View {
        val frame = FrameLayout(context)
        frame.setBackgroundColor(BACKGROUND)
        frame.fitsSystemWindows = true
        frame.addView(content)
        return frame
    }

    /** Flat text button in the accent color. */
    fun button(context: Context, label: String, action: () -> Unit): Button {
        val made = Button(context, null, android.R.attr.borderlessButtonStyle)
        made.text = label
        made.setTextColor(ACCENT)
        made.setOnClickListener { action() }
        return made
    }
    // endregion helpers
}
