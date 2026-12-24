package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Glittering particle sphere (3D rotating cloud of light dots, dense glowing rim).
 * style 0 = pink -> blue neon sphere, style 1 = deep-blue sphere with cyan-green sparkles.
 * Idle: slow rotation + twinkle. LISTENING / SPEAKING: sphere swells, spins faster, particles shimmer and
 * burst outward with the real mic / speech level.
 */
class ParticleSphereView(context: Context) : View(context) {
    var active = false
    var voiceState: VoiceState = VoiceState.IDLE
    var micLevelSource: (() -> Float)? = null
    var speechLevelSource: (() -> Float)? = null
    var radiusFactor = .36f

    private val d = resources.displayMetrics.density
    private var style = 0
    private var time = 0f
    private var angle = 0f
    private var last = 0L
    private var running = false
    private var level = 0f

    private val n = 900
    private val px = FloatArray(n)
    private val py = FloatArray(n)
    private val pz = FloatArray(n)
    private val seed = FloatArray(n)
    private val size = FloatArray(n)
    private val mixv = FloatArray(n)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val golden = PI.toFloat() * (3f - sqrt(5f))
        for (i in 0 until n) {
            // fibonacci sphere, slightly pushed to the surface so the rim is dense like the references
            val y = 1f - (i / (n - 1f)) * 2f
            val rad = sqrt((1f - y * y).coerceAtLeast(0f))
            val th = golden * i
            val shell = if (i % 5 == 0) .78f + .2f * ((i * 37) % 100) / 100f else 1f
            px[i] = cos(th) * rad * shell
            pz[i] = sin(th) * rad * shell
            py[i] = y * shell
            seed[i] = ((i * 7919) % 1000) / 1000f
            size[i] = (.55f + ((i * 131) % 100) / 100f * 1.25f) * d
            mixv[i] = ((i * 6151) % 1000) / 1000f
        }
    }

    fun setStyle(value: Int) { style = value.coerceIn(0, 1); invalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; last = 0L; invalidate() }
    override fun onDetachedFromWindow() { running = false; super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        running = visibility == VISIBLE
        if (running) { last = 0L; invalidate() }
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val now = System.nanoTime()
        val dt = if (last == 0L) .016f else ((now - last) / 1e9f).coerceIn(0f, .05f)
        last = now
        val target = when (voiceState) {
            VoiceState.LISTENING -> micLevelSource?.invoke() ?: 0f
            VoiceState.SPEAKING -> speechLevelSource?.invoke() ?: 0f
            VoiceState.THINKING -> .2f + .1f * sin(time * 4f)
            else -> 0f
        }.coerceIn(0f, 1f)
        level += (target - level) * (1f - exp(-dt / if (target > level) .045f else .2f))
        time += dt
        angle += dt * (.22f + level * 1.4f + if (voiceState == VoiceState.THINKING) .6f else 0f)

        val cx = width / 2f
        val cy = height / 2f
        val side = min(width, height).toFloat()
        val R = side * radiusFactor * (1f + .015f * sin(time * 1.4f) + level * .08f)
        val boost = if (active) 1f else .8f

        // halo behind the sphere
        val c0 = if (style == 0) Color.argb((70 * boost + level * 90).toInt(), 200, 60, 255) else Color.argb((55 * boost + level * 80).toInt(), 20, 70, 255)
        val c1 = if (style == 0) Color.argb((30 * boost).toInt(), 60, 120, 255) else Color.argb((22 * boost).toInt(), 20, 120, 255)
        glow.shader = RadialGradient(cx, cy, R * 1.55f, intArrayOf(Color.TRANSPARENT, c0, c1, Color.TRANSPARENT),
            floatArrayOf(.55f, .7f, .85f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, R * 1.55f, glow)
        glow.shader = null
        // dark body so particles read as a sphere
        dot.color = Color.argb(120, 4, 4, 18)
        c.drawCircle(cx, cy, R * .99f, dot)

        val ca = cos(angle); val sa = sin(angle)
        val tilt = .32f
        val ct = cos(tilt); val st = sin(tilt)
        val pink = 0xFFFF3DCB.toInt(); val blue = 0xFF39A6FF.toInt(); val cyan = 0xFF7FFFF0.toInt()
        val deep = 0xFF1F55FF.toInt(); val green = 0xFF5CFFC6.toInt()

        for (i in 0 until n) {
            // rotate around Y then tilt around X
            val x1 = px[i] * ca + pz[i] * sa
            val z1 = -px[i] * sa + pz[i] * ca
            val y2 = py[i] * ct - z1 * st
            val z2 = py[i] * st + z1 * ct
            val tw = .55f + .45f * sin(time * (2f + seed[i] * 4f) + seed[i] * 40f)
            val burst = 1f + level * .22f * seed[i] * (if (i % 3 == 0) 1f else .3f)
            val sx = cx + x1 * R * burst
            val sy = cy + y2 * R * burst
            val front = (z2 + 1f) * .5f                     // 0 back .. 1 front
            val edge = 1f - z2 * z2                         // rim brightness (silhouette)
            val col: Int
            val alpha: Int
            if (style == 0) {
                val t = (x1 * -.5f + .5f + (mixv[i] - .5f) * .55f)
                col = if (mixv[i] > .72f) cyan else lerp(blue, pink, t)
                alpha = ((.25f + .55f * front + .55f * edge) * tw * 255f * boost * (1f + level * .5f)).toInt()
            } else {
                col = if (mixv[i] > .66f) lerp(cyan, green, mixv[i]) else lerp(deep, 0xFF3AA0FF.toInt(), edge)
                alpha = ((.18f + .42f * front + .85f * edge) * tw * 255f * boost * (1f + level * .6f)).toInt()
            }
            dot.color = Color.argb(alpha.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))
            c.drawCircle(sx, sy, size[i] * (.7f + .5f * front) * (1f + level * .6f * seed[i]), dot)
        }

        // thin glowing rim
        val rimW = if (style == 0) 2.2f else 1.6f
        dot.style = Paint.Style.STROKE
        dot.strokeWidth = rimW * d
        dot.color = if (style == 0) Color.argb((110 + level * 120).toInt().coerceIn(0, 255), 160, 90, 255)
        else Color.argb((120 + level * 120).toInt().coerceIn(0, 255), 30, 100, 255)
        c.drawCircle(cx, cy, R * (1f + level * .02f), dot)
        dot.style = Paint.Style.FILL

        if (running) postInvalidateOnAnimation()
    }
}
