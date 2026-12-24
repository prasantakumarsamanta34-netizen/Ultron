package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Frosted-glass card: translucent gradient fill, top reflection, neon gradient border, optional soft halo. */
class GlassDrawable(private val density: Float, private val radiusDp: Float) : Drawable() {
    var level = 1f
    var glow = 0f
    private var theme: UltronTheme = UltronThemes.Aurora
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerRect = RectF()
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG)

    fun applyTheme(t: UltronTheme) {
        theme = t
        rebuild()
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuild()
    }

    private fun a(c: Int, alpha: Int) = Color.argb(alpha.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    private fun rebuild() {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val l = theme.light
        fun m(dark: Float, lite: Float) = dark + (lite - dark) * l
        // Dark mode: deep navy glass (like the reference), light mode: white glass. Blended during theme transitions.
        fun mixC(x: Int, y: Int): Int = Color.argb(
            m(Color.alpha(x).toFloat(), Color.alpha(y).toFloat()).toInt().coerceIn(0, 255),
            m(Color.red(x).toFloat(), Color.red(y).toFloat()).toInt().coerceIn(0, 255),
            m(Color.green(x).toFloat(), Color.green(y).toFloat()).toInt().coerceIn(0, 255),
            m(Color.blue(x).toFloat(), Color.blue(y).toFloat()).toInt().coerceIn(0, 255)
        )
        val darkTop = a(theme.surface2, min(150f * level, 200f).toInt())
        val darkBot = a(theme.surface, min(175f * level, 215f).toInt())
        fill.shader = LinearGradient(
            0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
            mixC(darkTop, Color.argb(235, 255, 255, 255)), mixC(darkBot, Color.argb(180, 255, 255, 255)), Shader.TileMode.CLAMP
        )
        border.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            intArrayOf(a(theme.accent, m(235f, 170f).toInt()), a(theme.accent2, m(140f, 60f).toInt()), a(theme.accent3, m(225f, 140f).toInt())),
            null, Shader.TileMode.CLAMP
        )
        sheen.shader = LinearGradient(
            0f, b.top.toFloat(), 0f, b.top + b.height() * 0.55f,
            Color.argb(m(20f, 140f).toInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        halo.color = a(theme.accent2, 255)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val inset = if (glow > 0f) density * 3.5f else density * 0.75f
        rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        val r = min(radiusDp * density, min(rect.width(), rect.height()) / 2f)
        if (glow > 0f) {
            halo.strokeWidth = density * 6f
            halo.alpha = (28 * glow).toInt()
            c.drawRoundRect(rect, r, r, halo)
            halo.strokeWidth = density * 3f
            halo.alpha = (60 * glow).toInt()
            c.drawRoundRect(rect, r, r, halo)
        }
        c.drawRoundRect(rect, r, r, fill)
        c.drawRoundRect(rect, r, r, sheen)
        // soft accent light bleeding in from the top-left corner (depth)
        val cr = max(rect.width(), rect.height()) * 0.85f
        corner.shader = RadialGradient(rect.left, rect.top, cr,
            a(theme.accent2, (34 * (1f - theme.light * 0.6f)).toInt()), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, r, r, corner)
        border.strokeWidth = density * 1.1f
        c.drawRoundRect(rect, r, r, border)
        // inner hairline highlight = the "frosted edge" that makes glass look premium
        val ins = density * 1.6f
        innerRect.set(rect.left + ins, rect.top + ins, rect.right - ins, rect.bottom - ins)
        inner.strokeWidth = density * 0.8f
        inner.color = Color.argb((22 + 90 * theme.light).toInt().coerceIn(0, 255), 255, 255, 255)
        val ir = max(r - ins, 0f)
        c.drawRoundRect(innerRect, ir, ir, inner)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Tiny vector icon set drawn with Canvas paths (24x24 grid) so no drawable resources are needed. */
object Icons {
    const val HOME = 0
    const val CHAT = 1
    const val MIC = 2
    const val STOP = 3
    const val THEMES = 4
    const val SETTINGS = 5
    const val BACK = 6
    const val KEY = 7
    const val SEND = 8
    const val CHECK = 9
    const val ACCESS = 10
    const val WAVE = 11
    const val HEART = 12
    const val SPARK = 13
    const val MUSIC = 14
    const val BOOK = 15
    const val PEN = 16
    const val CLOUD = 17
    const val CAL = 18
    const val CHEVRON = 19
    const val CAMERA = 20
    const val FLIP = 21
    const val PROFILE = 22
    const val CHAT_WORKSPACE = 23
    const val PIN = 24

    private val path = Path()
    private val rect = RectF()

    fun draw(c: Canvas, type: Int, cx: Float, cy: Float, size: Float, p: Paint) {
        c.save()
        c.translate(cx - size / 2f, cy - size / 2f)
        val s = size / 24f
        c.scale(s, s)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.9f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        path.reset()
        when (type) {
            PIN -> {
                // Map pin: teardrop outline + centre dot
                path.moveTo(12f, 21.5f)
                path.cubicTo(5f, 14.5f, 4.5f, 11f, 4.5f, 9.5f)
                path.cubicTo(4.5f, 5.4f, 7.8f, 2.5f, 12f, 2.5f)
                path.cubicTo(16.2f, 2.5f, 19.5f, 5.4f, 19.5f, 9.5f)
                path.cubicTo(19.5f, 11f, 19f, 14.5f, 12f, 21.5f)
                c.drawPath(path, p)
                c.drawCircle(12f, 9.5f, 2.8f, p)
            }
            PROFILE -> {
                c.drawCircle(12f, 8f, 4f, p)
                path.moveTo(4f, 21f)
                path.cubicTo(4f, 15f, 20f, 15f, 20f, 21f)
                c.drawPath(path, p)
            }
            HOME -> {
                path.moveTo(3f, 11f); path.lineTo(12f, 3f); path.lineTo(21f, 11f)
                c.drawPath(path, p)
                path.reset()
                path.moveTo(5f, 9.5f); path.lineTo(5f, 20f); path.lineTo(19f, 20f); path.lineTo(19f, 9.5f)
                c.drawPath(path, p)
                c.drawLine(10f, 20f, 10f, 14f, p); c.drawLine(14f, 20f, 14f, 14f, p); c.drawLine(10f, 14f, 14f, 14f, p)
            }
            CHAT -> {
                rect.set(3f, 4f, 21f, 17f); c.drawRoundRect(rect, 5f, 5f, p)
                path.moveTo(8f, 17f); path.lineTo(8f, 21f); path.lineTo(12.5f, 17f)
                c.drawPath(path, p)
            }
            CHAT_WORKSPACE -> {
                // Chat bubble plus compact code/tool marks: represents Chat, Coding and Tools.
                rect.set(2.5f, 3f, 18f, 16.5f); c.drawRoundRect(rect, 4f, 4f, p)
                path.moveTo(6f, 16.5f); path.lineTo(6f, 20f); path.lineTo(10f, 16.5f); c.drawPath(path, p)
                path.moveTo(7f, 8f); path.lineTo(5.5f, 10f); path.lineTo(7f, 12f)
                path.moveTo(11f, 8f); path.lineTo(12.5f, 10f); path.lineTo(11f, 12f); c.drawPath(path, p)
                rect.set(15f, 13f, 22f, 20f); c.drawRoundRect(rect, 1.5f, 1.5f, p)
                c.drawLine(17f, 15.5f, 20f, 15.5f, p); c.drawLine(17f, 17.5f, 20f, 17.5f, p)
            }
            MIC -> {
                rect.set(9f, 2.5f, 15f, 13.5f); c.drawRoundRect(rect, 3f, 3f, p)
                rect.set(5f, 7f, 19f, 18f); c.drawArc(rect, 0f, 180f, false, p)
                c.drawLine(12f, 18f, 12f, 22f, p); c.drawLine(8.5f, 22f, 15.5f, 22f, p)
            }
            STOP -> {
                p.style = Paint.Style.FILL
                rect.set(6f, 6f, 18f, 18f); c.drawRoundRect(rect, 3f, 3f, p)
            }
            THEMES -> {
                c.drawCircle(12f, 12f, 9f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(8f, 10f, 1.4f, p); c.drawCircle(12f, 7.5f, 1.4f, p)
                c.drawCircle(16f, 10f, 1.4f, p); c.drawCircle(14.5f, 15f, 1.8f, p)
            }
            SETTINGS -> {
                c.drawLine(3f, 6f, 21f, 6f, p); c.drawLine(3f, 12f, 21f, 12f, p); c.drawLine(3f, 18f, 21f, 18f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(8f, 6f, 2.6f, p); c.drawCircle(16f, 12f, 2.6f, p); c.drawCircle(10f, 18f, 2.6f, p)
            }
            BACK -> {
                path.moveTo(15f, 5f); path.lineTo(8f, 12f); path.lineTo(15f, 19f)
                c.drawPath(path, p)
            }
            KEY -> {
                c.drawCircle(8f, 15f, 4.2f, p)
                c.drawLine(11f, 12f, 20f, 3f, p); c.drawLine(17f, 6f, 19.5f, 8.5f, p); c.drawLine(14.5f, 8.5f, 16.5f, 10.5f, p)
            }
            SEND -> {
                path.moveTo(3f, 11f); path.lineTo(21f, 3f); path.lineTo(14f, 21f); path.lineTo(11f, 13f); path.close()
                c.drawPath(path, p)
                c.drawLine(11f, 13f, 21f, 3f, p)
            }
            CHECK -> {
                path.moveTo(4.5f, 12.5f); path.lineTo(10f, 18f); path.lineTo(20f, 6.5f)
                c.drawPath(path, p)
            }
            ACCESS -> {
                c.drawCircle(12f, 4.5f, 2f, p)
                c.drawLine(5f, 9f, 19f, 9f, p); c.drawLine(12f, 9f, 12f, 15f, p)
                c.drawLine(12f, 15f, 8.5f, 21f, p); c.drawLine(12f, 15f, 15.5f, 21f, p)
            }
            WAVE -> {
                c.drawLine(4f, 10f, 4f, 14f, p); c.drawLine(8f, 6f, 8f, 18f, p); c.drawLine(12f, 3f, 12f, 21f, p)
                c.drawLine(16f, 7f, 16f, 17f, p); c.drawLine(20f, 10f, 20f, 14f, p)
            }
            HEART -> {
                path.moveTo(12f, 20.5f)
                path.cubicTo(4f, 14f, 2.5f, 9f, 6.5f, 6.2f)
                path.cubicTo(9f, 4.5f, 11.3f, 5.8f, 12f, 7.6f)
                path.cubicTo(12.7f, 5.8f, 15f, 4.5f, 17.5f, 6.2f)
                path.cubicTo(21.5f, 9f, 20f, 14f, 12f, 20.5f)
                path.close()
                c.drawPath(path, p)
            }
            SPARK -> {
                path.moveTo(12f, 3f); path.lineTo(14f, 10f); path.lineTo(21f, 12f); path.lineTo(14f, 14f)
                path.lineTo(12f, 21f); path.lineTo(10f, 14f); path.lineTo(3f, 12f); path.lineTo(10f, 10f); path.close()
                c.drawPath(path, p)
            }
            MUSIC -> {
                c.drawLine(9f, 18f, 9f, 5f, p); c.drawLine(9f, 5f, 19f, 3f, p); c.drawLine(19f, 3f, 19f, 16f, p)
                c.drawCircle(6.5f, 18f, 2.5f, p); c.drawCircle(16.5f, 16f, 2.5f, p)
            }
            BOOK -> {
                rect.set(4f, 4f, 20f, 20f); c.drawRoundRect(rect, 2.5f, 2.5f, p)
                c.drawLine(8f, 9f, 16f, 9f, p); c.drawLine(8f, 13f, 13f, 13f, p)
            }
            PEN -> {
                path.moveTo(4f, 20f); path.lineTo(5f, 15f); path.lineTo(16f, 4f); path.lineTo(20f, 8f); path.lineTo(9f, 19f); path.close()
                c.drawPath(path, p)
                c.drawLine(14f, 6f, 18f, 10f, p)
            }
            CLOUD -> {
                path.moveTo(7f, 18f)
                path.cubicTo(3f, 18f, 3f, 12f, 7.5f, 12f)
                path.cubicTo(8f, 7f, 16f, 7f, 16.8f, 12f)
                path.cubicTo(21f, 12f, 21f, 18f, 17f, 18f)
                path.close()
                c.drawPath(path, p)
            }
            CAL -> {
                rect.set(3.5f, 5f, 20.5f, 20f); c.drawRoundRect(rect, 3f, 3f, p)
                c.drawLine(3.5f, 10f, 20.5f, 10f, p); c.drawLine(8f, 3f, 8f, 7f, p); c.drawLine(16f, 3f, 16f, 7f, p)
            }
            CHEVRON -> {
                path.moveTo(9f, 5f); path.lineTo(16f, 12f); path.lineTo(9f, 19f)
                c.drawPath(path, p)
            }
            CAMERA -> {
                rect.set(2.5f, 7f, 21.5f, 20f); c.drawRoundRect(rect, 3.5f, 3.5f, p)
                path.moveTo(8f, 7f); path.lineTo(9.5f, 4f); path.lineTo(14.5f, 4f); path.lineTo(16f, 7f)
                c.drawPath(path, p)
                c.drawCircle(12f, 13.5f, 3.8f, p)
            }
            FLIP -> {
                rect.set(4f, 4f, 20f, 20f); c.drawArc(rect, 200f, 120f, false, p)
                c.drawArc(rect, 20f, 120f, false, p)
                path.moveTo(16.5f, 2.5f); path.lineTo(18.8f, 5.2f); path.lineTo(15.5f, 6.4f)
                c.drawPath(path, p)
                path.reset()
                path.moveTo(7.5f, 21.5f); path.lineTo(5.2f, 18.8f); path.lineTo(8.5f, 17.6f)
                c.drawPath(path, p)
            }
        }
        c.restore()
    }
}

class IconView(context: Context, icon: Int, color: Int = Color.WHITE) : View(context) {
    var icon: Int = icon
        set(v) { field = v; invalidate() }
    var color: Int = color
        set(v) { field = v; invalidate() }
    var fraction = 0.9f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        p.color = color
        Icons.draw(c, icon, width / 2f, height / 2f, min(width, height) * fraction, p)
    }
}

/** Static mini orb for theme preview cards. */
class MiniOrbView(context: Context, private val t: UltronTheme) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * 0.27f
        c.save()
        c.translate(cx, cy)
        c.scale(r * 2.4f, r * 2.4f)
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(Color.argb(190, Color.red(t.accent2), Color.green(t.accent2), Color.blue(t.accent2)), Color.argb(70, Color.red(t.accent), Color.green(t.accent), Color.blue(t.accent)), Color.TRANSPARENT),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(0f, 0f, 1f, p)
        c.restore()
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = d * 2f
        p.color = t.accent
        c.drawCircle(cx, cy, r * 1.25f, p)
        p.color = t.accent3
        p.alpha = 150
        c.drawCircle(cx, cy, r * 1.5f, p)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, t.accent2, t.accent, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        p.shader = null
    }
}
