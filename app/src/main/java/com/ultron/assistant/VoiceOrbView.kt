package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class VoiceState { IDLE, LISTENING, THINKING, SPEAKING }

/**
 * Holographic voice orb (redesign): layered state-tinted glow, voice-reactive radial waveform,
 * three tilted neon orbit rings with travelling lights, drifting satellites and soft particles.
 * It only draws *around/behind* the character slot, so characters can be swapped freely.
 *
 * State changes are eased (no jumps): every state has a smoothed weight that drives colour,
 * orbit speed, pulse and waveform. Allocation-free in onDraw; idle throttles itself to ~30fps
 * and the loop stops completely while the window is not visible.
 */
class VoiceOrbView(context: Context) : View(context) {
    companion object {
        /** Core ring radius as a fraction of min(width, height). Character slot is sized from this. */
        const val RADIUS_FRACTION = 0.30f

        /** Live 0..1 voice energy / speaking envelope, read by AvatarView so the ULTRON core pulses in sync. */
        @Volatile var sharedEnergy = 0.12f
        @Volatile var sharedAmp = 0.12f

        private const val DEG = 0.017453292f
    }

    var state: VoiceState = VoiceState.IDLE
    private var theme: UltronTheme = UltronThemes.Aurora
    private val d = resources.displayMetrics.density
    private var time = 0f
    private var last = 0L
    private var running = false

    // eased per-state weights: IDLE, LISTENING, THINKING, SPEAKING
    private val sw = FloatArray(4)

    // accumulated angles (speed changes never cause jumps)
    private var spinA = 0f
    private var spinB = 0f
    private var spinC = 0f
    private var spinR = 0f
    private var spinD = 0f

    private val barCount = 72
    private val bars = FloatArray(barCount * 4)
    private val bv = FloatArray(barCount)

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val ringA = RectF()
    private val ringB = RectF()
    private val ringC = RectF()
    private val palette = IntArray(3)
    private var sweepComet: Shader? = null
    private var sweepLoop: Shader? = null
    private var sweepLoop2: Shader? = null
    private var glow0: Shader? = null
    private var glow1: Shader? = null
    private var glow2: Shader? = null

    // drifting satellite lights
    private val satN = 8
    private val satR = FloatArray(satN)
    private val satM = IntArray(satN)
    private val satP = FloatArray(satN)
    private val satZ = FloatArray(satN)

    // soft outward particles
    private val pn = 24
    private val pa = FloatArray(pn)
    private val pd = FloatArray(pn)
    private val ps = FloatArray(pn)
    private val pz = FloatArray(pn)
    private val pc = IntArray(pn)
    private val pl = FloatArray(pn)

    init {
        sw[0] = 1f
        for (k in 0 until satN) {
            satR[k] = 1.16f + 0.05f * (k % 6)
            val m = 1 + k % 3
            satM[k] = if (k % 2 == 0) m else -m
            satP[k] = k * 0.785f
            satZ[k] = d * (1.0f + 0.25f * (k % 4))
        }
        setTheme(theme)
    }

    fun setTheme(t: UltronTheme) {
        theme = t
        palette[0] = t.accent; palette[1] = t.accent2; palette[2] = t.accent3
        sweepComet = SweepGradient(
            0f, 0f,
            intArrayOf(withA(t.accent, 0), t.accent, t.accent2, t.accent3, Color.WHITE),
            floatArrayOf(0f, .3f, .6f, .88f, 1f)
        )
        sweepLoop = SweepGradient(0f, 0f, intArrayOf(t.accent, t.accent2, t.accent3, t.accent), null)
        sweepLoop2 = SweepGradient(0f, 0f, intArrayOf(t.accent2, t.accent3, t.accent, t.accent2), null)
        glow0 = unitGlow(t.accent)
        glow1 = unitGlow(t.accent2)
        glow2 = unitGlow(t.accent3)
        discPaint.color = withA(t.bgTop, if (t.isLight) 150 else 135)
        invalidate()
    }

    private fun unitGlow(c: Int): Shader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(withA(c, 200), withA(c, 70), Color.TRANSPARENT),
        floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
    )

    private fun withA(c: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    private fun alphaInt(f: Float): Int = (255f * f).toInt().coerceIn(0, 255)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        last = 0L
        invalidate()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        running = visibility == VISIBLE
        if (running) { last = 0L; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val b = min(w, h) * RADIUS_FRACTION
        ringA.set(-1.30f * b, -1.30f * b, 1.30f * b, 1.30f * b)
        ringB.set(-1.43f * b, -1.08f * b, 1.43f * b, 1.08f * b)
        ringC.set(-1.50f * b, -1.18f * b, 1.50f * b, 1.18f * b)
    }

    override fun onDraw(c: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        time += dt
        val s = state

        // ---- eased state weights -> energy / speed / amplitude ----
        for (i in 0..3) {
            val tg = if (s.ordinal == i) 1f else 0f
            sw[i] += (tg - sw[i]) * min(1f, dt * 4f)
        }
        val energy = sw[0] * 0.12f + sw[1] * 0.5f + sw[2] * 0.4f + sw[3] * 1f
        val speedMul = sw[0] + sw[1] * 1.9f + sw[2] * 4.6f + sw[3] * 2.8f
        val env = 0.55f + 0.45f * abs(sin(time * 7.1f) * sin(time * 2.7f + 1f))
        val amp = energy * (1f - sw[3] + sw[3] * env)
        sharedEnergy = energy
        sharedAmp = amp

        val k = dt * speedMul
        spinA = (spinA + 34f * k) % 360f
        spinB = (spinB + 22f * k) % 360f
        spinC = (spinC + 14f * k) % 360f
        spinR = (spinR + 30f * k) % 360f
        spinD = (spinD + 0.35f * k) % 6.2831855f

        val base = min(w, h) * RADIUS_FRACTION
        val breath = 1f + (0.02f + 0.015f * energy) * sin(time * (1.2f + 1.2f * energy)) +
            0.05f * amp * sw[3] + 0.022f * sw[1] * sin(time * 3.4f)
        val r = base * breath
        val bright = 0.62f + 0.38f * min(1f, energy * 1.5f)

        c.save()
        c.translate(w / 2f, h / 2f)

        // 1. state-tinted layered glow: cyan = listening, violet = thinking, pink/violet = speaking
        val gA = 0.60f * sw[0] + 1.00f * sw[1] + 0.55f * sw[2] + 0.70f * sw[3]
        val gB = 0.50f * sw[0] + 0.25f * sw[1] + 1.00f * sw[2] + 0.90f * sw[3]
        val gC = 0.35f * sw[0] + 0.50f * sw[2] + 1.00f * sw[3]
        val gk = 0.40f + 0.45f * energy
        drawGlow(c, glow0, 0f, 0f, base * 1.55f * (1f + 0.06f * amp), gA * gk)
        drawGlow(c, glow1, cos(time * 0.5f) * base * 0.12f, sin(time * 0.4f) * base * 0.10f, base * 1.30f * (1f + 0.05f * amp), gB * gk)
        drawGlow(c, glow2, cos(time * 0.43f + 2f) * base * 0.15f, sin(time * 0.37f + 1f) * base * 0.12f, base * 1.12f * (1f + 0.06f * amp), gC * gk)

        // 2. glass disc behind the character
        c.drawCircle(0f, 0f, r * 0.92f, discPaint)

        // 3. soft ripples while there is voice activity
        val rip = ((energy - 0.1f) * 2.2f).coerceIn(0f, 1f)
        if (rip > 0.02f) {
            ringPaint.shader = null
            for (i in 0..1) {
                val ph = (time * (0.3f + 0.35f * energy) + i * 0.5f) % 1f
                val f = (1f - ph) * (1f - ph)
                ringPaint.color = palette[i]
                ringPaint.alpha = (f * 140f * rip).toInt().coerceIn(0, 255)
                ringPaint.strokeWidth = d * (1f + 1.6f * (1f - ph))
                c.drawCircle(0f, 0f, r * (1.05f + ph * 0.38f), ringPaint)
            }
        }

        // 4. radial waveform (soft while listening, strong + synchronised while speaking)
        val barVis = sw[1] * 0.85f + sw[3] + sw[2] * 0.10f
        if (barVis > 0.03f) {
            val inner = r * 1.05f + d * 2f
            val step = (2.0 * PI).toFloat() / barCount
            val maxLen = base * 0.2f
            val spd = 3.2f + 5.5f * energy
            val sm = min(1f, dt * 16f)
            for (i in 0 until barCount) {
                val n = 0.3f + 0.7f * abs(sin(i * 0.9f + time * spd) * sin(i * 0.37f - time * 2.3f + 1.3f))
                bv[i] += (n * amp - bv[i]) * sm
                val len = d * 2.2f + maxLen * bv[i]
                val ang = i * step
                val cs = cos(ang)
                val sn = sin(ang)
                val o = i * 4
                bars[o] = cs * inner; bars[o + 1] = sn * inner
                bars[o + 2] = cs * (inner + len); bars[o + 3] = sn * (inner + len)
            }
            barPaint.shader = sweepLoop
            barPaint.strokeWidth = d * 2.3f
            barPaint.alpha = alphaInt(min(1f, barVis))
            c.save()
            c.rotate(spinR)
            c.drawLines(bars, 0, barCount * 4, barPaint)
            c.restore()
        }

        // 5. orbit rings -----------------------------------------------------------------
        // ring C (outer, faint) with one travelling arc
        val tiltC = -32f - spinC * 0.3f
        c.save()
        c.rotate(tiltC)
        ringPaint.shader = null
        ringPaint.color = withA(theme.accent, 46)
        ringPaint.strokeWidth = d * 1f
        c.drawOval(ringC, ringPaint)
        ringPaint.shader = sweepLoop
        neonArc(c, ringC, spinC * 1.5f, 70f + 30f * sw[2] * sin(time * 1.9f), d * 1.4f, bright * 0.75f)
        c.restore()

        // ring B (tilted ellipse, counter-rotating)
        val tiltB = 28f + spinC * 0.5f
        c.save()
        c.rotate(tiltB)
        ringPaint.shader = sweepLoop2
        neonArc(c, ringB, -spinB, 118f + 34f * sw[2] * sin(time * 2.2f), d * 1.7f, bright * 0.9f)
        neonArc(c, ringB, -spinB + 180f, 52f, d * 1.3f, bright * 0.7f)
        c.restore()

        // ring A (inner, comet gradient)
        val rA = base * 1.30f
        c.save()
        c.rotate(spinA)
        ringPaint.shader = sweepComet
        neonArc(c, ringA, 0f, 359f, d * 2.4f, bright)
        c.restore()
        if (sw[2] > 0.02f) {
            // thinking: an extra fast counter-arc gives the "scanning" feel
            c.save()
            c.rotate(-spinA * 1.4f)
            ringPaint.shader = sweepLoop
            neonArc(c, ringA, 40f, 60f + 40f * sin(time * 2.6f), d * 1.8f, bright * sw[2])
            c.restore()
        }

        // 6. neon rim (hairline + rotating energy)
        ringPaint.shader = null
        ringPaint.color = withA(theme.accent, 120)
        ringPaint.strokeWidth = d * 1.1f
        c.drawCircle(0f, 0f, r, ringPaint)
        c.save()
        c.rotate(spinR)
        ringPaint.shader = sweepLoop
        ringPaint.strokeWidth = d * 8f
        ringPaint.alpha = alphaInt(0.20f * bright)
        c.drawCircle(0f, 0f, r, ringPaint)
        ringPaint.strokeWidth = d * 2.2f
        ringPaint.alpha = alphaInt(bright)
        c.drawCircle(0f, 0f, r, ringPaint)
        c.restore()
        ringPaint.shader = null

        // 7. lights travelling on the rings
        val headA = (spinA - 1f) * DEG
        dot(c, cos(headA) * rA, sin(headA) * rA, d * 2.6f, Color.WHITE, bright)
        for (i in 0 until 3) {
            ellipseDot(c, base * 1.43f, base * 1.08f, tiltB, -spinB + 59f + i * 120f, d * 2.3f, palette[(i + 1) % 3], bright)
        }
        for (i in 0 until 2) {
            ellipseDot(c, base * 1.50f, base * 1.18f, tiltC, spinC * 1.5f + 35f + i * 180f, d * 2f, palette[(i * 2) % 3], bright * 0.9f)
        }

        // 8. drifting satellite lights (twinkle)
        for (i in 0 until satN) {
            val ang = spinD * satM[i] + satP[i]
            val rr = base * satR[i]
            val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin(time * 2f + satP[i] * 3f))
            dotPaint.color = withA(palette[i % 3], alphaInt(0.85f * tw))
            c.drawCircle(cos(ang) * rr, sin(ang) * rr, satZ[i], dotPaint)
        }

        // 9. soft outward particles
        updateParticles(dt, s)
        for (i in 0 until pn) {
            if (pl[i] <= 0f) continue
            val p = pd[i]
            val dist = r * (1.12f + p * 0.4f)
            dotPaint.color = withA(palette[pc[i]], ((1f - p) * 190f * min(1f, energy * 1.6f + 0.2f)).toInt())
            c.drawCircle(cos(pa[i]) * dist, sin(pa[i]) * dist, pz[i] * (1f - p * 0.5f), dotPaint)
        }

        c.restore()

        if (running) {
            if (s == VoiceState.IDLE && sw[0] > 0.97f) postInvalidateDelayed(33) else postInvalidateOnAnimation()
        }
    }

    private fun drawGlow(c: Canvas, sh: Shader?, ox: Float, oy: Float, rad: Float, a: Float) {
        glowPaint.shader = sh
        glowPaint.alpha = alphaInt(a)
        c.save()
        c.translate(ox, oy)
        c.scale(rad, rad)
        c.drawCircle(0f, 0f, 1f, glowPaint)
        c.restore()
    }

    /** Neon arc = wide faint glow pass + crisp core pass (ringPaint.shader must be set by the caller). */
    private fun neonArc(c: Canvas, rect: RectF, start: Float, sweep: Float, wd: Float, a: Float) {
        ringPaint.strokeWidth = wd * 3.6f
        ringPaint.alpha = alphaInt(a * 0.20f)
        c.drawArc(rect, start, sweep, false, ringPaint)
        ringPaint.strokeWidth = wd
        ringPaint.alpha = alphaInt(a)
        c.drawArc(rect, start, sweep, false, ringPaint)
    }

    private fun dot(c: Canvas, x: Float, y: Float, rad: Float, color: Int, a: Float) {
        dotPaint.color = withA(color, alphaInt(a * 0.27f))
        c.drawCircle(x, y, rad * 2.6f, dotPaint)
        dotPaint.color = withA(color, alphaInt(a))
        c.drawCircle(x, y, rad, dotPaint)
    }

    /** Light on a tilted ellipse ring (tDeg = parametric angle, tiltDeg = ring rotation). */
    private fun ellipseDot(c: Canvas, ea: Float, eb: Float, tiltDeg: Float, tDeg: Float, rad: Float, color: Int, a: Float) {
        val t = tDeg * DEG
        val ph = tiltDeg * DEG
        val px = ea * cos(t)
        val py = eb * sin(t)
        val cph = cos(ph)
        val sph = sin(ph)
        dot(c, px * cph - py * sph, px * sph + py * cph, rad, color, a)
    }

    private fun updateParticles(dt: Float, s: VoiceState) {
        val rate = when (s) {
            VoiceState.IDLE -> 0.08f
            VoiceState.LISTENING -> 0.45f
            VoiceState.THINKING -> 0.35f
            VoiceState.SPEAKING -> 1.0f
        }
        for (i in 0 until pn) {
            if (pl[i] <= 0f) {
                if (Random.nextFloat() < rate * dt) {
                    pa[i] = Random.nextFloat() * 6.2831855f
                    pd[i] = 0f
                    ps[i] = 0.3f + Random.nextFloat() * 0.45f
                    pz[i] = d * (1.1f + Random.nextFloat() * 1.8f)
                    pc[i] = Random.nextInt(3)
                    pl[i] = 1f
                }
            } else {
                pd[i] += ps[i] * dt
                if (pd[i] >= 1f) pl[i] = 0f
            }
        }
    }
}
