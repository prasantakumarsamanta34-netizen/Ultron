package com.ultron.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout

/**
 * Launcher activity: shows the 2-second "Ultron Assistant" splash, then
 *  - first launch on this phone  -> IntroActivity (Hindi introduction, skippable)
 *  - every later launch          -> MainActivity directly.
 * The "intro seen" flag lives in noBackupFilesDir, so it is per phone (never restored by cloud backup).
 */
class SplashActivity : Activity() {

    private lateinit var splashView: SplashView
    private var girl: AnimeAvatarView? = null
    private val ui = Handler(Looper.getMainLooper())
    private var timelineDone = false
    private var isResumed = false
    private var launched = false
    private var holdForCrash = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        splashView = SplashView(this)
        splashView.onFinished = {
            timelineDone = true
            openNextIfReady()
        }

        val root = FrameLayout(this)
        root.addView(splashView, FrameLayout.LayoutParams(-1, -1))
        // The girl (same animated anime avatar as the Home screen): pops out of the portal, smiles and says hi.
        try {
            val g = AnimeAvatarView(this)
            if (g.usable) {
                girl = g
                g.alpha = 0f
                root.addView(g, FrameLayout.LayoutParams(1, 1))
                g.onUserText("khush happy thank you mast") // gentle smile from the start
                root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                    val w = (r - l).toFloat(); val h = (b - t).toFloat()
                    if (w > 0f && h > 0f) {
                        val m = SplashView.metrics(w, h)
                        val aw = m[2].toInt(); val ah = (m[2] * .948f).toInt()
                        val lp = g.layoutParams as FrameLayout.LayoutParams
                        if (lp.width != aw || lp.height != ah) {
                            lp.width = aw; lp.height = ah
                            lp.leftMargin = ((w - aw) / 2f).toInt()
                            lp.topMargin = (m[0] - ah / 2f).toInt()
                            g.layoutParams = lp
                        }
                    }
                }
                g.scaleX = .82f; g.scaleY = .82f; g.translationY = 60f
                g.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setStartDelay(250).setDuration(750).setInterpolator(OvershootInterpolator(1.3f)).start()
                ui.postDelayed({ g.setVoiceState(VoiceState.SPEAKING); g.onUltronText("hehe namaste! khush hoon \uD83D\uDE0A") }, 1000)
                ui.postDelayed({ g.setVoiceState(VoiceState.IDLE) }, 2350)
                ui.postDelayed({ g.animate().alpha(0f).setDuration(220).start() }, SplashView.DURATION_MS - 260)
            }
        } catch (_: Throwable) { girl = null }
        setContentView(root)
        showCrashIfAny()
    }

    /** The previous run crashed: show the saved error (copyable) before going on, so it can be sent for a fix. */
    private fun showCrashIfAny() {
        val txt = CrashLog.pending(this) ?: return
        holdForCrash = true
        try {
            val tv = android.widget.TextView(this).apply {
                text = txt; textSize = 11f; setTextIsSelectable(true); setPadding(40, 20, 40, 20)
            }
            val sv = android.widget.ScrollView(this).apply { addView(tv) }
            android.app.AlertDialog.Builder(this)
                .setTitle("Pichhli baar app crash hui")
                .setView(sv)
                .setPositiveButton("Copy") { _, _ ->
                    try {
                        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Ultron crash", txt))
                    } catch (_: Throwable) { }
                }
                .setNegativeButton("Aage badho", null)
                .setOnDismissListener { CrashLog.clear(this); holdForCrash = false; openNextIfReady() }
                .show()
        } catch (_: Throwable) { holdForCrash = false; CrashLog.clear(this) }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        try { girl?.release() } catch (_: Throwable) { }
        girl = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        splashView.invalidate()
        openNextIfReady()
    }

    override fun onPause() {
        isResumed = false
        super.onPause()
    }

    @Suppress("DEPRECATION")
    private fun openNextIfReady() {
        // Only hand over while visible: Android 10+ blocks activity starts from the background.
        if (!timelineDone || !isResumed || launched || isFinishing || holdForCrash) return
        launched = true
        val target = if (IntroActivity.alreadySeen(this)) MainActivity::class.java else IntroActivity::class.java
        val next = Intent(this, target)
        intent?.extras?.let { next.putExtras(it) }
        startActivity(next)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }
}
