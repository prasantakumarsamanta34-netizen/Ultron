package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Short Siri-style wake animation shown immediately after the word "Ultron" is detected. */
class UltronWakeOverlayView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var started = System.nanoTime()
    private var theme = UltronThemes.Aurora
    private var running = true

    fun setTheme(t: UltronTheme) { theme = t; invalidate() }
    fun stop() { running = false; invalidate() }

    override fun onDraw(c: Canvas) {
        if (!running) return
        val t = ((System.nanoTime() - started) / 1e9f)
        val cx = width / 2f
        val cy = height / 2f
        val base = (minOf(width, height) * .12f).coerceAtLeast(d * 34f)
        val pulse = 1f + .08f * sin(t * 5.5f)
        val r = base * pulse

        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, r * 2.2f,
                intArrayOf(withA(theme.accent2, 180), withA(theme.accent, 55), 0x00000000),
                floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, r * 2.1f, glow)

        ring.shader = null
        ring.color = withA(theme.accent2, 180)
        ring.strokeWidth = d * 5f
        c.drawCircle(cx, cy, r, ring)
        ring.color = withA(theme.accent, 230)
        ring.strokeWidth = d * 2f
        c.drawCircle(cx, cy, r * (1.18f + .08f * sin(t * 4f)), ring)

        core.shader = RadialGradient(cx, cy, r,
            intArrayOf(withA(theme.accent2, 230), withA(theme.accent, 180), withA(theme.bgTop, 210)),
            null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * .72f, core)

        for (i in 0 until 12) {
            val a = t * 1.8f + i * (Math.PI * 2 / 12f).toFloat()
            val rr = r * (1.35f + .12f * sin(t * 3f + i))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (i % 2 == 0) theme.accent else theme.accent3 }
            c.drawCircle(cx + cos(a) * rr, cy + sin(a) * rr, d * 2.2f, p)
        }
        if (t < 1.4f) postInvalidateOnAnimation() else running = false
    }

    private fun withA(c: Int, a: Int) = android.graphics.Color.argb(a, android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
}
