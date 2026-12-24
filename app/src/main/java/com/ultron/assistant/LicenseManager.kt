package com.ultron.assistant

import android.content.Context

/** No paid access key: every feature is unlocked. */
object LicenseConfig { const val LOCKED_NOTICE = "" }

object LicenseManager {
    fun isUnlocked(ctx: Context): Boolean = true
}
