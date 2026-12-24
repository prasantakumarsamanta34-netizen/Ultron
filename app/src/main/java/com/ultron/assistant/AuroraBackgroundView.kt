package com.ultron.assistant

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/** Full-screen animated backdrop: gradient + 3 drifting neon blobs + slow rising particles (~30fps). */
class AuroraBackgroundView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private var theme: UltronTheme = UltronThemes.Aurora
    private var customImage: Bitmap? = null
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val imageShade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(72, 0, 0, 0) }
    private val bg = Paint()
    private val blobs = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val galaxyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var blobR = 1f
    private var t = 0f
    private var last = 0L
    private var running = false
    private var galaxyMode = false

    /** Galaxy preset replaces colored atmospheric blobs with a deep-space starfield. */
    fun setGalaxyMode(enabled: Boolean) { galaxyMode = enabled; invalidate() }

    private val n = 26
    private val px = FloatArray(n) { Random.nextFloat() }
    private val py = FloatArray(n) { Random.nextFloat() }
    private val sp = FloatArray(n) { 0.012f + Random.nextFloat() * 0.03f }
    private val sz = FloatArray(n) { d * (0.8f + Random.nextFloat() * 1.8f) }

    fun setTheme(th: UltronTheme) {
        theme = th
        rebuild()
        invalidate()
    }

    /** Optional user-selected image background; the UI remains readable via a soft shade layer. */
    fun setCustomImage(uri: Uri?) {
        val decoded = if (uri == null) null else try {
            // Down-sample: a full-resolution gallery photo can be tens of MB and crash with OutOfMemoryError.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > 2560) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) { null }
        customImage?.takeIf { it !== decoded && !it.isRecycled }?.recycle()
        customImage = decoded
        imageShade.color = if (theme.isLight) Color.argb(38, 255, 255, 255) else Color.argb(86, 0, 0, 0)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        rebuild()
    }

    private fun rebuild() {
        if (width <= 0 || height <= 0) return
        bg.shader = LinearGradient(0f, 0f, width * 0.6f, height.toFloat(), theme.bgTop, theme.bgBottom, Shader.TileMode.CLAMP)
        blobR = max(width, height) * 0.55f
        val l = theme.light
        val cols = intArrayOf(theme.accent2, theme.accent, theme.accent3)
        val alphas = intArrayOf(
            (46 + (60 - 46) * l).toInt(), (34 + (46 - 34) * l).toInt(), (28 + (40 - 28) * l).toInt()
        )
        for (i in 0 until 3) {
            val c = cols[i]
            blobs[i].shader = RadialGradient(
                0f, 0f, blobR,
                Color.argb(alphas[i], Color.red(c), Color.green(c), Color.blue(c)), Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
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

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.033f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
        last = now
        t += dt * 0.12f
        val w = width.toFloat()
        val h = height.toFloat()
        val custom = customImage
        if (custom != null && !custom.isRecycled && w > 0f && h > 0f) {
            val scale = max(w / custom.width.toFloat(), h / custom.height.toFloat())
            val dw = custom.width * scale
            val dh = custom.height * scale
            val dst = RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
            c.drawBitmap(custom, null, dst, imagePaint)
            imageShade.color = if (theme.isLight) Color.argb(38, 255, 255, 255) else Color.argb(86, 0, 0, 0)
            c.drawRect(0f, 0f, w, h, imageShade)
        } else {
            c.drawRect(0f, 0f, w, h, bg)
        }

        if (galaxyMode && custom == null) {
            // No colored glow blobs in Galaxy mode: only a dark space field, stars and distant galaxies.
            for (i in 0 until 5) {
                val gx = w * (0.16f + i * 0.17f) + sin(t * 0.4f + i) * w * 0.018f
                val gy = h * (0.18f + (i % 3) * 0.29f)
                val gr = minOf(w, h) * (0.025f + (i % 2) * 0.018f)
                galaxyPaint.shader = RadialGradient(gx, gy, gr,
                    intArrayOf(Color.argb(34, 55, 95, 255), Color.argb(16, 100, 45, 190), Color.TRANSPARENT),
                    floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(gx, gy, gr, galaxyPaint)
            }
            galaxyPaint.shader = null
            for (i in 0 until 180) {
                val x = (px[i % n] * w + (i * 37 % 101) * w / 101f) % w
                val y = (py[i % n] * h + (i * 53 % 97) * h / 97f + t * (2f + i % 5)) % h
                val tw = .35f + .65f * (0.5f + 0.5f * sin(t * (1.1f + i % 4) + i))
                val col = when (i % 5) { 0 -> Color.rgb(110, 170, 255); 1 -> Color.rgb(150, 115, 255); 2 -> Color.rgb(225, 225, 255); else -> Color.rgb(75, 220, 235) }
                dot.color = Color.argb((55 + 175 * tw).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                c.drawCircle(x, y, d * (if (i % 17 == 0) 1.4f else .55f + (i % 3) * .22f), dot)
            }
        } else {
            drawBlob(c, 0, w * (0.20f + 0.15f * sin(t * 1.0f)), h * (0.18f + 0.08f * cos(t * 1.3f)))
            drawBlob(c, 1, w * (0.85f + 0.10f * sin(t * 0.8f + 2f)), h * (0.50f + 0.10f * sin(t * 0.9f)))
            drawBlob(c, 2, w * (0.30f + 0.20f * cos(t * 0.7f)), h * (0.92f + 0.05f * sin(t)))
            val pc = if (theme.isLight) theme.accent2 else Color.WHITE
            for (i in 0 until n) {
                val x = (px[i] + sin(t * 3f * sp[i] * 20f + i) * 0.02f) * w
                val y = (1f - ((py[i] + t * sp[i] * 4f) % 1f)) * h
                val tw = 0.5f + 0.5f * sin(t * 18f + i * 1.7f)
                dot.color = Color.argb((26 + 70 * tw).toInt(), Color.red(pc), Color.green(pc), Color.blue(pc))
                c.drawCircle(x, y, sz[i], dot)
            }
        }
        if (running) postInvalidateDelayed(33)
    }

    private fun drawBlob(c: Canvas, i: Int, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        c.drawCircle(0f, 0f, blobR, blobs[i])
        c.restore()
    }
}
