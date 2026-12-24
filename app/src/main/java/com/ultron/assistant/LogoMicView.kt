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
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Premium "logo mic": 9 self-coloured designs, NO microphone icon - a glowing Ultron "M" logo sits in the core.
 * Animation: slow ambient motion always; while LISTENING it follows the real mic level, while SPEAKING it follows
 * Ultron's real speech level (core swells, ring bars / ripples / sparks react).
 */
class LogoMicView(context: Context) : View(context) {
    var active = false
    var voiceState: VoiceState = VoiceState.IDLE
    var micLevelSource: (() -> Float)? = null
    var speechLevelSource: (() -> Float)? = null
    /** Core radius as a fraction of the smaller side. */
    var radiusFactor = .27f

    companion object {
        val NAMES = listOf(
            "Neon Halo", "Royal Gold", "Plasma Pulse", "Emerald Prism", "Crimson Flare",
            "Ice Crystal", "Cosmic Orbit", "Rose Quartz", "Quantum Ripple"
        )
        val HINTS = listOf(
            "Cyan-violet sweeping halo with voice bars",
            "Golden crown rays on a deep black core",
            "Magenta plasma ring that surges with sound",
            "Emerald facets with a prism glow",
            "Fiery flare spikes that burst when Ultron speaks",
            "Frozen crystal spikes with icy shimmer",
            "Indigo orbits with travelling stars",
            "Rose-gold petals that bloom with your voice",
            "Rainbow ripples spreading from the logo"
        )
        // c1, c2, c3 per style
        private val PAL = arrayOf(
            intArrayOf(0xFF22E6FF.toInt(), 0xFF6A5CFF.toInt(), 0xFFB04CFF.toInt()),
            intArrayOf(0xFFFFD66B.toInt(), 0xFFFF9A2E.toInt(), 0xFFFFF1B8.toInt()),
            intArrayOf(0xFFFF3DCB.toInt(), 0xFF8B2BFF.toInt(), 0xFF3D7BFF.toInt()),
            intArrayOf(0xFF2BFFB0.toInt(), 0xFF00B3A4.toInt(), 0xFFB6FF6B.toInt()),
            intArrayOf(0xFFFF4A3D.toInt(), 0xFFFF9F1C.toInt(), 0xFFFFE27A.toInt()),
            intArrayOf(0xFFBFF4FF.toInt(), 0xFF4FB6FF.toInt(), 0xFFFFFFFF.toInt()),
            intArrayOf(0xFF7A6BFF.toInt(), 0xFF2E3BFF.toInt(), 0xFF7CF3FF.toInt()),
            intArrayOf(0xFFFFB3C7.toInt(), 0xFFFF5C93.toInt(), 0xFFFFD9A8.toInt()),
            intArrayOf(0xFFFF4D6D.toInt(), 0xFF35E0FF.toInt(), 0xFF8CFF4D.toInt())
        )
    }

    private val d = resources.displayMetrics.density
    private var style = 0
    private var time = 0f
    private var last = 0L
    private var running = false
    private var level = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val oval = RectF()
    private val logoPath = Path()
    private var logoW = 0f

    fun setStyle(value: Int) { style = value.coerceIn(0, 8); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; last = 0L; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        running = visibility == VISIBLE
        if (running) { last = 0L; invalidate() }
    }

    private fun a(color: Int, alpha: Int) = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val now = System.nanoTime()
        val dt = if (last == 0L) .016f else ((now - last) / 1e9f).coerceIn(0f, .05f)
        last = now
        time += dt * (1f + level * 1.6f)
        val target = when (voiceState) {
            VoiceState.LISTENING -> micLevelSource?.invoke() ?: 0f
            VoiceState.SPEAKING -> speechLevelSource?.invoke() ?: 0f
            VoiceState.THINKING -> .22f + .12f * sin(time * 5f)
            else -> 0f
        }.coerceIn(0f, 1f)
        level += (target - level) * (1f - exp(-dt / if (target > level) .045f else .18f))

        val pal = PAL[style]
        val c1 = pal[0]; val c2 = pal[1]; val c3 = pal[2]
        val cx = width / 2f
        val cy = height / 2f
        val side = min(width, height).toFloat()
        val r = side * radiusFactor * (1f + .02f * sin(time * 1.7f) + level * .09f)
        val boost = if (active) 1f else .72f

        // soft outer glow
        fill.shader = RadialGradient(cx, cy, side * .5f,
            intArrayOf(a(c2, (120 * boost + level * 110).toInt()), a(c1, (55 * boost).toInt()), Color.TRANSPARENT),
            floatArrayOf(.25f, .62f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, side * .5f, fill)
        fill.shader = null

        when (style) {
            0 -> neonHalo(c, cx, cy, r, c1, c2, c3)
            1 -> goldCrown(c, cx, cy, r, c1, c2, c3)
            2 -> plasma(c, cx, cy, r, c1, c2, c3)
            3 -> prism(c, cx, cy, r, c1, c2, c3)
            4 -> flare(c, cx, cy, r, c1, c2, c3)
            5 -> crystal(c, cx, cy, r, c1, c2, c3)
            6 -> cosmic(c, cx, cy, r, c1, c2, c3)
            7 -> petals(c, cx, cy, r, c1, c2, c3)
            else -> ripple(c, cx, cy, r, c1, c2, c3)
        }
        core(c, cx, cy, r, c1, c2, c3)
        logo(c, cx, cy, r, c3)

        if (running) postInvalidateOnAnimation()
    }

    // ---------------------------------------------------------------- shared pieces

    private fun ring(c: Canvas, cx: Float, cy: Float, rad: Float, w: Float, colors: IntArray, rot: Float, alpha: Int = 255) {
        stroke.strokeWidth = w
        val sg = SweepGradient(cx, cy, colors, null)
        val m = android.graphics.Matrix(); m.postRotate(rot, cx, cy); sg.setLocalMatrix(m)
        stroke.shader = sg
        stroke.alpha = alpha
        c.drawCircle(cx, cy, rad, stroke)
        stroke.shader = null
        stroke.alpha = 255
    }

    private fun bars(c: Canvas, cx: Float, cy: Float, r0: Float, count: Int, maxLen: Float, color: Int, width: Float) {
        stroke.strokeWidth = width
        stroke.color = color
        for (i in 0 until count) {
            val ang = (i.toFloat() / count) * 2f * PI.toFloat() + time * .25f
            val wave = .5f + .5f * sin(ang * 5f + time * 4f) * (.4f + level)
            val len = maxLen * (.12f + wave * (.35f + level * .9f))
            c.drawLine(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(ang) * (r0 + len), cy + sin(ang) * (r0 + len), stroke)
        }
    }

    private fun core(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        // glass sphere
        fill.shader = RadialGradient(cx - r * .3f, cy - r * .35f, r * 1.25f,
            intArrayOf(a(Color.WHITE, 70), a(c2, 150), Color.argb(245, 8, 8, 20)),
            floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        // rim
        stroke.strokeWidth = 1.6f * d
        stroke.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, intArrayOf(c3, c1, c2), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, stroke)
        stroke.shader = null
        // specular
        oval.set(cx - r * .62f, cy - r * .86f, cx + r * .1f, cy - r * .3f)
        fill.color = a(Color.WHITE, 60)
        c.drawOval(oval, fill)
    }

    /** The Ultron "M" logo + tiny spark, built as a vector path. */
    private fun logo(c: Canvas, cx: Float, cy: Float, r: Float, accent: Int) {
        val w = r * .98f
        val h = r * .78f
        if (logoW != w) {
            logoW = w
            logoPath.reset()
            logoPath.moveTo(-w / 2f, h / 2f)
            logoPath.lineTo(-w / 2f, -h / 2f)
            logoPath.lineTo(0f, h * .12f)
            logoPath.lineTo(w / 2f, -h / 2f)
            logoPath.lineTo(w / 2f, h / 2f)
        }
        val pulse = 1f + level * .12f
        c.save()
        c.translate(cx, cy + r * .04f)
        c.scale(pulse, pulse)
        // glow
        stroke.strokeWidth = r * .30f
        stroke.color = a(accent, (70 + level * 120).toInt())
        c.drawPath(logoPath, stroke)
        // body
        stroke.strokeWidth = r * .15f
        stroke.shader = LinearGradient(0f, -h / 2f, 0f, h / 2f, intArrayOf(Color.WHITE, a(accent, 255)), null, Shader.TileMode.CLAMP)
        c.drawPath(logoPath, stroke)
        stroke.shader = null
        c.restore()
        // spark star
        val sx = cx + r * .52f
        val sy = cy - r * .5f
        val sp = r * (.13f + .05f * sin(time * 3f) + level * .06f)
        path.reset()
        path.moveTo(sx, sy - sp); path.quadTo(sx, sy, sx + sp, sy)
        path.quadTo(sx, sy, sx, sy + sp); path.quadTo(sx, sy, sx - sp, sy)
        path.quadTo(sx, sy, sx, sy - sp)
        fill.color = Color.WHITE
        c.drawPath(path, fill)
    }

    // ---------------------------------------------------------------- 9 designs

    private fun neonHalo(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        ring(c, cx, cy, r * 1.22f, 3f * d, intArrayOf(Color.TRANSPARENT, c1, c2, c3, Color.TRANSPARENT), time * 90f)
        ring(c, cx, cy, r * 1.38f, 2f * d, intArrayOf(Color.TRANSPARENT, c3, c1, Color.TRANSPARENT), -time * 60f, 200)
        bars(c, cx, cy, r * 1.5f, 48, r * .5f, a(c1, 220), 2.2f * d)
    }

    private fun goldCrown(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        stroke.color = a(c1, 230); stroke.strokeWidth = 2.4f * d
        val n = 24
        for (i in 0 until n) {
            val ang = i * 2f * PI.toFloat() / n + time * .12f
            val big = i % 2 == 0
            val len = r * (if (big) .52f else .28f) * (1f + level * .9f)
            val r0 = r * 1.18f
            c.drawLine(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(ang) * (r0 + len), cy + sin(ang) * (r0 + len), stroke)
        }
        ring(c, cx, cy, r * 1.14f, 3.4f * d, intArrayOf(c3, c1, c2, c1, c3), time * 40f)
    }

    private fun plasma(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        for (k in 0 until 3) {
            path.reset()
            val base = r * (1.2f + k * .1f)
            val steps = 90
            for (i in 0..steps) {
                val ang = i * 2f * PI.toFloat() / steps
                val wob = sin(ang * (4 + k) + time * (2.2f + k)) * r * (.05f + level * .22f)
                val x = cx + cos(ang) * (base + wob)
                val y = cy + sin(ang) * (base + wob)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            stroke.strokeWidth = (3f - k * .6f) * d
            stroke.color = a(intArrayOf(c1, c2, c3)[k], 230 - k * 40)
            c.drawPath(path, stroke)
        }
    }

    private fun prism(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        for (k in 0 until 2) {
            path.reset()
            val rad = r * (1.25f + k * .14f)
            val rot = time * (if (k == 0) .35f else -.25f)
            for (i in 0 until 6) {
                val ang = rot + i * PI.toFloat() / 3f
                val x = cx + cos(ang) * rad; val y = cy + sin(ang) * rad
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            stroke.strokeWidth = 2.6f * d
            stroke.color = a(if (k == 0) c1 else c3, 235)
            c.drawPath(path, stroke)
        }
        bars(c, cx, cy, r * 1.55f, 36, r * .4f, a(c2, 210), 2f * d)
    }

    private fun flare(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        val n = 18
        for (i in 0 until n) {
            val ang = i * 2f * PI.toFloat() / n + time * .3f
            val flick = .6f + .4f * sin(time * 6f + i * 1.7f)
            val len = r * (.35f + .35f * flick + level * 1.0f)
            val r0 = r * 1.1f
            stroke.strokeWidth = 4f * d
            stroke.color = a(if (i % 2 == 0) c1 else c2, 235)
            c.drawLine(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(ang) * (r0 + len), cy + sin(ang) * (r0 + len), stroke)
        }
        ring(c, cx, cy, r * 1.12f, 3f * d, intArrayOf(c1, c2, c3, c1), time * 120f)
    }

    private fun crystal(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        val n = 12
        for (i in 0 until n) {
            val ang = i * 2f * PI.toFloat() / n + time * .08f
            val len = r * (if (i % 2 == 0) .62f else .34f) * (1f + level * .8f)
            val r0 = r * 1.12f
            path.reset()
            path.moveTo(cx + cos(ang - .07f) * r0, cy + sin(ang - .07f) * r0)
            path.lineTo(cx + cos(ang) * (r0 + len), cy + sin(ang) * (r0 + len))
            path.lineTo(cx + cos(ang + .07f) * r0, cy + sin(ang + .07f) * r0)
            path.close()
            fill.color = a(if (i % 2 == 0) c1 else c2, 215)
            c.drawPath(path, fill)
        }
        ring(c, cx, cy, r * 1.1f, 2.4f * d, intArrayOf(c3, c2, c1, c3), -time * 50f)
    }

    private fun cosmic(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        for (k in 0 until 3) {
            oval.set(cx - r * (1.45f - k * .12f), cy - r * (.7f + k * .12f), cx + r * (1.45f - k * .12f), cy + r * (.7f + k * .12f))
            c.save(); c.rotate(k * 60f + time * 12f, cx, cy)
            stroke.strokeWidth = 1.8f * d; stroke.color = a(if (k == 1) c3 else c1, 190)
            c.drawOval(oval, stroke)
            val t = time * (1.4f + k * .5f)
            fill.color = Color.WHITE
            c.drawCircle(cx + cos(t) * oval.width() / 2f, cy + sin(t) * oval.height() / 2f, (3f + level * 3f) * d, fill)
            c.restore()
        }
        ring(c, cx, cy, r * 1.1f, 2.4f * d, intArrayOf(c1, c2, c3, c1), time * 70f)
    }

    private fun petals(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        val n = 8
        for (i in 0 until n) {
            val ang = i * 2f * PI.toFloat() / n + time * .2f
            val len = r * (.55f + .1f * sin(time * 2f + i) + level * .7f)
            val r0 = r * 1.0f
            val mx = cx + cos(ang) * (r0 + len * .55f); val my = cy + sin(ang) * (r0 + len * .55f)
            val ex = cx + cos(ang) * (r0 + len); val ey = cy + sin(ang) * (r0 + len)
            val sx = cx + cos(ang) * r0; val sy = cy + sin(ang) * r0
            val nx = -sin(ang) * len * .38f; val ny = cos(ang) * len * .38f
            path.reset(); path.moveTo(sx, sy)
            path.quadTo(mx + nx, my + ny, ex, ey)
            path.quadTo(mx - nx, my - ny, sx, sy)
            fill.color = a(if (i % 2 == 0) c1 else c3, 190)
            c.drawPath(path, fill)
            stroke.strokeWidth = 1.4f * d; stroke.color = a(c2, 240)
            c.drawPath(path, stroke)
        }
    }

    private fun ripple(c: Canvas, cx: Float, cy: Float, r: Float, c1: Int, c2: Int, c3: Int) {
        val cols = intArrayOf(c1, c2, c3)
        for (k in 0 until 4) {
            val p = ((time * .35f + k * .25f) % 1f)
            val rad = r * (1.05f + p * (.65f + level * .9f))
            stroke.strokeWidth = (3.4f - p * 2.4f) * d
            stroke.color = a(cols[k % 3], ((1f - p) * 235).toInt())
            c.drawCircle(cx, cy, rad, stroke)
        }
        ring(c, cx, cy, r * 1.1f, 2.6f * d, intArrayOf(c1, c2, c3, c1), time * 100f)
    }
}
