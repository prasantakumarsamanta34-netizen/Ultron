package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Centre voice button: an animated "AI energy core" drawn entirely with Canvas (no images).
 *
 * Visual states (derived from the REAL assistant state, never simulated):
 *  STOPPED     session off: dimmed core, slow rings, mic glyph (drawn at a low frame rate)
 *  IDLE        session on but quiet: slow rotating rings, soft glow
 *  LISTENING   radial visualizer bars + ripples driven by the live microphone level
 *  PROCESSING  rotating energy segments and a shimmer sweeping over the core
 *  SPEAKING    fluid voice waves + pulses driven by the level of Ultron's actual speech audio
 *  ERROR       warm red/orange warning tint for a few seconds (see [showError])
 *
 * Everything is kept inside the view bounds so it can never cover the neighbouring nav buttons.
 * The frame loop only runs while the view is attached and visible.
 */
class EnergyCoreView(context: Context) : View(context) {

    private enum class Mode { STOPPED, IDLE, LISTENING, PROCESSING, SPEAKING, ERROR }

    /** True while a Ultron voice session is on (set by MainActivity.updateMicUi). */
    var active = false
        set(v) {
            if (field == v) return
            field = v
            if (v) errorUntil = 0L
            refreshMode()
        }

    /** Real assistant state (set by MainActivity.setVoiceState). */
    var voiceState: VoiceState = VoiceState.IDLE
        set(v) {
            field = v
            refreshMode()
        }

    /** 0..1 live microphone level from the voice client; null = none. Polled only while LISTENING. */
    var micLevelSource: (() -> Float)? = null

    /** 0..1 level of the audio Ultron is speaking right now; null = none. Polled only while SPEAKING. */
    var speechLevelSource: (() -> Float)? = null

    private var micStyleIndex = 0

    fun setMicStyle(index: Int) { micStyleIndex = index.coerceIn(0, 14); rebuild(); invalidate() }

    fun setTheme(t: UltronTheme) {
        theme = t
        rebuild()
        invalidate()
    }

    /** Shows the warning look for a few seconds; never throws, never blocks the UI. */
    fun showError() {
        errorUntil = SystemClock.uptimeMillis() + ERROR_MS
        refreshMode()
    }

    // ------------------------------------------------------------------ state

    private val d = resources.displayMetrics.density
    private var theme: UltronTheme = UltronThemes.Aurora
    private var errorUntil = 0L
    private var mode = Mode.STOPPED
    private val w = FloatArray(6).also { it[0] = 1f } // smoothed per-mode weights (sum stays 1)
    private var attached = false
    private var lastNanos = 0L
    private var clock = 0f

    private var micS = 0f
    private var spS = 0f
    private var angA = 0f
    private var angB = 0f
    private var angC = 0f
    private var angP = 0f
    private var angPart = 0f
    private var angShim = 0f
    private var ripple = 0f
    private var wavePh = 0f

    // per-mode tuning: STOPPED, IDLE, LISTENING, PROCESSING, SPEAKING, ERROR
    private val tHalo = floatArrayOf(0.16f, 0.42f, 0.55f, 0.62f, 0.62f, 0.55f)
    private val tSpin = floatArrayOf(0.18f, 0.60f, 0.90f, 2.20f, 1.20f, 0.35f)
    private val tRing = floatArrayOf(0.38f, 0.80f, 0.90f, 1.00f, 0.95f, 0.85f)
    private val tPart = floatArrayOf(0.25f, 0.70f, 0.85f, 1.00f, 0.90f, 0.30f)
    private val tCore = floatArrayOf(0.62f, 0.95f, 1.00f, 1.00f, 1.00f, 0.95f)

    // ------------------------------------------------------------------ geometry / paints

    private var cx = 0f
    private var cy = 0f
    private var rr = 0f // outer radius (never exceeds the view)
    private val oval = RectF()
    private val clip = Path()
    private val wave = Path()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private class Palette(val c1: Int, val c2: Int, val c3: Int) {
        var halo: Shader? = null
        var cometA: Shader? = null
        var cometC: Shader? = null
        var core: Shader? = null
        var gloss: Shader? = null
        var rim: Shader? = null
        var shimmer: Shader? = null
        val bars = IntArray(BARS)
    }

    private var normal = Palette(Color.CYAN, Color.MAGENTA, Color.BLUE)
    private var warn = Palette(Color.rgb(255, 122, 66), Color.rgb(255, 72, 72), Color.rgb(255, 178, 64))

    // particles (fixed pseudo-random layout, so nothing is allocated per frame)
    private val pBase = FloatArray(PARTS) { it * 360f / PARTS + (it % 3) * 11f }
    private val pRad = FloatArray(PARTS) { 0.80f + 0.15f * (((it * 7) % 5) / 4f) }
    private val pDir = FloatArray(PARTS) { if (it % 2 == 0) 1f else -0.7f }
    private val pSize = FloatArray(PARTS) { 0.8f + 0.9f * (((it * 5) % 4) / 3f) }
    private val bCos = FloatArray(BARS) { cos(it * 2 * PI / BARS - PI / 2).toFloat() }
    private val bSin = FloatArray(BARS) { sin(it * 2 * PI / BARS - PI / 2).toFloat() }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
        rebuild()
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        lastNanos = 0L
        invalidate()
    }

    override fun onDetachedFromWindow() {
        attached = false
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            lastNanos = 0L
            invalidate() // restarts the frame loop; it stops itself when hidden
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        rebuild()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
    }

    private fun refreshMode() {
        val m = computeMode()
        if (m != mode) {
            mode = m
            updateDescription()
        }
        if (attached) invalidate()
    }

    private fun computeMode(): Mode = when {
        SystemClock.uptimeMillis() < errorUntil -> Mode.ERROR
        !active -> Mode.STOPPED
        else -> when (voiceState) {
            VoiceState.IDLE -> Mode.IDLE
            VoiceState.LISTENING -> Mode.LISTENING
            VoiceState.THINKING -> Mode.PROCESSING
            VoiceState.SPEAKING -> Mode.SPEAKING
        }
    }

    private fun updateDescription() {
        contentDescription = when (mode) {
            Mode.STOPPED -> "Start Ultron voice assistant"
            Mode.ERROR -> "Ultron voice assistant needs attention. Tap to toggle"
            Mode.IDLE -> "Stop Ultron voice assistant"
            Mode.LISTENING -> "Stop Ultron voice assistant. Listening"
            Mode.PROCESSING -> "Stop Ultron voice assistant. Thinking"
            Mode.SPEAKING -> "Stop Ultron voice assistant. Speaking"
        }
    }

    // ------------------------------------------------------------------ build shaders

    private fun a(c: Int, alpha: Int) = (c and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun mixc(x: Int, y: Int, f: Float): Int {
        fun ch(p: Int, q: Int) = (p + (q - p) * f).toInt().coerceIn(0, 255)
        return Color.rgb(
            ch(Color.red(x), Color.red(y)), ch(Color.green(x), Color.green(y)), ch(Color.blue(x), Color.blue(y))
        )
    }

    private fun rebuild() {
        normal = Palette(theme.accent, theme.accent2, theme.accent3)
        if (width <= 0 || height <= 0) return
        cx = width / 2f
        cy = height / 2f
        rr = min(width, height) / 2f
        clip.reset()
        clip.addCircle(cx, cy, rr * CORE * 0.93f, Path.Direction.CW)
        build(normal)
        build(warn)
        dash.pathEffect = DashPathEffect(floatArrayOf(d * 5f, d * 4f), 0f)
    }

    private fun build(p: Palette) {
        val clear = a(p.c1, 0)
        val coreR = rr * CORE
        p.halo = RadialGradient(
            cx, cy, rr,
            intArrayOf(clear, a(p.c2, 0), a(p.c2, 120), a(p.c1, 52), clear),
            floatArrayOf(0f, 0.40f, 0.56f, 0.80f, 1f), Shader.TileMode.CLAMP
        )
        p.cometA = SweepGradient(cx, cy, intArrayOf(a(p.c1, 0), a(p.c1, 0), a(p.c1, 255)), floatArrayOf(0f, 0.55f, 1f))
        p.cometC = SweepGradient(cx, cy, intArrayOf(a(p.c2, 0), a(p.c2, 0), a(p.c2, 255)), floatArrayOf(0f, 0.60f, 1f))
        p.core = RadialGradient(
            cx - coreR * 0.25f, cy - coreR * 0.30f, coreR * 1.45f,
            intArrayOf(mixc(p.c1, Color.WHITE, 0.45f), p.c2, mixc(p.c2, Color.rgb(8, 8, 36), 0.62f)),
            floatArrayOf(0f, 0.50f, 1f), Shader.TileMode.CLAMP
        )
        p.gloss = LinearGradient(
            0f, cy - coreR * 0.92f, 0f, cy - coreR * 0.05f,
            a(Color.WHITE, 125), a(Color.WHITE, 0), Shader.TileMode.CLAMP
        )
        p.rim = LinearGradient(
            cx - coreR, cy - coreR, cx + coreR, cy + coreR,
            a(Color.WHITE, 210), a(p.c1, 70), Shader.TileMode.CLAMP
        )
        p.shimmer = SweepGradient(
            cx, cy, intArrayOf(a(Color.WHITE, 0), a(Color.WHITE, 0), a(Color.WHITE, 120), a(Color.WHITE, 0)),
            floatArrayOf(0f, 0.55f, 0.80f, 0.86f)
        )
        for (i in 0 until BARS) {
            val t = (if (i < BARS / 2) i else BARS - 1 - i) / (BARS / 2f) // 0..1 mirrored
            p.bars[i] = if (t < 0.5f) mixc(p.c1, p.c2, t * 2f) else mixc(p.c2, p.c3, (t - 0.5f) * 2f)
        }
    }

    // ------------------------------------------------------------------ frame step

    private fun wsum(t: FloatArray): Float {
        var s = 0f
        for (i in 0 until 6) s += w[i] * t[i]
        return s
    }

    private fun step(dt: Float) {
        val m = computeMode()
        if (m != mode) { mode = m; updateDescription() }
        clock += dt
        val k = 1f - exp(-dt / 0.18f)
        for (i in 0 until 6) w[i] += ((if (i == mode.ordinal) 1f else 0f) - w[i]) * k

        // real audio levels, only polled in the state where they mean something
        val tm = if (mode == Mode.LISTENING) (micLevelSource?.invoke() ?: 0f).coerceIn(0f, 1f) else 0f
        val ts = if (mode == Mode.SPEAKING) (speechLevelSource?.invoke() ?: 0f).coerceIn(0f, 1f) else 0f
        micS += (tm - micS) * (1f - exp(-dt / (if (tm > micS) 0.04f else 0.16f)))
        spS += (ts - spS) * (1f - exp(-dt / (if (ts > spS) 0.05f else 0.18f)))

        val spin = wsum(tSpin)
        angA = (angA + 38f * spin * dt) % 360f
        angB = (angB - 24f * spin * dt) % 360f
        angC = (angC + 70f * spin * dt) % 360f
        angP = (angP + 200f * dt) % 360f
        angPart = (angPart + 22f * (0.4f + spin) * dt) % 360f
        angShim = (angShim + 150f * dt) % 360f
        wavePh += dt * (2.2f + 5f * spS)
        ripple = (ripple + dt * (0.55f + 0.9f * (micS * w[2] + spS * w[4]))) % 1f
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(c: Canvas) {
        if (width <= 0 || rr <= 0f) return
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0.016f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
        lastNanos = now
        step(dt)

        val we = w[Mode.ERROR.ordinal]
        if (we < 0.99f) drawCore(c, normal, 1f - we)
        if (we > 0.01f) drawCore(c, warn, we)
        drawGlyph(c)

        if (!attached || !isShown) return
        if (mode == Mode.STOPPED && w[0] > 0.98f) postInvalidateDelayed(50L) else postInvalidateOnAnimation()
    }

    private fun drawCore(c: Canvas, p: Palette, mul: Float) {
        val t = clock
        val coreR = rr * CORE
        val lvl = micS * w[2] + spS * w[4]
        val ringA = wsum(tRing) * mul
        val wP = w[3]

        // 1) halo
        val breathe = 0.86f + 0.14f * sin(t * 1.5f)
        fill.shader = p.halo
        fill.alpha = (255f * (wsum(tHalo) * breathe + 0.35f * lvl).coerceIn(0f, 1f) * mul).toInt()
        c.drawCircle(cx, cy, rr, fill)

        // 2) thin rotating rings
        line.strokeWidth = d * 1.3f
        line.shader = p.cometA
        line.alpha = (255f * ringA).toInt()
        val ringScale = if (micStyleIndex == 13) floatArrayOf(.96f, .84f, .70f) else floatArrayOf(.95f, .88f, .80f)
        c.save(); c.rotate(angA, cx, cy)
        if (micStyleIndex == 7) { line.shader = null; line.color = a(p.c1, (170f * ringA).toInt()); line.pathEffect = DashPathEffect(floatArrayOf(d * 1.5f, d * 3f), angA) }
        c.drawCircle(cx, cy, rr * ringScale[0], line)
        line.pathEffect = null; c.restore()

        dash.color = a(p.c3, (150f * ringA).toInt()); dash.strokeWidth = d * (if (micStyleIndex == 8) .65f else 1.0f)
        c.save(); c.rotate(angB, cx, cy)
        if (micStyleIndex == 2 || micStyleIndex == 7) dash.pathEffect = DashPathEffect(floatArrayOf(d * 2f, d * 4f), angB)
        c.drawCircle(cx, cy, rr * ringScale[1], dash)
        dash.pathEffect = null; c.restore()

        line.strokeWidth = d * (if (micStyleIndex == 12) 2.3f else 1.7f)
        line.shader = p.cometC; line.alpha = (255f * ringA * (1f - 0.85f * wP)).toInt()
        c.save(); c.rotate(angC, cx, cy)
        c.drawCircle(cx, cy, rr * ringScale[2], line); c.restore(); line.shader = null

        // Style-specific radial shell: 15 selectable geometric languages around the live mic.
        val tickCount = intArrayOf(36,48,60,72,54,44,80,96,88,52,64,40,84,72,32)[micStyleIndex]
        val tickInner = rr * (if (micStyleIndex == 13) 1.00f else .99f)
        for (i in 0 until tickCount) {
            val aDeg = i * 360f / tickCount + angA * (if (micStyleIndex % 2 == 0) .20f else -.15f)
            val rad = Math.toRadians(aDeg.toDouble())
            val major = i % (if (micStyleIndex == 2 || micStyleIndex == 7) 4 else 6) == 0
            val len = d * (if (major) 5f else 2f) * (1f + .12f * sin(clock * 3f + i))
            line.shader = null
            line.pathEffect = if (micStyleIndex == 7 || micStyleIndex == 2) DashPathEffect(floatArrayOf(d * 1.5f, d * 2.8f), angA) else null
            line.color = a(if (i % 3 == 0) p.c1 else if (i % 3 == 1) p.c2 else p.c3, ((if (major) 205f else 100f) * ringA * mul).toInt())
            line.strokeWidth = d * (if (micStyleIndex == 12) 1.8f else .8f)
            c.drawLine(cx + cos(rad).toFloat() * tickInner, cy + sin(rad).toFloat() * tickInner,
                cx + cos(rad).toFloat() * (tickInner + len), cy + sin(rad).toFloat() * (tickInner + len), line)
            line.pathEffect = null
        }
        if (micStyleIndex == 7) {
            fill.shader = null
            for (i in 0 until 44) {
                val angleRad = Math.toRadians((i * 137.5f + angPart).toDouble())
                val rad = rr * (.18f + (i % 23) / 30f)
                fill.color = a(if (i % 3 == 0) p.c2 else Color.WHITE, (90f + (i % 5) * 25f).toInt())
                c.drawCircle(cx + cos(angleRad).toFloat() * rad, cy + sin(angleRad).toFloat() * rad, d * .75f, fill)
            }
        }

        // 3) processing: three breathing energy segments
        if (wP > 0.01f) {
            line.strokeWidth = d * 2.6f
            oval.set(cx - rr * 0.80f, cy - rr * 0.80f, cx + rr * 0.80f, cy + rr * 0.80f)
            for (i in 0 until 3) {
                line.color = a(if (i == 0) p.c1 else if (i == 1) p.c2 else p.c3, (255f * wP * mul).toInt())
                val start = angP + i * 120f + 28f * sin(t * 1.7f)
                val sweep = 55f + 35f * sin(t * 2.4f + i * 2.1f)
                c.drawArc(oval, start, sweep, false, line)
            }
        }

        // 4) orbiting energy particles with short light trails
        val pa = wsum(tPart) * mul
        if (pa > 0.02f) {
            for (i in 0 until PARTS) {
                val ang = pBase[i] + angPart * pDir[i]
                val rad = rr * pRad[i] + d * 0.8f * sin(t * 1.3f + i)
                val col = if (i % 3 == 0) p.c1 else if (i % 3 == 1) p.c2 else p.c3
                val sz = d * pSize[i]
                val rad2 = rad * 1f
                oval.set(cx - rad2, cy - rad2, cx + rad2, cy + rad2)
                line.strokeWidth = sz * 1.1f
                line.color = a(col, (90f * pa).toInt())
                val trail = 16f * (if (pDir[i] > 0) -1f else 1f)
                c.drawArc(oval, ang, trail, false, line)
                val rad3 = Math.toRadians(ang.toDouble())
                fill.shader = null
                fill.color = a(col, (255f * pa).toInt())
                c.drawCircle(cx + rad * cos(rad3).toFloat(), cy + rad * sin(rad3).toFloat(), sz, fill)
            }
        }

        // 5) ripples that follow the real mic / speech level
        val rs = (micS * w[2] + spS * w[4]) * 0.8f
        if (rs > 0.02f) {
            line.strokeWidth = d * 1.4f
            for (i in 0 until 2) {
                val ph = (ripple + i * 0.5f) % 1f
                line.color = a(p.c1, (200f * rs * (1f - ph).pow(1.5f) * mul).toInt())
                c.drawCircle(cx, cy, coreR + (rr * 0.72f - coreR) * ph, line)
            }
        }

        // 6) radial visualizer bars (listening = mic, speaking = Ultron's voice)
        val barA = (w[2] + 0.55f * w[4]) * mul
        if (barA > 0.02f) {
            line.strokeWidth = d * 1.7f
            val inner = rr * 0.60f
            for (i in 0 until BARS) {
                val shape = 0.35f + 0.65f * kotlin.math.abs(sin(i * 0.9f + t * 7f) * cos(i * 0.37f - t * 5f))
                val len = rr * (0.025f + 0.105f * (0.06f + lvl * shape).coerceIn(0f, 1f))
                line.color = a(p.bars[i], (235f * barA).toInt())
                c.drawLine(
                    cx + bCos[i] * inner, cy + bSin[i] * inner,
                    cx + bCos[i] * (inner + len), cy + bSin[i] * (inner + len), line
                )
            }
        }

        // 7) glass core
        val sc = 1f + 0.06f * lvl + 0.015f * sin(t * 2f)
        c.save()
        c.scale(sc, sc, cx, cy)
        fill.shader = p.core
        fill.alpha = (255f * wsum(tCore) * mul).toInt()
        c.drawCircle(cx, cy, coreR, fill)

        val shim = (0.18f + 0.82f * wP) * mul
        fill.shader = p.shimmer
        fill.alpha = (255f * shim).toInt()
        c.save(); c.rotate(angShim, cx, cy)
        c.drawCircle(cx, cy, coreR * 0.97f, fill)
        c.restore()

        // 8) speaking: fluid voice waves inside the core
        val wS = w[4]
        if (wS > 0.01f) {
            c.save()
            c.clipPath(clip)
            val amp = coreR * (0.10f + 0.55f * spS)
            line.shader = null
            for (k in 0 until 3) {
                wave.reset()
                val steps = 24
                for (s in 0..steps) {
                    val u = s / steps.toFloat() * 2f - 1f
                    val env = (1f - u * u).pow(1.2f)
                    val x = cx + u * coreR
                    val y = cy + amp * env * sin(u * (2.4f + k * 0.9f) * PI.toFloat() + wavePh * (1f + k * 0.35f) + k * 1.7f)
                    if (s == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                }
                line.strokeWidth = d * (if (k == 0) 2.0f else 1.3f)
                line.color = a(if (k == 0) Color.WHITE else if (k == 1) p.c1 else p.c3, (235f * wS * mul * (if (k == 0) 1f else 0.8f)).toInt())
                c.drawPath(wave, line)
            }
            c.restore()
        }

        // glass highlight + rim
        fill.shader = p.gloss
        fill.alpha = (255f * mul).toInt()
        oval.set(cx - coreR * 0.78f, cy - coreR * 0.92f, cx + coreR * 0.78f, cy - coreR * 0.05f)
        c.drawOval(oval, fill)
        line.shader = p.rim
        line.strokeWidth = d * 1.3f
        line.alpha = (255f * mul).toInt()
        c.drawCircle(cx, cy, coreR, line)
        line.shader = null
        fill.shader = null
        c.restore()
    }

    private fun drawGlyph(c: Canvas) {
        val ga = (1f - w[4]) * (if (w[0] > 0.5f) 0.85f else 1f)
        if (ga <= 0.02f) return
        glyph.alpha = (255f * ga).toInt()
        val running = mode == Mode.LISTENING || mode == Mode.PROCESSING
        Icons.draw(c, if (running) Icons.STOP else Icons.MIC, cx, cy, rr * CORE * 1.05f, glyph)
    }

    private companion object {
        const val BARS = 48
        const val PARTS = 9
        const val CORE = 0.54f
        const val ERROR_MS = 3500L
    }
}
