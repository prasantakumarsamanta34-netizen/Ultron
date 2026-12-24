package com.ultron.assistant

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/** Colour choices for the live code that Ultron "types" while building a website (Settings > Code colour). */
object LiveCodeColors {
    const val PREF = "live_code_color"
    val names = listOf("Green", "Cyan", "Blue", "Purple", "Pink", "Orange", "Yellow", "White")
    val values = intArrayOf(
        Color.parseColor("#3DFF7A"), Color.parseColor("#4CE0F5"), Color.parseColor("#5B8CFF"), Color.parseColor("#B58CFF"),
        Color.parseColor("#FF6FB5"), Color.parseColor("#FFA24C"), Color.parseColor("#FFE066"), Color.parseColor("#FFFFFF")
    )

    fun index(ctx: Context): Int =
        ctx.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).getInt(PREF, 0).coerceIn(0, values.lastIndex)

    fun color(ctx: Context): Int = values[index(ctx)]
}

/**
 * Shows the code being generated as live text over ANY screen (Ultron app and the phone's home screen).
 * Not touchable, so it never blocks the phone. Needs the "Display over other apps" permission Ultron already uses.
 */
object LiveCodeOverlay {
    private var view: TextView? = null

    fun update(ctx: Context, code: String) {
        val app = ctx.applicationContext
        if (code.isBlank() || !canDraw(app)) { hide(app); return }
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        var v = view
        if (v == null) {
            v = TextView(app).apply {
                typeface = Typeface.MONOSPACE
                textSize = 10.5f
                setLineSpacing(0f, 1.12f)
                gravity = Gravity.BOTTOM or Gravity.START
                maxLines = 45
                setHorizontallyScrolling(true)
                val d = app.resources.displayMetrics.density
                setPadding((14 * d).toInt(), (60 * d).toInt(), (14 * d).toInt(), (120 * d).toInt())
                setBackgroundColor(Color.argb(70, 0, 0, 0))
            }
            val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            try { wm.addView(v, lp) } catch (_: Exception) { return }
            view = v
        }
        val c = LiveCodeColors.color(app)
        v.setTextColor((c and 0x00FFFFFF) or (0xC8 shl 24))
        v.text = code.lines().takeLast(45).joinToString("\n") { it.take(70) }
    }

    fun hide(ctx: Context) {
        val v = view ?: return
        view = null
        try { (ctx.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Exception) { }
    }

    fun canDraw(ctx: Context): Boolean = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx)
}
