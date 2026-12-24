package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Ultron logo orbs: 12 self-coloured designs (dark glass core, glowing ring, original "M" mark in 12 shapes).
 *
 * Two modes:
 *  - preview  (fullScreen = false): everything is drawn inside the view (used in the Avatar tab list).
 *  - full-screen (fullScreen = true): the view covers the whole phone; the orb sits at [centerProvider] and its
 *    waves, ripples and floating sparks travel all the way to the screen edges and corners, so the animation never
 *    looks cut off by a view boundary.
 *
 * Idle: slow ambient motion. LISTENING / SPEAKING / THINKING follow the real mic / speech level.
 */
class LogoOrbView(context: Context) : View(context) {
    var active = false
    var voiceState: VoiceState = VoiceState.IDLE
    var micLevelSource: (() -> Float)? = null
    var speechLevelSource: (() -> Float)? = null

    /** Core radius as a fraction of [orbSide] (or of the smaller view side when orbSide is 0). */
    var radiusFactor = .27f

    /** Reference size used to size the orb in full-screen mode (px). 0 = use the smaller side of the view. */
    var orbSide = 0f

    /** true = ambient animation spans the whole view (full-screen layer). */
    var fullScreen = false

    /** Orb centre in this view's own coordinates; null = centre of the view. */
    var centerProvider: (() -> PointF?)? = null

    companion object {
        const val COUNT = 12

        val NAMES = listOf(
            "Ember", "Neon Sky", "Violet", "Aurora", "Crimson", "Orbit",
            "Prism", "Pulse", "Echo", "Volt", "Silk", "Nova"
        )
        val HINTS = listOf(
            "Red glow ring with a sharp M",
            "Cyan neon ring with a rounded M",
            "Purple haze with an arched M",
            "Mint green waves with a flowing M",
            "Deep crimson with a solid bold M",
            "Blue orbit with a dotted M",
            "Magenta prism with a split M",
            "Voice bars that dance with sound",
            "Teal double-line M with echo",
            "Golden amber with a slashed M",
            "Indigo silk ribbon M",
            "Coral nova with a spark above the M"
        )

        // a, b, glow per style
        private val PAL = arrayOf(
            intArrayOf(0xFFFF3B4E.toInt(), 0xFFFF9A6B.toInt(), 0xFFFF3B4E.toInt()),
            intArrayOf(0xFF22E4FF.toInt(), 0xFF4D8DFF.toInt(), 0xFF22D3EE.toInt()),
            intArrayOf(0xFFB388FF.toInt(), 0xFFFF7AD9.toInt(), 0xFF9B6BFF.toInt()),
            intArrayOf(0xFF3DFFA8.toInt(), 0xFF22D3EE.toInt(), 0xFF1FE0A0.toInt()),
            intArrayOf(0xFFFF2D55.toInt(), 0xFFC1121F.toInt(), 0xFFE11D48.toInt()),
            intArrayOf(0xFF6AA8FF.toInt(), 0xFFA78BFA.toInt(), 0xFF4F8BFF.toInt()),
            intArrayOf(0xFFFF5BD1.toInt(), 0xFFFFB36B.toInt(), 0xFFFF4FC3.toInt()),
            intArrayOf(0xFFFF4D6D.toInt(), 0xFFFFD166.toInt(), 0xFFFF4D6D.toInt()),
            intArrayOf(0xFF2DD4BF.toInt(), 0xFF60A5FA.toInt(), 0xFF14B8A6.toInt()),
            intArrayOf(0xFFFFD24A.toInt(), 0xFFFF8A3D.toInt(), 0xFFFFB020.toInt()),
            intArrayOf(0xFF8B9BFF.toInt(), 0xFFE0A3FF.toInt(), 0xFF6D7BFF.toInt()),
            intArrayOf(0xFFFF7A59.toInt(), 0xFFFF3D81.toInt(), 0xFFFF5A6E.toInt())
        )
    }

    private val d = resources.displayMetrics.density
    private var style = 0
    private var time = 0f
    private var last = 0L
    private var running = false
    private var level = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        letterSpacing = .34f
    }
    private val wave = Path()
    private val logo = Path()
    private val spark = Path()
    private val oval = RectF()
    private val rot = Matrix()

    // floating sparks (normalised 0..1 positions across the whole view)
    private val pn = 38
    private val psx = FloatArray(pn) { ((it * 7919) % 1000) / 1000f }
    private val psy = FloatArray(pn) { ((it * 6151) % 1000) / 1000f }
    private val psp = FloatArray(pn) { .004f + ((it * 131) % 100) / 100f * .012f }
    private val psz = FloatArray(pn) { .7f + ((it * 53) % 100) / 100f * 1.7f }
    private val pph = FloatArray(pn) { ((it * 97) % 100) / 100f * 6.28f }

    fun setStyle(value: Int) { style = value.coerceIn(0, COUNT - 1); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; last = 0L; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        running = visibility == VISIBLE
        if (running) { last = 0L; invalidate() }
    }
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) { last = 0L; invalidate() }
    }

    private fun a(color: Int, alpha: Int) = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun mixWhite(color: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(color) + (255 - Color.red(color)) * k).toInt(),
            (Color.green(color) + (255 - Color.green(color)) * k).toInt(),
            (Color.blue(color) + (255 - Color.blue(color)) * k).toInt()
        )
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val now = System.nanoTime()
        val dt = if (last == 0L) .016f else ((now - last) / 1e9f).coerceIn(0f, .05f)
        last = now
        time += dt * (1f + level * 1.3f)
        val target = when (voiceState) {
            VoiceState.LISTENING -> micLevelSource?.invoke() ?: 0f
            VoiceState.SPEAKING -> speechLevelSource?.invoke() ?: 0f
            VoiceState.THINKING -> .22f + .12f * sin(time * 5f)
            else -> 0f
        }.coerceIn(0f, 1f)
        level += (target - level) * (1f - exp(-dt / if (target > level) .045f else .18f))

        val pal = PAL[style]
        val ca = pal[0]; val cb = pal[1]; val cg = pal[2]
        val w = width.toFloat()
        val h = height.toFloat()
        val cp = if (fullScreen) centerProvider?.invoke() else null
        val cx = cp?.x ?: (w / 2f)
        val cy = cp?.y ?: (h / 2f)
        val side = if (orbSide > 0f) orbSide else min(w, h)
        val r = side * radiusFactor * (1f + .02f * sin(time * 1.7f) + level * .09f)
        val boost = if (active) 1f else .8f
        // how far the animation travels: the farthest screen corner when full-screen, otherwise the view edge
        val reach = if (fullScreen) max(max(hypot(cx, cy), hypot(w - cx, cy)), max(hypot(cx, h - cy), hypot(w - cx, h - cy)))
        else min(w, h) / 2f

        ambient(c, w, h, cx, cy, r, reach, boost, ca, cb, cg)
        orb(c, cx, cy, r, boost, ca, cb, cg)

        if (running) postInvalidateOnAnimation()
    }

    // ---------------------------------------------------------------- background animation (reaches the corners)

    private fun ambient(c: Canvas, w: Float, h: Float, cx: Float, cy: Float, r: Float, reach: Float, boost: Float, ca: Int, cb: Int, cg: Int) {
        // 1. big soft glow
        val gr = max(r * 2.6f, reach * if (fullScreen) .95f else 1f)
        fill.shader = RadialGradient(
            cx, cy, gr,
            intArrayOf(a(cg, (95 * boost + level * 90).toInt()), a(cg, (34 * boost + level * 30).toInt()), Color.TRANSPARENT),
            floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, gr, fill)
        fill.shader = null

        // 2. flowing wave ribbons across the whole width
        val steps = 56
        val amp = r * (.42f + level * .5f)
        for (k in 0 until 3) {
            wave.reset()
            val yBase = cy + (k - 1) * r * .30f
            val freq = 1.4f + k * .45f
            val spd = (.9f + k * .35f) * (if (k % 2 == 0) 1f else -1f)
            for (i in 0..steps) {
                val t = i / steps.toFloat()
                val x = t * w
                // waves are calmer at the screen edges and strongest around the orb
                val env = .55f + .45f * (1f - kotlin.math.abs(x - cx) / max(w, 1f)).coerceIn(0f, 1f)
                val y = yBase + sin(t * 2f * PI.toFloat() * freq + time * spd + k * 1.7f) * amp * env
                if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
            }
            val col = if (k == 1) cb else ca
            stroke.strokeWidth = 7f * d
            stroke.color = a(col, (22 * boost + level * 30).toInt())
            c.drawPath(wave, stroke)
            stroke.strokeWidth = (1.1f + (2 - k) * .3f) * d
            stroke.color = a(col, (95 * boost + level * 70).toInt())
            c.drawPath(wave, stroke)
        }

        // 3. ripples travelling from the orb out to the farthest corner
        val r0 = r * 1.18f
        for (k in 0 until 4) {
            val p = (time * (.16f + level * .1f) + k * .25f) % 1f
            val rad = r0 + p * max(reach - r0, 1f)
            val fade = (1f - p).pow(1.6f)
            stroke.strokeWidth = (2.6f - p * 1.6f) * d
            stroke.color = a(if (k % 2 == 0) ca else cb, (150 * fade * boost + level * 70 * fade).toInt())
            c.drawCircle(cx, cy, rad, stroke)
        }

        // 4. floating sparks everywhere on screen
        for (i in 0 until pn) {
            val px = ((psx[i] + time * psp[i] * (if (i % 2 == 0) 1f else -1f)) % 1f + 1f) % 1f
            val py = ((psy[i] - time * psp[i] * .8f) % 1f + 1f) % 1f
            val tw = .5f + .5f * sin(time * (1.4f + psp[i] * 60f) + pph[i])
            fill.color = a(if (i % 3 == 0) cb else ca, ((40 + 150 * tw) * boost).toInt())
            c.drawCircle(px * w, py * h, psz[i] * d * (1f + level * .5f), fill)
        }
    }

    // ---------------------------------------------------------------- the orb itself

    private fun ring(c: Canvas, cx: Float, cy: Float, rad: Float, wd: Float, colors: IntArray, deg: Float, alpha: Int = 255) {
        stroke.strokeWidth = wd
        val sg = SweepGradient(cx, cy, colors, null)
        rot.reset(); rot.postRotate(deg, cx, cy); sg.setLocalMatrix(rot)
        stroke.shader = sg
        stroke.alpha = alpha
        c.drawCircle(cx, cy, rad, stroke)
        stroke.shader = null
        stroke.alpha = 255
    }

    private fun orb(c: Canvas, cx: Float, cy: Float, r: Float, boost: Float, ca: Int, cb: Int, cg: Int) {
        // halo
        fill.shader = RadialGradient(
            cx, cy, r * 1.9f,
            intArrayOf(Color.TRANSPARENT, a(cg, (120 * boost + level * 110).toInt()), a(cg, (30 * boost).toInt()), Color.TRANSPARENT),
            floatArrayOf(.45f, .62f, .82f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r * 1.9f, fill)
        fill.shader = null

        // voice bars around the orb (grow with the real mic / speech level)
        val bars = 54
        stroke.strokeWidth = 2f * d
        stroke.color = a(ca, (170 * boost).toInt())
        for (i in 0 until bars) {
            val ang = (i.toFloat() / bars) * 2f * PI.toFloat() + time * .2f
            val wv = .5f + .5f * sin(ang * 5f + time * 4f)
            val len = r * (.06f + wv * (.10f + level * .55f))
            val b0 = r * 1.42f
            c.drawLine(cx + cos(ang) * b0, cy + sin(ang) * b0, cx + cos(ang) * (b0 + len), cy + sin(ang) * (b0 + len), stroke)
        }

        // rotating sweep rings
        ring(c, cx, cy, r * 1.16f, 2.6f * d, intArrayOf(Color.TRANSPARENT, ca, cb, ca, Color.TRANSPARENT), time * 80f)
        ring(c, cx, cy, r * 1.3f, 1.4f * d, intArrayOf(Color.TRANSPARENT, cb, ca, Color.TRANSPARENT), -time * 55f, 170)

        // dark glass core
        fill.shader = RadialGradient(
            cx - r * .2f, cy - r * .35f, r * 1.25f,
            intArrayOf(0xFF2B1A26.toInt(), 0xFF0D0A12.toInt(), 0xFF050408.toInt()),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        // tint from the orb colour so every design feels different
        fill.color = a(cg, (26 + level * 40).toInt())
        c.drawCircle(cx, cy, r, fill)

        // rim + inner ring
        stroke.strokeWidth = 1.8f * d
        stroke.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, intArrayOf(ca, cb, ca), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, stroke)
        stroke.shader = null
        stroke.strokeWidth = .8f * d
        stroke.color = a(ca, 70)
        c.drawCircle(cx, cy, r * .88f, stroke)

        // specular highlight
        oval.set(cx - r * .62f, cy - r * .88f, cx + r * .1f, cy - r * .34f)
        fill.color = a(Color.WHITE, 34)
        c.drawOval(oval, fill)

        drawLogo(c, cx, cy, r, ca, cb)

        if (r > 24f * d) {
            textPaint.textSize = r * .17f
            textPaint.color = a(Color.WHITE, 215)
            c.drawText("ULTRON", cx, cy + r * .76f, textPaint)
        }
    }

    // ---------------------------------------------------------------- the 12 original M marks

    private fun poly(p: Path, s: Float, vararg xy: Float) {
        var i = 0
        while (i < xy.size) {
            val x = xy[i] * s; val y = xy[i + 1] * s
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            i += 2
        }
    }

    private fun drawLogo(c: Canvas, cx: Float, cy: Float, r: Float, ca: Int, cb: Int) {
        val s = r * .46f
        val pulse = 1f + level * .1f
        val filled = style == 4 || style == 6
        var lw = s * .36f
        var sparkOn = false
        var dotOn = false
        logo.reset()
        when (style) {
            0 -> poly(logo, s, -1f, 1f, -1f, -1f, 0f, .3f, 1f, -1f, 1f, 1f)
            1 -> { poly(logo, s, -1f, 1f, -1f, -.8f, 0f, .35f, 1f, -.8f, 1f, 1f); lw = s * .4f }
            2 -> {
                logo.moveTo(-s, s); logo.lineTo(-s, -.1f * s)
                logo.cubicTo(-s, -1.2f * s, 0f, -1.2f * s, 0f, -.1f * s)
                logo.cubicTo(0f, -1.2f * s, s, -1.2f * s, s, -.1f * s)
                logo.lineTo(s, s)
                logo.moveTo(0f, -.1f * s); logo.lineTo(0f, s)
            }
            3 -> {
                logo.moveTo(-s, s)
                logo.cubicTo(-s, -1.35f * s, -.15f * s, -1.35f * s, 0f, .2f * s)
                logo.cubicTo(.15f * s, -1.35f * s, s, -1.35f * s, s, s)
            }
            4 -> {
                poly(logo, s, -1f, 1f, -1f, -1f, 0f, .05f, 1f, -1f, 1f, 1f, .55f, 1f, .55f, -.2f, 0f, .5f, -.55f, -.2f, -.55f, 1f)
                logo.close()
            }
            5 -> { poly(logo, s, -1f, 1f, -1f, -.3f, 0f, .55f, 1f, -.3f, 1f, 1f); dotOn = true }
            6 -> {
                logo.addRect(-s, -s, -.62f * s, s, Path.Direction.CW)
                logo.addRect(.62f * s, -s, s, s, Path.Direction.CW)
                val v = Path()
                poly(v, s, -.62f, -1f, 0f, .1f, .62f, -1f, .62f, -.4f, 0f, .7f, -.62f, -.4f)
                v.close()
                logo.addPath(v)
            }
            7 -> {
                val xs = floatArrayOf(-1f, -.5f, 0f, .5f, 1f)
                val hs = floatArrayOf(.5f, 1f, .45f, 1f, .5f)
                for (i in xs.indices) {
                    val hh = hs[i] * (1f + level * .45f * sin(time * 6f + i * 1.3f)).coerceAtLeast(.3f)
                    logo.moveTo(xs[i] * s, -hh * s); logo.lineTo(xs[i] * s, hh * s)
                }
                lw = s * .26f
            }
            8 -> {
                poly(logo, s, -1f, 1f, -1f, -1f, 0f, .3f, 1f, -1f, 1f, 1f)
                lw = s * .2f
            }
            9 -> poly(logo, s, -1f, 1f, -.62f, -1f, 0f, .4f, .62f, -1f, 1f, 1f)
            10 -> {
                logo.moveTo(-s, s); logo.lineTo(-s, -.5f * s)
                logo.quadTo(-s, -s, -.55f * s, -.65f * s)
                logo.lineTo(0f, .1f * s); logo.lineTo(.55f * s, -.65f * s)
                logo.quadTo(s, -s, s, -.5f * s)
                logo.lineTo(s, s)
            }
            else -> { poly(logo, s, -1f, 1f, -1f, -.35f, 0f, .5f, 1f, -.35f, 1f, 1f); sparkOn = true }
        }

        c.save()
        c.translate(cx, cy - r * .06f)
        c.scale(pulse, pulse)
        val body = LinearGradient(0f, -s, 0f, s, intArrayOf(mixWhite(ca, .6f), ca, cb), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)

        if (filled) {
            stroke.strokeJoin = Paint.Join.ROUND
            stroke.strokeWidth = s * .5f
            stroke.color = a(ca, (60 + level * 100).toInt())
            c.drawPath(logo, stroke)
            fill.shader = body
            c.drawPath(logo, fill)
            fill.shader = null
        } else {
            // soft glow under the mark, then the gradient body
            stroke.strokeWidth = lw * 2f
            stroke.color = a(ca, (60 + level * 120).toInt())
            c.drawPath(logo, stroke)
            stroke.strokeWidth = lw
            stroke.shader = body
            // sharp designs keep crisp mitred corners, the others stay soft and round
            stroke.strokeJoin = if (style == 0 || style == 9) Paint.Join.MITER else Paint.Join.ROUND
            stroke.strokeCap = if (style == 0) Paint.Cap.SQUARE else Paint.Cap.ROUND
            c.drawPath(logo, stroke)
            stroke.shader = null
            stroke.strokeJoin = Paint.Join.ROUND
            stroke.strokeCap = Paint.Cap.ROUND
            if (style == 8) {
                // echo: a smaller, fainter M inside the first one
                c.save(); c.translate(0f, s * .28f); c.scale(.62f, .62f)
                stroke.strokeWidth = lw * 1.1f
                stroke.color = a(cb, 150)
                c.drawPath(logo, stroke)
                c.restore()
            }
        }
        if (dotOn) {
            fill.shader = body
            c.drawCircle(0f, -s * .98f, s * (.2f + level * .05f), fill)
            fill.shader = null
        }
        if (sparkOn) {
            val sp = s * (.3f + .06f * sin(time * 3f) + level * .08f)
            val sx = 0f; val sy = -s * 1.12f
            spark.reset()
            spark.moveTo(sx, sy - sp); spark.quadTo(sx, sy, sx + sp, sy)
            spark.quadTo(sx, sy, sx, sy + sp); spark.quadTo(sx, sy, sx - sp, sy)
            spark.quadTo(sx, sy, sx, sy - sp)
            fill.color = Color.WHITE
            c.drawPath(spark, fill)
        }
        c.restore()
    }
}
