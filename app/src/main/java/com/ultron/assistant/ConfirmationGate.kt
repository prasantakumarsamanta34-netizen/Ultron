package com.ultron.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real user confirmation before sensitive actions (send message/photo, post status, install/uninstall,
 * delete, pay ...). The approval is a native on-screen card with Confirm / Cancel buttons that the
 * USER taps - the model cannot approve on its own.
 * If "Display over other apps" is OFF the card cannot be shown; then a spoken confirmation is used
 * (the tool answers CONFIRMATION_REQUIRED and the action runs only after confirm_action(id, true)).
 */
object ConfirmationGate {
    /** Plain WhatsApp text messages never show the confirmation card. */
    const val CONFIRM_TEXT_MESSAGES = false

    /**
     * true = NO confirm card / spoken confirmation for normal tasks (WhatsApp status/message/photo,
     * taps, install, ...). The permission is given only ONCE in Android settings (Accessibility +
     * Display over other apps). Only money / delete / uninstall still ask (see HIGH_RISK_ALWAYS_ASK).
     * Set false to get the old behaviour back.
     */
    const val AUTO_APPROVE = true

    /**
     * Ek baar user Confirm dabaye to itni der tak (sliding) baaki normal actions bina dobara
     * poochhe chalenge. 0 kar do to purana behaviour (har baar poochho).
     */
    const val TRUST_WINDOW_MS = 15 * 60_000L

    /**
     * true = Instagram/Facebook story jaisi PUBLIC posting se pehle HAR BAAR on-screen Confirm card aata hai
     * (auto-approve aur trust window ke bawajood). false = bina poochhe post karega.
     */
    const val CONFIRM_SOCIAL_POSTS = true

    /** true = paisa/delete/uninstall jaise risky actions trust window me bhi HAR BAAR poochhenge. */
    const val HIGH_RISK_ALWAYS_ASK = true

    private val HIGH_RISK = Regex(
        "\\b(uninstall|delete|remove|erase|wipe|reset|pay|payment|buy|purchase|place order|checkout|transfer|send money|subscribe|clear data|format)\\b",
        RegexOption.IGNORE_CASE
    )

    private const val PREFS = "ultron_gate"
    private const val KEY_SOCIAL = "social_post_allowed"

    /** After the user pressed Confirm ONCE for a story post, Ultron does not ask again (stored on the phone). */
    fun socialAllowed(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SOCIAL, false)

    fun allowSocial(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SOCIAL, true).apply()
    }

    /** Call this to make Ultron ask once more before the next story post. */
    fun resetSocialAllowed(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SOCIAL, false).apply()
    }

    @Volatile private var trustedUntil = 0L

    /** Only the action line is checked (first line), so words inside the user's own message/status text never trigger a card. */
    private fun isHighRisk(summary: String): Boolean =
        HIGH_RISK_ALWAYS_ASK && HIGH_RISK.containsMatchIn(summary.lineSequence().first())

    private fun isTrusted(summary: String): Boolean {
        if (TRUST_WINDOW_MS <= 0L || System.currentTimeMillis() > trustedUntil) return false
        if (isHighRisk(summary)) return false
        return true
    }

    private fun grantTrust() {
        if (TRUST_WINDOW_MS > 0L) trustedUntil = System.currentTimeMillis() + TRUST_WINDOW_MS
    }

    /** Ultron band/session khatam hone par call kar sakte ho taaki agli baar phir se permission le. */
    fun resetTrust() { trustedUntil = 0L }

    const val TIMEOUT_MS = 45_000L
    private const val VERBAL_TTL_MS = 120_000L

    enum class Answer { YES, NO, TIMEOUT, ERROR }

    private class Pending(val id: String, val summary: String, val block: () -> ActionResult, val at: Long)

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var pending: Pending? = null
    private var counter = 0

    /** Runs [block] only after the user approved [summary]. Call from a worker thread. */
    fun guard(ctx: Context, summary: String, thumb: Bitmap?, alwaysAsk: Boolean = false, block: () -> ActionResult): ActionResult {
        val app = ctx.applicationContext
        appCtx = app
        // One-time permission model: normal tasks run directly, no card, no 'Continue' questions.
        if (AUTO_APPROVE && !alwaysAsk && !isHighRisk(summary)) return block()
        // Pehle se Confirm ho chuka hai -> dobara card nahi.
        if (!alwaysAsk && isTrusted(summary)) {
            grantTrust() // sliding window
            return block()
        }
        if (Settings.canDrawOverlays(app)) {
            return when (askOnScreen(app, summary, thumb)) {
                Answer.YES -> {
                    if (isHighRisk(summary) && !AuthGate.require(app, summary.lineSequence().first())) {
                        ActionResult(false, "Fingerprint/PIN verify nahi hua, isliye action NAHI kiya.")
                    } else { grantTrust(); block() }
                }
                Answer.NO -> ActionResult(false, "User ne screen par Cancel dabaya, isliye action NAHI kiya. User ko batao ki cancel kar diya aur dobara try mat karo.")
                Answer.TIMEOUT -> ActionResult(false, "User ne ${TIMEOUT_MS / 1000} sec me confirm nahi kiya, isliye action NAHI kiya.")
                Answer.ERROR -> deferVerbal(summary, block)
            }
        }
        return deferVerbal(summary, block)
    }

    @Volatile private var appCtx: Context? = null

    private fun deferVerbal(summary: String, block: () -> ActionResult): ActionResult {
        val id: String
        synchronized(lock) {
            counter++
            id = "c$counter"
            pending = Pending(id, summary, block, System.currentTimeMillis())
        }
        return ActionResult(
            false,
            "CONFIRMATION_REQUIRED (id=$id). Action abhi NAHI hua. User se saaf awaaz me poochho: \"$summary\". " +
                "Sirf clear 'haan' milne par confirm_action(id=\"$id\", approved=true) call karo, 'na' par approved=false. " +
                "(Screen confirm card isliye nahi dikha ki 'Display over other apps' permission OFF hai.)"
        )
    }

    /** Spoken-confirmation fallback. */
    fun confirm(id: String, approved: Boolean): ActionResult {
        val p: Pending?
        synchronized(lock) {
            p = pending
            if (p != null && p.id == id) pending = null
        }
        if (p == null) return ActionResult(false, "Koi pending action nahi hai")
        if (p.id != id) return ActionResult(false, "Ye confirmation id galat/purani hai")
        if (System.currentTimeMillis() - p.at > VERBAL_TTL_MS) return ActionResult(false, "Confirmation expire ho gaya, command dobara do")
        if (!approved) return ActionResult(false, "User ne mana kiya, action cancel kar diya")
        if (isHighRisk(p.summary) && !AuthGate.require(appCtx ?: return ActionResult(false, "Verify nahi ho paya"), p.summary.lineSequence().first()))
            return ActionResult(false, "Fingerprint/PIN verify nahi hua, isliye action NAHI kiya.")
        if (!HIGH_RISK.containsMatchIn(p.summary)) grantTrust()
        return p.block()
    }

    private fun askOnScreen(app: Context, summary: String, thumb: Bitmap?): Answer {
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val answer = AtomicInteger(0) // 0 waiting, 1 yes, 2 no, 3 error, 4 timeout
        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<View>(1)
        main.post {
            try {
                val v = buildCard(app, summary, thumb) { yes ->
                    answer.compareAndSet(0, if (yes) 1 else 2)
                    removeView(wm, holder[0])
                    latch.countDown()
                }
                holder[0] = v
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                    PixelFormat.TRANSLUCENT
                )
                lp.dimAmount = 0.65f
                lp.gravity = Gravity.CENTER
                wm.addView(v, lp)
            } catch (_: Throwable) {
                answer.compareAndSet(0, 3)
                latch.countDown()
            }
        }
        val done = try { latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { false }
        if (!done) {
            answer.compareAndSet(0, 4)
            main.post { removeView(wm, holder[0]) }
        }
        return when (answer.get()) {
            1 -> Answer.YES
            2 -> Answer.NO
            3 -> Answer.ERROR
            else -> Answer.TIMEOUT
        }
    }

    private fun removeView(wm: WindowManager, v: View?) {
        if (v == null) return
        try { wm.removeViewImmediate(v) } catch (_: Throwable) { }
    }

    private fun buildCard(ctx: Context, summary: String, thumb: Bitmap?, onAnswer: (Boolean) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = FrameLayout(ctx)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.rgb(22, 18, 48))
                setStroke(dp(1), Color.rgb(130, 110, 255))
            }
        }
        card.addView(TextView(ctx).apply {
            text = "Ultron ko tumhari permission chahiye"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        if (thumb != null) {
            card.addView(ImageView(ctx).apply {
                setImageBitmap(thumb)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, LinearLayout.LayoutParams(-1, dp(180)).apply { topMargin = dp(12) })
        }
        card.addView(TextView(ctx).apply {
            text = summary
            textSize = 15f
            setTextColor(Color.rgb(214, 210, 240))
            setLineSpacing(0f, 1.15f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(18) })

        fun button(label: String, primary: Boolean, yes: Boolean): TextView = TextView(ctx).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (primary) Color.rgb(120, 90, 255) else Color.argb(70, 255, 255, 255))
            }
            setOnClickListener { onAnswer(yes) }
        }
        val row = LinearLayout(ctx)
        row.addView(button("Cancel", false, false), LinearLayout.LayoutParams(0, dp(50), 1f).apply { rightMargin = dp(6) })
        row.addView(button("Confirm", true, true), LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(6) })
        card.addView(row)
        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            leftMargin = dp(24)
            rightMargin = dp(24)
        })
        return root
    }
}
