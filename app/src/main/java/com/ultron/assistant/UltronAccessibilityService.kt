package com.ultron.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.content.Intent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Phone-control service. It does nothing on its own: it only performs actions that
 * [ActionExecutor] asks for after Gemini Live sent a function call.
 *
 * All helper methods are meant to be called from a background thread (they may sleep/wait).
 */
class UltronAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: UltronAccessibilityService? = null
            private set

        /** True when the user has switched Ultron's accessibility service ON in system settings. */
        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val setting = try {
                Settings.Secure.getString(
                    context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            } catch (_: Exception) {
                null
            } ?: return false
            val me = ComponentName(context, UltronAccessibilityService::class.java)
            return setting.split(':').any { entry ->
                ComponentName.unflattenFromString(entry.trim()) == me
            }
        }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val evaluateRunnable = Runnable { evaluateForeground() }
    private val pollRunnable = object : Runnable {
        override fun run() {
            // Self-healing safety net: re-checks the real foreground window every ~1.2s,
            // so the orb can never get stuck hidden on Home (or stuck visible inside an app).
            evaluateForeground()
            main.postDelayed(this, 1200)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        main.removeCallbacks(pollRunnable)
        main.postDelayed(pollRunnable, 1200)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        main.removeCallbacksAndMessages(null)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        if (!isUltronSessionActive()) return
        // Debounce: launcher/app transitions fire bursts of events.
        main.removeCallbacks(evaluateRunnable)
        main.postDelayed(evaluateRunnable, 120)
    }

    /**
     * Decides orb visibility from the real top application window (not from stray events):
     * launcher -> show, any other app (YouTube, WhatsApp, Ultron itself...) -> hide.
     */
    private fun evaluateForeground() {
        if (!isUltronSessionActive()) return
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (km?.isKeyguardLocked == true) { UltronOverlayService.hideOrb(this); return }
        val pkg = foregroundAppPackage() ?: return
        if (pkg in launcherPackages()) {
            UltronOverlayService.start(this)
            UltronOverlayService.showOrb(this)
        } else if (!isTransientSystemUi(pkg)) {
            UltronOverlayService.hideOrb(this)
        }
    }

    private fun foregroundAppPackage(): String? {
        try {
            var fallback: String? = null
            for (w in windows) {
                if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = w.root ?: continue
                val p = root.packageName?.toString()
                @Suppress("DEPRECATION")
                try { root.recycle() } catch (_: Exception) { }
                if (p == null) continue
                if (w.isActive || w.isFocused) return p
                if (fallback == null) fallback = p
            }
            if (fallback != null) return fallback
        } catch (_: Exception) { }
        return try { rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }
    }

    private fun isUltronSessionActive(): Boolean {
        val p = getSharedPreferences("ultron_session", MODE_PRIVATE)
        return p.getBoolean("active", false)
    }

    private fun isTransientSystemUi(pkg: String): Boolean {
        return pkg == "com.android.systemui" ||
            pkg == "android" ||
            pkg == "com.google.android.permissioncontroller" ||
            pkg == "com.android.permissioncontroller"
    }

    private fun launcherPackages(): Set<String> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val out = LinkedHashSet<String>()
        try {
            val ri = packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            val pkg = ri?.activityInfo?.packageName
            // "android" means the resolver/chooser (no default launcher set) -> fall back to all.
            if (pkg != null && pkg != "android") { out += pkg; return out }
        } catch (_: Exception) { }
        try {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(i, 0).forEach { out += it.activityInfo.packageName }
        } catch (_: Exception) { }
        return out
    }

    override fun onInterrupt() {}

    // ---------------------------------------------------------------- global actions

    fun performGlobal(button: String): Boolean {
        val action = when (button.lowercase().trim()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "recent", "recent_apps" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "quicksettings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power_menu", "power" -> GLOBAL_ACTION_POWER_DIALOG
            "lock_screen", "lock" ->
                if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return false
            "screenshot" ->
                if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        return performGlobalAction(action)
    }

    /** Result of a pattern attempt. [gridSource] is "detected" (real node bounds) or "fallback" (saved percentages). */
    data class PatternResult(val completed: Boolean, val gridSource: String, val message: String)

    private val patternBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Real screen bounds in the same coordinate space dispatchGesture() uses (includes system bars, honours rotation). */
    private fun realScreenBounds(): Rect {
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).maximumWindowMetrics.bounds
            } else {
                val dm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(dm)
                Rect(0, 0, dm.widthPixels, dm.heightPixels)
            }
        } catch (_: Exception) {
            val dm = resources.displayMetrics
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    /**
     * Looks for the keyguard pattern view among accessible windows (AOSP "LockPatternView" and OEM variants).
     * Returns its on-screen bounds, or null when the OEM lock screen does not expose it (then the fallback is used).
     */
    private fun detectPatternGridBounds(): Rect? {
        val screen = realScreenBounds()
        var best: Rect? = null
        fun consider(node: AccessibilityNodeInfo) {
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            val cls = node.className?.toString()?.lowercase().orEmpty()
            val looksLikePattern = id.contains("lockpatternview") || id.contains("lock_pattern_view") ||
                id.contains("patternview") || cls.contains("lockpatternview") || cls.contains("patternview")
            if (!looksLikePattern) return
            val r = Rect(); node.getBoundsInScreen(r)
            if (r.width() < 200 || r.height() < 200) return
            if (r.width() > screen.width() * 1.01f || r.height() > screen.height() * 1.01f) return
            if (best == null || r.width() * r.height() > best!!.width() * best!!.height()) best = r
        }
        val roots = ArrayList<AccessibilityNodeInfo>()
        try { rootInActiveWindow?.let { roots += it } } catch (_: Exception) { }
        try { for (w in windows) { w.root?.let { roots += it } } } catch (_: Exception) { }
        for (root in roots) { try { walk(root, 0) { n -> consider(n); true } } catch (_: Exception) { } }
        return best
    }

    /**
     * Draws the saved pattern as ONE continuous stroke through the centre of each dot, in the saved order.
     * Blocking: call from a background thread. Never run twice at once. Completion only means Android injected the
     * gesture; it does NOT prove the device unlocked.
     */
    fun dispatchConfiguredPattern(pattern: String, centerXFraction: Float, centerYFraction: Float, gridSizeFraction: Float, speedMs: Long): PatternResult {
        if (pattern.length !in 4..9 || pattern.any { it !in '1'..'9' } || pattern.toSet().size != pattern.length)
            return PatternResult(false, "none", "Saved pattern invalid hai (4-9 unique dots chahiye).")
        if (!patternBusy.compareAndSet(false, true))
            return PatternResult(false, "none", "Pehla unlock gesture abhi chal raha hai.")
        try {
            val screen = realScreenBounds()
            val detected = detectPatternGridBounds()
            val left: Float; val top: Float; val cellW: Float; val cellH: Float; val source: String
            if (detected != null) {
                // LockPatternView divides its bounds into 3x3 equal cells; dot centres sit in the middle of each cell.
                left = detected.left.toFloat(); top = detected.top.toFloat()
                cellW = detected.width() / 3f; cellH = detected.height() / 3f; source = "detected"
            } else {
                // Fallback: user-configured percentages, measured against the REAL screen bounds.
                val w = screen.width().toFloat(); val h = screen.height().toFloat()
                val cx = screen.left + centerXFraction.coerceIn(.1f, .9f) * w
                val cy = screen.top + centerYFraction.coerceIn(.1f, .9f) * h
                val side = gridSizeFraction.coerceIn(.15f, .85f) * minOf(w, h)
                left = cx - side / 2f; top = cy - side / 2f; cellW = side / 3f; cellH = side / 3f; source = "fallback"
            }
            fun point(c: Char): Pair<Float, Float> {
                val n = c.digitToInt() - 1
                return Pair(left + (n % 3 + 0.5f) * cellW, top + (n / 3 + 0.5f) * cellH)
            }
            val pts = pattern.map { point(it) }
            if (pts.any { it.first < screen.left || it.first > screen.right || it.second < screen.top || it.second > screen.bottom })
                return PatternResult(false, source, "Grid screen ke bahar hai - X/Y/size settings check karein.")
            val path = Path().apply { moveTo(pts[0].first, pts[0].second); pts.drop(1).forEach { lineTo(it.first, it.second) } }
            // Enough time per segment so the keyguard registers every dot (min ~200 ms/segment).
            val duration = maxOf(speedMs.coerceIn(250L, 2500L), 200L * (pts.size - 1))
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
            val done = CountDownLatch(1)
            val completed = java.util.concurrent.atomic.AtomicBoolean(false)
            val accepted = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { completed.set(true); done.countDown() }
                override fun onCancelled(gestureDescription: GestureDescription?) { done.countDown() }
            }, null)
            if (!accepted) return PatternResult(false, source, "Android ne gesture accept nahi kiya.")
            try { done.await(duration + 1500L, TimeUnit.MILLISECONDS) }
            catch (_: InterruptedException) { Thread.currentThread().interrupt(); return PatternResult(false, source, "Gesture interrupt ho gaya.") }
            return if (completed.get()) PatternResult(true, source, "Gesture complete.")
            else PatternResult(false, source, "Gesture cancel hua (lock screen ne reject kiya ya user ne touch kiya).")
        } finally { patternBusy.set(false) }
    }

    // ---------------------------------------------------------------- finding nodes

    /** Package of the window that is currently in front (null if unknown). */
    fun currentPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** Waits until the front window belongs to a package that starts with [prefix]. */
    fun waitForPackage(prefix: String, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (currentPackage()?.startsWith(prefix) == true) return true
            Thread.sleep(200)
        }
        return false
    }

    /**
     * Roots to search. With [pkg] == null only the active window (old behaviour). With a package, the active window
     * first, then every other window of that package (dialogs / pop-up menus are often separate windows that are not "active").
     */
    private fun rootsFor(pkg: String?): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val active = rootInActiveWindow
        if (pkg == null) { if (active != null) out += active; return out }
        if (active != null && active.packageName?.toString() == pkg) out += active
        try {
            for (w in windows) {
                val r = w.root ?: continue
                if (r.packageName?.toString() != pkg) continue
                if (out.any { it == r }) continue
                out += r
            }
        } catch (_: Exception) { }
        return out
    }

    /** Finds a node by full view id (e.g. "com.whatsapp:id/send"), only inside [pkg]. */
    fun findById(fullId: String, pkg: String? = null): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (pkg != null && root.packageName?.toString() != pkg) return null
        return try {
            root.findAccessibilityNodeInfosByViewId(fullId)?.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    /** Finds the best node whose text / description / hint matches [query] (exact match wins). */
    fun findByText(query: String, pkg: String? = null): AccessibilityNodeInfo? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        var partial: AccessibilityNodeInfo? = null
        var exact: AccessibilityNodeInfo? = null
        for (root in rootsFor(pkg)) {
            walk(root, 0) { node ->
                if (node.isPassword) return@walk true
                val labels = listOfNotNull(
                    node.text?.toString(),
                    node.contentDescription?.toString(),
                    if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
                )
                for (l in labels) {
                    val v = l.trim().lowercase()
                    if (v == q) { exact = node; return@walk false }
                    if (partial == null && v.contains(q)) partial = node
                }
                true
            }
            if (exact != null) break
        }
        return exact ?: partial
    }

    /** First editable field (optionally inside [pkg]); prefers the one that has input focus. */
    fun findEditable(pkg: String? = null): AccessibilityNodeInfo? {
        val roots = rootsFor(pkg)
        for (root in roots) {
            try {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
            } catch (_: Exception) { }
        }
        var found: AccessibilityNodeInfo? = null
        for (root in roots) {
            walk(root, 0) { node ->
                if (node.isEditable && !node.isPassword) { found = node; false } else true
            }
            if (found != null) break
        }
        return found
    }

    /** All nodes (optionally only inside [pkg]) accepted by [matcher], in screen-tree order. */
    fun findNodes(pkg: String? = null, matcher: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        for (root in rootsFor(pkg)) {
            walk(root, 0) { node ->
                if (!node.isPassword && matcher(node)) out += node
                true
            }
        }
        return out
    }

    /** Waits (polling) for a node produced by [finder]. */
    fun waitFor(timeoutMs: Long, finder: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            finder()?.let { return it }
            Thread.sleep(250)
        }
        return null
    }

    // ---------------------------------------------------------------- acting on nodes

    /** Clicks [node] or its nearest clickable parent; falls back to a tap gesture. */
    fun click(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 7) {
            if (cur.isClickable && cur.isEnabled && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            cur = cur.parent
            depth++
        }
        return tapCenter(node)
    }

    /** Real touch gesture on the node's centre (works for custom views that ignore ACTION_CLICK). */
    fun tapCenter(node: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val latch = CountDownLatch(1)
        var done = false
        val dispatched = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                done = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!dispatched) return false
        latch.await(1500, TimeUnit.MILLISECONDS)
        return done
    }

    /** Taps screen coordinates with a gesture (used when a node cannot be re-found). */
    fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val latch = CountDownLatch(1)
        var done = false
        val dispatched = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                done = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!dispatched) return false
        latch.await(1500, TimeUnit.MILLISECONDS)
        return done
    }

    fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** Nearest clickable node: [node] itself or one of its parents. */
    fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 7) {
            if (cur.isClickable && cur.isEnabled) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    /**
     * Presses a button like a finger would: a real touch on the (clickable parent's) centre first, because many
     * custom views (Instagram, Files dialogs) accept ACTION_CLICK without doing anything; ACTION_CLICK is the fallback.
     */
    fun press(node: AccessibilityNodeInfo): Boolean {
        val target = clickableAncestor(node) ?: node
        if (target.isVisibleToUser && tapCenter(target)) return true
        return click(node)
    }

    /** setText that also works for fields needing a tap to focus, with a clipboard-paste fallback. */
    private fun normTxt(t: String) = t.lowercase().filter { it.isLetterOrDigit() }

    /** Text currently in the field ("" while the field only shows its hint). */
    private fun currentTextOf(node: AccessibilityNodeInfo): String {
        try { node.refresh() } catch (_: Exception) { }
        return if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
    }

    /** If the field ended up holding the wanted text twice (e.g. "DeepakDeepak"), write it once more as a single copy. */
    private fun collapseDouble(node: AccessibilityNodeInfo, text: String): Boolean {
        val want = normTxt(text)
        if (want.isEmpty()) return true
        val now = normTxt(currentTextOf(node))
        if (now.length >= want.length * 2 && now.startsWith(want) && now.replace(want, "").isEmpty()) {
            val a = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
        }
        return true
    }

    fun setTextRobust(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val set = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (set) {
            // Give the app a moment to apply it. If the field has ANY text now, the text was accepted (the app may have
            // reformatted it), so never type / paste it a second time - that was what produced the doubled name.
            var now = currentTextOf(node)
            var tries = 0
            while (now.isEmpty() && tries < 4) {
                try { Thread.sleep(80) } catch (_: InterruptedException) { break }
                now = currentTextOf(node)
                tries++
            }
            if (now.isNotEmpty()) return collapseDouble(node, text)
        }
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ultron", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val sel = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, currentTextOf(node).length)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            try { Thread.sleep(120) } catch (_: InterruptedException) { }
            if (pasted) collapseDouble(node, text)
            pasted || set
        } catch (_: Exception) {
            set
        }
    }

    /**
     * Last-resort typing (Android 13+): commits [text] into whatever field currently has input focus through the
     * accessibility IME connection. Works when ACTION_SET_TEXT / paste are ignored by a dialog's field.
     */
    fun commitTextViaIme(text: String, replaceExisting: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val ic = inputMethod?.currentInputConnection ?: return false
            if (replaceExisting) ic.deleteSurroundingText(200, 200)
            ic.commitText(text, 1, null)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Types [text] into the focused input, or the first editable field on screen. */
    fun typeText(text: String): Boolean {
        val field = findEditable() ?: return false
        if (normTxt(currentTextOf(field)) == normTxt(text) && normTxt(text).isNotEmpty()) return true // already there, do not type again
        return setTextRobust(field, text)
    }

    /** direction "down" = show content further down (swipe up), "up" = the opposite. */
    fun scroll(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var target: AccessibilityNodeInfo? = null
        walk(root, 0) { node ->
            if (node.isScrollable) { target = node; false } else true
        }
        val node = target ?: return false
        val action = if (direction.lowercase() == "up" || direction.lowercase() == "left") {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        return node.performAction(action)
    }

    /** Visible texts of the current screen (password fields skipped), capped in size. */
    fun readScreen(maxChars: Int = 1500): String {
        val root = rootInActiveWindow ?: return ""
        val seen = LinkedHashSet<String>()
        var total = 0
        walk(root, 0) { node ->
            if (node.isPassword) return@walk true
            val t = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && seen.add(t)) {
                total += t.length + 3
            }
            total < maxChars
        }
        return seen.joinToString(" | ").take(maxChars)
    }

    /** Visits every node of the active window (or of [pkg]'s windows), INCLUDING password fields (callers must skip them). Return false to stop. */
    fun forEachNode(pkg: String? = null, visit: (AccessibilityNodeInfo) -> Boolean) {
        for (root in rootsFor(pkg)) {
            if (!walk(root, 0, visit)) break
        }
    }

    /**
     * Android 11+: screenshot of the current screen as a JPEG (longest side <= [maxDim]) for Gemini's visual understanding.
     * Needs android:canTakeScreenshot="true" in the accessibility config (turn Ultron's accessibility OFF and ON once after updating).
     * Returns null on older Android, secure (FLAG_SECURE) screens or when Android refuses.
     */
    fun takeScreenshotJpeg(maxDim: Int = 1024, timeoutMs: Long = 4000L): ByteArray? {
        if (Build.VERSION.SDK_INT < 30) return null
        val latch = java.util.concurrent.CountDownLatch(1)
        var out: ByteArray? = null
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hw = result.hardwareBuffer
                            val hwBmp = android.graphics.Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                            val soft = hwBmp?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            hwBmp?.recycle()
                            try { hw.close() } catch (_: Exception) { }
                            if (soft != null) {
                                val scale = maxDim.toFloat() / maxOf(soft.width, soft.height)
                                val small = if (scale < 1f)
                                    android.graphics.Bitmap.createScaledBitmap(soft, (soft.width * scale).toInt().coerceAtLeast(1), (soft.height * scale).toInt().coerceAtLeast(1), true)
                                else soft
                                val bos = java.io.ByteArrayOutputStream()
                                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, bos)
                                out = bos.toByteArray()
                                if (small !== soft) small.recycle()
                                soft.recycle()
                            }
                        } catch (_: Throwable) {
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) { latch.countDown() }
                }
            )
        } catch (_: Throwable) {
            return null
        }
        latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        return out
    }

    // ---------------------------------------------------------------- tree walking

    /** Depth-first walk. The visitor returns false to stop the whole walk. */
    private fun walk(node: AccessibilityNodeInfo, depth: Int, visit: (AccessibilityNodeInfo) -> Boolean): Boolean {
        if (depth > 60) return true
        if (!visit(node)) return false
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            if (!walk(child, depth + 1, visit)) return false
        }
        return true
    }
}
