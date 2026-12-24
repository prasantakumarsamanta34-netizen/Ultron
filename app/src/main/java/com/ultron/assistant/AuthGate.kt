package com.ultron.assistant

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Fingerprint / face / PIN check before risky actions (calls, SMS, WhatsApp sends, delete, uninstall, pay ...).
 * A stranger who says "Ultron" can talk to Ultron but cannot pass this step. Once passed, it stays valid for
 * [WINDOW_MS] so Ultron does not ask for every single action.
 */
object AuthGate {
    /** Set false to turn the fingerprint/PIN step off completely. */
    const val REQUIRE_AUTH = false // OFF: owner asked for voice-lock only, no fingerprint/PIN
    const val WINDOW_MS = 5 * 60_000L

    @Volatile private var validUntil = 0L
    @Volatile internal var pending: ((Boolean) -> Unit)? = null

    fun reset() { validUntil = 0L }

    /** Blocking. Call from a worker thread, never the UI thread. */
    fun require(ctx: Context, reason: String): Boolean {
        if (!REQUIRE_AUTH) return true
        if (System.currentTimeMillis() < validUntil) return true
        val app = ctx.applicationContext
        if (Build.VERSION.SDK_INT < 28) return true // no platform biometric prompt: cannot ask
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) return true // phone has no screen lock at all: nothing to verify against
        val latch = CountDownLatch(1)
        var ok = false
        pending = { r -> ok = r; latch.countDown() }
        try {
            app.startActivity(Intent(app, AuthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("reason", reason))
        } catch (_: Exception) { pending = null; return false }
        val done = try { latch.await(60, TimeUnit.SECONDS) } catch (_: InterruptedException) { false }
        pending = null
        if (done && ok) validUntil = System.currentTimeMillis() + WINDOW_MS
        return done && ok
    }
}

/** Transparent screen that shows the system fingerprint / face / PIN prompt and reports the result to [AuthGate]. */
class AuthActivity : Activity() {
    private var finished = false

    private fun done(ok: Boolean) {
        if (finished) return
        finished = true
        AuthGate.pending?.invoke(ok)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 28) { done(true); return }
        val reason = intent.getStringExtra("reason").orEmpty()
        try {
            val b = BiometricPrompt.Builder(this).setTitle("Ultron — verify it's you").setSubtitle(reason)
            if (Build.VERSION.SDK_INT >= 30) {
                b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            } else if (Build.VERSION.SDK_INT >= 29) {
                @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
            } else {
                b.setNegativeButton("Cancel", mainExecutor) { _, _ -> done(false) }
            }
            b.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { done(true) }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { done(false) }
            })
        } catch (_: Throwable) { done(false) }
    }

    override fun onDestroy() {
        if (!finished) { finished = true; AuthGate.pending?.invoke(false) }
        super.onDestroy()
    }
}
