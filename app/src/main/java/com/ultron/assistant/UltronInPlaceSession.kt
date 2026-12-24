package com.ultron.assistant

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * "Hey Ultron" WITHOUT opening the Ultron app.
 *
 * After the wake word (voice-verified by UltronWakeWordService) the Gemini Live session runs right here, inside the
 * process of the wake service, and the only thing drawn on screen is a small floating pill (orb + last sentence + close).
 * The app underneath (a form, a website, the lock screen ...) stays exactly where it is, so Ultron can read it and act on it
 * through the same accessibility tools as before (describe_screen, read_form, fill_form, unlock_phone ...).
 *
 *  - Mic: the wake service already released it (pauseListening) before [start]; [stop] sets the session flag back to
 *    false and the wake service listens for the wake word again.
 *  - Ends by itself: user says bye (end_session tool), taps the X, 25 s without a word after waking, 60 s of silence.
 *  - Only one Live session exists: if the Ultron app starts its own session it calls [stop] first.
 *  - On the lock screen the pill may be hidden by Android (overlays are not guaranteed above the keyguard); voice
 *    still works and a short tone tells the owner Ultron is listening.
 */
object UltronInPlaceSession : UltronLiveClient.Listener {

    private const val PREF_IN_PLACE = "wake_in_place"
    private const val IDLE_MS = 60_000L
    private const val NO_SPEECH_MS = 25_000L
    private const val CONNECT_MS = 30_000L     // never connected within this time -> give the mic back to "Hey Ultron"
    private const val LOST_MS = 45_000L        // connection lost (reconnecting) for this long -> end the session

    private val main = Handler(Looper.getMainLooper())

    @Volatile var running = false
        private set

    @Volatile private var appCtx: Context? = null
    private var client: UltronLiveClient? = null
    private var prevShared: UltronLiveClient? = null
    private var pill: Pill? = null
    private var wm: WindowManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var screenLock: PowerManager.WakeLock? = null
    private var prefListenerRegistered = false
    private var beeped = false
    @Volatile private var lastActivity = 0L
    @Volatile private var heardUser = false
    @Volatile private var startedAt = 0L
    @Volatile private var lastLiveAt = 0L      // last time the Live session was really connected (Listening / Speaking / Doing)

    // ------------------------------------------------------------------ settings

    /** Default ON: wake word runs Ultron on top of the current screen. OFF = old behaviour (opens the Ultron app). */
    fun enabled(c: Context): Boolean =
        c.applicationContext.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).getBoolean(PREF_IN_PLACE, true)

    fun setEnabled(c: Context, on: Boolean) {
        c.applicationContext.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).edit().putBoolean(PREF_IN_PLACE, on).apply()
    }

    private fun sessionOn(c: Context) =
        c.getSharedPreferences("ultron_session", Context.MODE_PRIVATE).getBoolean("active", false)

    // The session flag can be cleared from outside (app swiped away from Recents ...): then this session must end too,
    // otherwise the wake word listener would open the mic a second time.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val c = appCtx
        if (key == "active" && running && c != null && !sessionOn(c)) main.post { stop() }
    }

    // ------------------------------------------------------------------ lifecycle (main thread)

    /** Starts the session on top of the current screen. Returns false if it could not start (caller then falls back). */
    fun start(ctx: Context, firstCommand: String): Boolean {
        val app = ctx.applicationContext
        appCtx = app
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        if (running) {
            // Reuse only a session that is really alive. A dead / stuck one (lost connection, endless reconnect) used to swallow
            // every later "Hey Ultron" ("works twice, then never"): end it and start a fresh one instead.
            val cl = client
            val healthy = cl != null && cl.isRunning &&
                (cl.isReady || SystemClock.elapsedRealtime() - startedAt < CONNECT_MS)
            if (healthy) {
                touch()
                if (firstCommand.isNotBlank()) cl?.sendText(firstCommand)
                return true
            }
            stop()
        }
        running = true
        heardUser = false
        beeped = false
        startedAt = SystemClock.elapsedRealtime()
        lastLiveAt = startedAt
        touch()
        val sp = app.getSharedPreferences("ultron_session", Context.MODE_PRIVATE)
        if (!prefListenerRegistered) { sp.registerOnSharedPreferenceChangeListener(prefListener); prefListenerRegistered = true }
        sp.edit().putBoolean("active", true).commit() // wake service keeps the mic closed while this is true
        UltronOverlayService.start(app)                  // same RGB edge light as a normal Ultron session
        acquireWakeLock(app)
        wakeScreen(app)

        val c = UltronLiveClient(this)
        client = c
        prevShared = UltronLiveClient.shared
        UltronLiveClient.shared = c
        showPill(app)
        c.connectAndStart()
        if (firstCommand.isNotBlank()) {
            c.sendText(firstCommand)
            heardUser = true
            pill?.show("Aap: $firstCommand")
        }
        main.removeCallbacks(idleCheck)
        main.postDelayed(idleCheck, 4000L)
        main.removeCallbacks(levelTick)
        main.postDelayed(levelTick, 80L)
        return true
    }

    /** Ends the session. Safe to call any time, any number of times (main thread). */
    fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(idleCheck)
        main.removeCallbacks(levelTick)
        main.removeCallbacks(endRunnable)
        hidePill()
        val c = client
        client = null
        if (c != null) {
            if (UltronLiveClient.shared === c) UltronLiveClient.shared = prevShared
            prevShared = null
            try { c.stop() } catch (_: Exception) { } // releases the mic right now
            Thread { try { c.destroy() } catch (_: Exception) { } }.start()
        }
        releaseWakeLock()
        val app = appCtx
        if (app != null) {
            app.getSharedPreferences("ultron_session", Context.MODE_PRIVATE).edit().putBoolean("active", false).commit()
            UltronOverlayService.stop(app)
        }
    }

    /** Used by the Ultron app before it starts its own session (only one Live session may run). */
    fun stopIfRunning() {
        if (!running) return
        if (Looper.myLooper() == Looper.getMainLooper()) stop() else main.post { stop() }
    }

    private val endRunnable = Runnable { stop() }

    /** end_session tool: let Ultron say a short goodbye first. */
    fun endSoon(delayMs: Long) {
        main.removeCallbacks(endRunnable)
        main.postDelayed(endRunnable, delayMs)
    }

    private fun touch() { lastActivity = SystemClock.elapsedRealtime() }

    private val idleCheck = object : Runnable {
        override fun run() {
            if (!running) return
            val nowMs = SystemClock.elapsedRealtime()
            val idle = nowMs - lastActivity
            val limit = if (heardUser) IDLE_MS else NO_SPEECH_MS
            val busy = (client?.speechLevel() ?: 0f) > 0f
            val cl = client
            if (cl != null && cl.isReady) lastLiveAt = nowMs
            // Not connected (never, or lost for too long): do not hold the microphone hostage.
            val neverConnected = cl != null && !cl.isReady && lastLiveAt == startedAt && nowMs - startedAt > CONNECT_MS
            val lost = cl != null && !cl.isReady && lastLiveAt != startedAt && nowMs - lastLiveAt > LOST_MS
            if (cl == null || !cl.isRunning || neverConnected || lost || (idle > limit && !busy)) stop()
            else main.postDelayed(this, 4000L)
        }
    }

    private val levelTick = object : Runnable {
        override fun run() {
            if (!running) return
            val c = client
            if (c != null) pill?.level(maxOf(c.micLevel(), c.speechLevel()))
            main.postDelayed(this, 70L)
        }
    }

    private fun acquireWakeLock(app: Context) {
        try {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ultron:InPlaceSession").apply { acquire(10 * 60_000L) }
        } catch (_: Exception) { }
    }

    private fun releaseWakeLock() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        wakeLock = null
        try { screenLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        screenLock = null
    }

    /** "Hey Ultron" with the screen OFF: switch the screen on (shows Ultron on the lock screen, needed for tasks that open apps). */
    @Suppress("DEPRECATION")
    private fun wakeScreen(app: Context) {
        try {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isInteractive) return
            screenLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "Ultron:ScreenOn")
                .apply { acquire(20_000L) }
        } catch (_: Exception) { }
    }

    /** Short "speak now" tone once the Live session is connected (no API call, works with the pill hidden on the lock screen). */
    private fun readyTone() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 55)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 140)
            main.postDelayed({ try { tg.release() } catch (_: Exception) { } }, 500L)
        } catch (_: Exception) { }
    }

    // ------------------------------------------------------------------ UltronLiveClient.Listener (any thread)

    override fun context(): Context = appCtx!!

    override fun onStatus(text: String, connected: Boolean) {
        main.post {
            if (!running) return@post
            if (text.startsWith("Listening") || text.startsWith("Speaking") || text.startsWith("Doing")) touch()
            when {
                text.startsWith("Listening") -> {
                    pill?.setState(Pill.LISTENING, if (heardUser) null else "Boliye, main sun rahi hoon…")
                    if (!beeped) { beeped = true; readyTone() }
                }
                text.startsWith("Speaking") -> pill?.setState(Pill.SPEAKING, null)
                text.startsWith("Doing") -> pill?.setState(Pill.WORKING, text.replace("Doing:", "Kaam:").take(80))
                else -> pill?.setState(Pill.CONNECTING, text.take(80))
            }
        }
    }

    override fun onUserTranscript(text: String) {
        main.post {
            if (!running) return@post
            heardUser = true
            touch()
            pill?.show("Aap: $text")
            // A short "bas / band karo / bye" ends the session at once (no waiting for the model's tool call + long goodbye).
            if (isStopCommand(text)) endSoon(900L)
        }
    }

    private val STOP_WORDS = Regex("(^|\\s)(bas|band kar|band karo|band kar do|bye|bye bye|alvida|stop|ruk jao|ho gaya|chalo bye|thank you ultron|thanks ultron)(\\s|$)", RegexOption.IGNORE_CASE)
    private fun isStopCommand(t: String): Boolean {
        val s = t.trim().trimEnd('.', '!', '?', ',').lowercase()
        return s.length <= 22 && STOP_WORDS.containsMatchIn(s)
    }

    override fun onUltronTranscript(text: String) {
        main.post {
            if (!running) return@post
            touch()
            pill?.show("Ultron: $text")
        }
    }

    override fun onError(text: String) {
        val app = appCtx ?: return
        main.post { try { Toast.makeText(app, text.take(180), Toast.LENGTH_LONG).show() } catch (_: Exception) { } }
    }

    override fun onStopped() {
        main.post { stop() }
    }

    // ------------------------------------------------------------------ floating pill

    private fun showPill(app: Context) {
        if (!Settings.canDrawOverlays(app)) return // voice still works, only the pill is missing
        try {
            val manager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm = manager
            val p = Pill(app) { stop() }
            @Suppress("DEPRECATION")
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (40 * app.resources.displayMetrics.density).toInt()
            }
            manager.addView(p, lp)
            pill = p
            p.setState(Pill.CONNECTING, "Ultron on ho rahi hai…")
        } catch (_: Exception) {
            pill = null
        }
    }

    private fun hidePill() {
        val p = pill
        pill = null
        if (p != null) try { wm?.removeView(p) } catch (_: Exception) { }
    }

    /** Orb + last sentence + close button. Only the pill itself takes touches; everything around it goes to the app below. */
    private class Pill(ctx: Context, onClose: () -> Unit) : LinearLayout(ctx) {
        companion object {
            const val LISTENING = 0
            const val SPEAKING = 1
            const val WORKING = 2
            const val CONNECTING = 3
        }

        private val dot = Dot(ctx)
        private val label = TextView(ctx)
        private var sentence = ""

        init {
            val d = ctx.resources.displayMetrics.density
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 28 * d
                setColor(Color.parseColor("#E61A1D24"))
                setStroke(maxOf(1, d.toInt()), Color.parseColor("#33FFFFFF"))
            }
            elevation = 8 * d
            addView(dot, LinearLayout.LayoutParams((26 * d).toInt(), (26 * d).toInt()))
            label.apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.62f).toInt()
                setPadding((10 * d).toInt(), 0, (8 * d).toInt(), 0)
            }
            addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            val close = TextView(ctx).apply {
                text = "\u2715"
                setTextColor(Color.parseColor("#CCFFFFFF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                gravity = Gravity.CENTER
                setOnClickListener { onClose() }
            }
            addView(close, LinearLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt()))
        }

        fun setState(state: Int, text: String?) {
            dot.color = when (state) {
                LISTENING -> Color.parseColor("#4FE3C1")
                SPEAKING -> Color.parseColor("#B28CFF")
                WORKING -> Color.parseColor("#FFC857")
                else -> Color.parseColor("#8AA4FF")
            }
            if (text != null) { sentence = ""; label.text = text }
            else if (sentence.isEmpty()) label.text = when (state) {
                SPEAKING -> "Ultron bol rahi hai…"
                LISTENING -> "Sun rahi hoon…"
                else -> label.text
            }
        }

        /** Shows the newest words of the current sentence (long ones keep only their end). */
        fun show(text: String) {
            sentence = text
            label.text = if (text.length > 110) "…" + text.takeLast(108) else text
        }

        fun level(l: Float) = dot.setLevel(l)
    }

    private class Dot(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lvl = 0f

        var color: Int = Color.parseColor("#4FE3C1")
            set(v) { field = v; invalidate() }

        fun setLevel(l: Float) {
            lvl += (l.coerceIn(0f, 1f) - lvl) * 0.5f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val half = minOf(width, height) / 2f
            val base = half * 0.56f
            paint.color = color
            paint.alpha = 70
            canvas.drawCircle(cx, cy, base + (half - base) * lvl, paint)
            paint.alpha = 255
            canvas.drawCircle(cx, cy, base, paint)
        }
    }
}
