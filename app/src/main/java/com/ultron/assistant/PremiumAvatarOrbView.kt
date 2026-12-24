package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Premium home avatar circles. Ambient motion is decorative; voice response uses real audio levels. */
class PremiumAvatarOrbView(context: Context) : View(context) {
    var active = false
    var voiceState: VoiceState = VoiceState.IDLE
    var micLevelSource: (() -> Float)? = null
    var speechLevelSource: (() -> Float)? = null
    /** Core radius as a fraction of the smaller view side (mic button uses a larger core). */
    var radiusFactor = .285f

    private val d = resources.displayMetrics.density
    private var theme = UltronThemes.Aurora
    private var style = 0
    private var time = 0f
    private var last = 0L
    private var running = false
    private var level = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private val oval = RectF()
    private val particleCount = 96
    private val particleAngle = FloatArray(particleCount) { it * 137.50776f }
    private val particleRadius = FloatArray(particleCount) { .28f + ((it * 37) % 67) / 100f }
    private val particleSize = FloatArray(particleCount) { (.45f + (it % 4) * .20f) * d }

    fun setTheme(value: UltronTheme) { theme = value; invalidate() }
    fun setStyle(value: Int) { style = value.coerceIn(0, 5); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; last = 0L; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        running = visibility == VISIBLE
        if (running) { last = 0L; invalidate() }
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val now = System.nanoTime()
        val dt = if (last == 0L) .016f else ((now - last) / 1e9f).coerceIn(0f, .05f)
        last = now
        time += dt * (1f + level * 1.8f)
        val target = when (voiceState) {
            VoiceState.LISTENING -> micLevelSource?.invoke() ?: 0f
            VoiceState.SPEAKING -> speechLevelSource?.invoke() ?: 0f
            else -> 0f
        }.coerceIn(0f, 1f)
        level += (target - level) * (1f - exp(-dt / if (target > level) .045f else .18f))

        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * radiusFactor
        val pulse = 1f + .018f * sin(time * 1.7f) + level * .075f
        val rr = r * pulse
        val glowAlpha = if (active) 105 + (level * 115).toInt() else 72

        fill.shader = RadialGradient(cx, cy, min(width, height) * .49f,
            intArrayOf(alpha(theme.accent2, glowAlpha), alpha(theme.accent, glowAlpha / 2), Color.TRANSPARENT),
            floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, min(width, height) * .49f, fill)
        fill.shader = null

        drawVoiceBars(c, cx, cy, rr)
        when (style) {
            0 -> drawAurora(c, cx, cy, rr)
            1 -> drawCelestial(c, cx, cy, rr)
            2 -> drawSolar(c, cx, cy, rr)
            3 -> drawCrystal(c, cx, cy, rr)
            4 -> drawNebula(c, cx, cy, rr)
            else -> drawPrism(c, cx, cy, rr)
        }
        drawCore(c, cx, cy, rr)
        if (running && isShown) postInvalidateDelayed(33)
    }

    private fun drawVoiceBars(c: Canvas, cx: Float, cy: Float, r: Float) {
        val count = 64
        line.strokeWidth = d * 1.25f
        for (i in 0 until count) {
            val a = i * 2f * PI.toFloat() / count + time * .08f
            val wave = .35f + .65f * abs(sin(i * .73f + time * 5.2f) * cos(i * .29f - time * 3.1f))
            val len = d * (2.2f + 1.4f * sin(time * 2f + i)) + r * .19f * level * wave
            val inner = r * 1.35f
            line.color = alpha(if (i % 3 == 0) theme.accent else if (i % 3 == 1) theme.accent2 else theme.accent3,
                (70 + level * 175).toInt())
            c.drawLine(cx + cos(a) * inner, cy + sin(a) * inner,
                cx + cos(a) * (inner + len), cy + sin(a) * (inner + len), line)
        }
    }

    private fun drawAurora(c: Canvas, cx: Float, cy: Float, r: Float) {
        for (layer in 0..2) {
            path.reset()
            for (j in 0..96) {
                val a = j / 96f * 2f * PI.toFloat()
                val wobble = sin(a * (4f + layer) + time * (1.2f + layer * .25f)) * (.035f + level * .035f)
                val rad = r * (1.08f + layer * .07f + wobble)
                val x = cx + cos(a) * rad
                val y = cy + sin(a) * rad * .94f
                if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            line.color = alpha(if (layer == 0) theme.accent2 else if (layer == 1) theme.accent else theme.accent3, 190 - layer * 38)
            line.strokeWidth = d * (2.4f - layer * .55f)
            c.drawPath(path, line)
        }
    }

    private fun drawCelestial(c: Canvas, cx: Float, cy: Float, r: Float) {
        for (k in 0..2) {
            val rad = r * (1.02f + k * .12f)
            oval.set(cx - rad, cy - rad * (.68f + k * .08f), cx + rad, cy + rad * (.68f + k * .08f))
            line.strokeWidth = d * 1.2f
            line.color = alpha(if (k == 1) theme.accent3 else theme.accent2, 155 - k * 24)
            val start = time * (if (k % 2 == 0) 24f else -31f) + k * 70f
            c.drawArc(oval, start, 205f, false, line)
            val a = Math.toRadians((start + 205f).toDouble())
            val x = cx + cos(a).toFloat() * rad
            val y = cy + sin(a).toFloat() * rad * (.68f + k * .08f)
            dot.color = alpha(Color.WHITE, 235)
            c.drawCircle(x, y, d * (2.4f + level * 2f), dot)
            dot.color = alpha(theme.accent2, 95)
            c.drawCircle(x, y, d * (5.5f + level * 4f), dot)
        }
    }

    private fun drawSolar(c: Canvas, cx: Float, cy: Float, r: Float) {
        for (i in 0 until 36) {
            val a = i * 2f * PI.toFloat() / 36f + time * .16f
            val flare = .06f + .07f * (sin(time * 2.2f + i * 1.8f) * .5f + .5f) + level * .12f
            val inner = r * 1.02f
            line.color = alpha(if (i % 2 == 0) theme.accent2 else theme.accent3, 120 + (level * 120).toInt())
            line.strokeWidth = d * (if (i % 3 == 0) 2.2f else 1f)
            c.drawLine(cx + cos(a) * inner, cy + sin(a) * inner,
                cx + cos(a) * r * (1.02f + flare), cy + sin(a) * r * (1.02f + flare), line)
        }
        line.strokeWidth = d * 2f
        oval.set(cx - r * 1.13f, cy - r * 1.13f, cx + r * 1.13f, cy + r * 1.13f)
        c.drawArc(oval, time * 32f, 105f, false, line)
        c.drawArc(oval, time * 32f + 180f, 105f, false, line)
    }

    private fun drawCrystal(c: Canvas, cx: Float, cy: Float, r: Float) {
        val sides = 10
        for (layer in 0..1) {
            path.reset()
            for (i in 0..sides) {
                val a = i * 2f * PI.toFloat() / sides + time * (if (layer == 0) .13f else -.09f)
                val rad = r * (1.13f - layer * .18f)
                val x = cx + cos(a) * rad
                val y = cy + sin(a) * rad
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            line.color = alpha(if (layer == 0) theme.accent2 else theme.accent3, 175 - layer * 55)
            line.strokeWidth = d * 1.3f
            c.drawPath(path, line)
        }
        line.color = alpha(theme.accent, 80 + (level * 100).toInt())
        line.strokeWidth = d * .75f
        for (i in 0 until sides) {
            val a = i * 2f * PI.toFloat() / sides + time * .13f
            c.drawLine(cx, cy, cx + cos(a) * r * 1.13f, cy + sin(a) * r * 1.13f, line)
        }
    }

    private fun drawNebula(c: Canvas, cx: Float, cy: Float, r: Float) {
        for (i in 0 until particleCount) {
            val a = Math.toRadians((particleAngle[i] + time * (if (i % 2 == 0) 14f else -10f)).toDouble())
            val rad = r * particleRadius[i] * (1f + level * .10f)
            dot.color = alpha(if (i % 3 == 0) theme.accent else if (i % 3 == 1) theme.accent2 else theme.accent3,
                100 + (i % 5) * 25)
            c.drawCircle(cx + cos(a).toFloat() * rad, cy + sin(a).toFloat() * rad,
                particleSize[i] * (1f + level), dot)
        }
        drawAurora(c, cx, cy, r * .96f)
    }

    private fun drawPrism(c: Canvas, cx: Float, cy: Float, r: Float) {
        oval.set(cx - r * 1.15f, cy - r * 1.15f, cx + r * 1.15f, cy + r * 1.15f)
        for (i in 0 until 12) {
            val start = i * 30f + time * (if (i % 2 == 0) 12f else -8f)
            line.color = alpha(if (i % 3 == 0) theme.accent else if (i % 3 == 1) theme.accent2 else theme.accent3, 205)
            line.strokeWidth = d * (if (i % 3 == 0) 3f else 1.7f)
            c.drawArc(oval, start + 3f, 19f + level * 8f, false, line)
        }
        line.color = alpha(Color.WHITE, 100)
        line.strokeWidth = d * .8f
        c.drawCircle(cx, cy, r * .91f, line)
    }

    private fun drawCore(c: Canvas, cx: Float, cy: Float, r: Float) {
        fill.shader = RadialGradient(cx - r * .25f, cy - r * .28f, r * 1.4f,
            intArrayOf(alpha(theme.accent2, 220), alpha(theme.accent, 125), Color.rgb(5, 8, 28), Color.rgb(2, 4, 16)),
            floatArrayOf(0f, .34f, .72f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        if (style != 4) {
            for (i in 0 until particleCount / 2) {
                val a = Math.toRadians((particleAngle[i] + time * 11f).toDouble())
                val rad = r * particleRadius[i] * .82f
                dot.color = alpha(if (i % 2 == 0) theme.accent2 else Color.WHITE, 80 + (i % 4) * 30)
                c.drawCircle(cx + cos(a).toFloat() * rad, cy + sin(a).toFloat() * rad, particleSize[i], dot)
            }
        }
        if (active && (voiceState == VoiceState.LISTENING || voiceState == VoiceState.SPEAKING)) {
            for (k in 0..2) {
                path.reset()
                for (j in 0..32) {
                    val u = j / 32f * 2f - 1f
                    val envelope = 1f - u * u
                    val x = cx + u * r * .72f
                    val y = cy + sin(u * (3f + k) * PI.toFloat() + time * (6f + k)) * r * (.025f + level * .18f) * envelope
                    if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                line.color = alpha(if (k == 0) Color.WHITE else if (k == 1) theme.accent2 else theme.accent3, 220 - k * 45)
                line.strokeWidth = d * (1.8f - k * .35f)
                c.drawPath(path, line)
            }
        }
        fill.shader = LinearGradient(cx, cy - r, cx, cy,
            Color.argb(105, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        oval.set(cx - r * .78f, cy - r * .90f, cx + r * .78f, cy - r * .08f)
        c.drawOval(oval, fill)
        fill.shader = null
        line.color = alpha(Color.WHITE, 170)
        line.strokeWidth = d * 1.1f
        c.drawCircle(cx, cy, r, line)
    }

    private fun alpha(color: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
