package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Built-in centre of the Ultron orb (used when no custom character asset exists):
 * a glass energy core with a neon "ULTRON" wordmark. It pulses in sync with VoiceOrbView
 * (shared energy/amplitude) and shows a small waveform while speaking.
 * The outer rings/glow/particles are drawn by VoiceOrbView. Public API is unchanged.
 */
class AvatarView(context: Context) : View(context) {
    var theme: UltronTheme = UltronThemes.Aurora
    var listening = false
    var speaking = false

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val add = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    private val tGlow = textPaint()
    private val tFill = textPaint()
    private val tEdge = textPaint().apply { style = Paint.Style.STROKE }
    private val tShine = textPaint()
    private val textPaints = arrayOf(tGlow, tFill, tEdge, tShine)

    private val m = Matrix()
    private val wave = FloatArray(26 * 4)

    private var baseShader: Shader? = null
    private val blob = arrayOfNulls<Shader>(3)
    private var specShader: Shader? = null
    private var fresnelShader: Shader? = null
    private var domeShader: Shader? = null
    private var swirlA: Shader? = null
    private var swirlB: Shader? = null
    private var shineShader: Shader? = null

    private var shaderKey = 0L
    private var phase = 0f
    private var last = 0L
    private var talk = 0f
    private var textW = 0f

    private fun textPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.2f
    }

    private fun withA(c: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    private fun alphaInt(f: Float): Int = (255f * f).toInt().coerceIn(0, 255)

    private fun build(r: Float) {
        val a0 = theme.accent
        val a1 = theme.accent2
        val a2 = theme.accent3
        val cols = intArrayOf(a0, a1, a2)

        baseShader = RadialGradient(
            0f, -0.3f, 1.3f,
            intArrayOf(Color.rgb(30, 22, 78), Color.rgb(12, 10, 40), Color.rgb(6, 6, 22)),
            floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP
        )
        for (i in 0..2) {
            blob[i] = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(withA(cols[i], 235), withA(cols[i], 110), Color.TRANSPARENT),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
            )
        }
        specShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(Color.argb(230, 255, 255, 255), Color.argb(60, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, .4f, 1f), Shader.TileMode.CLAMP
        )
        fresnelShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(60, 255, 255, 255), Color.argb(140, 255, 255, 255)),
            floatArrayOf(0f, .72f, .93f, 1f), Shader.TileMode.CLAMP
        )
        domeShader = LinearGradient(
            0f, -1f, 0f, .1f,
            intArrayOf(Color.argb(110, 255, 255, 255), Color.argb(24, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP
        )
        val centerFade = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(Color.TRANSPARENT, Color.argb(255, 0, 0, 0), Color.argb(255, 0, 0, 0)),
            floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
        )
        val sa = SweepGradient(
            0f, 0f,
            intArrayOf(withA(a0, 200), Color.TRANSPARENT, withA(a1, 200), Color.TRANSPARENT, withA(a0, 200)),
            floatArrayOf(0f, .30f, .55f, .82f, 1f)
        )
        val sb = SweepGradient(
            0f, 0f,
            intArrayOf(withA(a2, 180), Color.TRANSPARENT, Color.argb(110, 255, 255, 255), Color.TRANSPARENT, withA(a2, 180)),
            floatArrayOf(0f, .28f, .52f, .78f, 1f)
        )
        swirlA = ComposeShader(sa, centerFade, PorterDuff.Mode.DST_IN)
        swirlB = ComposeShader(sb, centerFade, PorterDuff.Mode.DST_IN)

        // wordmark sized to ~61% of the circle diameter so it stays readable on small screens
        for (p in textPaints) p.textSize = 100f
        val mw = tFill.measureText("ULTRON")
        val size = if (mw > 0f) 100f * (r * 1.22f) / mw else r * 0.4f
        for (p in textPaints) p.textSize = size
        textW = r * 1.22f
        tFill.shader = LinearGradient(
            -textW / 2f, 0f, textW / 2f, 0f,
            intArrayOf(a0, Color.WHITE, a1, a2),
            floatArrayOf(0f, .3f, .65f, 1f), Shader.TileMode.CLAMP
        )
        tEdge.strokeWidth = d * 0.9f
        tEdge.color = Color.argb(150, 255, 255, 255)
        shineShader = LinearGradient(
            -1f, 0f, 1f, 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(200, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
        )
        tShine.shader = shineShader
    }

    private fun disc(c: Canvas, p: Paint, ox: Float, oy: Float, rad: Float) {
        c.save()
        c.translate(ox, oy)
        c.scale(rad, rad)
        c.drawCircle(0f, 0f, 1f, p)
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        phase += dt

        val energy = VoiceOrbView.sharedEnergy
        val amp = VoiceOrbView.sharedAmp
        val r = min(w, h) * 0.5f
        talk += ((if (speaking) 1f else 0f) - talk) * min(1f, dt * 6f)

        var key = theme.accent.toLong()
        key = key * 31L + theme.accent2.toLong()
        key = key * 31L + theme.accent3.toLong()
        key = key * 31L + r.toInt().toLong()
        if (key != shaderKey) {
            shaderKey = key
            build(r)
        }

        val sc = 0.965f + 0.012f * sin(phase * 1.3f) + 0.02f * amp
        val drift = 0.45f * (1f + energy * 1.5f)
        val glowK = 0.55f + 0.45f * energy

        c.save()
        c.translate(w / 2f, h / 2f)
        c.scale(sc, sc)

        // glass sphere body
        fill.shader = baseShader
        fill.alpha = 255
        disc(c, fill, 0f, 0f, r)

        // drifting energy blobs (kept fully inside the circle)
        for (i in 0..2) {
            val ph = phase * drift * (0.9f + i * 0.35f) + i * 2.094f
            val ox = cos(ph) * r * 0.28f
            val oy = sin(ph * 1.31f + i) * r * 0.26f
            val br = r * (0.70f + 0.06f * sin(phase * 1.3f + i * 2f))
            add.shader = blob[i]
            add.alpha = alphaInt(glowK)
            disc(c, add, ox, oy, br)
        }

        // counter-rotating liquid swirls
        c.save()
        c.rotate((phase * 20f * (1f + energy)) % 360f)
        add.shader = swirlA
        add.alpha = alphaInt(0.45f * glowK + 0.15f)
        disc(c, add, 0f, 0f, r * 0.98f)
        c.restore()
        c.save()
        c.rotate((-phase * 28f * (1f + energy)) % 360f)
        add.shader = swirlB
        add.alpha = alphaInt(0.40f * glowK + 0.10f)
        disc(c, add, 0f, 0f, r * 0.98f)
        c.restore()

        // soft core light behind the wordmark, pulsing with the voice
        add.shader = specShader
        add.alpha = alphaInt(0.30f + 0.35f * amp)
        disc(c, add, 0f, 0f, r * (0.52f + 0.08f * amp))

        // ULTRON wordmark: neon glow -> gradient fill -> glass edge -> moving shine
        val fm = tFill.fontMetrics
        val ty = -(fm.ascent + fm.descent) / 2f - r * 0.05f * talk
        val tx = tFill.textSize * 0.2f / 2f
        val pulseA = 0.92f + 0.08f * sin(phase * 2.2f)
        tGlow.color = withA(theme.accent2, alphaInt(0.65f * pulseA))
        tGlow.setShadowLayer(d * (10f + 14f * amp), 0f, 0f, withA(theme.accent2, 230))
        c.drawText("ULTRON", tx, ty, tGlow)
        tGlow.color = withA(theme.accent, alphaInt(0.55f * pulseA))
        tGlow.setShadowLayer(d * (4f + 6f * amp), 0f, 0f, withA(theme.accent, 230))
        c.drawText("ULTRON", tx, ty, tGlow)
        tFill.alpha = alphaInt(pulseA)
        c.drawText("ULTRON", tx, ty, tFill)
        c.drawText("ULTRON", tx, ty, tEdge)
        val sp = (phase % 4.2f) / 2.4f
        if (sp < 1f) {
            m.setScale(textW * 0.30f, 1f)
            m.postTranslate(textW * (-0.75f + 1.5f * sp), 0f)
            shineShader?.setLocalMatrix(m)
            c.drawText("ULTRON", tx, ty, tShine)
        }

        // synchronised waveform under the wordmark while speaking
        if (talk > 0.02f) {
            val half = r * 0.62f
            val yBase = r * 0.46f
            val n = 26
            var px = -half
            var py = yBase
            for (i in 0..n) {
                val u = i / n.toFloat()
                val x = -half + 2f * half * u
                val win = 1f - (2f * u - 1f) * (2f * u - 1f)
                val y = yBase + sin(u * 18f + phase * 10f) * amp * r * 0.09f * win * talk
                if (i > 0) {
                    val o = (i - 1) * 4
                    wave[o] = px; wave[o + 1] = py; wave[o + 2] = x; wave[o + 3] = y
                }
                px = x
                py = y
            }
            wavePaint.strokeWidth = d * 1.8f
            wavePaint.color = withA(theme.accent, alphaInt(0.9f * talk))
            c.drawLines(wave, 0, n * 4, wavePaint)
        }

        // glass dome gloss + edge depth
        fill.shader = domeShader
        fill.alpha = 255
        c.save()
        c.scale(r, r)
        c.drawOval(-0.82f, -0.97f, 0.82f, 0.12f, fill)
        c.restore()
        fill.shader = fresnelShader
        fill.alpha = 255
        disc(c, fill, 0f, 0f, r)

        c.restore()

        if (energy > 0.15f || talk > 0.02f) postInvalidateOnAnimation() else postInvalidateDelayed(33)
    }
}
