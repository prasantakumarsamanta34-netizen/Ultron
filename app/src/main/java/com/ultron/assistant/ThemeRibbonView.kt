package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

/** Non-circular theme preview: three flowing colour ribbons. */
class ThemeRibbonView(context: Context, private val theme: UltronTheme) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (width <= 0 || height <= 0) return
        val colors = intArrayOf(theme.accent2, theme.accent, theme.accent3)
        for (i in 0..2) {
            val y = height * (.25f + i * .19f)
            path.reset()
            path.moveTo(-width * .08f, y + height * .15f)
            path.cubicTo(width * .22f, y - height * .34f, width * .56f, y + height * .38f, width * 1.08f, y - height * .16f)
            paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f,
                intArrayOf(Color.TRANSPARENT, colors[i], Color.TRANSPARENT),
                floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP)
            paint.strokeWidth = resources.displayMetrics.density * (8f - i * 1.8f)
            paint.alpha = 170 - i * 25
            c.drawPath(path, paint)
        }
        paint.shader = null
    }
}
