package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Lightweight canvas-rendered energy sphere. Particle positions are allocated once, never per frame. */
class PremiumEnergyOrbView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var theme = UltronThemes.Aurora
    private var styleIndex = 4
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val plasmaPath = Path()
    private val count = 280
    private val angles = FloatArray(count) { (it * 137.50776f) }
    private val radii = FloatArray(count) { 0.12f + ((it * 37 % 87) / 100f) }
    private val sizes = FloatArray(count) { (0.45f + (it % 5) * 0.22f) * density }
    private val phases = FloatArray(count) { (it * 0.71f) }
    private var time = 0f
    private var last = 0L
    private var running = false

    fun setTheme(value: UltronTheme) { theme = value; invalidate() }
    fun setStyle(value: Int) { styleIndex = value.coerceIn(0, 14); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; last = 0L; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); running = visibility == VISIBLE; if (running) { last = 0L; invalidate() } }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.04f)
        last = now; time += dt
        val cx = w * .5f; val cy = h * .5f
        val r = min(w, h) * .335f
        val breathe = 1f + .018f * sin(time * 1.25f)
        val rr = r * breathe

        // Galaxy style deliberately has no broad neon aura; its stars define the atmosphere.
        if (styleIndex != 7) {
            val auraR = min(w, h) * .49f
            glow.shader = RadialGradient(cx, cy, auraR,
                intArrayOf(alpha(theme.accent2, 100), alpha(theme.accent, 64), alpha(theme.accent3, 34), Color.TRANSPARENT),
                floatArrayOf(0f, .40f, .72f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, auraR, glow); glow.shader = null
        }

        // Soft sphere body and inner depth.
        core.shader = RadialGradient(cx - rr * .23f, cy - rr * .28f, rr * 1.45f,
            intArrayOf(alpha(theme.accent2, if (styleIndex == 7) 28 else 72), alpha(theme.accent, if (styleIndex == 7) 18 else 38), Color.rgb(3, 7, 30), Color.rgb(1, 3, 16)),
            floatArrayOf(0f, .30f, .73f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rr, core); core.shader = null

        // Thousands-like fine luminous texture, rendered as a stable, lightweight particle field.
        for (i in 0 until count) {
            val a = Math.toRadians((angles[i] + time * (if (i % 2 == 0) 13f else -9f)).toDouble())
            val pulse = .88f + .12f * sin(time * 2.1f + phases[i])
            val ringR = rr * radii[i]
            val x = cx + cos(a).toFloat() * ringR
            val y = cy + sin(a).toFloat() * ringR * .96f
            val col = when (i % 3) { 0 -> theme.accent; 1 -> theme.accent2; else -> theme.accent3 }
            dot.color = alpha(col, (95 + 145 * pulse).toInt())
            c.drawCircle(x, y, sizes[i] * pulse, dot)
        }

        // Style-specific sphere language: plasma ribbons, neural mesh, galaxy particles or clean orbital rails.
        if (styleIndex == 3 || styleIndex == 8) {
            line.color = alpha(theme.accent, 72); line.strokeWidth = density * .65f
            for (lat in -3..3) {
                val yoff = rr * lat / 4f
                val half = kotlin.math.sqrt((rr * rr - yoff * yoff).coerceAtLeast(0f))
                c.drawOval(cx - half, cy + yoff - rr * .12f, cx + half, cy + yoff + rr * .12f, line)
            }
            for (lon in 0 until 8) {
                val a = Math.toRadians((lon * 22.5f + time * 5f).toDouble())
                c.save(); c.rotate(lon * 22.5f + time * 5f, cx, cy)
                c.drawOval(cx - rr * .34f, cy - rr, cx + rr * .34f, cy + rr, line); c.restore()
            }
        }
        if (styleIndex != 7 && styleIndex != 8) for (layer in 0..2) {
            plasmaPath.reset()
            val points = 112
            for (j in 0..points) {
                val a = j.toFloat() / points * (Math.PI * 2.0)
                val wobble = sin(a * 5.0 + time * (1.4 + layer * .22)).toFloat() * .045f +
                    sin(a * 11.0 - time * 1.05 + layer).toFloat() * .022f +
                    cos(a * 3.0 + time * .8).toFloat() * .018f
                val rad = rr * (1.10f + layer * .055f + wobble)
                val x = cx + cos(a).toFloat() * rad
                val y = cy + sin(a).toFloat() * rad * .92f
                if (j == 0) plasmaPath.moveTo(x, y) else plasmaPath.lineTo(x, y)
            }
            plasmaPath.close()
            line.color = alpha(if (layer == 1) theme.accent3 else if (layer == 2) theme.accent else theme.accent2, 110 - layer * 22)
            line.strokeWidth = density * (if (layer == 0) 3.2f else 1.3f)
            c.drawPath(plasmaPath, line)
        }

        // Multiple rotating orbital arcs with bright moving sparks.
        for (k in 0..2) {
            val inset = rr * (1.05f + k * (if (styleIndex == 13) .12f else .085f))
            rim.color = alpha(if ((k + styleIndex) % 3 == 1) theme.accent3 else if ((k + styleIndex) % 3 == 2) theme.accent else theme.accent2, if (styleIndex == 7) 85 else 155 - k * 28)
            rim.strokeWidth = density * (if (styleIndex == 12) 2f else 1.2f - k * .18f)
            val start = time * (if ((k + styleIndex) % 2 == 1) -34f else 25f) + k * (75f + styleIndex * 2f)
            val sweep = when (styleIndex) { 0, 5, 9 -> 78f; 2, 7 -> 250f; 12 -> 155f; else -> 118f + k * 15f }
            c.drawArc(cx - inset, cy - inset * (if (styleIndex == 3 || styleIndex == 8) .72f else .92f), cx + inset, cy + inset * (if (styleIndex == 3 || styleIndex == 8) .72f else .92f), start, sweep, false, rim)
            c.drawArc(cx - inset, cy - inset * .92f, cx + inset, cy + inset * .92f, start + 190f, if (styleIndex == 7) 25f else 54f, false, rim)
            val a = Math.toRadians((start + 118f).toDouble())
            val sx = cx + cos(a).toFloat() * inset
            val sy = cy + sin(a).toFloat() * inset * .92f
            spark.color = alpha(if (k == 1) theme.accent3 else Color.WHITE, 225)
            spark.strokeWidth = density * 1.5f
            c.drawLine(sx - density * 4, sy, sx + density * 4, sy, spark)
            c.drawLine(sx, sy - density * 4, sx, sy + density * 4, spark)
            c.drawCircle(sx, sy, density * 2.2f, dot)
        }
        rim.color = alpha(theme.accent, 165); rim.strokeWidth = density * 1.1f
        c.drawCircle(cx, cy, rr, rim)
        if (running) postInvalidateDelayed(33)
    }

    private fun alpha(color: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
