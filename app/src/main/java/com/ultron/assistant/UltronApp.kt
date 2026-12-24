package com.ultron.assistant

import android.app.Application
import android.content.Context
import java.io.File

/**
 * Saves the stack trace of any crash to a file. The next launch shows it on the splash screen (with a Copy button) so
 * "app opens and closes" can be diagnosed without a computer / adb.
 */
class UltronApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                val txt = "Thread: ${t.name}\nTime: ${java.util.Date()}\n\n$sw"
                CrashLog.file(this).writeText(txt.take(12000))
            } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }
}

object CrashLog {
    fun file(c: Context) = File(c.applicationContext.filesDir, "last_crash.txt")
    fun pending(c: Context): String? = try { file(c).takeIf { it.exists() }?.readText() } catch (_: Throwable) { null }
    fun clear(c: Context) { try { file(c).delete() } catch (_: Throwable) { } }
}
