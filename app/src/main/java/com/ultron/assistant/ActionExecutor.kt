package com.ultron.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class ActionResult(val ok: Boolean, val message: String)

/**
 * Executes the phone-control function calls that Gemini Live sends (see [functionDeclarations]).
 * Everything here runs on a background thread owned by UltronLiveClient, never on the UI thread.
 */
class ActionExecutor(private val context: Context) {

    private val app: Context = context.applicationContext
    private val pm: PackageManager get() = app.packageManager
    private val auto by lazy { AutomationEngine(context) }
    private val locationTools by lazy { LocationTools(context, this) }
    private val formAssist by lazy { FormAssist(context) }
    private val screenIntel by lazy { ScreenIntelligence(context) }

    internal fun ok(msg: String) = ActionResult(true, msg)
    internal fun fail(msg: String) = ActionResult(false, msg)

    private fun phoneLocked(): Boolean =
        (app.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked

    /** Runs [block] only after fingerprint / face / PIN (valid for a few minutes). */
    private fun sensitive(reason: String, block: () -> ActionResult): ActionResult =
        if (AuthGate.require(app, reason)) block()
        else fail("Fingerprint/PIN verify nahi hua, isliye '$reason' NAHI kiya. User ko batao.")

    fun execute(name: String, args: JSONObject): ActionResult {
        val result = executeInner(name, args)
        // Screen memory: remember what was done (tool name + harmless target only).
        try { ScreenMemory.recordStep(app, name, args, result) } catch (_: Throwable) { }
        return result
    }

    private fun executeInner(name: String, args: JSONObject): ActionResult = try {
        if (name != "end_session" && !LicenseManager.isUnlocked(app)) {
            // No valid access key: Ultron may only talk. Nothing runs on the phone.
            fail("LOCKED: Access key nahi hai ya khatam ho gayi, isliye '$name' NAHI kiya. User ko ek chhote vakya me bolo: " +
                "'Abhi main sirf baat kar sakti hoon. Kaam karne ke liye Settings me Access key daalo.' Kaam dobara try mat karo.")
        } else if (name !in VOICE_FREE_TOOLS && !VoiceLock.allowTool(app)) {
            fail("VOICE_LOCK: Ye awaaz owner ki awaaz se match nahi hui, isliye '$name' NAHI kiya. User ko ek chhote vakya me bolo: 'Awaaz match nahi hui, ye kaam sirf owner ki awaaz se hoga.' Kaam dobara try mat karo.")
        } else if (BLOCK_WHEN_LOCKED && phoneLocked() && name !in SAFE_WHEN_LOCKED) {
            fail("Phone locked hai, isliye Ultron abhi koi control nahi karegi. User ko bolo pehle phone ko fingerprint/face/PIN se khud unlock kare, phir dobara bole.")
        } else when (name) {
            "open_app" -> openApp(args.optString("app_name"))
            "lock_phone" -> lockPhoneScreen()
            "unlock_phone" -> if (ALLOW_VOICE_UNLOCK) sensitive("Phone unlock karna") { unlockWithConfiguredPattern() } else fail("Voice se unlock band hai (security). User ko khud unlock karne ko bolo.")
            "wake_phone" -> wakePhoneScreen()
            "search_in_app" -> searchInApp(args.optString("app"), args.optString("query"))
            "play_youtube" -> playYouTube(args.optString("query"))
            "open_settings" -> openSettings(args.optString("page"))
            "send_whatsapp_message" -> {
                val c = args.optString("contact_name")
                val m = args.optString("message")
                if (c.isNotBlank() && m.isNotBlank() && !AuthGate.require(app, "WhatsApp message bhejna")) {
                    fail("Fingerprint/PIN verify nahi hua, message NAHI bheja.")
                } else if (ConfirmationGate.CONFIRM_TEXT_MESSAGES && c.isNotBlank() && m.isNotBlank()) {
                    ConfirmationGate.guard(app, "WhatsApp par '${c.trim()}' ko ye message bhejun?\n\"${m.trim()}\"", null) {
                        sendWhatsApp(c, m)
                    }
                } else {
                    sendWhatsApp(c, m)
                }
            }
            "press_system_button" -> pressSystemButton(args.optString("button"))
            "control_volume" -> controlVolume(args)
            "click_on_screen" -> clickOnScreen(args.optString("text"))
            "type_text" -> typeText(args.optString("text"))
            "scroll_screen" -> scrollScreen(args.optString("direction", "down"))
            "read_screen" -> readScreen()
            "flashlight" -> flashlight(args.optBoolean("on", true))
            "make_phone_call" -> sensitive("Phone call karna") { makePhoneCall(args.optString("number"), args.optString("contact_name"), args.optBoolean("direct", true)) }
            "compose_sms" -> sensitive("SMS bhejna") { composeSms(args.optString("number"), args.optString("message"), args.optString("contact_name")) }
            "set_timer" -> setTimer(args.optInt("seconds", 0), args.optString("label"))
            "set_alarm" -> setAlarm(args.optInt("hour", -1), args.optInt("minute", 0), args.optString("label"))
            "battery_status" -> batteryStatus()
            "play_favorite_song" -> playFavoriteSong(args.optString("app"))
            "play_music" -> playMusic(args.optString("query"), args.optString("app"))
            "save_favorite_song" -> saveFavoriteSong(args.optString("song"))
            "open_social_link" -> openSocialLink(args.optString("platform"))
            "navigate_to" -> locationTools.execute("navigate_to", args)
            "open_url" -> openUrl(args.optString("url"))
            "build_website" -> buildWebsite(args.optString("request"), args.optBoolean("update", false))
            "share_text" -> shareText(args.optString("text"), args.optString("title", "Share with"))
            "open_camera" -> openCamera()
            "close_camera" -> closeCamera()
            "close_website_preview" -> closeWebsitePreview()
            "open_website_preview" -> openWebsitePreview()
            "open_gallery" -> openGallery()
            "open_contacts" -> openContacts()
            in LocationTools.NAMES -> locationTools.execute(name, args)
            in ScreenIntelligence.NAMES -> screenIntel.execute(name, args)
            "confirm_action" -> ConfirmationGate.confirm(args.optString("id"), args.optBoolean("approved", false))
            "read_form", "fill_form", "get_saved_details", "look_at_screen", "end_session" ->
                formAssist.execute(name, args) ?: fail("Unknown action: $name")
            else -> if (name in SENSITIVE_AUTOMATION) sensitive("Message/post bhejna") { auto.execute(name, args) ?: fail("Unknown action: $name") }
                    else (auto.execute(name, args) ?: fail("Unknown action: $name"))
        }
    } catch (e: SecurityException) {
        fail("Permission problem: ${e.message}")
    } catch (e: Exception) {
        fail("Action failed: ${e.message ?: e.javaClass.simpleName}")
    }

    // ------------------------------------------------------------------ website / game builder (Coding mode)

    /** Hands the request to CodingEngine (same engine as the Coding tab) so voice/chat can build websites too. */
    private fun buildWebsite(request: String, update: Boolean): ActionResult {
        if (request.isBlank()) return fail("Website ya game ka description nahi mila. User se poocho ki kya banana hai.")
        CodingEngine.load(app)
        val lower = request.lowercase()
        val isGame = listOf("game", "khel", "snake", "tetris", "ludo", "puzzle", "quiz").any { lower.contains(it) }
        // A normal website is always built as exactly two pages: index.html (site) + admin.html (admin panel).
        val full = if (update || isGame || lower.contains("admin.html")) request.trim() else request.trim() +
            "\n\nMANDATORY STRUCTURE (overrides any earlier file-layout rule): the project must be EXACTLY two files: " +
            "index.html (the public website) and admin.html (a working admin panel / dashboard for this website: add, edit and delete its " +
            "content such as products, posts, services or messages; keep the data in localStorage inside try/catch; protect it with a simple demo login form). " +
            "Put each page's CSS inside a <style> tag and its JavaScript inside a <script> tag in the same file (no style.css, no script.js). " +
            "index.html must read the data the admin panel saves and show it. Add a small 'Admin' link from index.html to admin.html and a 'View site' link from admin.html back to index.html. " +
            "Both pages must be complete, polished and fully working."
        return if (CodingEngine.start(app, full, update)) {
            CodingEngine.autoPreviewRun = CodingEngine.runId
            ok("Website banana shuru ho gaya (index.html + admin.html). Bante hi index.html ka preview apne aap screen par khul jayega, aur Coding tab me poora code bhi milega. " +
                "Agar user bole 'isse hatao / band karo / close karo' to close_website_preview call karna; dobara dekhna chahe to open_website_preview.")
        } else {
            fail("Pehle se ek website generation chal raha hai. Thoda wait karne ko bolo.")
        }
    }

    /** Closes the website preview that opened automatically (or by hand). */
    private fun closeWebsitePreview(): ActionResult =
        if (PreviewHost.dismiss()) ok("Website preview band kar diya.")
        else ok("Preview pehle se band hai.")

    /** Shows the finished index.html preview again. */
    private fun openWebsitePreview(): ActionResult {
        if (!CodingEngine.project.complete) return fail("Abhi koi complete website nahi hai. Pehle build_website se banwao.")
        if (PreviewHost.foreground && PreviewHost.showPreview != null) {
            PreviewHost.showPreview?.invoke()
        } else {
            PreviewHost.pending = true
            launch(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        return ok("Website ka index.html preview khul raha hai.")
    }

    // ------------------------------------------------------------------ lock screen / wake

    /** Wakes the display, but deliberately leaves Android's secure authentication to the user. */
    private fun wakePhoneScreen(holdMs: Long = 2500L): ActionResult {
        val keyguard = app.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        val power = app.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            ?: return fail("Screen wake service available nahi hai")

        if (power.isInteractive && keyguard?.isKeyguardLocked == false) {
            return ok("Phone pehle se unlocked hai.")
        }

        return try {
            @Suppress("DEPRECATION")
            val wakeLock = power.newWakeLock(
                android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "Ultron:WakePhoneScreen"
            )
            // Keep the screen awake briefly so the lock screen remains visible. The timeout
            // releases the wake lock automatically; releasing it immediately can turn the display off.
            wakeLock.acquire(holdMs)
            ok("Screen wake karne ki request bheji. Agar lock screen aaye, to fingerprint, face unlock ya PIN/pattern/password se unlock karein. Phone unlocked hone ki pushti abhi nahi hui hai.")
        } catch (e: Exception) {
            fail("Screen wake nahi ho payi: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Locks the device through the already-enabled Ultron accessibility service. */
    private fun lockPhoneScreen(): ActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return fail("Phone lock action ke liye Android 9 ya newer chahiye. Power button se lock karein.")
        }
        val service = UltronAccessibilityService.instance
            ?: return fail("Ultron Phone Control Accessibility ON nahi hai. Settings > Phone control mein jaakar enable karein.")
        return if (service.performGlobal("lock_screen")) {
            ok("Android ko phone lock karne ki request bhej di.")
        } else {
            fail("Android ne lock-screen action accept nahi kiya. Power button se phone lock karein.")
        }
    }

    /** True only when the screen is on and no lock screen (keyguard) is showing. */
    private fun reallyUnlocked(): Boolean {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager ?: return false
        val power = app.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        return !km.isKeyguardLocked && !km.isDeviceLocked && (power?.isInteractive != false)
    }

    /** Waits up to [ms] for Android to report that the lock screen is gone. */
    private fun waitUnlocked(ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (reallyUnlocked()) return true
            try { Thread.sleep(200) } catch (_: InterruptedException) { return reallyUnlocked() }
        }
        return reallyUnlocked()
    }

    private val UNLOCKED_MSG = "UNLOCK_CONFIRMED: Android ne confirm kiya, phone ab unlock ho gaya hai. User ko ek chhote vakya me bolo: 'Haan, phone unlock ho gaya.'"
    private fun notUnlocked(why: String) =
        fail("UNLOCK_FAILED: $why Phone abhi bhi locked hai. User ko bolo: 'Unlock nahi ho paya, aap manually unlock kar lijiye.' Kabhi mat bolo ki unlock ho gaya.")

    /** Draws the user's saved pattern, then CHECKS with Android that the phone is really unlocked (never guesses). */
    private fun unlockWithConfiguredPattern(): ActionResult {
        if (reallyUnlocked()) return ok("UNLOCK_CONFIRMED: Phone pehle se unlocked hai. User ko bolo: 'Haan, phone unlocked hai.'")
        val p = app.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        val pattern = p.getString("screen_unlock_pattern", "").orEmpty()
        if (pattern.length !in 4..9) return notUnlocked("Pattern save nahi hai (Settings > Screen Lock Automation).")
        val service = UltronAccessibilityService.instance ?: return notUnlocked("Ultron Phone Control Accessibility ON nahi hai.")
        val wake = wakePhoneScreen(15_000L); if (!wake.ok) return notUnlocked("Screen wake nahi hui.")
        return try {
            Thread.sleep(900)
            var lastMsg = ""
            for (attempt in 1..2) {
                if (reallyUnlocked()) return ok(UNLOCKED_MSG)
                // 1) swipe up so the pattern / PIN screen appears
                val dm = app.resources.displayMetrics
                val swipe = android.graphics.Path().apply {
                    moveTo(dm.widthPixels * .5f, dm.heightPixels * .82f)
                    lineTo(dm.widthPixels * .5f, dm.heightPixels * .30f)
                }
                val swipeDone = java.util.concurrent.CountDownLatch(1)
                var swipeCompleted = false
                val swipeGesture = android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(swipe, 0, 450))
                    .build()
                val swipeSent = service.dispatchGesture(swipeGesture, object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) { swipeCompleted = true; swipeDone.countDown() }
                    override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) { swipeDone.countDown() }
                }, null)
                if (!swipeSent) return notUnlocked("Swipe gesture dispatch nahi hua.")
                swipeDone.await(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (!swipeCompleted) { lastMsg = "Lock screen swipe complete nahi hua."; Thread.sleep(700); continue }
                // a plain swipe-lock (no pattern) is already gone now
                if (waitUnlocked(900)) return ok(UNLOCKED_MSG)
                Thread.sleep(500)
                // 2) draw the saved pattern
                val res = service.dispatchConfiguredPattern(
                    pattern,
                    p.getInt("screen_unlock_x", 50) / 100f,
                    p.getInt("screen_unlock_y", 68) / 100f,
                    p.getInt("screen_unlock_size", 38) / 100f,
                    p.getLong("screen_unlock_speed", 900L)
                )
                if (!res.completed) { lastMsg = "Pattern gesture nahi chala: ${res.message}"; Thread.sleep(700); continue }
                // 3) ask Android whether it really unlocked
                if (waitUnlocked(3000)) return ok(UNLOCKED_MSG)
                lastMsg = if (res.gridSource == "fallback") "Pattern lagaya par accept nahi hua (grid ki position theek nahi ho sakti)."
                          else "Pattern lagaya par Android ne accept nahi kiya."
            }
            notUnlocked(lastMsg.ifBlank { "Do koshish ke baad bhi unlock nahi hua." })
        } catch (e: Exception) { notUnlocked("Unlock attempt fail: ${e.message ?: e.javaClass.simpleName}.") }
    }

    // ------------------------------------------------------------------ launching

    internal fun launch(intent: Intent): Boolean {
        UltronOverlayService.hideOrb(app)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            // The accessibility service context is allowed to start activities even when Ultron
            // itself is in the background (after Ultron already opened another app).
            val starter: Context = UltronAccessibilityService.instance ?: app
            starter.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun launchView(uri: Uri, preferredPackage: String?): Boolean {
        if (preferredPackage != null && pm.getLaunchIntentForPackage(preferredPackage) != null) {
            if (launch(Intent(Intent.ACTION_VIEW, uri).setPackage(preferredPackage))) return true
        }
        return launch(Intent(Intent.ACTION_VIEW, uri))
    }

    internal fun needAccessibility(): ActionResult {
        // Take the user straight to the switch (Ultron is in front when the command is given).
        launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        return fail(
            "Accessibility service abhi OFF hai. Accessibility settings khol di hain: " +
                "'Ultron Phone Control' ko ON karna hoga. User ko yehi bolo. " +
                "(Agar option grey ho to App info > 3 dots > Allow restricted settings.)"
        )
    }

    internal fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    // ------------------------------------------------------------------ open app

    internal fun openApp(nameRaw: String): ActionResult {
        val name = nameRaw.trim()
        if (name.isEmpty()) return fail("app_name khali hai")
        val key = norm(name)

        // "Camera" always means Ultron's own in-app camera, never the phone's camera app.
        if (key == "camera" || key.contains("camera") || name.contains("कैमरा")) return openCamera()

        if (key.contains("setting")) {
            return if (launch(Intent(Settings.ACTION_SETTINGS))) ok("Settings khul gayi")
            else fail("Settings khul nahi payi")
        }

        val known: List<String> = when {
            key.contains("whatsapp") && key.contains("business") -> listOf("com.whatsapp.w4b")
            key.contains("whatsapp") -> listOf("com.whatsapp", "com.whatsapp.w4b")
            key == "yt" || key.contains("youtube") -> listOf("com.google.android.youtube")
            key.contains("chrome") || key == "browser" -> listOf("com.android.chrome")
            else -> emptyList()
        }
        for (p in known) {
            val i = pm.getLaunchIntentForPackage(p) ?: continue
            if (launch(i)) return ok("$name khul gaya")
        }

        val pkg = findLauncherPackage(name)
            ?: return fail("'$name' naam ka app is phone me nahi mila")
        val i = pm.getLaunchIntentForPackage(pkg) ?: return fail("'$name' ka launch screen nahi mila")
        return if (launch(i)) ok("$name khul gaya") else fail("'$name' khul nahi paya")
    }

    private fun findLauncherPackage(name: String): String? {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(query, 0)
        val target = norm(name)
        if (target.isEmpty()) return null
        var best: String? = null
        var bestScore = 0
        for (ri in list) {
            val label = norm(ri.loadLabel(pm).toString())
            if (label.isEmpty()) continue
            val score = when {
                label == target -> 3
                label.startsWith(target) -> 2
                label.contains(target) || (label.length >= 3 && target.contains(label)) -> 1
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                best = ri.activityInfo.packageName
            }
        }
        return best
    }

    // ------------------------------------------------------------------ search

    private fun searchInApp(appRaw: String, queryRaw: String): ActionResult {
        val query = queryRaw.trim()
        if (query.isEmpty()) return fail("query khali hai")
        val key = norm(appRaw)
        return when {
            key == "yt" || key.contains("youtube") -> {
                val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
                if (launchView(uri, "com.google.android.youtube")) ok("YouTube par '$query' search khul gaya")
                else fail("YouTube search khul nahi paya")
            }
            key.contains("chrome") || key.contains("google") || key.contains("browser") -> {
                val hasScheme = query.startsWith("http://", true) || query.startsWith("https://", true)
                val looksLikeUrl = hasScheme ||
                    (!query.contains(' ') && query.contains('.') && !query.endsWith("."))
                val uri = if (looksLikeUrl) {
                    Uri.parse(if (hasScheme) query else "https://$query")
                } else {
                    Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))
                }
                if (launchView(uri, "com.android.chrome")) ok("Chrome me '$query' khul gaya")
                else fail("Chrome/browser khul nahi paya")
            }
            key.contains("setting") -> openSettings(query)
            else -> fail("search_in_app sirf youtube, chrome aur settings ke liye hai")
        }
    }

    // ------------------------------------------------------------------ YouTube: search + play

    private fun playYouTube(queryRaw: String): ActionResult {
        val query = queryRaw.trim()
        if (query.isEmpty()) return fail("query khali hai")
        if (pm.getLaunchIntentForPackage(YT_PKG) == null) {
            return fail("YouTube app is phone me install nahi hai, isliye video auto-play nahi ho sakta")
        }
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()

        val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
        if (!launch(Intent(Intent.ACTION_VIEW, uri).setPackage(YT_PKG))) {
            return fail("YouTube search khul nahi paya")
        }
        if (!svc.waitForPackage(YT_PKG, 10000)) return fail("YouTube screen par nahi aaya")
        Thread.sleep(1500) // let the new results page replace whatever YouTube showed before

        val tokens = query.lowercase().split(Regex("\\s+")).map { norm(it) }.filter { it.length >= 2 }
        fun desc(n: AccessibilityNodeInfo) = norm((n.contentDescription ?: n.text ?: "").toString())
        fun score(n: AccessibilityNodeInfo): Int { val d = desc(n); return tokens.count { d.contains(it) } }
        fun isVideoTile(n: AccessibilityNodeInfo): Boolean {
            val raw = (n.contentDescription ?: "").toString().lowercase()
            return raw.contains("play video") &&
                !raw.contains("short") && !raw.contains("sponsored") && !raw.contains("playlist") &&
                !raw.contains("subscribers") && !raw.startsWith("ad ")
        }

        // 1) wait for a result tile that really matches the query (ignores the old screen)
        var tiles: List<AccessibilityNodeInfo> = emptyList()
        val end = System.currentTimeMillis() + 15000
        var strict = true
        while (System.currentTimeMillis() < end) {
            tiles = svc.findNodes(YT_PKG) { isVideoTile(it) }
            if (tiles.any { score(it) > 0 }) break
            // After 9 s accept any first video tile (e.g. titles shown in another script)
            if (tiles.isNotEmpty() && System.currentTimeMillis() > end - 6000) { strict = false; break }
            Thread.sleep(400)
        }
        if (tiles.isEmpty()) return fail("YouTube par search results nahi dikhe (net ya screen check karo)")
        Thread.sleep(600)
        tiles = svc.findNodes(YT_PKG) { isVideoTile(it) }.ifEmpty { tiles } // more results may have loaded

        // 2) best token match wins; ties go to the top-most result
        var best = tiles.first()
        var bestScore = if (strict) score(best) else 0
        for (t in tiles) {
            val sc = score(t)
            if (sc > bestScore) { best = t; bestScore = sc }
        }
        val title = ((best.contentDescription ?: "").toString().split(" - ").firstOrNull() ?: query).trim()

        // 3) open it
        if (!svc.click(best)) return fail("Video par tap nahi ho paya")

        // 4) check that the player opened; if it opened paused, press play
        val ready = svc.waitFor(6000) { svc.findNodes(YT_PKG) { ytPlayerNode(it) }.firstOrNull() }
            ?: return ok("'$title' par tap kar diya, par player khula ya nahi ye confirm nahi ho paya")
        Thread.sleep(1200)
        svc.findNodes(YT_PKG) { n ->
            n.isClickable && (n.contentDescription ?: "").toString().trim().equals("play video", true)
        }.firstOrNull()?.let { svc.click(it) }
        return ok("YouTube par '$title' chal gaya")
    }

    private fun ytPlayerNode(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName.orEmpty()
        val d = (n.contentDescription ?: "").toString().trim().lowercase()
        return id.endsWith(":id/watch_player") || id.endsWith(":id/player_view") ||
            id.endsWith(":id/watch_while_layout") || id.endsWith(":id/player_fragment_container") ||
            d == "minimize" || d == "pause video" || d == "enter fullscreen" || d == "play video"
    }

    // ------------------------------------------------------------------ settings

    private fun openSettings(pageRaw: String): ActionResult {
        val page = pageRaw.trim()
        val tokens = page.lowercase().split(Regex("[^a-z0-9-]+")).filter { it.isNotEmpty() }
        val generic = setOf("settings", "setting", "open", "kholo", "the", "my")
        if (tokens.isEmpty() || tokens.all { it in generic }) {
            return if (launch(Intent(Settings.ACTION_SETTINGS))) ok("Settings khul gayi")
            else fail("Settings khul nahi payi")
        }
        for ((keys, action) in SETTINGS_PAGES) {
            if (tokens.any { it in keys }) {
                if (launch(Intent(action))) return ok("Settings ka '$page' page khul gaya")
                break
            }
        }
        return settingsSearch(page)
    }

    /** Fallback for pages without a direct shortcut: open Settings and type into its search bar. */
    private fun settingsSearch(query: String): ActionResult {
        if (!launch(Intent(Settings.ACTION_SETTINGS))) return fail("Settings khul nahi payi")
        val svc = UltronAccessibilityService.instance
            ?: return ok(
                "Settings khul gayi, lekin '$query' search nahi kar paya kyunki Accessibility OFF hai. " +
                    "User ko bolo Ultron menu se Accessibility ON kare."
            )
        svc.waitForPackage("com.android.settings", 4000)
        Thread.sleep(600)
        val bar = svc.waitFor(3000) {
            svc.findById("com.android.settings:id/search_action_bar")
                ?: svc.findById("com.android.settings:id/search_bar")
                ?: svc.findById("com.android.settings:id/search_view")
                ?: svc.findByText("Search settings")
                ?: svc.findByText("Search")
        } ?: return ok("Settings khul gayi, par search bar nahi mila. User ko khud dhundhna hoga.")
        svc.click(bar)
        Thread.sleep(800)
        return if (svc.typeText(query)) ok("Settings me '$query' search type kar diya")
        else ok("Settings ka search khul gaya par text type nahi ho paya")
    }

    // ------------------------------------------------------------------ WhatsApp

    private class ContactMatch(
        val displayName: String,
        val contactId: Long,
        val numbers: List<Pair<String, String?>> // number, normalized
    )

    private fun ensureContactsPermission(): Boolean {
        if (app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            return true
        }
        (context as? Activity)?.let { act ->
            act.runOnUiThread {
                try {
                    act.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 92)
                } catch (_: Exception) { }
            }
        }
        return false
    }

    private fun contactScore(displayName: String, wanted: String): Int {
        val n = norm(displayName)
        val t = norm(wanted)
        if (t.isEmpty()) return 0
        if (n == t) return 100
        if (n.startsWith(t)) return 80
        if (n.contains(t)) return 60
        val words = wanted.lowercase().split(Regex("\\s+")).map { norm(it) }.filter { it.length >= 2 }
        return words.count { n.contains(it) } * 10
    }

    private fun findContact(wanted: String): ContactMatch? {
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val cols = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID
        )
        val clean = wanted.replace("%", "").replace("_", "").trim()
        val words = clean.split(Regex("\\s+")).filter { it.length >= 2 }
        val probes = (listOf(clean) + words.sortedByDescending { it.length }).distinct()

        for (probe in probes) {
            val rows = ArrayList<Triple<String, Pair<String, String?>, Long>>()
            app.contentResolver.query(
                phone, cols,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$probe%"), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val display = c.getString(0).orEmpty()
                    val number = c.getString(1).orEmpty()
                    val normalized = c.getString(2)
                    rows += Triple(display, Pair(number, normalized), c.getLong(3))
                }
            }
            if (rows.isEmpty()) continue
            val best = rows.maxByOrNull { contactScore(it.first, wanted) } ?: continue
            if (contactScore(best.first, wanted) == 0) continue
            val numbers = rows.filter { it.third == best.third }.map { it.second }.distinct()
            return ContactMatch(best.first, best.third, numbers)
        }
        return null
    }

    /** International digits (no '+') if the saved number carries a country code, else null. */
    private fun internationalDigits(number: String, normalized: String?): String? {
        val raw = (normalized?.takeIf { it.isNotBlank() } ?: number).trim()
        val cleaned = raw.filter { it.isDigit() || it == '+' }
        val digits = when {
            cleaned.startsWith("+") -> cleaned.drop(1)
            cleaned.startsWith("00") -> cleaned.drop(2)
            else -> return null
        }
        return digits.filter { it.isDigit() }.takeIf { it.length in 8..15 }
    }

    private fun whatsappProfileUri(contactId: Long): Uri? {
        app.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID),
            "${ContactsContract.Data.CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?",
            arrayOf(contactId.toString(), WHATSAPP_PROFILE_MIME),
            null
        )?.use { c ->
            if (c.moveToFirst()) return Uri.parse("content://com.android.contacts/data/${c.getLong(0)}")
        }
        return null
    }

    /** Result of [openWhatsAppChat]: which WhatsApp package is on screen, whose chat it is, and whether the text was prefilled. */
    internal class ChatOpen(val pkg: String, val who: String, val prefilled: Boolean)

    /**
     * Opens the chat of a saved contact in WhatsApp (or WhatsApp Business when [preferBusiness]).
     * Returns a [ChatOpen] on success or an [ActionResult] describing what went wrong.
     */
    internal fun openWhatsAppChat(contactRaw: String, message: String, preferBusiness: Boolean = false): Any {
        val contactName = contactRaw.trim()
        if (contactName.isEmpty()) return fail("contact_name khali hai")
        val order = if (preferBusiness) listOf("com.whatsapp.w4b", "com.whatsapp") else listOf("com.whatsapp", "com.whatsapp.w4b")
        val waPkg = order.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
            ?: return fail("WhatsApp is phone me install nahi hai")
        if (UltronAccessibilityService.instance == null) return needAccessibility()
        if (!ensureContactsPermission()) {
            return fail("Contacts permission chahiye. Maine permission popup dikha diya hai; user Allow kare aur command dobara bole.")
        }

        val match = findContact(contactName)
            ?: return fail("'$contactName' naam ka saved contact nahi mila")

        val intl = match.numbers.firstNotNullOfOrNull { internationalDigits(it.first, it.second) }
            ?: run {
                // No country code saved: if WhatsApp has this contact, use its profile entry,
                // otherwise assume the phone's own country code.
                if (whatsappProfileUri(match.contactId) != null) null
                else match.numbers.firstNotNullOfOrNull { localToInternational(it.first) }
            }
        val prefilled = intl != null && message.isNotEmpty()
        val intent: Intent = if (intl != null) {
            val url = "https://wa.me/$intl" + if (message.isNotEmpty()) "?text=" + Uri.encode(message) else ""
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(waPkg)
        } else {
            val uri = whatsappProfileUri(match.contactId)
                ?: return fail(
                    "'${match.displayName}' ka number country code ke bina saved hai aur WhatsApp par nahi mila. " +
                        "Contact me +91 jaisa country code add karna hoga."
                )
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, WHATSAPP_PROFILE_MIME).setPackage(waPkg)
        }
        if (!launch(intent)) return fail("WhatsApp chat khul nahi payi")
        return ChatOpen(waPkg, match.displayName, prefilled)
    }

    internal fun sendWhatsApp(contactRaw: String, messageRaw: String, preferBusiness: Boolean = false): ActionResult {
        val contactName = contactRaw.trim()
        val message = messageRaw.trim()
        if (contactName.isEmpty()) return fail("contact_name khali hai")
        if (message.isEmpty()) return fail("message khali hai")
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()
        return when (val o = openWhatsAppChat(contactName, message, preferBusiness)) {
            is ActionResult -> o
            is ChatOpen -> fillAndSend(svc, o.pkg, message, o.who, o.prefilled)
            else -> fail("WhatsApp chat khul nahi payi")
        }
    }

    private fun defaultCallingCode(): String? {
        val iso = try {
            (app.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)
                ?.let { it.simCountryIso?.takeIf { c -> c.isNotBlank() } ?: it.networkCountryIso }
        } catch (_: Exception) { null }
        val country = (iso?.takeIf { it.isNotBlank() } ?: Locale.getDefault().country).uppercase()
        return when (country) {
            "IN" -> "91"; "US", "CA" -> "1"; "GB" -> "44"; "PK" -> "92"; "BD" -> "880"
            "NP" -> "977"; "LK" -> "94"; "AE" -> "971"; "SA" -> "966"; "AU" -> "61"
            else -> null
        }
    }

    private fun localToInternational(number: String): String? {
        val code = defaultCallingCode() ?: return null
        val digits = number.filter { it.isDigit() }.trimStart('0')
        return if (digits.length in 7..11) code + digits else null
    }

    private fun fillAndSend(
        svc: UltronAccessibilityService, pkg: String, message: String, who: String, prefilled: Boolean
    ): ActionResult {
        if (!svc.waitForPackage(pkg, 8000)) return fail("WhatsApp screen par nahi aaya")

        fun entryNode() = svc.findById("$pkg:id/entry", pkg) ?: svc.findEditable(pkg)

        // WhatsApp may have been open on another chat: make sure the NEW chat is on screen
        // before typing, otherwise the message would go to the wrong person.
        if (prefilled) {
            svc.waitFor(5000) {
                entryNode()?.takeIf { it.text?.toString().orEmpty().trim() == message }
            }
        } else {
            val wanted = norm(who)
            svc.waitFor(5000) {
                svc.findById("$pkg:id/conversation_contact_name", pkg)
                    ?.takeIf { norm(it.text?.toString().orEmpty()).let { n -> n.isNotEmpty() && wanted.contains(n) || n.contains(wanted) } }
            }
        }
        val entry = svc.waitFor(8000) { entryNode() }
            ?: return fail("Chat ka message box nahi mila (shayad ye number WhatsApp par nahi hai)")
        Thread.sleep(500)

        if (entry.text?.toString().orEmpty().trim() != message) {
            val field = entryNode() ?: entry
            if (!svc.setText(field, message)) return fail("Message type nahi ho paya")
            Thread.sleep(600)
        }

        fun sendNode() = svc.findById("$pkg:id/send", pkg) ?: svc.findByText("Send", pkg)
        var attempts = 0
        while (attempts < 2) {
            val send = svc.waitFor(4000) { sendNode() }
                ?: return fail("WhatsApp ka Send button nahi mila")
            if (!svc.click(send)) return fail("Send button dab nahi paya")
            // Sent = the typed text is gone from the message box.
            val sent = svc.waitFor(2500) {
                val e = entryNode()
                if (e == null || e.text?.toString().orEmpty().trim() != message) e else null
            }
            if (sent != null) return ok("'$who' ke chat me message likh kar Send dabaya")
            attempts++
        }
        return fail("Send dabaya par message gaya ya nahi confirm nahi ho paya")
    }

    // ------------------------------------------------------------------ system buttons

    private fun pressSystemButton(button: String): ActionResult {
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()
        if (Build.VERSION.SDK_INT < 28 &&
            (button.lowercase().contains("lock") || button.lowercase().contains("screenshot"))
        ) {
            return fail("Ye action Android 9+ par hi chalta hai")
        }
        val done = svc.performGlobal(button)
        // For HOME, do not show the orb immediately. The accessibility service
        // confirms that the real launcher is actually in the foreground and then
        // makes the overlay visible. This prevents the orb from appearing inside Ultron
        // or over the previous app during the transition.
        if (done && button.lowercase().contains("home")) {
            UltronOverlayService.start(app)
        }
        return if (done) ok("'$button' ho gaya")
        else fail("'$button' nahi ho paya (valid: back, home, recents, notifications, quick_settings, lock_screen, screenshot, power_menu)")
    }

    // ------------------------------------------------------------------ volume

    private fun controlVolume(args: JSONObject): ActionResult {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when (args.optString("stream", "media").lowercase()) {
            "ring", "ringtone" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            "call", "voice" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val steps = args.optInt("steps", 2).coerceIn(1, 15)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)

        when (args.optString("action").lowercase().trim()) {
            "up", "increase", "raise" ->
                repeat(steps) { am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            "down", "decrease", "lower" ->
                repeat(steps) { am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
            "mute" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            "unmute" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            "max" -> am.setStreamVolume(stream, max, AudioManager.FLAG_SHOW_UI)
            "min" -> am.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
            "set" -> {
                val percent = args.optInt("level_percent", -1)
                if (percent !in 0..100) return fail("level_percent 0 se 100 ke beech chahiye")
                am.setStreamVolume(stream, (percent * max + 50) / 100, AudioManager.FLAG_SHOW_UI)
            }
            else -> return fail("action up, down, mute, unmute, max, min ya set hona chahiye")
        }
        val now = am.getStreamVolume(stream) * 100 / max
        return ok("Volume ab lagbhag $now% hai")
    }

    // ------------------------------------------------------------------ on-screen actions

    private fun clickOnScreen(text: String): ActionResult {
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()
        if (text.isBlank()) return fail("text khali hai")
        val node = svc.findByText(text) ?: return fail("Screen par '$text' nahi dikha")
        val shown = (node.text ?: node.contentDescription ?: text).toString()
        if (AutomationEngine.isSensitive(text) || AutomationEngine.isSensitive(shown)) {
            return ConfirmationGate.guard(app, "Screen par '$shown' dabaun?", null) {
                val again = svc.findByText(text)
                if (again != null && svc.click(again)) ok("'$shown' par tap kar diya") else fail("'$shown' par tap nahi ho paya")
            }
        }
        return if (svc.click(node)) ok("'$text' par tap kar diya") else fail("'$text' par tap nahi ho paya")
    }

    private fun typeText(text: String): ActionResult {
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()
        if (text.isEmpty()) return fail("text khali hai")
        auto.typeIntoFilesDialog(text)?.let { return it }
        // fill_form just put this text into its own field: typing it again lands in the last focused field (duplicate name).
        if (FormAssist.wasJustFilled(text)) return ok("Ye text abhi form ke sahi field me bhara ja chuka hai, dobara type nahi kiya.")
        return if (svc.typeText(text)) ok("Text type kar diya")
        else fail("Screen par koi text box nahi mila jisme type ho sake")
    }

    private fun scrollScreen(direction: String): ActionResult {
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()
        return if (svc.scroll(direction)) ok("Scroll $direction ho gaya")
        else fail("Is screen par scroll hone wali cheez nahi mili")
    }

    private fun readScreen(): ActionResult {
        val svc = UltronAccessibilityService.instance ?: return needAccessibility()
        val text = svc.readScreen()
        return if (text.isBlank()) fail("Screen ka text padh nahi paya")
        else ok("Screen par ye dikh raha hai: $text")
    }

    // ------------------------------------------------------------------ flashlight

    private fun flashlight(on: Boolean): ActionResult {
        val cm = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return fail("Is phone me flashlight nahi mili")
        cm.setTorchMode(id, on)
        return ok(if (on) "Flashlight ON" else "Flashlight OFF")
    }

    // ------------------------------------------------------------------ quick everyday intents

    private fun requestPerm(perm: String, code: Int) {
        (context as? Activity)?.let { act ->
            act.runOnUiThread { try { act.requestPermissions(arrayOf(perm), code) } catch (_: Exception) { } }
        }
    }

    /**
     * Calls by number OR saved contact name. Previously only a raw number worked, so "Mummy ko call karo"
     * opened an empty dialer, and CALL_PHONE was never requested so a direct call could never start.
     */
    private fun makePhoneCall(numberRaw: String, contactName: String, direct: Boolean): ActionResult {
        var number = numberRaw.trim()
        var who = ""
        if (number.isEmpty() && contactName.isNotBlank()) {
            if (!ensureContactsPermission()) {
                return fail("Contacts permission chahiye. Maine popup dikha diya hai; user Allow kare aur command dobara bole.")
            }
            val match = findContact(contactName.trim())
                ?: return fail("'${contactName.trim()}' naam ka saved contact nahi mila")
            number = match.numbers.firstOrNull()?.first.orEmpty()
            who = match.displayName
            if (number.isBlank()) return fail("$who ke contact me phone number nahi hai")
        }
        if (number.isEmpty()) return fail("phone number ya contact name chahiye")
        // keep digits, +, * and # (USSD); drop spaces/dashes/brackets
        number = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (number.isEmpty()) return fail("phone number galat hai")
        val label = if (who.isNotEmpty()) "$who ($number)" else number
        val uri = Uri.parse("tel:" + Uri.encode(number))

        if (!direct) {
            return if (launch(Intent(Intent.ACTION_DIAL, uri))) ok("Dialer me $label khol diya") else fail("Phone dialer khul nahi paya")
        }
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestPerm(Manifest.permission.CALL_PHONE, 94)
            val dial = launch(Intent(Intent.ACTION_DIAL, uri))
            return if (dial) ok("Call permission nahi mili, isliye $label ka number dialer me khol diya. Allow karne ke baad agli baar seedha call lagega.")
            else fail("Call permission chahiye; popup dikha diya hai, Allow karke dobara bolo")
        }
        return if (launch(Intent(Intent.ACTION_CALL, uri))) ok("$label ko call laga raha hoon")
        else if (launch(Intent(Intent.ACTION_DIAL, uri))) ok("Seedha call nahi lag paya, $label dialer me khol diya")
        else fail("Phone dialer khul nahi paya")
    }

    private fun composeSms(numberRaw: String, message: String, contactName: String = ""): ActionResult {
        var number = numberRaw.trim()
        if (number.isEmpty() && contactName.isNotBlank()) {
            if (!ensureContactsPermission()) return fail("Contacts permission chahiye. Popup dikha diya hai; Allow karke dobara bolo.")
            val m = findContact(contactName.trim()) ?: return fail("'${contactName.trim()}' naam ka saved contact nahi mila")
            number = m.numbers.firstOrNull()?.first.orEmpty()
        }
        number = number.filter { it.isDigit() || it == '+' }
        if (number.isEmpty()) return fail("phone number ya contact name chahiye")
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).apply {
            putExtra("sms_body", message)
        }
        return if (launch(i)) ok("SMS compose screen khol di") else fail("SMS app khul nahi payi")
    }

    // ---- small everyday helpers

    private fun setTimer(seconds: Int, label: String): ActionResult {
        if (seconds <= 0) return fail("timer ka time (seconds) chahiye")
        val i = Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
            .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
        return if (launch(i)) ok("${seconds / 60} min ${seconds % 60} sec ka timer laga diya") else fail("Timer set nahi ho paya")
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): ActionResult {
        if (hour !in 0..23 || minute !in 0..59) return fail("alarm ka time galat hai")
        val i = Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
            .putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour)
            .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
        return if (launch(i)) ok("Alarm %02d:%02d par set kar diya".format(hour, minute)) else fail("Alarm set nahi ho paya")
    }

    private fun batteryStatus(): ActionResult {
        val b = app.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return fail("Battery info nahi mili")
        val level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
        val st = b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        val charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        return ok("Battery $pct% hai" + if (charging) " aur charge ho rahi hai" else "")
    }

    // ---- favourite song / music / saved social links

    private fun settingsPrefs() = app.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)

    private fun musicPackage(appName: String): String? = when (appName.trim().lowercase()) {
        "youtube music", "yt music", "ytmusic" -> "com.google.android.apps.youtube.music"
        "spotify" -> "com.spotify.music"
        "youtube" -> YT_PKG
        else -> null
    }

    /** Plays the link saved as favourite song (any YouTube / YT Music / Spotify / other link), or searches its saved name. */
    private fun playFavoriteSong(appName: String): ActionResult {
        val saved = settingsPrefs().getString("fav_song", "").orEmpty().trim()
        if (saved.isEmpty()) return fail("Favourite song save nahi hai. Home ke top-right ke \u266A icon se link/naam save karo, ya bolo 'favourite song ye hai ...'.")
        return if (saved.startsWith("http://", true) || saved.startsWith("https://", true)) {
            val pkg = musicPackage(appName)
            if (launchView(Uri.parse(saved), pkg)) ok("Favourite song chala diya") else fail("Song ka link khul nahi paya")
        } else playMusic(saved, appName)
    }

    private fun saveFavoriteSong(song: String): ActionResult {
        val v = song.trim()
        if (v.isEmpty()) return fail("song ka link ya naam chahiye")
        settingsPrefs().edit().putString("fav_song", v).apply()
        return ok("Favourite song save kar liya: $v")
    }

    /** Plays a song by link or name. app = "youtube music" / "spotify" / "youtube" (optional). */
    private fun playMusic(queryRaw: String, appName: String): ActionResult {
        val q = queryRaw.trim()
        if (q.isEmpty()) return fail("gaane ka naam ya link chahiye")
        val pkg = musicPackage(appName)
        if (q.startsWith("http://", true) || q.startsWith("https://", true)) {
            return if (launchView(Uri.parse(q), pkg)) ok("Gaana chala diya") else fail("Link khul nahi paya")
        }
        if (pkg == null || pkg == YT_PKG) return playYouTube(q)
        // Music apps handle the standard "play from search" request themselves.
        val i = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(pkg)
            putExtra(android.app.SearchManager.QUERY, q)
            putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        }
        if (launch(i)) return ok("'$q' play karne ke liye ${appName.trim()} khol diya")
        return playYouTube(q)
    }

    private fun openSocialLink(platformRaw: String): ActionResult {
        val p = platformRaw.trim().lowercase()
        if (p !in SocialAnalyzer.PLATFORMS) return fail("platform youtube, instagram, facebook ya telegram me se chahiye")
        val raw = settingsPrefs().getString("social_$p", "").orEmpty().trim()
        if (raw.isEmpty()) return fail("$p ka link save nahi hai. Home ke top-right icon se save karo.")
        val link = SocialAnalyzer.normalize(p, raw) ?: return fail("$p ka saved link sahi nahi hai")
        return if (launchView(Uri.parse(link), null)) ok("$p khol diya") else fail("$p khul nahi paya")
    }

    private fun navigateTo(place: String): ActionResult {
        if (place.isBlank()) return fail("jagah ka naam chahiye")
        val uri = Uri.parse("google.navigation:q=" + Uri.encode(place.trim()))
        val i = Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.apps.maps")
        if (launch(i)) return ok("Maps me '$place' ka rasta khol diya")
        return if (launchView(Uri.parse("geo:0,0?q=" + Uri.encode(place.trim())), null)) ok("Map me '$place' khol diya") else fail("Maps khul nahi paya")
    }

    private fun openUrl(urlRaw: String): ActionResult {
        val raw = urlRaw.trim()
        if (raw.isEmpty()) return fail("URL khali hai")
        val uri = Uri.parse(if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw")
        return if (launchView(uri, "com.android.chrome")) ok("Website khol di") else fail("Website khul nahi payi")
    }

    private fun shareText(text: String, title: String): ActionResult {
        if (text.isBlank()) return fail("share text khali hai")
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_TITLE, title.ifBlank { "Share with" })
        }
        return if (launch(Intent.createChooser(i, title.ifBlank { "Share with" }))) ok("Share sheet khol di") else fail("Share sheet khul nahi payi")
    }

    /** Opens ULTRON's own camera screen (live vision). It stays open until the user says to close it (close_camera). */
    private fun openCamera(): ActionResult {
        val i = Intent(app, CameraActivity::class.java)
            .putExtra(CameraActivity.EXTRA_AUTO, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return if (launch(i)) ok("Ultron ka apna camera khul raha hai aur on rahega. Abhi kuch mat bolo: camera ke frames aate hi ek message aayega, tab jo dikh raha hai use dekh kar jawab dena. Camera tab tak khula rahega jab tak user 'camera band karo' na bole; tab close_camera call karna.")
        else fail("Ultron ka camera khul nahi paya")
    }

    /** Closes Ultron's own camera screen and goes back to Ultron Home (user said e.g. "camera band karo"). */
    private fun closeCamera(): ActionResult =
        if (CameraActivity.closeFromVoice()) ok("Camera band ho gaya aur Ultron Home par wapas aa gayi. Ek chhota sa confirm bolo.")
        else ok("Camera pehle se band hai.")

    private fun openGallery(): ActionResult {
        // 1) the device's default gallery app, 2) generic image viewer on the media store as a fallback
        val main = try { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY) } catch (_: Exception) { null }
        // resolveActivity() is unreliable under Android 11+ package visibility, so just try to launch it.
        if (main != null && launch(main)) return ok("Gallery/Photos khol di")
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
        }
        return if (launch(i)) ok("Gallery/Photos khol di") else fail("Gallery khul nahi payi")
    }

    private fun openContacts(): ActionResult {
        // ContactsContract is the supported URI; the old content://contacts/people is unreliable on modern Android.
        val i = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
        return if (launch(i)) ok("Contacts khol diye") else fail("Contacts khul nahi paye")
    }

    // ------------------------------------------------------------------ Gemini tool definitions

    companion object {
        private const val YT_PKG = "com.google.android.youtube"
        private const val WHATSAPP_PROFILE_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.profile"

        private val SETTINGS_PAGES: List<Pair<Set<String>, String>> = listOf(
            setOf("wifi", "wi-fi", "wlan") to "android.settings.WIFI_SETTINGS",
            setOf("bluetooth") to "android.settings.BLUETOOTH_SETTINGS",
            setOf("display", "brightness") to "android.settings.DISPLAY_SETTINGS",
            setOf("sound", "volume", "ringtone") to "android.settings.SOUND_SETTINGS",
            setOf("battery") to "android.settings.BATTERY_SAVER_SETTINGS",
            setOf("apps", "app", "applications") to "android.settings.APPLICATION_SETTINGS",
            setOf("location", "gps") to "android.settings.LOCATION_SOURCE_SETTINGS",
            setOf("accessibility") to "android.settings.ACCESSIBILITY_SETTINGS",
            setOf("airplane", "flight") to "android.settings.AIRPLANE_MODE_SETTINGS",
            setOf("storage") to "android.settings.INTERNAL_STORAGE_SETTINGS",
            setOf("date", "time") to "android.settings.DATE_SETTINGS",
            setOf("language") to "android.settings.LOCALE_SETTINGS",
            setOf("nfc") to "android.settings.NFC_SETTINGS",
            setOf("about", "device") to "android.settings.DEVICE_INFO_SETTINGS",
            setOf("security") to "android.settings.SECURITY_SETTINGS",
            setOf("privacy") to "android.settings.PRIVACY_SETTINGS",
            setOf("developer") to "android.settings.APPLICATION_DEVELOPMENT_SETTINGS",
            setOf("network", "data", "sim", "mobile") to "android.settings.WIRELESS_SETTINGS",
            setOf("vpn") to "android.settings.VPN_SETTINGS",
            setOf("keyboard", "input") to "android.settings.INPUT_METHOD_SETTINGS",
            setOf("hotspot", "tethering") to "android.settings.TETHER_SETTINGS"
        )

        /** true = "Ultron, unlock karo" by voice works (anyone saying the wake name can wake Ultron). */
        const val ALLOW_VOICE_UNLOCK = true

        /** false = Ultron works on the lock screen too (owner's choice). true = refuse everything while the phone is locked. */
        const val BLOCK_WHEN_LOCKED = false

        /** Harmless tools that never need the owner's voice (voice lock). Everything else is checked by [VoiceLock.allowTool]. */
        private val VOICE_FREE_TOOLS = setOf("battery_status", "control_volume", "flashlight", "set_timer", "set_alarm", "close_camera", "close_website_preview", "end_session")

        /** Only these still work while the phone is locked. Everything else needs the owner to unlock first. */
        private val SAFE_WHEN_LOCKED = setOf(
            "confirm_action", "get_my_location", "battery_status", "set_timer", "set_alarm", "control_volume", "wake_phone", "flashlight"
        )

        /** Automation tools that send things to other people: fingerprint/PIN first. */
        private val SENSITIVE_AUTOMATION = setOf(
            "whatsapp_send_media", "whatsapp_status_text", "whatsapp_status_media", "instagram_story", "facebook_story"
        )

        /** Appended to the existing system prompt (ApiConfig stays untouched). */
        /** Used instead of TOOL_PROMPT while no valid access key is active. */
        const val LOCKED_PROMPT = "\n\nCHAT-ONLY MODE (very important): The user has NOT unlocked Ultron with an access key, so you have NO tools and cannot do anything on the phone. " +
            "You can only talk, answer questions and keep the user company. If the user asks you to open an app, call, message, play something, control the phone, build a website, " +
            "reply to messages or do ANY task, do not pretend and never say you did it. Say in one short friendly sentence (in your normal style) that right now you can only talk, and that " +
            "the full version unlocks when they enter the Access key in Settings (key is available on the Ultron website). Then continue the chat normally."

        const val TOOL_PROMPT = "\n\nPHONE CONTROL: You can control this Android phone with the provided functions " +
            "(on an unlock request, call unlock_phone immediately so Ultron attempts the saved pattern from Screen Lock Automation; do not merely tell the user to unlock manually. For wake-only requests call wake_phone. Android may reject accessibility gestures, so report the actual result honestly. Also open apps, search in YouTube / Chrome / Settings, WhatsApp message to a saved contact, " +
            "play a song or video on YouTube (play_youtube plays it automatically), " +
            "Back / Home / Recent apps, volume, flashlight, Ultron's own camera (open_camera: for \"camera kholo / camera on karo\" or \"ye dekho Ultron\"; it stays on until the user says \"camera band karo\", then call close_camera; every time the user asks to turn it on again, call open_camera again; never the phone camera app), gallery, contacts, dialer, SMS compose, website opening and Android share sheet, tap / type / scroll on screen). " +
            "When the user asks for such an action, call the matching function right away instead of only talking about it. " +
            "Say a very short confirmation only AFTER the function result says ok. " +
            "If the result is an error, tell the user briefly and clearly what went wrong (for example Accessibility is OFF). For unlock_phone, attempt the configured pattern gesture if enabled and never claim unlock success without confirmation; wake_phone only wakes the screen. " +
            "Before sending a WhatsApp message make sure you clearly heard the contact name and the exact message; " +
            "if unsure, ask once. For 'play X on YouTube' always call play_youtube, never search_in_app. Use read_screen only when the user asks what is on the screen. " +
            "WEBSITES AND GAMES: You CAN build websites, web pages and browser games. When the user asks for one, call build_website right away with their full request (never say you cannot build a website), then confirm in one short sentence that it is being built. A website is built as index.html + admin.html and the index.html preview opens on screen by itself when ready. If the user says to remove/close/hide that preview (hatao, band karo, close karo), call close_website_preview; if they want to see it again, call open_website_preview." + AutomationEngine.PROMPT + LocationTools.PROMPT + FormAssist.PROMPT + ScreenIntelligence.PROMPT

        private fun str(desc: String): JSONObject =
            JSONObject().put("type", "STRING").put("description", desc)

        private fun int(desc: String): JSONObject =
            JSONObject().put("type", "INTEGER").put("description", desc)

        private fun bool(desc: String): JSONObject =
            JSONObject().put("type", "BOOLEAN").put("description", desc)

        private fun fn(
            name: String,
            description: String,
            props: JSONObject? = null,
            required: List<String> = emptyList()
        ): JSONObject {
            val o = JSONObject().put("name", name).put("description", description)
            if (props != null) {
                o.put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", props)
                        .put("required", JSONArray(required))
                )
            }
            return o
        }

        fun functionDeclarations(): JSONArray {
            val all = baseDeclarations()
            val extra = AutomationEngine.declarations()
            for (i in 0 until extra.length()) all.put(extra.get(i))
            val assist = FormAssist.declarations()
            for (i in 0 until assist.length()) all.put(assist.get(i))
            val screenTools = ScreenIntelligence.declarations()
            for (i in 0 until screenTools.length()) all.put(screenTools.get(i))
            return all
        }

        private fun baseDeclarations(): JSONArray = JSONArray()
            .put(
                fn(
                    "lock_phone",
                    "Lock the phone screen using Android's supported accessibility lock action. If Ultron Phone Control is not enabled or Android rejects the action, explain the actual error. Never claim success without a successful action result."
                )
            )
            .put(
                fn(
                    "unlock_phone",
                    "For any request to unlock the phone, immediately call unlock_phone; do not only give verbal instructions. It will attempt the saved pattern configured in Ultron Settings. Use wake_phone only when the user explicitly asks to wake/turn on the screen. Report the tool result honestly and never claim success without confirmation.",
                )
            )
            .put(
                fn(
                    "open_app",
                    "Open an installed app by its name, e.g. WhatsApp, YouTube, Chrome, Settings, Gallery. (For the camera use open_camera.)",
                    JSONObject().put("app_name", str("App name in English, e.g. 'WhatsApp'")),
                    listOf("app_name")
                )
            )
            .put(
                fn(
                    "search_in_app",
                    "Search inside an app: 'youtube' (only shows the results list, does NOT play; to play a video use play_youtube), 'chrome' (Google search, or open a website if the query is a URL) or 'settings' (a setting).",
                    JSONObject()
                        .put("app", str("One of: youtube, chrome, settings"))
                        .put("query", str("What to search for")),
                    listOf("app", "query")
                )
            )
            .put(
                fn(
                    "play_youtube",
                    "Search YouTube and PLAY the best matching video automatically. Use this whenever the user says play / chalao / laga do / sunao a song or video on YouTube.",
                    JSONObject().put("query", str("Song or video to play, e.g. 'Arijit Singh Tum Hi Ho'")),
                    listOf("query")
                )
            )
            .put(
                fn(
                    "open_settings",
                    "Open a specific Android settings page such as wifi, bluetooth, display, sound, battery, location, apps, storage, language, accessibility, hotspot.",
                    JSONObject().put("page", str("Settings page or topic, e.g. 'wifi'")),
                    listOf("page")
                )
            )
            .put(
                fn(
                    "send_whatsapp_message",
                    "Send a WhatsApp text message to a contact saved on this phone. Looks the contact up by name, opens the chat, types the message and presses Send.",
                    JSONObject()
                        .put("contact_name", str("Name of the saved contact, as the user said it"))
                        .put("message", str("Exact message text to send")),
                    listOf("contact_name", "message")
                )
            )
            .put(
                fn(
                    "press_system_button",
                    "Press a system navigation button.",
                    JSONObject().put(
                        "button",
                        str("One of: back, home, recents, notifications, quick_settings, lock_screen, screenshot, power_menu")
                    ),
                    listOf("button")
                )
            )
            .put(
                fn(
                    "control_volume",
                    "Change the phone volume.",
                    JSONObject()
                        .put("action", str("One of: up, down, mute, unmute, max, min, set"))
                        .put("steps", int("How many volume steps for up/down (default 2)"))
                        .put("level_percent", int("Target volume 0-100, only for action 'set'"))
                        .put("stream", str("media (default), ring, alarm, notification or call")),
                    listOf("action")
                )
            )
            .put(
                fn(
                    "click_on_screen",
                    "Tap a button or item on the current screen that shows the given text or label.",
                    JSONObject().put("text", str("Visible text or content description of the item to tap")),
                    listOf("text")
                )
            )
            .put(
                fn(
                    "type_text",
                    "Type text into the currently focused (or first) text box on screen.",
                    JSONObject().put("text", str("Text to type")),
                    listOf("text")
                )
            )
            .put(
                fn(
                    "scroll_screen",
                    "Scroll the current screen.",
                    JSONObject().put("direction", str("down (default) or up")),
                    listOf("direction")
                )
            )
            .put(
                fn(
                    "read_screen",
                    "Read the visible text of the current screen. Only use when the user asks what is on the screen."
                )
            )
            .put(
                fn(
                    "flashlight",
                    "Turn the flashlight (torch) on or off.",
                    JSONObject().put("on", bool("true to turn on, false to turn off")),
                    listOf("on")
                )
            )
            .put(fn(
                "make_phone_call",
                "Call a person. Pass contact_name for a saved contact (e.g. 'Mummy') or number for a raw number. direct=true (default) places the call immediately; use direct=false only if the user just wants the dialer opened.",
                JSONObject().put("number", str("Phone number (optional if contact_name given)")).put("contact_name", str("Saved contact name to call")).put("direct", bool("true = call now (default), false = only open dialer")),
                listOf()
            ))
            .put(fn(
                "compose_sms",
                "Open the SMS compose screen with a number and prefilled message; do not press Send automatically.",
                JSONObject().put("number", str("Phone number (optional if contact_name given)")).put("contact_name", str("Saved contact name")).put("message", str("Message text")),
                listOf("message")
            ))
            .put(fn(
                "open_url",
                "Open a website URL in Chrome/browser.",
                JSONObject().put("url", str("Website URL")),
                listOf("url")
            ))
            .put(fn(
                "build_website",
                "Build a complete working website or browser game (HTML/CSS/JS) with Ultron's Coding mode. Use this whenever the user asks to make/create/build a website, web page, landing page, portfolio, web app or browser game. Never say you cannot build websites.",
                JSONObject()
                    .put("request", str("Full description of the website/game to build, in the user's own words plus any details they gave"))
                    .put("update", bool("true only if the user wants to modify the website already built in Coding mode; false for a new one")),
                listOf("request")
            ))
            .put(fn(
                "share_text",
                "Open Android's share sheet with text. Do not choose a recipient automatically.",
                JSONObject().put("text", str("Text to share")).put("title", str("Share sheet title")),
                listOf("text")
            ))
            .put(fn("play_favorite_song", "Play the user's saved favourite song (they say e.g. 'mera favourite song bajao'). Works with YouTube / YouTube Music / Spotify links, or a saved song name. Optionally pass app if the user names one.",
                JSONObject().put("app", str("Optional: youtube, youtube music or spotify"))))
            .put(fn("play_music", "Play any song by name or link on YouTube, YouTube Music or Spotify.",
                JSONObject().put("query", str("Song name or link")).put("app", str("Optional: youtube, youtube music or spotify")),
                listOf("query")))
            .put(fn("save_favorite_song", "Save a song link or name as the user's favourite song.",
                JSONObject().put("song", str("Song link or name")), listOf("song")))
            .put(fn("open_social_link", "Open the user's saved YouTube / Instagram / Facebook / Telegram profile link.",
                JSONObject().put("platform", str("youtube, instagram, facebook or telegram")), listOf("platform")))
            .put(fn("set_timer", "Start a countdown timer.",
                JSONObject().put("seconds", JSONObject().put("type", "INTEGER").put("description", "Timer length in seconds")).put("label", str("Optional label")),
                listOf("seconds")))
            .put(fn("set_alarm", "Set an alarm at a 24-hour time.",
                JSONObject().put("hour", JSONObject().put("type", "INTEGER").put("description", "Hour 0-23")).put("minute", JSONObject().put("type", "INTEGER").put("description", "Minute 0-59")).put("label", str("Optional label")),
                listOf("hour", "minute")))
            .put(fn("battery_status", "Tell the battery percentage and whether the phone is charging."))
            .put(fn("navigate_to", "Start live Google Maps navigation from the user's current location to a place. Use for 'Delhi/Kerala/Gujarat jana hai', 'rasta dikhao', 'live location set karo' (destination). Also understands saved places like home/office.",
                JSONObject().put("place", str("Destination name, address or a saved place name"))
                    .put("mode", str("driving (default), two_wheeler, walking, bicycling or transit"))
                    .put("avoid_tolls", bool("true to avoid toll roads")),
                listOf("place")))
            .put(fn("open_camera", "Open ULTRON's own in-app camera so you can SEE through it. Call it EVERY time the user says things like \"camera kholo / camera on karo / camera open karo\" (even if you opened it before) or \"ye dekho Ultron / dekho / look at this / ye kya hai\". The camera stays on after you answer, until the user asks to close it. This never opens the phone's own camera app. Never call it on your own."))
            .put(fn("close_camera", "Close ULTRON's in-app camera and return to Ultron Home. Call it when the user says things like \"camera band karo / camera off karo / camera hatao / ye band karo\" while the camera is open."))
            .put(fn("close_website_preview", "Close the website preview (index.html) that Ultron showed on screen after building a website. Call it when the user says things like \"isse hatao / ye hatao / preview band karo / close karo\"."))
            .put(fn("open_website_preview", "Show the finished website's index.html preview on screen again. Call it when the user asks to see / open the website preview again."))
            .put(fn("open_gallery", "Open the phone photo gallery/Photos app."))
            .put(fn("open_contacts", "Open the phone Contacts app."))
            .also { LocationTools.declarations(it) }
    }
}
