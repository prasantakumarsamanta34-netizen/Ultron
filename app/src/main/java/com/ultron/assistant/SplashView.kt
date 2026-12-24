package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import java.util.Random
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Premium "Ultron Assistant" splash (pure Canvas, ~3 seconds).
 * Only the words "Ultron" and "Assistant" appear - no version text.
 * Timeline is driven by SystemClock so it is always DURATION_MS, even if animator scale is off.
 */
class SplashView(context: Context) : View(context) {

    companion object {
        const val DURATION_MS = 3000L

        /** [centreY, portalRadius, avatarWidth] for a screen of w x h pixels - the activity places the girl with the same numbers. */
        fun metrics(w: Float, h: Float): FloatArray {
            val aw = w * .94f
            return floatArrayOf(h * .355f, w * .33f, aw)
        }
    }

    /** Called once (UI thread) after the timeline has finished. */
    var onFinished: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val cCyan = 0xFF22E5FF.toInt()
    private val cBlue = 0xFF3D7BFF.toInt()
    private val cPurple = 0xFF9B5CFF.toInt()
    private val cPink = 0xFFFF4FD8.toInt()

    private var startMs = 0L
    private var finishPosted = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()

    private var bgShader: Shader? = null
    private var sweep: SweepGradient? = null

    // particles (converge into the emblem)
    private val n = 46
    private val pa = FloatArray(n)   // start angle
    private val pd = FloatArray(n)   // start distance factor
    private val ps = FloatArray(n)   // size
    private val pt = FloatArray(n)   // delay
    private val pc = IntArray(n)

    private fun a(c: Int, f: Float) =
        Color.argb((255f * f).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    private fun c01(x: Float) = x.coerceIn(0f, 1f)
    private fun easeOut(x: Float): Float { val t = 1f - c01(x); return 1f - t * t * t }
    private fun easeInOut(x: Float): Float { val v = c01(x); return v * v * (3f - 2f * v) }
    private fun rev(t: Float, start: Float, dur: Float) = easeOut((t - start) / dur)

    init {
        val r = Random(11)
        val cols = intArrayOf(cCyan, cBlue, cPurple, cPink)
        for (i in 0 until n) {
            pa[i] = r.nextFloat() * 6.2832f
            pd[i] = .9f + r.nextFloat() * 1.1f
            ps[i] = 1f + r.nextFloat() * 2.2f
            pt[i] = r.nextFloat() * .35f
            pc[i] = cols[r.nextInt(4)]
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        bgShader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(0xFF050B2B.toInt(), 0xFF030720.toInt(), 0xFF01030F.toInt()),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        sweep = SweepGradient(0f, 0f, intArrayOf(cCyan, cBlue, cPurple, cPink, cPurple, cBlue, cCyan), null)
    }

    override fun onDraw(c: Canvas) {
        if (startMs == 0L) startMs = SystemClock.uptimeMillis()
        val el = SystemClock.uptimeMillis() - startMs
        val t = el / 1500f // timeline is designed for 2.0 units; 3s total
        val w = width.toFloat(); val h = height.toFloat()

        p.shader = bgShader; p.alpha = 255
        c.drawRect(0f, 0f, w, h, p); p.shader = null

        val fadeOut = 1f - easeInOut((t - 1.78f) / .22f) // soft fade in the last 0.22s
        val m = metrics(w, h)
        val cx = w / 2f
        val cy = m[0]
        val pr = m[1]
        val avatarH = m[2] * .948f // avatar art is 810 x 768

        drawAurora(c, w, h, t, fadeOut)
        drawEmblem(c, cx, cy, pr, t, fadeOut)
        drawParticles(c, cx, cy, pr, t, fadeOut)
        drawWordmark(c, cx, cy + avatarH / 2f + w * .13f, w, t, fadeOut)
        drawProgress(c, cx, h * .90f, w, t, fadeOut)

        if (el >= DURATION_MS) {
            if (!finishPosted) { finishPosted = true; post { onFinished?.invoke() } }
        } else postInvalidateOnAnimation()
    }

    private fun drawAurora(c: Canvas, w: Float, h: Float, t: Float, f: Float) {
        val k = rev(t, 0f, .6f) * f
        val ang = t * 1.4f
        val x1 = w * (.5f + .22f * cos(ang)); val y1 = h * (.32f + .05f * sin(ang))
        p.shader = RadialGradient(x1, y1, w * .75f, a(cPurple, .30f * k), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        val x2 = w * (.5f - .25f * cos(ang * .8f)); val y2 = h * (.62f + .05f * cos(ang))
        p.shader = RadialGradient(x2, y2, w * .7f, a(cCyan, .20f * k), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }

    /** Glowing portal disc + rotating rings behind the girl (she is a separate view drawn on top). */
    private fun drawEmblem(c: Canvas, cx: Float, cy: Float, r: Float, t: Float, f: Float) {
        val grow = easeOut(t / .7f)
        val rr = r * (.6f + .4f * grow) * (1f + .02f * sin(t * 7f))
        val al = c01(t / .35f) * f

        p.shader = RadialGradient(cx, cy, rr * 1.9f, a(cBlue, .50f * al), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rr * 1.9f, p)
        p.shader = RadialGradient(cx, cy - rr * .15f, rr,
            intArrayOf(a(0xFF8A6BFF.toInt(), .60f * al), a(0xFF2B1A80.toInt(), .78f * al), a(0xFF0A0F3C.toInt(), .92f * al)),
            floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rr, p)
        p.shader = null

        for (i in 0 until 3) {
            val rad = rr * (1.05f + i * .13f)
            val dir = if (i % 2 == 0) 1f else -1f
            val rot = (t * (140f + i * 60f) * dir) + i * 70f
            val ringAl = rev(t, .12f + i * .1f, .5f) * f
            stroke.strokeWidth = dp(2.4f - i * .5f)
            c.save(); c.translate(cx, cy); c.rotate(rot)
            stroke.shader = sweep
            stroke.alpha = (255 * ringAl).toInt()
            rect.set(-rad, -rad, rad, rad)
            c.drawArc(rect, 0f, 250f - i * 40f, false, stroke)
            stroke.shader = null
            p.color = Color.WHITE; p.alpha = (255 * ringAl).toInt()
            c.drawCircle(rad, 0f, dp(3.4f - i * .6f), p)
            c.restore()
        }
        stroke.shader = null

        val w1 = c01((t - .55f) / .9f)
        if (w1 > 0f && w1 < 1f) {
            stroke.color = cCyan; stroke.strokeWidth = dp(1.6f)
            stroke.alpha = (140 * (1f - w1) * f).toInt()
            c.drawCircle(cx, cy, rr * (1.1f + w1 * .9f), stroke)
        }
    }

    private fun drawParticles(c: Canvas, cx: Float, cy: Float, r: Float, t: Float, f: Float) {
        for (i in 0 until n) {
            val k = c01((t - pt[i]) / .9f)
            if (k <= 0f) continue
            val e = easeInOut(k)
            val ang = pa[i] + (1f - e) * 1.6f
            val dist = r * (pd[i] * (1f - e) + .95f * e)
            val x = cx + cos(ang) * dist; val y = cy + sin(ang) * dist
            val tw = .6f + .4f * sin(t * 9f + i)
            p.color = pc[i]; p.alpha = (230 * tw * f * (if (k > .9f) (1f - (k - .9f) * 6f).coerceAtLeast(0f) else 1f)).toInt()
            c.drawCircle(x, y, dp(ps[i]), p)
        }
    }

    private fun drawWordmark(c: Canvas, cx: Float, y: Float, base: Float, t: Float, f: Float) {
        val k = rev(t, .55f, .6f)
        if (k <= 0f) return
        val size = base * .20f
        text.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        text.textSize = size
        text.letterSpacing = .04f
        val tw = text.measureText("Ultron")
        val x0 = cx - tw / 2f
        val sh = LinearGradient(x0, 0f, x0 + tw, 0f, intArrayOf(cCyan, cBlue, cPurple, cPink),
            floatArrayOf(0f, .4f, .75f, 1f), Shader.TileMode.CLAMP)
        val ty = y + (1f - k) * dp(22f)
        // glow
        text.shader = sh; text.alpha = (90 * k * f).toInt(); text.setShadowLayer(dp(18f), 0f, 0f, a(cBlue, .9f * k * f))
        c.drawText("Ultron", cx, ty, text)
        text.clearShadowLayer()
        text.alpha = (255 * k * f).toInt()
        c.drawText("Ultron", cx, ty, text)
        // shimmer sweep
        val sk = c01((t - .95f) / .7f)
        if (sk > 0f && sk < 1f) {
            val sx = x0 - tw * .3f + sk * tw * 1.6f
            text.shader = LinearGradient(sx - tw * .12f, 0f, sx + tw * .12f, 0f,
                intArrayOf(Color.TRANSPARENT, a(Color.WHITE, .95f * f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            text.alpha = 255
            c.drawText("Ultron", cx, ty, text)
        }
        text.shader = null

        // ASSISTANT: letter-spacing eases in
        val k2 = rev(t, .85f, .6f)
        if (k2 > 0f) {
            text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            text.textSize = base * .05f
            text.letterSpacing = .75f - .45f * k2
            text.color = Color.WHITE
            text.alpha = (215 * k2 * f).toInt()
            c.drawText("ASSISTANT", cx + text.letterSpacing * text.textSize / 2f, ty + base * .105f, text)
            // thin underline
            val lw = dp(120f) * k2
            p.shader = LinearGradient(cx - lw / 2f, 0f, cx + lw / 2f, 0f,
                intArrayOf(Color.TRANSPARENT, cCyan, cPurple, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            p.alpha = (255 * k2 * f).toInt()
            c.drawRect(cx - lw / 2f, ty + base * .105f + dp(14f), cx + lw / 2f, ty + base * .105f + dp(15.5f), p)
            p.shader = null
        }
    }

    private fun drawProgress(c: Canvas, cx: Float, y: Float, w: Float, t: Float, f: Float) {
        val k = rev(t, .9f, .4f)
        if (k <= 0f) return
        val bw = w * .42f
        val prog = easeInOut((t - .9f) / 1.0f)
        p.color = Color.WHITE; p.alpha = (28 * k * f).toInt()
        rect.set(cx - bw / 2f, y, cx + bw / 2f, y + dp(3f))
        c.drawRoundRect(rect, dp(2f), dp(2f), p)
        p.shader = LinearGradient(cx - bw / 2f, 0f, cx + bw / 2f, 0f, intArrayOf(cCyan, cBlue, cPurple, cPink),
            null, Shader.TileMode.CLAMP)
        p.alpha = (255 * k * f).toInt()
        rect.set(cx - bw / 2f, y, cx - bw / 2f + bw * prog, y + dp(3f))
        c.drawRoundRect(rect, dp(2f), dp(2f), p)
        p.shader = null
        // glowing head
        p.color = Color.WHITE; p.alpha = (230 * k * f).toInt()
        c.drawCircle(cx - bw / 2f + bw * prog, y + dp(1.5f), dp(3f), p)
    }
}
