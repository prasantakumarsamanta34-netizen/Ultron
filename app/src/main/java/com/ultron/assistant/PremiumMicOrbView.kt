package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Animated preview for the five distinct premium microphone designs in Theme Studio. */
class PremiumMicOrbView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private var theme = UltronThemes.Aurora
    private var style = 0
    private var time = 0f
    private var last = 0L
    private var running = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val mic = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val oval = RectF()

    fun setTheme(value: UltronTheme) { theme = value; invalidate() }
    fun setStyle(value: Int) { style = value.coerceIn(0, 14); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; last = 0L; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); running = visibility == VISIBLE; if (running) { last = 0L; invalidate() } }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = System.nanoTime()
        val dt = if (last == 0L) .033f else ((now - last) / 1e9f).coerceIn(0f, .05f)
        last = now; time += dt
        val cx = w / 2f; val cy = h / 2f; val r = min(w, h) * .31f
        val pulse = 1f + .035f * sin(time * 2.0f)
        if (style != 7) {
            fill.shader = RadialGradient(cx, cy, min(w, h) * .49f,
                intArrayOf(alpha(theme.accent2, 110), alpha(theme.accent, 55), Color.TRANSPARENT),
                floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, min(w, h) * .49f, fill); fill.shader = null
        }
        fill.color = alpha(if (style == 7) Color.rgb(1, 4, 18) else theme.bgBottom, 235); c.drawCircle(cx, cy, r * 1.24f, fill)
        // Layered orbital rails; style changes the visual language, not only the hue.
        val ringCount = when (style) { 2, 7, 8, 12 -> 4; 3, 13 -> 5; else -> 3 }
        for (k in 0 until ringCount) {
            val rr = r * (1.20f + k * (if (style == 13) .105f else .15f))
            line.color = alpha(if ((k + style) % 3 == 0) theme.accent else if ((k + style) % 3 == 1) theme.accent2 else theme.accent3, if (style == 7) 105 else 150 - k * 22)
            line.strokeWidth = d * (if (k == 0) 1.7f else .8f)
            c.save()
            if (style == 3 || style == 8) c.scale(1f, .72f + (style % 3) * .04f, cx, cy)
            c.rotate(time * (if (k % 2 == 1) -28f else 19f) + k * 63f + style * 13f, cx, cy)
            oval.set(cx - rr, cy - rr * (if (style == 3 || style == 8) .78f else .92f), cx + rr, cy + rr * (if (style == 3 || style == 8) .78f else .92f))
            val sweep = when (style) { 0, 5 -> 110f; 2, 7 -> 300f; 8, 12 -> 155f; else -> 218f }
            c.drawArc(oval, (38f + style * 11f) % 360f, sweep, false, line)
            if (style == 0 || style == 5 || style == 9) c.drawArc(oval, (205f + time * 22f) % 360f, 35f, false, line)
            c.restore()
        }
        // Fine radial energy ticks, with different density and rhythm per style.
        val ticks = intArrayOf(36,48,60,72,54,44,80,96,88,52,64,40,84,72,32)[style]
        for (i in 0 until ticks) {
            val a = Math.toRadians((i * 360f / ticks + time * (if (style % 2 == 0) 11f else -8f)).toDouble())
            val major = i % (if (style == 2) 5 else 6) == 0
            val inner = r * 1.30f
            val outer = inner + d * (if (major) 4f + 1.5f * sin(time * 2f + i) else 1.8f + .8f * sin(time * 2f + i))
            line.color = alpha(if (i % 3 == 0) theme.accent else if (i % 3 == 1) theme.accent2 else theme.accent3, if (major) 225 else 125)
            line.strokeWidth = d * (if (major) 1.2f else .65f)
            c.drawLine(cx + cos(a).toFloat() * inner, cy + sin(a).toFloat() * inner,
                cx + cos(a).toFloat() * outer, cy + sin(a).toFloat() * outer, line)
        }
        // Distinct inner geometry: particle galaxy, neural mesh, plasma and glass cores.
        if (style == 7) {
            for (i in 0 until 90) {
                val a = Math.toRadians((i * 137.5f + time * (if (i % 2 == 0) 9f else -6f)).toDouble())
                val rad = r * (.18f + (i % 29) / 36f)
                dot.color = alpha(if (i % 4 == 0) theme.accent2 else if (i % 3 == 0) theme.accent3 else Color.rgb(120, 185, 255), 90 + (i % 6) * 25)
                c.drawCircle(cx + cos(a).toFloat() * rad, cy + sin(a).toFloat() * rad, d * (.45f + (i % 3) * .25f), dot)
            }
        } else if (style == 8 || style == 3) {
            line.color = alpha(theme.accent2, 90); line.strokeWidth = d * .55f
            for (i in 0..7) { val a = Math.toRadians((i * 45f + time * 8f).toDouble()); c.drawLine(cx + cos(a).toFloat() * r * .22f, cy + sin(a).toFloat() * r * .22f, cx + cos(a).toFloat() * r * .86f, cy + sin(a).toFloat() * r * .86f, line) }
        }
        fill.shader = RadialGradient(cx - r * .2f, cy - r * .25f, r * 1.5f,
            intArrayOf(alpha(theme.accent2, if (style == 7) 80 else 175), alpha(theme.accent, if (style == 7) 45 else 85), alpha(if (style == 7) Color.rgb(0, 2, 12) else theme.bgBottom, 240)),
            floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * pulse, fill); fill.shader = null
        line.color = alpha(Color.WHITE, 205); line.strokeWidth = d * 1.15f
        c.drawCircle(cx, cy, r * pulse, line)
        mic.color = Color.WHITE; mic.strokeWidth = d * 1.9f
        val mh = r * .72f; val mw = r * .34f
        oval.set(cx - mw, cy - mh * .68f, cx + mw, cy + mh * .36f)
        c.drawRoundRect(oval, mw, mw, mic)
        oval.set(cx - r * .53f, cy - r * .23f, cx + r * .53f, cy + r * .43f)
        c.drawArc(oval, 0f, 180f, false, mic)
        c.drawLine(cx, cy + r * .43f, cx, cy + r * .68f, mic)
        c.drawLine(cx - r * .32f, cy + r * .68f, cx + r * .32f, cy + r * .68f, mic)
        if (running && isShown) postInvalidateDelayed(33)
    }

    private fun alpha(color: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
