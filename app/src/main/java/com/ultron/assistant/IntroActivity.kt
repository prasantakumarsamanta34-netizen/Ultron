package com.ultron.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Second splash: Ultron introduces herself in Hindi (spoken + animated text), with Skip.
 * Shown ONLY ONCE per phone (flag file in noBackupFilesDir, so cloud backup never restores it).
 * Voice = the phone's Hindi text-to-speech. If no Hindi voice is installed it falls back to a silent timed intro.
 */
class IntroActivity : Activity() {

    companion object {
        private const val FLAG = "ultron_intro_done"
        fun alreadySeen(ctx: Context): Boolean = try { File(ctx.noBackupFilesDir, FLAG).exists() } catch (e: Exception) { false }
        private fun markSeen(ctx: Context) {
            try { File(ctx.noBackupFilesDir, FLAG).createNewFile() } catch (_: Exception) { }
        }

        private val CYAN = 0xFF22E5FF.toInt()
        private val BLUE = 0xFF3D7BFF.toInt()
        private val PURPLE = 0xFF9B5CFF.toInt()
        private val PINK = 0xFFFF4FD8.toInt()
    }

    /** [say] is written phonetically in Devanagari so the Hindi voice pronounces it properly. */
    private class Page(val icon: Int, val accent: Int, val title: String, val body: String, val say: String)

    private val pages = listOf(
        Page(0, PURPLE, "नमस्ते, मैं Ultron हूँ",
            "मैं आपकी अपनी AI असिस्टेंट हूँ। मैं आपसे हिंदी में बात करती हूँ, आपकी बात समझती हूँ और हर काम में आपका साथ देती हूँ।",
            "नमस्ते! मैं अल्ट्रॉन हूँ। आपकी अपनी ए आई असिस्टेंट। मैं आपसे हिंदी में बात करती हूँ, आपकी बात समझती हूँ, और हर काम में आपका साथ देती हूँ।"),
        Page(1, CYAN, "बोलिए, काम हो जाएगा",
            "बस \"Hey Ultron\" बोलिए और WhatsApp, YouTube, Chrome या Settings जैसे काम अपनी आवाज़ से करवाइए। फ़ोन मैं चलाती हूँ।",
            "बस, हे अल्ट्रॉन, बोलिए। और व्हाट्सऐप, यूट्यूब, क्रोम या सेटिंग्स के काम, अपनी आवाज़ से करवाइए। फ़ोन मैं चलाती हूँ।"),
        Page(2, BLUE, "देखती भी हूँ, बनाती भी हूँ",
            "कैमरे से मैं आपके सामने की चीज़ें देखकर समझ सकती हूँ। रिज़्यूमे, बायोडाटा और वेबसाइट भी आपके कहने पर बना देती हूँ।",
            "कैमरे से मैं आपके सामने की चीज़ें देखकर समझ सकती हूँ। रिज़्यूमे, बायोडाटा और वेबसाइट भी, आपके कहने पर बना देती हूँ।"),
        Page(3, PINK, "आपकी सुरक्षा, सबसे पहले",
            "भेजने, इंस्टॉल या डिलीट करने जैसे काम से पहले मैं आपसे पूछती हूँ। वॉइस लॉक से सिर्फ़ आपकी आवाज़ की बात मानी जाती है।",
            "आपकी सुरक्षा मेरे लिए सबसे पहले है। कुछ भी भेजने, इंस्टॉल या डिलीट करने से पहले मैं आपसे पूछती हूँ। और वॉइस लॉक से, सिर्फ़ आपकी आवाज़ मानी जाती है। चलिए, शुरू करते हैं!")
    )

    private val handler = Handler(Looper.getMainLooper())
    private var index = 0
    private var busy = false
    private var downX = 0f
    private var resumed = false
    private var started = false
    private var soundOn = true

    // text-to-speech
    private var tts: TextToSpeech? = null
    private var ttsChecked = false
    private var ttsReady = false
    private var token = 0
    private var currentId = ""

    private lateinit var bg: BgView
    private lateinit var iconView: IconView
    private lateinit var titleTv: TextView
    private lateinit var bodyTv: TextView
    private lateinit var segs: SegView
    private lateinit var nextBtn: TextView
    private lateinit var skipBtn: TextView
    private lateinit var soundBtn: TextView
    private lateinit var card: LinearLayout

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun dpi(v: Float) = dp(v).toInt()

    private val advance = Runnable {
        if (!isFinishing && !busy && index < pages.lastIndex) goNext()
    }

    private var typeIdx = 0
    private val typer = object : Runnable {
        override fun run() {
            val full = pages[index].body
            typeIdx = (typeIdx + 2).coerceAtMost(full.length)
            bodyTv.text = full.substring(0, typeIdx)
            if (typeIdx < full.length) handler.postDelayed(this, 38)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        bg = BgView(this)
        root.addView(bg, ViewGroup.LayoutParams(-1, -1))

        iconView = IconView(this)
        root.addView(iconView, FrameLayout.LayoutParams(dpi(240f), dpi(240f), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dpi(105f)
        })

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpi(24f), dpi(24f), dpi(24f), dpi(26f))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x33FFFFFF, 0x12FFFFFF)).apply {
                cornerRadius = dp(30f); setStroke(dpi(1.2f), 0x55FFFFFF)
            }
        }
        titleTv = TextView(this).apply {
            textSize = 24f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setShadowLayer(dp(16f), 0f, 0f, 0xAA3D7BFF.toInt())
        }
        card.addView(titleTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpi(12f) })
        bodyTv = TextView(this).apply {
            textSize = 15.5f; setTextColor(0xDDFFFFFF.toInt()); gravity = Gravity.CENTER
            setLineSpacing(dp(5f), 1f)
            minLines = 5
        }
        card.addView(bodyTv, LinearLayout.LayoutParams(-1, -2))
        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dpi(22f); rightMargin = dpi(22f); bottomMargin = dpi(118f)
        })

        segs = SegView(this).apply { count = pages.size }
        root.addView(segs, FrameLayout.LayoutParams(-1, dpi(5f), Gravity.TOP).apply {
            topMargin = dpi(44f); leftMargin = dpi(22f); rightMargin = dpi(22f)
        })

        soundBtn = TextView(this).apply {
            text = "🔊"; textSize = 16f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x22FFFFFF); setStroke(dpi(1f), 0x55FFFFFF) }
            setOnClickListener { toggleSound() }
        }
        root.addView(soundBtn, FrameLayout.LayoutParams(dpi(40f), dpi(40f), Gravity.TOP or Gravity.START).apply {
            topMargin = dpi(60f); leftMargin = dpi(22f)
        })

        skipBtn = TextView(this).apply {
            text = "स्किप करें"; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dpi(18f), dpi(9f), dpi(18f), dpi(9f))
            background = GradientDrawable().apply { cornerRadius = dp(22f); setColor(0x22FFFFFF); setStroke(dpi(1f), 0x55FFFFFF) }
            setOnClickListener { finishIntro() }
        }
        root.addView(skipBtn, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = dpi(62f); rightMargin = dpi(22f)
        })

        nextBtn = TextView(this).apply {
            textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(CYAN, BLUE, PURPLE)).apply { cornerRadius = dp(28f) }
            elevation = dp(10f)
            setOnClickListener { goNext() }
        }
        root.addView(nextBtn, FrameLayout.LayoutParams(-1, dpi(56f), Gravity.BOTTOM).apply {
            leftMargin = dpi(32f); rightMargin = dpi(32f); bottomMargin = dpi(40f)
        })

        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; true }
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - downX
                    if (abs(dx) > dp(70f)) { if (dx < 0) goNext() else goPrev() }
                    true
                }
                else -> true
            }
        }
        setContentView(root)
        bind()

        card.alpha = 0f; card.translationY = dp(30f)
        card.animate().alpha(1f).translationY(0f).setDuration(600).start()
        iconView.scaleX = .6f; iconView.scaleY = .6f; iconView.alpha = 0f
        iconView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(700).setInterpolator(OvershootInterpolator(1.4f)).start()

        initTts()
    }

    // ---------------------------------------------------------------- speech

    private fun initTts() {
        try {
            tts = TextToSpeech(applicationContext) { status ->
                runOnUiThread {
                    val t = tts
                    if (status == TextToSpeech.SUCCESS && t != null) {
                        val r = t.setLanguage(Locale("hi", "IN"))
                        ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                        if (ttsReady) {
                            t.setPitch(1.12f); t.setSpeechRate(.93f)
                            try {
                                val v = t.voices?.filter { it.locale.language == "hi" && !it.isNetworkConnectionRequired }
                                val female = v?.firstOrNull { it.name.contains("female", true) }
                                if (female != null) t.voice = female
                            } catch (_: Exception) { }
                            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) { runOnUiThread { iconView.speaking = true } }
                                override fun onDone(utteranceId: String?) {
                                    runOnUiThread {
                                        iconView.speaking = false
                                        if (utteranceId == currentId) handler.postDelayed(advance, 800)
                                    }
                                }
                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    runOnUiThread {
                                        iconView.speaking = false
                                        if (utteranceId == currentId) handler.postDelayed(advance, 3000)
                                    }
                                }
                            })
                        }
                    }
                    ttsChecked = true
                    maybeStart()
                }
            }
        } catch (_: Exception) { ttsChecked = true }
    }

    private fun maybeStart() {
        if (!resumed || started || !ttsChecked) return
        started = true
        handler.postDelayed({ if (resumed && !isFinishing) speakPage() }, 600)
    }

    private fun speakPage() {
        handler.removeCallbacks(advance)
        val t = tts
        if (!ttsReady || !soundOn || t == null) {
            handler.postDelayed(advance, 7500) // silent fallback: timed intro
            return
        }
        token++
        currentId = "p$index-$token"
        t.speak(pages[index].say, TextToSpeech.QUEUE_FLUSH, null, currentId)
    }

    private fun stopSpeech() {
        handler.removeCallbacks(advance)
        currentId = ""
        iconView.speaking = false
        try { tts?.stop() } catch (_: Exception) { }
    }

    private fun toggleSound() {
        soundOn = !soundOn
        soundBtn.text = if (soundOn) "🔊" else "🔇"
        if (soundOn) speakPage() else { stopSpeech(); handler.postDelayed(advance, 7500) }
    }

    // ---------------------------------------------------------------- pages

    private fun bind() {
        val pg = pages[index]
        iconView.kind = pg.icon
        iconView.accent = pg.accent
        bg.accent = pg.accent
        titleTv.text = pg.title
        nextBtn.text = if (index == pages.lastIndex) "शुरू करें" else "आगे बढ़ें"
        skipBtn.visibility = if (index == pages.lastIndex) View.INVISIBLE else View.VISIBLE
        segs.current = index; segs.invalidate()
        typeIdx = 0
        bodyTv.text = ""
        handler.removeCallbacks(typer)
        handler.postDelayed(typer, 250)
    }

    private fun swap(dir: Int) {
        if (busy) return
        busy = true
        stopSpeech()
        card.animate().alpha(0f).translationX(-dir * dp(50f)).setDuration(170).withEndAction {
            bind()
            card.translationX = dir * dp(50f)
            card.animate().alpha(1f).translationX(0f).setDuration(260).withEndAction {
                busy = false
                speakPage()
            }.start()
        }.start()
        iconView.scaleX = .82f; iconView.scaleY = .82f
        iconView.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(OvershootInterpolator(2f)).start()
    }

    private fun goNext() {
        if (busy) return
        if (index >= pages.lastIndex) finishIntro() else { index++; swap(1) }
    }

    private fun goPrev() {
        if (busy || index == 0) return
        index--; swap(-1)
    }

    @Suppress("DEPRECATION")
    private fun finishIntro() {
        if (isFinishing) return
        stopSpeech()
        markSeen(this)
        val next = Intent(this, MainActivity::class.java)
        intent?.extras?.let { next.putExtras(it) }
        startActivity(next)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (index > 0) goPrev() else super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        maybeStart()
    }

    override fun onPause() {
        resumed = false
        started = false
        stopSpeech()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) { }
        tts = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- views

    /** Dark gradient + drifting aurora tinted by the current page colour + twinkling stars. */
    private class BgView(ctx: Context) : View(ctx) {
        var accent = PURPLE
        private var cur = PURPLE
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sx = FloatArray(55); private val sy = FloatArray(55)
        private val sr = FloatArray(55); private val sp = FloatArray(55)
        private val t0 = SystemClock.uptimeMillis()
        init {
            val r = Random(5)
            for (i in 0 until 55) { sx[i] = r.nextFloat(); sy[i] = r.nextFloat(); sr[i] = .6f + r.nextFloat() * 1.5f; sp[i] = r.nextFloat() * 6.28f }
        }
        private fun lerp(a: Int, b: Int, f: Float): Int {
            fun ch(x: Int, y: Int) = (x + (y - x) * f).toInt()
            return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
        }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val t = (SystemClock.uptimeMillis() - t0) / 1000f
            cur = lerp(cur, accent, .06f)
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF050B2B.toInt(), 0xFF030720.toInt(), 0xFF01030F.toInt()),
                floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            val a1 = t * .5f
            val tint = Color.argb(0x66, Color.red(cur), Color.green(cur), Color.blue(cur))
            p.shader = RadialGradient(w * (.5f + .22f * cos(a1)), h * (.22f + .04f * sin(a1)), w * .9f, tint, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * (.5f - .25f * cos(a1 * .8f)), h * (.8f + .04f * cos(a1)), w * .8f,
                0x3322E5FF, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
            p.color = Color.WHITE
            val d = resources.displayMetrics.density
            for (i in 0 until 55) {
                p.alpha = (40 + 120 * (.5f + .5f * sin(t * 1.6f + sp[i]))).toInt()
                c.drawCircle(sx[i] * w, (sy[i] * h + t * 6f * sr[i]) % h, sr[i] * d, p)
            }
            postInvalidateOnAnimation()
        }
    }

    /** Story-style progress segments at the top. */
    private class SegView(ctx: Context) : View(ctx) {
        var count = 0
        var current = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val gap = 6f * resources.displayMetrics.density
            val sw = (width - gap * (count - 1)) / count
            for (i in 0 until count) {
                val x = i * (sw + gap)
                r.set(x, 0f, x + sw, height.toFloat())
                if (i <= current) {
                    p.shader = LinearGradient(x, 0f, x + sw, 0f, intArrayOf(CYAN, PURPLE), null, Shader.TileMode.CLAMP)
                    p.alpha = 255
                } else { p.shader = null; p.color = 0x44FFFFFF }
                c.drawRoundRect(r, height / 2f, height / 2f, p)
            }
        }
    }

    /** Glowing orb: rotating rings, orbiting particles, voice-reactive bars while Ultron speaks, glyph per page. */
    private class IconView(ctx: Context) : View(ctx) {
        var kind = 0
        var accent = PURPLE
        var speaking = false
        private var amp = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val rect = RectF()
        private val path = Path()
        private val t0 = SystemClock.uptimeMillis()
        private val orbitPh = FloatArray(14) { it * 0.449f }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val t = (SystemClock.uptimeMillis() - t0) / 1000f
            val cx = width / 2f; val cy = height / 2f
            amp += ((if (speaking) 1f else .12f) - amp) * .12f
            val r = width * .25f * (1f + (.025f + .03f * amp) * sin(t * (2.4f + 3f * amp)))

            // halo
            p.shader = RadialGradient(cx, cy, r * 2.4f, Color.argb(0x99, Color.red(accent), Color.green(accent), Color.blue(accent)),
                Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 2.4f, p)
            // glass orb
            p.shader = RadialGradient(cx - r * .3f, cy - r * .35f, r * 1.3f,
                intArrayOf(0xF2A8F0FF.toInt(), Color.argb(0xE0, Color.red(accent), Color.green(accent), Color.blue(accent)), 0xF2200A55.toInt()),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            p.color = Color.WHITE; p.alpha = 60
            rect.set(cx - r * .62f, cy - r * .86f, cx + r * .1f, cy - r * .42f)
            c.drawOval(rect, p)

            // voice bars
            val bars = 56
            stroke.shader = null
            stroke.strokeWidth = 2.2f * d
            for (i in 0 until bars) {
                val ang = i * 6.2832f / bars
                val hgt = d * (2f + amp * (4f + 14f * abs(sin(t * 7f + i * .8f) * cos(t * 3.1f + i * .35f))))
                val r0 = r * 1.62f
                stroke.color = accent
                stroke.alpha = (110 + 140 * amp).toInt().coerceAtMost(255)
                c.drawLine(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(ang) * (r0 + hgt), cy + sin(ang) * (r0 + hgt), stroke)
            }

            // rings
            val sweep = SweepGradient(0f, 0f, intArrayOf(CYAN, BLUE, PURPLE, PINK, PURPLE, BLUE, CYAN), null)
            for (i in 0 until 2) {
                val rad = r * (1.25f + i * .17f)
                c.save(); c.translate(cx, cy); c.rotate(t * (100f + i * 50f + 80f * amp) * (if (i == 0) 1f else -1f) + i * 90f)
                stroke.shader = sweep; stroke.alpha = 255; stroke.strokeWidth = (2.4f - i * .7f) * d
                rect.set(-rad, -rad, rad, rad)
                c.drawArc(rect, 0f, 240f - i * 50f, false, stroke)
                stroke.shader = null
                p.color = Color.WHITE; p.alpha = 255
                c.drawCircle(rad, 0f, (3.4f - i) * d, p)
                c.restore()
            }

            // orbiting particles
            for (i in orbitPh.indices) {
                val ang = orbitPh[i] * 3f + t * (.5f + (i % 3) * .25f) * (if (i % 2 == 0) 1f else -1f)
                val rad = r * (1.9f + (i % 4) * .08f)
                p.color = if (i % 2 == 0) CYAN else PINK
                p.alpha = (110 + 120 * (.5f + .5f * sin(t * 3f + i))).toInt()
                c.drawCircle(cx + cos(ang) * rad, cy + sin(ang) * rad * .92f, (1.3f + (i % 3) * .5f) * d, p)
            }

            // glyph
            stroke.shader = null; stroke.color = Color.WHITE; stroke.alpha = 255; stroke.strokeWidth = r * .11f
            p.color = Color.WHITE; p.alpha = 255
            val u = r * .5f
            c.save(); c.translate(cx, cy)
            when (kind) {
                0 -> {
                    path.reset()
                    path.moveTo(0f, -u * 1.15f); path.quadTo(u * .12f, -u * .12f, u * 1.15f, 0f)
                    path.quadTo(u * .12f, u * .12f, 0f, u * 1.15f); path.quadTo(-u * .12f, u * .12f, -u * 1.15f, 0f)
                    path.quadTo(-u * .12f, -u * .12f, 0f, -u * 1.15f); path.close()
                    c.drawPath(path, p)
                    c.drawCircle(u * .95f, -u * .85f, u * .14f, p)
                }
                1 -> {
                    rect.set(-u * .38f, -u * 1.0f, u * .38f, u * .3f)
                    c.drawRoundRect(rect, u * .38f, u * .38f, p)
                    rect.set(-u * .7f, -u * .45f, u * .7f, u * .75f)
                    c.drawArc(rect, 20f, 140f, false, stroke)
                    c.drawLine(0f, u * .75f, 0f, u * 1.05f, stroke)
                    c.drawLine(-u * .35f, u * 1.05f, u * .35f, u * 1.05f, stroke)
                }
                2 -> {
                    path.reset()
                    path.moveTo(-u * 1.15f, 0f); path.quadTo(0f, -u * 1.2f, u * 1.15f, 0f)
                    path.quadTo(0f, u * 1.2f, -u * 1.15f, 0f); path.close()
                    c.drawPath(path, stroke)
                    c.drawCircle(0f, 0f, u * .38f * (1f + .08f * sin(t * 3f)), p)
                }
                else -> {
                    path.reset()
                    path.moveTo(0f, -u * 1.1f); path.lineTo(u * .95f, -u * .7f); path.lineTo(u * .95f, u * .1f)
                    path.quadTo(u * .95f, u * .85f, 0f, u * 1.15f)
                    path.quadTo(-u * .95f, u * .85f, -u * .95f, u * .1f); path.lineTo(-u * .95f, -u * .7f); path.close()
                    c.drawPath(path, stroke)
                    path.reset(); path.moveTo(-u * .38f, u * .05f); path.lineTo(-u * .08f, u * .36f); path.lineTo(u * .45f, -u * .3f)
                    c.drawPath(path, stroke)
                }
            }
            c.restore()
            postInvalidateOnAnimation()
        }
    }
}
