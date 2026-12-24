package com.ultron.assistant

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.content.SharedPreferences
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.cos
import kotlin.math.sin

/**
 * Visual layer for an already-manually-started Ultron session.
 * It never listens to the microphone and never opens Ultron.
 * - RGB screen-edge light: stays on over every app for as long as Ultron is on (service started),
 *   and is removed only when Ultron is turned off (ACTION_STOP / service destroyed).
 * - Center orb: ONE fixed 3-second cycle. The timer is started once and never reset by repeated
 *   show requests; a new orb cycle starts only after an explicit hide (user left Home / locked).
 */
class UltronOverlayService : Service() {
    companion object {
        const val ACTION_START = "com.ultron.assistant.OVERLAY_START"
        const val ACTION_STOP = "com.ultron.assistant.OVERLAY_STOP"
        const val ACTION_SHOW_ORB = "com.ultron.assistant.OVERLAY_SHOW_ORB"
        const val ACTION_HIDE_ORB = "com.ultron.assistant.OVERLAY_HIDE_ORB"
        private const val OVERLAY_MS = 3000L

        @Volatile private var instance: UltronOverlayService? = null

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            try {
                context.startService(Intent(context, UltronOverlayService::class.java).setAction(ACTION_START))
            } catch (_: Exception) { }
        }
        fun stop(context: Context) {
            try { context.stopService(Intent(context, UltronOverlayService::class.java).setAction(ACTION_STOP)) } catch (_: Exception) { }
        }
        fun showOrb(context: Context) = command(context, ACTION_SHOW_ORB)
        fun hideOrb(context: Context) = command(context, ACTION_HIDE_ORB)
        private fun command(context: Context, action: String) {
            val svc = instance
            if (svc != null) {
                svc.handler.post {
                    if (action == ACTION_SHOW_ORB) svc.showCycle() else svc.hideNow()
                }
                return
            }
            try { context.startService(Intent(context, UltronOverlayService::class.java).setAction(action)) } catch (_: Exception) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: OverlayView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun sessionOn() = getSharedPreferences("ultron_session", MODE_PRIVATE).getBoolean("active", false)

    // Strong reference (SharedPreferences holds listeners weakly). Ultron OFF => glow + service gone.
    private val sessionListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "active" && !sessionOn()) {
            handler.post {
                handler.removeCallbacks(endRunnable)
                cycleActive = false
                consumed = false
                remove()
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        getSharedPreferences("ultron_session", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(sessionListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { remove(); stopSelf(); return START_NOT_STICKY }
            ACTION_SHOW_ORB -> showCycle()
            ACTION_HIDE_ORB -> hideNow()
            else -> {
                // System restart with no intent while Ultron is off: don't leave a ghost glow.
                val on = getSharedPreferences("ultron_session", MODE_PRIVATE).getBoolean("active", false)
                if (intent == null && !on) { stopSelf(); return START_NOT_STICKY }
                ensure()
            }
        }
        // Never auto-restart after the system/user kills us: a restart would bring the glow back as a ghost.
        return START_NOT_STICKY
    }

    /** App swiped away from Recents: Ultron session is over -> clear the flag and remove the glow right now. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            getSharedPreferences("ultron_session", MODE_PRIVATE).edit().putBoolean("active", false).commit()
        } catch (_: Exception) { }
        handler.removeCallbacks(endRunnable)
        cycleActive = false
        consumed = false
        remove()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private var cycleActive = false
    private var consumed = false
    private val endRunnable = Runnable { consumed = true; finishCycle() }

    /** Starts the 3s orb cycle once. Heartbeat/polling calls while active or already consumed are ignored. */
    private fun showCycle() {
        if (cycleActive || consumed) return
        ensure()
        val v = view ?: return
        cycleActive = true
        v.begin()
        handler.postDelayed(endRunnable, OVERLAY_MS)
    }

    /** Explicit hide: ends the orb cycle now and re-arms the next appearance (edge light stays on). */
    private fun hideNow() {
        consumed = false
        finishCycle()
    }

    private fun finishCycle() {
        handler.removeCallbacks(endRunnable)
        cycleActive = false
        view?.endOrb()
    }

    private fun screenSize(): IntArray {
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = wm!!.currentWindowMetrics.bounds
            intArrayOf(b.width(), b.height())
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm!!.defaultDisplay.getRealMetrics(m)
            intArrayOf(m.widthPixels, m.heightPixels)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val v = view ?: return
        try {
            val lp = v.layoutParams as WindowManager.LayoutParams
            val sz = screenSize()
            lp.width = sz[0]; lp.height = sz[1]
            wm?.updateViewLayout(v, lp)
        } catch (_: Exception) { }
    }

    private fun ensure() {
        if (view != null || !Settings.canDrawOverlays(this) || !sessionOn()) return
        try {
            val v = OverlayView(this)
            val type = if (android.os.Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE
            // Explicit REAL screen size (incl. status + navigation bar areas) so the glow reaches
            // the true bottom corners instead of stopping above the navigation bar.
            val sz = screenSize()
            val lp = WindowManager.LayoutParams(
                sz[0],
                sz[1],
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0; y = 0
                if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
                // Android 12+ drops touches to the app underneath a full-screen overlay whose window alpha is above
                // the max obscuring opacity (0.8), even with FLAG_NOT_TOUCHABLE. Stay below it so Home stays usable.
                if (android.os.Build.VERSION.SDK_INT >= 31) alpha = 0.79f
                // Draw into the display cutout area too, so the glow touches the true screen edges.
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (android.os.Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            view = v
            wm?.addView(v, lp)
        } catch (_: Exception) { view = null }
    }

    private fun remove() {
        val v = view ?: return
        v.hide()
        try { wm?.removeViewImmediate(v) } catch (_: Exception) {
            try { wm?.removeView(v) } catch (_: Exception) { }
        }
        view = null
    }

    override fun onDestroy() {
        getSharedPreferences("ultron_session", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(sessionListener)
        handler.removeCallbacks(endRunnable)
        cycleActive = false
        remove()
        instance = null
        super.onDestroy()
    }

    private class OverlayView(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private var time = 0f
        private var last = System.nanoTime()
        private var frame = 0
        private var alive = true
        private val createdMs = android.os.SystemClock.uptimeMillis()
        private var orbActive = false
        private var startMs = 0L
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val edgeRect = RectF()
        private val edgeMatrix = android.graphics.Matrix()
        private var edgeShader: Shader? = null
        private var cometShader: Shader? = null
        private var cometShader2: Shader? = null
        private val cometMatrix = android.graphics.Matrix()
        private val edgeWidths = floatArrayOf(34f, 20f, 11f, 5.5f, 2.8f)
        private val edgeAlphas = floatArrayOf(26f, 46f, 90f, 170f, 255f)
        private val cornerShader: Shader = RadialGradient(0f, 0f, 1f,
            intArrayOf(Color.argb(210, 255, 255, 255), Color.argb(80, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; shader = cornerShader }
        private val particle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ultronGlowText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.10f
        }
        private val ultronText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.12f
        }
        private val ultronTextHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.12f
            strokeWidth = 1.1f
        }
        private val logoPlate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val logoPlateStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        private val add = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
        }
        private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        }
        private val prefs: SharedPreferences = context.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        private val oval = android.graphics.RectF()

        private var themeIdx = -1
        private var colors = IntArray(3)
        private var glowShader: Shader? = null
        private var baseShader: Shader? = null
        private var specShader: Shader? = null
        private var fresnelShader: Shader? = null
        private val blobShaders = arrayOfNulls<Shader>(3)
        private var ringShader: Shader? = null
        private var swirlA: Shader? = null
        private var swirlB: Shader? = null
        private var domeShader: Shader? = null

        /** Starts the single 3s orb lifecycle (called once per cycle by the service). */
        fun begin() {
            startMs = android.os.SystemClock.uptimeMillis()
            orbActive = true
            invalidate()
        }

        fun endOrb() { orbActive = false }

        /** Window is being removed (Ultron off): stop animating. */
        fun hide() {
            alive = false
            orbActive = false
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            // Neon RGB sweep around the screen centre (first colour repeated to close the loop).
            edgeShader = SweepGradient(w / 2f, h / 2f,
                intArrayOf(Color.rgb(255, 40, 90), Color.rgb(255, 200, 40), Color.rgb(60, 255, 120),
                    Color.rgb(40, 220, 255), Color.rgb(80, 80, 255), Color.rgb(230, 60, 255), Color.rgb(255, 40, 90)),
                null)
            // Bright "comet" that races along the edge: sharp white head with a fading coloured tail.
            cometShader = SweepGradient(w / 2f, h / 2f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(150, 120, 230, 255), Color.WHITE, Color.TRANSPARENT),
                floatArrayOf(0f, .62f, .92f, .985f, 1f))
            cometShader2 = SweepGradient(w / 2f, h / 2f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(150, 255, 90, 200), Color.WHITE, Color.TRANSPARENT),
                floatArrayOf(0f, .70f, .93f, .985f, 1f))
        }

        /** RGB light attached to the real screen edges: strokes are centred ON the edge, so no gap/float. */
        private fun drawEdgeGlow(c: Canvas, vis: Float) {
            val sh = edgeShader ?: return
            val cx = width / 2f
            val cy = height / 2f
            edgeMatrix.setRotate(time * 120f, cx, cy)
            sh.setLocalMatrix(edgeMatrix)
            edge.shader = sh
            edgeRect.set(0f, 0f, width.toFloat(), height.toFloat())
            val rad = d * 40f
            // Medium-thickness light: breathing brightness + gently pulsing width, colours flowing around the screen.
            val breath = 0.80f + 0.20f * sin(time * 2.2f)
            val wave = 1f + 0.16f * sin(time * 1.7f)
            for (i in edgeWidths.indices) {
                edge.strokeWidth = d * edgeWidths[i] * wave
                edge.alpha = (edgeAlphas[i] * vis * breath).toInt().coerceIn(0, 255)
                c.drawRoundRect(edgeRect, rad, rad, edge)
            }
            // Two comets racing in opposite directions along the edge.
            val c1 = cometShader
            if (c1 != null) {
                cometMatrix.setRotate(-time * 210f, cx, cy)
                c1.setLocalMatrix(cometMatrix)
                edge.shader = c1
                edge.strokeWidth = d * 9f; edge.alpha = (90f * vis).toInt().coerceIn(0, 255)
                c.drawRoundRect(edgeRect, rad, rad, edge)
                edge.strokeWidth = d * 3.2f; edge.alpha = (255f * vis).toInt().coerceIn(0, 255)
                c.drawRoundRect(edgeRect, rad, rad, edge)
            }
            val c2 = cometShader2
            if (c2 != null) {
                cometMatrix.setRotate(time * 150f + 180f, cx, cy)
                c2.setLocalMatrix(cometMatrix)
                edge.shader = c2
                edge.strokeWidth = d * 7f; edge.alpha = (80f * vis).toInt().coerceIn(0, 255)
                c.drawRoundRect(edgeRect, rad, rad, edge)
                edge.strokeWidth = d * 2.6f; edge.alpha = (230f * vis).toInt().coerceIn(0, 255)
                c.drawRoundRect(edgeRect, rad, rad, edge)
            }
            edge.shader = null
            // Pulsing colour bursts in the four screen corners.
            for (k in 0 until 4) {
                val px = if (k == 0 || k == 3) 0f else width.toFloat()
                val py = if (k < 2) 0f else height.toFloat()
                val phase = time * 3f + k * 1.57f
                val r = d * (44f + 16f * sin(phase))
                val hue = (time * 70f + k * 90f) % 360f
                cornerPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                    Color.HSVToColor(floatArrayOf(hue, 0.75f, 1f)), android.graphics.PorterDuff.Mode.SRC_IN)
                cornerPaint.alpha = (150f * vis * (0.65f + 0.35f * sin(phase + 1f))).toInt().coerceIn(0, 255)
                c.save()
                c.translate(px, py)
                c.scale(r, r)
                c.drawCircle(0f, 0f, 1f, cornerPaint)
                c.restore()
            }
        }

        // Same palette as the selected app theme (all presets, not only the first four).
        private fun themeColors(i: Int): IntArray {
            val t = UltronThemes.all[i.coerceIn(0, UltronThemes.all.lastIndex)]
            return intArrayOf(t.accent, t.accent2, t.accent3)
        }

        private fun al(c: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

        /** Shaders are built once per theme on unit circles and scaled at draw time (no per-frame allocation). */
        private fun buildShaders(idx: Int) {
            themeIdx = idx
            colors = themeColors(idx)
            val c0 = colors[0]; val c1 = colors[1]; val c2 = colors[2]
            glowShader = RadialGradient(0f, 0f, 1f,
                intArrayOf(al(c1, 120), al(c0, 60), al(c2, 18), Color.TRANSPARENT),
                floatArrayOf(0f, .45f, .75f, 1f), Shader.TileMode.CLAMP)
            baseShader = RadialGradient(0f, 0f, 1f,
                intArrayOf(Color.rgb(24, 20, 64), Color.rgb(10, 10, 36), Color.rgb(6, 6, 22)),
                floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
            for (i in 0..2) {
                val c = colors[i]
                blobShaders[i] = RadialGradient(0f, 0f, 1f,
                    intArrayOf(al(c, 235), al(c, 120), Color.TRANSPARENT),
                    floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            }
            specShader = RadialGradient(0f, 0f, 1f,
                intArrayOf(Color.argb(230, 255, 255, 255), Color.argb(60, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, .4f, 1f), Shader.TileMode.CLAMP)
            // Glass depth: transparent in the middle, brighter towards the edge.
            fresnelShader = RadialGradient(0f, 0f, 1f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(70, 255, 255, 255), Color.argb(150, 255, 255, 255)),
                floatArrayOf(0f, .70f, .92f, 1f), Shader.TileMode.CLAMP)
            ringShader = SweepGradient(0f, 0f,
                intArrayOf(Color.TRANSPARENT, al(c0, 230), Color.WHITE, al(c2, 230), Color.TRANSPARENT),
                floatArrayOf(0f, .25f, .5f, .75f, 1f))
            // Flowing swirl bands: conic gradients faded out towards the center, rotated in opposite directions.
            val centerFade = RadialGradient(0f, 0f, 1f,
                intArrayOf(Color.TRANSPARENT, Color.argb(255, 0, 0, 0), Color.argb(255, 0, 0, 0)),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            val sa = SweepGradient(0f, 0f,
                intArrayOf(al(c0, 210), Color.TRANSPARENT, al(c1, 210), Color.TRANSPARENT, al(c0, 210)),
                floatArrayOf(0f, .30f, .55f, .82f, 1f))
            val sb = SweepGradient(0f, 0f,
                intArrayOf(al(c2, 190), Color.TRANSPARENT, Color.argb(120, 255, 255, 255), Color.TRANSPARENT, al(c2, 190)),
                floatArrayOf(0f, .28f, .52f, .78f, 1f))
            swirlA = android.graphics.ComposeShader(sa, centerFade, android.graphics.PorterDuff.Mode.DST_IN)
            swirlB = android.graphics.ComposeShader(sb, centerFade, android.graphics.PorterDuff.Mode.DST_IN)
            // Glass dome gloss over the upper half.
            domeShader = android.graphics.LinearGradient(0f, -1f, 0f, .1f,
                intArrayOf(Color.argb(120, 255, 255, 255), Color.argb(26, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        }

        override fun onDraw(c: Canvas) {
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceIn(0f, .05f)
            last = now
            time += dt
            frame++

            if (themeIdx < 0 || frame % 90 == 0) {
                val idx = prefs.getInt("theme_index", 0).coerceIn(0, UltronThemes.all.lastIndex)
                if (idx != themeIdx) buildShaders(idx)
            }

            if (!alive) return
            val nowMs = android.os.SystemClock.uptimeMillis()
            // RGB edge light: permanent while the overlay window exists (soft fade-in only).
            drawEdgeGlow(c, minOf(1f, (nowMs - createdMs) / 400f))

            // Orb: fixed 3s cycle driven by elapsed time since begin(): fade in, hold, fade out.
            if (orbActive) {
                val elapsed = nowMs - startMs
                if (elapsed < OVERLAY_MS) {
                    val vis = minOf(1f, elapsed / 150f, (OVERLAY_MS - elapsed) / 180f).coerceIn(0f, 1f)
                    drawOrb(c, width * .5f, height * .5f, minOf(width, height) * .16f, vis)
                } else orbActive = false
            }
            postInvalidateOnAnimation()
        }

        private fun drawOrb(c: Canvas, cx: Float, cy: Float, base: Float, vis: Float) {
            // Splash-screen identity recreated for the Home Screen overlay:
            // same glass disc, neon orbit language, ULTRON wordmark, dots and ripple motion.
            val pulse = sin(time * 2.2f)
            val r = base * (1f + .022f * pulse)
            val r1 = r * 1.32f
            val r2 = r * 1.58f
            val r3 = r * 1.85f
            val outer = r * 2.75f
            val save = c.saveLayerAlpha(
                cx - outer, cy - outer, cx + outer, cy + outer,
                (vis * 255f).toInt().coerceIn(0, 255)
            )
            c.translate(cx, cy)

            val cPurple = colors[1]
            val cBlue = colors[0]
            val cCyan = Color.rgb(34, 229, 255)
            val cPink = colors[2]
            val cWhite = Color.WHITE

            // Ambient glow, matching SplashView's soft halo.
            fill.shader = glowShader
            c.drawCircle(0f, 0f, r * 2.7f, fill)

            // Expanding ripple.
            val rp = (time % 2.4f) / 2.4f
            ring.shader = null
            ring.strokeWidth = d * 1.5f
            ring.color = Color.argb(((1f - rp) * 100f * vis).toInt().coerceIn(0, 255),
                Color.red(cBlue), Color.green(cBlue), Color.blue(cBlue))
            c.drawCircle(0f, 0f, r * (1.05f + 1.0f * rp), ring)

            // Outer hairline ring + three orbiting lights.
            ring.strokeWidth = d
            ring.color = Color.argb((26f * vis).toInt(), 255, 255, 255)
            c.drawCircle(0f, 0f, r3, ring)
            val dotColors = intArrayOf(cCyan, cPink, cPurple)
            for (k in 0 until 3) {
                val ang = Math.toRadians((time * 38f + k * 120f).toDouble())
                val dx = r3 * cos(ang).toFloat()
                val dy = r3 * sin(ang).toFloat()
                dotPaint.color = Color.argb((80f * vis).toInt(), Color.red(dotColors[k]), Color.green(dotColors[k]), Color.blue(dotColors[k]))
                c.drawCircle(dx, dy, d * 8f, dotPaint)
                dotPaint.color = Color.argb((255f * vis).toInt(), Color.red(dotColors[k]), Color.green(dotColors[k]), Color.blue(dotColors[k]))
                c.drawCircle(dx, dy, d * 3f, dotPaint)
            }

            // Ring 2: counter-rotating neon arcs.
            c.save()
            c.rotate(-time * 95f)
            ring.shader = ringShader
            ring.strokeWidth = d * 8f
            ring.alpha = (52f * vis).toInt()
            oval.set(-r2, -r2, r2, r2)
            c.drawArc(oval, 0f, 75f, false, ring)
            c.drawArc(oval, 180f, 75f, false, ring)
            ring.strokeWidth = d * 2.2f
            ring.alpha = (255f * vis).toInt()
            c.drawArc(oval, 0f, 75f, false, ring)
            c.drawArc(oval, 180f, 75f, false, ring)
            c.restore()

            // Ring 1: bright comet-style orbit.
            c.save()
            c.rotate(time * 140f)
            ring.shader = ringShader
            ring.strokeWidth = d * 11f
            ring.alpha = (72f * vis).toInt()
            oval.set(-r1, -r1, r1, r1)
            c.drawArc(oval, 0f, 359f, false, ring)
            ring.strokeWidth = d * 2.6f
            ring.alpha = (255f * vis).toInt()
            c.drawArc(oval, 0f, 359f, false, ring)
            dotPaint.shader = null
            dotPaint.color = Color.argb((90f * vis).toInt(), Color.red(cPink), Color.green(cPink), Color.blue(cPink))
            c.drawCircle(r1, 0f, d * 8f, dotPaint)
            dotPaint.color = Color.argb((255f * vis).toInt(), 255, 255, 255)
            c.drawCircle(r1, 0f, d * 3f, dotPaint)
            c.restore()

            // Glass disc.
            fill.shader = baseShader
            c.drawCircle(0f, 0f, r, fill)

            // Fluid energy inside the glass: drifting colour blobs + counter-rotating swirls.
            for (k in 0..2) {
                val ang = time * (.9f + k * .35f) + k * 2.1f
                val bx = r * .30f * cos(ang)
                val by = r * .30f * sin(ang * 1.2f)
                c.save()
                c.translate(bx, by)
                c.scale(r * .56f, r * .56f)
                fill.shader = blobShaders[k]
                fill.alpha = (200f * vis).toInt().coerceIn(0, 255)
                c.drawCircle(0f, 0f, 1f, fill)
                c.restore()
            }
            fill.alpha = 255
            c.save(); c.rotate(time * 40f); c.scale(r * .92f, r * .92f)
            fill.shader = swirlA; fill.alpha = (120f * vis).toInt().coerceIn(0, 255)
            c.drawCircle(0f, 0f, 1f, fill); c.restore()
            c.save(); c.rotate(-time * 62f); c.scale(r * .92f, r * .92f)
            fill.shader = swirlB; fill.alpha = (110f * vis).toInt().coerceIn(0, 255)
            c.drawCircle(0f, 0f, 1f, fill); c.restore()
            fill.alpha = 255
            // Glass depth (fresnel edge) + moving specular reflection.
            c.save(); c.scale(r, r)
            fill.shader = fresnelShader
            c.drawCircle(0f, 0f, 1f, fill); c.restore()
            c.save()
            c.translate(-r * .34f + r * .05f * sin(time * 1.4f), -r * .40f)
            c.scale(r * .30f, r * .17f)
            fill.shader = specShader
            c.drawCircle(0f, 0f, 1f, fill); c.restore()

            // Glass highlight.
            fill.shader = domeShader
            c.drawCircle(0f, 0f, r * .94f, fill)

            // Neon rim.
            c.save()
            c.rotate(time * 35f)
            ring.shader = ringShader
            ring.strokeWidth = d * 7f
            ring.alpha = (64f * vis).toInt()
            c.drawCircle(0f, 0f, r, ring)
            ring.strokeWidth = d * 2.2f
            ring.alpha = (255f * vis).toInt()
            c.drawCircle(0f, 0f, r, ring)
            c.restore()

            // White glass reflection arc.
            ring.shader = null
            ring.strokeWidth = d * 2f
            ring.color = Color.argb((72f * vis).toInt(), 255, 255, 255)
            oval.set(-r * .86f, -r * .86f, r * .86f, r * .86f)
            c.drawArc(oval, 200f, 130f, false, ring)

            // EXACT splash-style ULTRON wordmark: high contrast + cyan/purple/pink glow.
            val textSize = r * .42f
            ultronText.textSize = textSize
            ultronGlowText.textSize = textSize * 1.02f
            val fm = ultronText.fontMetrics
            val baseline = -(fm.ascent + fm.descent) / 2f
            val tw = ultronText.measureText("ULTRON")
            val plate = RectF(-tw * .66f, baseline + fm.ascent - r * .06f,
                tw * .66f, baseline + fm.descent + r * .06f)
            logoPlate.color = Color.argb((115f * vis).toInt(), 5, 8, 30)
            c.drawRoundRect(plate, r * .12f, r * .12f, logoPlate)
            logoPlateStroke.color = Color.argb((145f * vis).toInt(), 75, 225, 255)
            logoPlateStroke.strokeWidth = d
            c.drawRoundRect(plate, r * .12f, r * .12f, logoPlateStroke)

            ultronGlowText.setShadowLayer(d * 9f, 0f, 0f, Color.argb((245f * vis).toInt(), 55, 215, 255))
            ultronGlowText.color = Color.argb((250f * vis).toInt(), 95, 235, 255)
            c.drawText("ULTRON", 0f, baseline, ultronGlowText)
            ultronGlowText.clearShadowLayer()
            ultronText.color = Color.argb((255f * vis).toInt(), 255, 255, 255)
            c.drawText("ULTRON", 0f, baseline, ultronText)
            ultronTextHighlight.textSize = textSize
            ultronTextHighlight.color = Color.argb((175f * vis).toInt(), 135, 245, 255)
            c.drawText("ULTRON", 0f, baseline, ultronTextHighlight)

            // Final travelling arc + clean orbital silhouette, matching the splash motion language.
            ring.shader = null
            ring.strokeWidth = d * 1.8f
            ring.color = Color.argb((155f * vis).toInt(), Color.red(cPurple), Color.green(cPurple), Color.blue(cPurple))
            c.save()
            c.rotate(22f + time * 10f)
            oval.set(-r * 1.20f, -r * .84f, r * 1.20f, r * .84f)
            c.drawArc(oval, 198f, 145f, false, ring)
            c.restore()
            ring.strokeWidth = d * 1.55f
            ring.color = Color.argb((135f * vis).toInt(), Color.red(cBlue), Color.green(cBlue), Color.blue(cBlue))
            c.save()
            c.rotate(-34f - time * 8f)
            oval.set(-r * .86f, -r * 1.20f, r * .86f, r * 1.20f)
            c.drawArc(oval, 12f, 132f, false, ring)
            c.restore()
            ring.strokeWidth = d
            ring.color = Color.argb((105f * vis).toInt(), Color.red(cPink), Color.green(cPink), Color.blue(cPink))
            c.save()
            c.rotate(68f + time * 5f)
            oval.set(-r * 1.34f, -r * .54f, r * 1.34f, r * .54f)
            c.drawArc(oval, 300f, 96f, false, ring)
            c.restore()

            // Subtle floating particles around the orb (deterministic, no allocation).
            for (k in 0 until 14) {
                val seed = k * 2.399f
                val orbit = r * (1.12f + .75f * ((k * 37) % 10) / 10f)
                val ang = seed + time * (.25f + .05f * (k % 5)) * (if (k % 2 == 0) 1f else -1f)
                val tw = .5f + .5f * sin(time * 2.5f + k)
                val pc = colors[k % 3]
                particle.color = Color.argb((150f * tw * vis).toInt().coerceIn(0, 255), Color.red(pc), Color.green(pc), Color.blue(pc))
                c.drawCircle(orbit * cos(ang), orbit * sin(ang), d * (1.2f + 1.2f * tw), particle)
            }

            c.restoreToCount(save)
            fill.shader = null
            ring.shader = null
        }
    }

}
