package com.ultron.assistant

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.PointF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.ExifInterface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Ultron UI - premium glassmorphism redesign.
 * UI only: UltronLiveClient / ActionExecutor / API-key + voice logic are untouched and driven through the same calls as before.
 */
class MainActivity : Activity(), UltronLiveClient.Listener {
    override fun context(): Context = this

    private enum class Page { HOME, CHAT, THEMES, SETTINGS, API, CREATOR, WAKE, CAMERA } // CAMERA opens its own activity; it is never a page in `pages`

    // ---- core state (unchanged behaviour) ----
    private lateinit var client: UltronLiveClient
    private lateinit var prefs: SharedPreferences
    private var active = false
    private val handler = Handler(Looper.getMainLooper())
    private val pendingMessages = ArrayList<IncomingMessage>()

    // ---- theme system ----
    private val themes = UltronThemes.all
    private var themeIndex = 0
    private var cur: UltronTheme = UltronThemes.Aurora
    private val binders = ArrayList<(UltronTheme) -> Unit>()
    private var themeAnim: ValueAnimator? = null
    private var themeTab = 0
    private var orbStyleIndex = 4
    private var micStyleIndex = 0
    private var avatarCircle = -1 // -1 = Original Ultron character (default), 0..1 = particle sphere, 2..13 = Ultron logo orb (12 designs)
    private var homeVisualMode = 0 // 0 = original Ultron avatar (default), 1 = particle sphere, 2 = full-screen logo orb
    private var themeTabContent: LinearLayout? = null
    private lateinit var themeTabs: LinearLayout
    private lateinit var homeEnergyOrb: ParticleSphereView
    private lateinit var homeLogoOrb: LogoOrbView   // full-screen layer behind Home: its waves/ripples reach every corner of the phone
    private val orbLocStage = IntArray(2)
    private val orbLocLayer = IntArray(2)
    private val orbCenterPt = PointF()

    // ---- views ----
    private lateinit var root: FrameLayout
    private lateinit var aurora: AuroraBackgroundView
    private lateinit var pagesHost: FrameLayout
    private lateinit var navBar: FrameLayout
    private lateinit var micButton: EnergyCoreView
    private lateinit var micOrb: PremiumAvatarOrbView   // energy-circle mic (no mic icon), replaces micButton when chosen
    private var micChoice = 0                           // 0 = classic mic, 1..3 = energy circle mics
    private lateinit var logoMic: LogoMicView          // 9 premium logo mics (Avatar tab); no mic icon
    private var logoMicChoice = -1                      // -1 = none (Original Ultron default), 0..8 = logo mic design
    private val micOrbStyleMap = intArrayOf(0, 2, 4)
    private lateinit var stage: FrameLayout
    private lateinit var portal: FrameLayout
    private lateinit var extras: View
    private lateinit var status: TextView
    private lateinit var stateLabel: TextView
    private lateinit var transcript: TextView
    private lateinit var transcriptCard: View
    private lateinit var userLabel: TextView
    private var homeProfilePhoto: ImageView? = null
    private val creatorFields = HashMap<String, EditText>()
    private var creatorProfilePhoto: ImageView? = null
    private val profilePhotoRequestCode = 872
    private lateinit var chatList: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var apiInput: EditText
    private lateinit var apiResult: TextView
    private lateinit var character: CharacterProvider
    private lateinit var statusDot: GradientDrawable
    private var chatEmpty: View? = null
    private enum class WorkMode { CHAT, CODING }
    private var workMode = WorkMode.CHAT
    private lateinit var workContent: FrameLayout
    private lateinit var chatPanel: View
    private lateinit var codingPanel: View
    // full-screen code editor chrome
    private var chatPageRoot: LinearLayout? = null
    private var chatHeaderView: View? = null
    private var chatTabsView: View? = null
    private var codingTitleBar: LinearLayout? = null
    private var codingStatusBar: LinearLayout? = null
    private var codingSubtitle: TextView? = null
    private var codingCursorInfo: TextView? = null
    private var codingMicIcon: IconView? = null
    private var codingProgress: ProgressBar? = null
    private var codingLine = 1
    private var codingCol = 1
    private lateinit var codingPrompt: EditText
    private lateinit var codingEditor: CodeEditText
    private lateinit var codingPreview: WebView
    private lateinit var codingStatus: TextView
    private val codingBuffer = StringBuilder()
    // Coding workspace state (see CodingEngine / CodingKit)
    private lateinit var codingTabs: LinearLayout
    private lateinit var codingGenBtn: TextView
    private lateinit var codingUpdateBtn: TextView
    private lateinit var codingDownloadBtn: TextView
    private lateinit var codingJelly: JellyfishView
    private var codingActiveFile = "index.html"
    private var codingLoading = false
    private var codingSeenVersion = -1
    private var codingStopAt = 0L
    private var codingLastStage: CodingEngine.Stage? = null
    private val codingHl = Runnable { highlightCodingEditor() }
    private val codingTick = Runnable { refreshCodingUi() }
    private val zipRequestCode = 873
    private var pendingZipFiles: LinkedHashMap<String, String>? = null

    // Tools document workflow state is persisted locally so navigation/process recreation
    // does not discard answers. No personal details are written to logs.
    private data class DocField(val key: String, val label: String, val optional: Boolean = false, val hint: String = "")
    private var docType: String = ""
    private var docFields: List<DocField> = emptyList()
    private var docAnswers = LinkedHashMap<String, String>()
    private var docFieldIndex = 0
    private var generatedDocument: String = ""
    private var pendingPdfText: String? = null
    private var pendingPdfTitle: String = "Document.pdf"
    private val documentPdfRequestCode = 874
    private val documentPhotoRequestCode = 875
    private var documentPhotoUri: Uri? = null
    private var homeCodingCard: View? = null
    private lateinit var liveCodeView: TextView
    private lateinit var homeCodingTitle: TextView
    private lateinit var homeCodingSub: TextView
    private lateinit var homeJelly: JellyfishView
    private lateinit var homeShimmer: ShimmerBar
    private var homeCodingDismissedRun = -1
    private val workTabViews = LinkedHashMap<WorkMode, TextView>()

    private val pages = HashMap<Page, View>()
    private var page = Page.HOME
    private val navItems = ArrayList<Triple<Page, IconView, TextView>>()
    private val navDots = HashMap<Page, View>()
    private var settingsProfilePhoto: ImageView? = null
    private var settingsNameLabel: TextView? = null
    private val themeBgs = ArrayList<GradientDrawable>()
    private val themeChecks = ArrayList<View>()
    private val customThemeRequestCode = 821

    private class Row(val view: View, val sub: TextView, val badge: TextView)
    private lateinit var rowTheme: Row
    private lateinit var rowVoice: Row
    private lateinit var rowEmotion: Row
    private lateinit var rowA11y: Row
    private lateinit var rowMsg: Row
    private lateinit var rowWake: Row
    private lateinit var rowInPlace: Row
    private lateinit var rowWakeEntry: Row
    private lateinit var rowModel: Row
    private lateinit var rowLock: Row
    private lateinit var rowEnrol: Row
    private lateinit var rowLevel: Row

    // ---- voice-ui state ----
    private var voiceState = VoiceState.IDLE
    private var voiceMode = false
    private var softThinking = false
    private var insetTop = 0
    private var insetBottom = 0
    private var imeVisible = false
    private var lastBubble: TextView? = null
    private var lastBubbleUser = false

    private val thinkRunnable = Runnable {
        if (active && voiceState == VoiceState.LISTENING) {
            softThinking = true
            setVoiceState(VoiceState.THINKING)
            handler.postDelayed(thinkTimeout, 9000L)
        }
    }
    private val thinkTimeout = Runnable {
        if (softThinking && voiceState == VoiceState.THINKING && active) setVoiceState(VoiceState.LISTENING)
    }

    // ================================================================= lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        docType = prefs.getString("tools_doc_type", "").orEmpty()
        generatedDocument = prefs.getString("tools_doc_generated", "").orEmpty()
        documentPhotoUri = prefs.getString("tools_doc_photo_uri", null)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        docFieldIndex = prefs.getInt("tools_doc_index", 0)
        try {
            val saved = org.json.JSONObject(prefs.getString("tools_doc_answers", "{}").orEmpty())
            saved.keys().forEach { key -> docAnswers[key] = saved.optString(key, "") }
        } catch (_: Exception) { }
        docFields = when (docType) {
            "Resume" -> listOf(DocField("name","Full name"),DocField("phone","Phone",true),DocField("email","Email",true),DocField("city","City",true),DocField("objective","Objective",true),DocField("education","Education"),DocField("skills","Skills"),DocField("experience","Experience",true),DocField("projects","Projects",true),DocField("languages","Languages",true))
            "Biodata" -> listOf(DocField("name","Full name"),DocField("dob","Date of birth",true),DocField("gender","Gender",true),DocField("phone","Phone",true),DocField("address","Address",true),DocField("education","Education",true),DocField("occupation","Occupation",true),DocField("family","Family",true),DocField("marital","Marital status",true),DocField("other","Other",true))
            "Application" -> listOf(DocField("name","Name"),DocField("recipient","Recipient"),DocField("organization","Organization",true),DocField("subject","Subject"),DocField("reason","Reason"),DocField("dates","Dates",true),DocField("language","Language",true))
            "Other Document" -> listOf(DocField("name","Name",true),DocField("kind","Document type"),DocField("purpose","Purpose"),DocField("language","Language",true))
            else -> emptyList()
        }
        themeIndex = prefs.getInt("theme_index", 0).coerceIn(0, themes.size - 1)
        orbStyleIndex = prefs.getInt("orb_style_index", 0).coerceIn(0, 5)
        micStyleIndex = 0
        if (prefs.getInt("mic_style_index", 0) != 0) prefs.edit().putInt("mic_style_index", 0).apply()
        // The original Ultron character is ALWAYS the home avatar (built into the app, same for every install).
        avatarCircle = prefs.getInt("home_avatar_circle", -1).let { if (it in 0..(1 + LogoOrbView.COUNT)) it else -1 }
        homeVisualMode = visualModeFor(avatarCircle)
        micChoice = 0 // old energy-circle mics removed; only Classic + logo mics remain
        if (prefs.getInt("mic_choice", 0) != 0) prefs.edit().putInt("mic_choice", 0).apply()
        logoMicChoice = prefs.getInt("logo_mic_choice", -1).coerceIn(-1, 8)
        cur = themes[themeIndex]
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        CodingEngine.load(applicationContext)
        client = UltronLiveClient(this)
        UltronLiveClient.shared = client
        UltronNotificationListener.onIncomingMessage = { m -> runOnUiThread { handleIncomingMessage(m) } }
        character = AutoCharacterProvider(this)

        buildUi()
        CodingEngine.listener = { refreshCodingUi(); updateLiveCode() }
        CodingEngine.liveListener = { updateLiveCode() }
        PreviewHost.showPreview = { handler.post { if (!isFinishing && !isDestroyed) showCodingPreview() } }
        prefs.getString("custom_theme_image_uri", null)?.let { saved ->
            try { aurora.setCustomImage(Uri.parse(saved)) } catch (_: Exception) { }
        } ?: run { aurora.setTheme(cur); aurora.setGalaxyMode(false) }
        applySystemBars()
        migrateLegacyProfilePhoto()
        character.setTheme(cur)
        character.attach(portal)
        setVoiceState(VoiceState.IDLE)
        handleWakeIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeIntent(intent)
    }

    // ================================================================= "Hey Ultron" wake word

    /** Opened by UltronWakeWordService after "Hey Ultron": show over the lock screen, start Ultron, run the spoken command. */
    private fun handleWakeIntent(i: Intent?) {
        if (i == null || !i.getBooleanExtra(UltronWakeWordService.EXTRA_WAKE, false)) return
        i.removeExtra(UltronWakeWordService.EXTRA_WAKE)
        val command = i.getStringExtra(UltronWakeWordService.EXTRA_COMMAND).orEmpty().trim()
        i.removeExtra(UltronWakeWordService.EXTRA_COMMAND)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        if (!active) toggleVoice()
        // Show the Ultron orb circle on screen right after the wake word (toggleVoice just reset it, so show it after).
        if (active) handler.postDelayed({ if (active) UltronOverlayService.showOrb(this) }, 350L)
        if (active && command.isNotBlank()) {
            setTranscript("You", command)
            noteChat(true, command)
            client.sendText(command) // queued until the Live session is ready
        }
    }

    /** Settings row for the wake word: toggles the background listener (asks for the microphone first). */
    /** Without this the phone's battery saver stops the wake-word listener when the screen is off / locked. */
    private fun askBatteryExemption() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Lock screen par Hey Ultron chalne ke liye 'Allow' dabao (battery optimization se bahar)", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        } catch (_: Exception) { }
    }

    private fun toggleWakeWord() {
        if (UltronWakeWordService.isEnabled(this) && !UltronWakeWordService.running &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            // ON in settings but the listener is dead (fresh install / process killed): restart it instead of switching OFF
            UltronWakeWordService.start(this)
            Toast.makeText(this, "Hey Ultron dobara shuru kiya", Toast.LENGTH_SHORT).show()
            handler.postDelayed({ refreshWake() }, 1500L)
            return
        }
        if (UltronWakeWordService.isEnabled(this)) {
            UltronWakeWordService.setEnabled(this, false)
            Toast.makeText(this, "Hey Ultron band kar diya", Toast.LENGTH_SHORT).show()
            refreshSettings()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 92)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 93)
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Background se Ultron kholne ke liye 'Display over other apps' ON karo", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) { }
        }
        askBatteryExemption()
        UltronWakeWordService.setEnabled(this, true)
        Toast.makeText(this, "Hey Ultron ON ✓ — ab bolo \"Hey Ultron\"", Toast.LENGTH_LONG).show()
        refreshSettings()
    }

    override fun onResume() {
        super.onResume()
        character.onResume()
        if (UltronWakeWordService.isEnabled(this) && !UltronWakeWordService.running) UltronWakeWordService.start(this)
        refreshSettings()
        PreviewHost.foreground = true
        if (PreviewHost.pending && CodingEngine.project.complete) {
            PreviewHost.pending = false
            handler.postDelayed({ if (!isFinishing && !isDestroyed) showCodingPreview() }, 500L)
        }
        maybeAutoPreview()
    }

    override fun onPause() {
        PreviewHost.foreground = false
        handler.removeCallbacks(persistRunnable)
        persistChatHistory()
        commitCodingEditor()
        CodingEngine.save(applicationContext)
        character.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        CodingEngine.listener = null
        CodingEngine.liveListener = null
        PreviewHost.showPreview = null
        PreviewHost.foreground = false
        try { character.release() } catch (_: Exception) { }
        handler.removeCallbacksAndMessages(null)
        themeAnim?.cancel()
        UltronNotificationListener.onIncomingMessage = null
        // Session dies with the activity (client.destroy below): clear the flag so the glow can never outlive it.
        getSharedPreferences("ultron_session", MODE_PRIVATE).edit().putBoolean("active", false).apply()
        UltronOverlayService.stop(this)
        if (UltronLiveClient.shared === client) UltronLiveClient.shared = null
        client.destroy()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (page) {
            Page.HOME -> super.onBackPressed()
            Page.API, Page.WAKE -> show(Page.SETTINGS)
            Page.CHAT -> if (workMode == WorkMode.CODING) setWorkMode(WorkMode.CHAT) else show(Page.HOME)
            else -> show(Page.HOME)
        }
    }

    // ================================================================= helpers

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
    private fun withAlpha(color: Int, alpha: Int) = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    /** Registers [block] to run now and on every theme change (incl. each frame of the smooth transition). */
    private fun <T : View> T.themed(block: T.(UltronTheme) -> Unit): T {
        val self = this
        binders.add { t -> self.block(t) }
        self.block(cur)
        return self
    }

    private fun glass(v: View, radius: Int, level: Float = 1f, glow: Float = 0f): GlassDrawable {
        val g = GlassDrawable(resources.displayMetrics.density, radius.toFloat())
        g.level = level
        g.glow = glow
        g.applyTheme(cur)
        v.background = g
        binders.add { t -> g.applyTheme(t) }
        return g
    }

    private fun gradientBg(v: View, radius: Int, oval: Boolean = false): GradientDrawable {
        val g = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cur.accent2, cur.accent))
        if (oval) g.shape = GradientDrawable.OVAL else g.cornerRadius = dp(radius).toFloat()
        v.background = g
        binders.add { t -> g.colors = intArrayOf(t.accent2, t.accent) }
        return g
    }

    private fun tv(s: String, sp: Float, bold: Boolean = false, muted: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = sp
            typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
        }.themed { setTextColor(if (muted) it.muted else it.text) }

    /** Paints the neon gradient across the actual glyph width (re-applied on theme, layout and text change). */
    private fun regrad(t: TextView) {
        if (t.tag != "grad") return
        val tw = max(t.paint.measureText(t.text.toString()), 1f)
        val centered = (t.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.CENTER_HORIZONTAL
        val start = if (t.width > 0 && centered) (t.width - tw) / 2f else 0f
        t.paint.shader = LinearGradient(start, 0f, start + tw, 0f, intArrayOf(cur.accent, cur.accent2, cur.accent3), null, Shader.TileMode.CLAMP)
        t.invalidate()
    }

    private fun gradientText(t: TextView): TextView {
        t.tag = "grad"
        t.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> regrad(v as TextView) }
        return t.themed { regrad(this) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun View.pressable(onClick: () -> Unit) {
        isClickable = true
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(.95f).scaleY(.95f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(OvershootInterpolator(2f)).start()
            }
            false
        }
        setOnClickListener { onClick() }
    }

    private fun iconButton(icon: Int, size: Int = 44, onClick: () -> Unit): FrameLayout {
        val f = FrameLayout(this)
        glass(f, size / 2, 1.2f, 0.25f)
        f.addView(IconView(this, icon).themed { color = it.text }, FrameLayout.LayoutParams(dp(size * 5 / 11), dp(size * 5 / 11), Gravity.CENTER))
        f.pressable(onClick)
        f.layoutParams = lp(dp(size), dp(size))
        return f
    }

    private fun header(title: String, subtitle: String, back: (() -> Unit)? = null): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(14)) }
        if (back != null) row.addView(iconButton(Icons.BACK, 44, back).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(12) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(gradientText(tv(title, 26f, bold = true)))
        col.addView(tv(subtitle, 12f, muted = true))
        row.addView(col, lp(0, -2, 1f))
        return row
    }

    private fun scrollPage(): Pair<ScrollView, LinearLayout> {
        val sv = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(12)) }
        sv.addView(col, ViewGroup.LayoutParams(-1, -2))
        return Pair(sv, col)
    }

    private fun fadeText(t: TextView, s: String) {
        if (t.text.toString() == s) return
        t.animate().cancel()
        t.animate().alpha(0f).setDuration(90).withEndAction {
            t.text = s
            regrad(t)
            t.animate().alpha(1f).setDuration(160).start()
        }.start()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(root.windowToken, 0)
    }

    // ================================================================= root / system bars / insets

    private fun buildUi() {
        root = FrameLayout(this)
        aurora = AuroraBackgroundView(this)
        aurora.setTheme(cur) // must match the saved theme from the very first frame (was a different preset -> looked like the theme kept changing)
        aurora.setGalaxyMode(false)
        binders.add { aurora.setTheme(it) }
        root.addView(aurora, FrameLayout.LayoutParams(-1, -1))

        // Full-screen Ultron logo orb layer: sits between the background and the pages, so the orb's waves, ripples and
        // sparks run to every edge and corner of the phone (nothing is cut off at a view boundary).
        homeLogoOrb = LogoOrbView(this).apply {
            fullScreen = true
            radiusFactor = .27f
            orbSide = dp(330).toFloat()
            setStyle((avatarCircle - 2).coerceAtLeast(0))
            micLevelSource = { client.micLevel() }
            speechLevelSource = { client.speechLevel() }
            active = this@MainActivity.active
            voiceState = this@MainActivity.voiceState
            centerProvider = { homeOrbCenter() }
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(homeLogoOrb, FrameLayout.LayoutParams(-1, -1))

        pagesHost = FrameLayout(this)
        root.addView(pagesHost, FrameLayout.LayoutParams(-1, -1))
        pages[Page.HOME] = buildHome()
        pages[Page.CHAT] = buildChat()
        pages[Page.THEMES] = buildThemes()
        pages[Page.SETTINGS] = buildSettings()
        pages[Page.API] = buildApi()
        pages[Page.CREATOR] = buildCreator()
        pages[Page.WAKE] = buildWake()
        for ((p, v) in pages) {
            pagesHost.addView(v, FrameLayout.LayoutParams(-1, -1))
            v.visibility = if (p == Page.HOME) View.VISIBLE else View.GONE
        }
        // Faint live-code overlay: shows the code Ultron is writing, softly, behind the nav bar.
        liveCodeView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setLineSpacing(0f, 1.1f)
            maxLines = 40
            gravity = Gravity.BOTTOM
            setHorizontallyScrolling(true)
            setPadding(dp(14), dp(70), dp(14), dp(110))
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
        fun tintLive(@Suppress("UNUSED_PARAMETER") t: UltronTheme) = liveCodeView.setTextColor((LiveCodeColors.color(this) and 0x00FFFFFF) or (0xA0 shl 24))
        tintLive(cur)
        binders.add { tintLive(it) }
        root.addView(liveCodeView, FrameLayout.LayoutParams(-1, -1))
        buildNav()

        // The RGB light that used to run around the phone's corners has been removed on purpose.

        root.setOnApplyWindowInsetsListener { _, insets ->
            onInsets(insets)
            insets
        }
        setContentView(root)
        restoreChatHistory()
        root.post { root.requestApplyInsets() }
    }

    @Suppress("DEPRECATION")
    private fun onInsets(i: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = i.getInsets(WindowInsets.Type.systemBars())
            val ime = i.getInsets(WindowInsets.Type.ime())
            insetTop = bars.top
            insetBottom = max(bars.bottom, ime.bottom)
            imeVisible = i.isVisible(WindowInsets.Type.ime())
        } else {
            insetTop = i.systemWindowInsetTop
            insetBottom = i.systemWindowInsetBottom
            imeVisible = insetBottom > dp(160)
        }
        reapplyInsets()
    }

    @Suppress("DEPRECATION")
    private fun applySystemBars() {
        val light = themes[themeIndex].isLight && !codingFull() // the full-screen code editor is always dark
        var f = 0
        if (Build.VERSION.SDK_INT < 30) {
            f = f or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (light) f = f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = f
    }

    // ================================================================= theme switching (smooth)

    private fun dispatchTheme(t: UltronTheme) {
        cur = t
        for (b in binders) b(t)
    }

    private fun switchTheme(i: Int) {
        // Choosing a preset restores its own gradient instead of leaving a previously selected gallery image behind.
        if (prefs.contains("custom_theme_image_uri")) {
            prefs.edit().remove("custom_theme_image_uri").apply()
            aurora.setCustomImage(null)
        }
        if (i == themeIndex) return
        themeIndex = i
        prefs.edit().putInt("theme_index", i).apply()
        themeAnim?.cancel()
        val from = cur
        val to = themes[i]
        themeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L
            interpolator = DecelerateInterpolator()
            addUpdateListener { dispatchTheme(from.lerp(to, it.animatedValue as Float)) }
            start()
        }
        applySystemBars()
        refreshThemeCards()
        refreshSettings()
    }

    // ================================================================= navigation

    private fun navPage(): Page = if (page == Page.API || page == Page.THEMES || page == Page.CREATOR || page == Page.WAKE) Page.SETTINGS else page

    private fun show(p: Page) {
        if (p == page) return
        hideKeyboard()
        val outPage = page
        val out = pages[outPage]!!
        val inn = pages[p]!!
        val forward = p.ordinal > outPage.ordinal
        page = p
        applyHomeVisualMode() // the full-screen logo orb belongs to Home only
        applyCodingFullscreen()
        val shift = dp(28).toFloat() * (if (forward) 1f else -1f)
        out.animate().cancel()
        out.animate().setStartDelay(0).alpha(0f).translationX(-shift * 0.6f).setDuration(170).withEndAction {
            if (page != outPage) { out.visibility = View.GONE; out.translationX = 0f }
        }.start()
        inn.animate().cancel()
        inn.visibility = View.VISIBLE
        inn.alpha = 0f
        inn.translationX = shift
        inn.animate().setStartDelay(70).alpha(1f).translationX(0f).setDuration(280).setInterpolator(DecelerateInterpolator()).start()
        updateNav(true)
        if (p == Page.SETTINGS) refreshSettings()
        if (p == Page.WAKE) { refreshWake(); handler.removeCallbacks(wakeTick); handler.postDelayed(wakeTick, 1000L) }
    }

    /** While Settings > Hey Ultron is open, model download progress / voice status refresh every second. */
    private val wakeTick = object : Runnable {
        override fun run() {
            if (page != Page.WAKE || isFinishing || isDestroyed) return
            refreshWake()
            handler.postDelayed(this, 1000L)
        }
    }

    /** Records the owner's voice (6 samples) for the voice lock. Downloads the small voice model first when needed. */
    private fun startVoiceEnrol() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 94); return
        }
        if (!UltronWakeWordService.modelReady(this)) {
            Toast.makeText(this, "Pehle 'Offline wake model' install hone do (upar ki row), phir awaaz record karo", Toast.LENGTH_LONG).show()
            return
        }
        val msg = tv("Taiyar ho raha hai...", 15f)
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(10), dp(22), dp(4)); addView(msg) }
        val dialog = AlertDialog.Builder(this).setTitle("Meri awaaz record karo").setView(wrap).setCancelable(false)
            .setNegativeButton("Cancel", null).create()
        var cancelled = false
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { cancelled = true; dialog.dismiss(); UltronWakeWordService.holdMic(false) }
        fun ui(t: String) = runOnUiThread { if (dialog.isShowing) msg.text = t }
        Thread {
            var err: String? = null
            try {
                if (!VoskShared.speakerReady(this)) {
                    ui("Voice model download ho raha hai (~13 MB)...")
                    val t = Thread {
                        while (VoskShared.speakerBusy || !VoskShared.speakerReady(this)) {
                            if (cancelled || VoskShared.speakerError.isNotBlank()) break
                            ui("Voice model download ho raha hai... ${VoskShared.speakerPct.coerceAtLeast(0)}%")
                            try { Thread.sleep(400) } catch (_: InterruptedException) { break }
                        }
                    }
                    t.start()
                    err = VoskShared.downloadSpeaker(this)
                    t.interrupt()
                }
                if (err == null && !cancelled) {
                    UltronWakeWordService.holdMic(true)
                    Thread.sleep(1200)      // let the wake listener release the mic
                    err = VoiceLock.enrol(this, 6) { i, text -> ui("Sample $i / 6\n\n$text") }
                }
            } catch (e: Throwable) { err = "Fail: ${(e.message ?: e.javaClass.simpleName).take(60)}" }
            UltronWakeWordService.holdMic(false)
            if (!cancelled) runOnUiThread {
                if (dialog.isShowing) dialog.dismiss()
                if (err == null) {
                    UltronWakeWordService.reload()
                    Toast.makeText(this, "Awaaz save ho gayi \u2713 \u2014 ab sirf meri awaaz se Ultron on hogi", Toast.LENGTH_LONG).show()
                } else AlertDialog.Builder(this).setTitle("Awaaz save nahi hui").setMessage(err).setPositiveButton("OK", null).show()
                refreshWake()
            }
        }.start()
    }

    private fun navColors() {
        val sel = navPage()
        for ((p, iv, lb) in navItems) {
            val c = if (p == sel) cur.accent else cur.muted
            iv.color = c
            lb.setTextColor(c)
        }
    }

    private fun updateNav(animate: Boolean) {
        val sel = navPage()
        navColors()
        for ((p, iv, lb) in navItems) {
            val on = p == sel
            lb.typeface = if (on) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            val sc = if (on) 1.18f else 1f
            iv.animate().cancel()
            if (animate) iv.animate().scaleX(sc).scaleY(sc).setDuration(200).start() else { iv.scaleX = sc; iv.scaleY = sc }
            navDots[p]?.let { dt ->
                dt.animate().cancel()
                if (animate) dt.animate().alpha(if (on) 1f else 0f).setDuration(220).start() else dt.alpha = if (on) 1f else 0f
            }
        }
    }

    private fun buildNav() {
        navBar = FrameLayout(this)
        val pill = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        glass(pill, 32, 1.6f, 0.4f)

        fun item(p: Page, icon: Int, label: String, onClick: () -> Unit = { show(p) }) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            val iv = IconView(this, icon, cur.muted)
            val lb = tv(label, 10f, muted = true)
            col.addView(iv, lp(dp(24), dp(24)))
            col.addView(lb, lp(-2, -2).apply { topMargin = dp(3) })
            val dg = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cur.accent) }
            binders.add { t -> dg.setColor(t.accent) }
            val dot = View(this).apply { background = dg; alpha = 0f }
            col.addView(dot, lp(dp(5), dp(5)).apply { topMargin = dp(3) })
            navDots[p] = dot
            col.pressable { onClick() }
            pill.addView(col, lp(0, -1, 1f))
            navItems.add(Triple(p, iv, lb))
        }
        item(Page.HOME, Icons.HOME, "Home")
        item(Page.CHAT, Icons.CHAT_WORKSPACE, "Chat")
        pill.addView(View(this), lp(dp(84), 1))
        item(Page.CAMERA, Icons.CAMERA, "Camera") { openCamera() }
        item(Page.SETTINGS, Icons.SETTINGS, "Settings")
        navBar.addView(pill, FrameLayout.LayoutParams(-1, dp(66), Gravity.BOTTOM))

        micButton = EnergyCoreView(this)
        micButton.micLevelSource = { client.micLevel() }
        micButton.speechLevelSource = { client.speechLevel() }
        micButton.setTheme(cur)
        micButton.setTheme(themes[orbThemeMap[micStyleIndex.coerceIn(0, orbThemeMap.lastIndex)]])
        micButton.setMicStyle(micStyleIndex)
        binders.add { micButton.setTheme(themes[orbThemeMap[micStyleIndex.coerceIn(0, orbThemeMap.lastIndex)]]) }
        micButton.pressable { toggleVoice() }
        navBar.addView(micButton, FrameLayout.LayoutParams(dp(92), dp(92), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        micOrb = PremiumAvatarOrbView(this).apply {
            radiusFactor = .30f
            micLevelSource = { client.micLevel() }
            speechLevelSource = { client.speechLevel() }
            contentDescription = "Voice"
        }
        micOrb.pressable { toggleVoice() }
        navBar.addView(micOrb, FrameLayout.LayoutParams(dp(100), dp(100), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = -dp(4) })
        logoMic = LogoMicView(this).apply {
            radiusFactor = .27f
            micLevelSource = { client.micLevel() }
            speechLevelSource = { client.speechLevel() }
            contentDescription = "Voice"
        }
        logoMic.pressable { toggleVoice() }
        navBar.addView(logoMic, FrameLayout.LayoutParams(dp(104), dp(104), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = -dp(6) })
        binders.add { applyMicChoice() }
        applyMicChoice()

        root.addView(navBar, FrameLayout.LayoutParams(-1, dp(92), Gravity.BOTTOM).apply {
            leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(10)
        })
        binders.add { navColors() }
        updateNav(false)
    }

    // ================================================================= premium building blocks

    /** Small spaced caps label that groups content ("ASK ULTRON", "QUICK ACTIONS" ...). */
    private fun sectionLabel(text: String): TextView =
        tv(text, 10.5f, bold = true, muted = true).apply {
            letterSpacing = .2f
            setPadding(dp(4), dp(20), 0, dp(10))
        }

    /** Big tappable tile: gradient icon badge + title + one-line hint. */
    private fun actionTile(icon: Int, title: String, sub: String, onClick: () -> Unit): View {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(12), dp(12)) }
        val badge = FrameLayout(this)
        val sq = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(withAlpha(cur.accent2, 235), withAlpha(cur.accent, 235)))
        sq.cornerRadius = dp(14).toFloat()
        badge.background = sq
        binders.add { t -> sq.colors = intArrayOf(withAlpha(t.accent2, 235), withAlpha(t.accent, 235)) }
        badge.addView(IconView(this, icon, Color.WHITE), FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER))
        c.addView(badge, lp(dp(42), dp(42)))
        c.addView(tv(title, 14.5f, bold = true).apply { setPadding(0, dp(12), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        c.addView(tv(sub, 11f, muted = true).apply { setPadding(0, dp(3), 0, 0); maxLines = 2 })
        glass(c, 24, 1.15f, 0.16f)
        c.pressable(onClick)
        return c
    }

    private fun tileRow(a: View, b: View): View {
        val r = LinearLayout(this)
        r.addView(a, lp(0, -2, 1f).apply { rightMargin = dp(6) })
        r.addView(b, lp(0, -2, 1f).apply { leftMargin = dp(6) })
        return r
    }

    /** Labelled link pill (replaces the three cryptic symbol buttons that crowded the Home header). */
    private fun linkPill(symbol: String, tint: Int, title: String, key: String, hintText: String, isSong: Boolean): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), 0) }
        row.addView(TextView(this).apply { text = symbol; textSize = 14f; setTextColor(tint); typeface = Typeface.DEFAULT_BOLD })
        row.addView(tv(title, 12f, bold = true).apply { setPadding(dp(6), 0, 0, 0); maxLines = 1 })
        glass(row, 20, 1.1f, 0.1f)
        row.pressable { linkDialog(title, key, hintText, isSong) }
        return row
    }

    private fun settingsGroup(vararg rows: Row): View {
        val g = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEach { g.addView(it.view, lp(-1, -2).apply { bottomMargin = dp(8) }) }
        return g
    }

    // ================================================================= HOME

    private fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h < 5 -> "Good night,"
            h < 12 -> "Good morning,"
            h < 17 -> "Good afternoon,"
            else -> "Good evening,"
        }
    }

    private fun buildHome(): View {
        val (sv, col) = scrollPage()

        // header
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(gradientText(tv("Ultron", 26f, bold = true)))
        brand.addView(tv("PERSONAL AI  •  LIVE", 9f, muted = true).apply { letterSpacing = .18f })
        top.addView(brand, lp(0, -2, 1f))
        top.addView(iconButton(Icons.THEMES, 44) { show(Page.THEMES) }.apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(10) })
        // Profile lives in this top-right corner button: the saved photo fills it, otherwise the profile icon shows.
        val corner = iconButton(Icons.PROFILE, 44) { show(Page.CREATOR) }
        homeProfilePhoto = profileAvatar(44).also {
            it.visibility = View.GONE
            corner.addView(it, FrameLayout.LayoutParams(-1, -1))
        }
        top.addView(corner)
        col.addView(top)

        // greeting + status pill
        col.addView(tv(greeting(), 15f, muted = true).apply { setPadding(dp(2), dp(14), 0, 0) })
        val identityRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
        userLabel = gradientText(tv(currentUserName(), 32f, bold = true)).apply { setPadding(dp(2), 0, 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        identityRow.addView(userLabel, lp(0, -2, 1f))
        col.addView(identityRow)
        refreshProfilePhotos()
        val pill = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(6), dp(14), dp(6)) }
        glass(pill, 16, 1f, 0f)
        val dot = View(this)
        statusDot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cur.muted) }
        dot.background = statusDot
        binders.add { refreshDot() }
        pill.addView(dot, lp(dp(8), dp(8)).apply { rightMargin = dp(8) })
        status = tv("Ready when you are", 12f, muted = true)
        pill.addView(status)
        col.addView(pill, lp(-2, -2).apply { topMargin = dp(8) })
        col.addView(buildHomeCodingCard(), lp(-1, -2).apply { topMargin = dp(8) })

        // stage: the replaceable anime character, shown large where the orb used to be
        portal = FrameLayout(this).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, dp(28).toFloat()) }
            }
            clipToOutline = true
        }
        binders.add { character.setTheme(it) }
        stage = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        homeEnergyOrb = ParticleSphereView(this).apply {
            setStyle(avatarCircle.coerceAtLeast(0))
            micLevelSource = { client.micLevel() }
            speechLevelSource = { client.speechLevel() }
            active = this@MainActivity.active
            voiceState = this@MainActivity.voiceState
        }
        stage.addView(homeEnergyOrb, FrameLayout.LayoutParams(-1, -1))
        stage.addView(portal, FrameLayout.LayoutParams(-1, -1))
        applyHomeVisualMode()
        col.addView(stage, lp(-1, dp(330)).apply { topMargin = dp(4) })

        stateLabel = gradientText(tv("Tap to talk", 21f, bold = true)).apply {
            gravity = Gravity.CENTER
            letterSpacing = .08f
        }
        col.addView(stateLabel, lp(-1, -2).apply { bottomMargin = dp(6) })

        transcript = tv("", 13f).apply { gravity = Gravity.CENTER; maxLines = 3; setLineSpacing(0f, 1.1f) }
        transcriptCard = FrameLayout(this).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10))
            visibility = View.GONE
            addView(transcript, FrameLayout.LayoutParams(-1, -2))
        }
        glass(transcriptCard, 20, 1f, 0.2f)
        col.addView(transcriptCard, lp(-1, -2).apply { bottomMargin = dp(10) })

        // extras: grouped, real actions (hidden during a live voice session)
        val ex = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ex.addView(sectionLabel("ASK ULTRON"))
        val chips = LinearLayout(this).apply { gravity = Gravity.CENTER }
        chips.addView(chip(Icons.MUSIC, "Music") { sendQuick("Give me a quick music recommendation") }, lp(0, dp(44), 1f).apply { rightMargin = dp(5) })
        chips.addView(chip(Icons.BOOK, "Study") { sendQuick("Help me start a focused study session") }, lp(0, dp(44), 1f).apply { leftMargin = dp(5); rightMargin = dp(5) })
        chips.addView(chip(Icons.PEN, "Journal") { sendQuick("Open a short journal prompt for me") }, lp(0, dp(44), 1f).apply { leftMargin = dp(5) })
        ex.addView(chips)

        ex.addView(sectionLabel("QUICK ACTIONS"))
        ex.addView(tileRow(
            actionTile(Icons.PROFILE, "Documents", "Resume, Biodata, Letters") { showDocumentsSheet() },
            actionTile(Icons.PEN, "Coding", "Build websites & apps") { setWorkMode(WorkMode.CODING); show(Page.CHAT) }
        ))
        ex.addView(tileRow(
            actionTile(Icons.CAMERA, "Live Vision", "Show Ultron the world") { openCamera() },
            actionTile(Icons.ACCESS, "Phone Control", "Voice-run your phone") { showAccessibilityDialog() }
        ), lp(-1, -2).apply { topMargin = dp(12) })
        ex.addView(tileRow(
            actionTile(Icons.THEMES, "Themes", "${themes.size} premium looks") { show(Page.THEMES) },
            actionTile(Icons.HEART, "Creator Hub", "Profile, links, memory") { show(Page.CREATOR) }
        ), lp(-1, -2).apply { topMargin = dp(12) })

        ex.addView(sectionLabel("YOUR LINKS"))
        val links = LinearLayout(this).apply { gravity = Gravity.CENTER }
        links.addView(linkPill("\u25B6", Color.parseColor("#FF3B30"), "YouTube", "social_youtube", "Channel URL ya @handle", false), lp(0, dp(40), 1f).apply { rightMargin = dp(5) })
        links.addView(linkPill("\u25CE", Color.parseColor("#E1306C"), "Instagram", "social_instagram", "Profile URL ya @username", false), lp(0, dp(40), 1f).apply { leftMargin = dp(5); rightMargin = dp(5) })
        links.addView(linkPill("\u266A", Color.parseColor("#1DB954"), "Song", "fav_song", "Song ka link ya naam (YouTube / YT Music / Spotify)", true), lp(0, dp(40), 1f).apply { leftMargin = dp(5) })
        ex.addView(links)

        // Location tools (bottom of Home): live location to a contact, navigation from here, where-am-I
        ex.addView(sectionLabel("LOCATION"))
        ex.addView(tileRow(
            actionTile(Icons.PIN, "Live Location", "Send live location, navigate, save places") { showLocationSheet() },
            actionTile(Icons.PIN, "Where am I?", "Address + share my spot") { whereAmI() }
        ))
        extras = ex
        col.addView(ex)

        col.addView(inputBar("Ask Ultron anything…") { sendQuick(it) }, lp(-1, dp(58)).apply { topMargin = dp(22) })
        // staggered entrance: every block glides up and fades in
        sv.post {
            for (i in 0 until col.childCount) {
                val v = col.getChildAt(i)
                if (v === extras) continue
                v.alpha = 0f
                v.translationY = dp(22).toFloat()
                v.animate().alpha(1f).translationY(0f).setStartDelay(70L * i).setDuration(420).setInterpolator(DecelerateInterpolator()).start()
            }
        }
        return sv
    }

    private fun chip(icon: Int, label: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), 0) }
        row.addView(IconView(this, icon).themed { color = it.accent }, lp(dp(18), dp(18)))
        row.addView(tv(label, 12.5f, bold = true).apply { setPadding(dp(6), 0, 0, 0) })
        glass(row, 22, 1.2f, 0.15f)
        row.pressable(onClick)
        return row
    }

    private fun infoCard(icon: Int, label: String, value: String, sub: String): View {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(13), dp(11), dp(10), dp(9)) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconView(this, icon).themed { color = it.accent2 }, lp(dp(15), dp(15)))
        head.addView(tv(label, 10.5f, muted = true).apply { setPadding(dp(5), 0, 0, 0) })
        c.addView(head)
        c.addView(gradientText(tv(value, 24f, bold = true)).apply { setPadding(0, dp(4), 0, 0) })
        c.addView(tv(sub, 10.5f, muted = true).apply { setPadding(0, dp(2), 0, 0) })
        glass(c, 22, 1f, 0.12f)
        return c
    }

    private fun inputBar(hintText: String, onSend: (String) -> Unit): View {
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(8), 0) }
        bar.addView(IconView(this, Icons.SPARK).themed { color = it.accent }, lp(dp(20), dp(20)))
        val et = EditText(this).apply {
            hint = hintText
            textSize = 14.5f
            setSingleLine(true)
            background = null
            setPadding(dp(10), 0, dp(6), 0)
            imeOptions = EditorInfo.IME_ACTION_SEND
            inputType = InputType.TYPE_CLASS_TEXT
        }.themed { setTextColor(it.text); setHintTextColor(it.muted) }
        bar.addView(et, lp(0, dp(52), 1f))
        val send = FrameLayout(this)
        gradientBg(send, 20, oval = true)
        send.addView(IconView(this, Icons.SEND, Color.WHITE), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        fun submit() {
            val s = et.text.toString().trim()
            if (s.isNotEmpty()) { onSend(s); et.setText("") }
        }
        et.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { submit(); true } else false }
        send.pressable { submit() }
        bar.addView(send, lp(dp(42), dp(42)))
        glass(bar, 29, 1.3f, 0.35f)
        return bar
    }

    // ================================================================= CHAT

    private fun buildChat(): View {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        chatPageRoot = page
        val chatHeader = header("Ultron Assistant", "Chat • Coding")
        chatHeaderView = chatHeader
        page.addView(chatHeader)

        // Two primary categories remain together above the message/work area.
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        glass(tabs, 20, 0.8f, 0f)
        fun modeTab(label: String, mode: WorkMode): TextView {
            return TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(4), dp(12), dp(4), dp(12))
                setOnClickListener { setWorkMode(mode) }
                workTabViews[mode] = this
                tabs.addView(this, lp(0, dp(42), 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
            }
        }
        modeTab("◉  Chat", WorkMode.CHAT)
        modeTab("</>  Coding", WorkMode.CODING)
        chatTabsView = tabs
        page.addView(tabs, lp(-1, -2).apply { bottomMargin = dp(10) })

        workContent = FrameLayout(this)
        chatPanel = buildChatPanel()
        codingPanel = buildCodingPanel()
        workContent.addView(chatPanel, FrameLayout.LayoutParams(-1, -1))
        workContent.addView(codingPanel, FrameLayout.LayoutParams(-1, -1))
        page.addView(workContent, lp(-1, 0, 1f))
        setWorkMode(WorkMode.CHAT)
        return page
    }

    private fun buildChatPanel(): View {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatScroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
        chatList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatScroll.addView(chatList, ViewGroup.LayoutParams(-1, -2))
        panel.addView(chatScroll, lp(-1, 0, 1f))

        val empty = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(20), dp(28), dp(20), dp(28)) }
        empty.addView(IconView(this, Icons.CHAT).themed { color = it.accent }, lp(dp(34), dp(34)))
        empty.addView(tv("Abhi koi chat nahi", 16f, bold = true).apply { setPadding(0, dp(12), 0, dp(4)) })
        empty.addView(tv("Mic dabao ya neeche type karo. Baatein yahan dikhengi.", 12.5f, muted = true).apply { gravity = Gravity.CENTER })
        glass(empty, 26, 1f, 0.2f)
        chatEmpty = empty
        chatList.addView(empty, lp(-1, -2).apply { topMargin = dp(20) })
        panel.addView(inputBar("Message Ultron…") { handleChatInput(it) }, lp(-1, dp(58)).apply { topMargin = dp(10) })
        return panel
    }



    /**
     * Route explicit document requests into the Documents workflow before they reach
     * the general live-chat model. This prevents requests such as "mera biodata banao"
     * from being interpreted as a coding task by the conversational model.
     */
    private fun handleChatInput(raw: String) {
        val message = raw.trim()
        if (message.isBlank()) return
        val q = message.lowercase(Locale.ROOT)
        val docIntent = when {
            (q.contains("biodata") || q.contains("bio data")) &&
                listOf("bana", "create", "make", "generate", "tayyar", "likh", "chahiye", "banado", "banao").any { q.contains(it) } -> "Biodata"
            (q.contains("resume") || q.contains("cv")) &&
                listOf("bana", "create", "make", "generate", "tayyar", "chahiye", "banao").any { q.contains(it) } -> "Resume"
            (q.contains("application") || q.contains("leave letter") || q.contains("request letter")) &&
                listOf("bana", "create", "make", "generate", "likh", "chahiye", "banao").any { q.contains(it) } -> "Application"
            (q.contains("letter") || q.contains("patra")) &&
                listOf("bana", "create", "make", "generate", "likh", "chahiye", "banao").any { q.contains(it) } -> "Application"
            else -> null
        }
        if (docIntent != null) {
            startDocumentWorkflow(docIntent)
            return
        }
        sendQuick(message)
    }

    // ================================================================= CODING workspace (Jellyfish theme)

    private fun oceanRect(radiusDp: Int, fill: Int, stroke: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    private fun oceanText(s: String, sp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = sp
            setTextColor(color)
            typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
        }

    /** kind: 0 = primary (flat blue), 1 = secondary (flat grey), 2 = danger. */
    private fun setJellyBtn(b: TextView, kind: Int, enabled: Boolean) {
        b.isEnabled = enabled
        b.alpha = if (enabled) 1f else 0.45f
        when (kind) {
            0 -> {
                b.setTextColor(Color.WHITE)
                b.background = oceanRect(8, CodeTheme.BUTTON)
            }
            2 -> {
                b.setTextColor(Ocean.DANGER)
                b.background = oceanRect(8, Color.argb(60, 255, 138, 155), Color.argb(150, 255, 138, 155))
            }
            else -> {
                b.setTextColor(Ocean.TEXT)
                b.background = oceanRect(8, CodeTheme.BUTTON2, CodeTheme.BORDER)
            }
        }
    }

    private fun jellyBtn(label: String, kind: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), 0, dp(6), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setJellyBtn(this, kind, true)
            pressable(onClick)
        }

    private fun buildCodingPanel(): View {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.setBackgroundColor(CodeTheme.BG)

        // ---------------- title bar (back, Ultron Code, mic, run, menu) ----------------
        val title = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setBackgroundColor(CodeTheme.TITLE)
            setPadding(dp(6), 0, dp(6), 0)
        }
        codingTitleBar = title
        fun barButton(glyph: View, desc: String, onClick: () -> Unit): FrameLayout {
            val f = FrameLayout(this)
            f.addView(glyph, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            f.contentDescription = desc
            f.pressable(onClick)
            return f
        }
        title.addView(barButton(IconView(this, Icons.BACK, Color.WHITE), "Back to chat") { setWorkMode(WorkMode.CHAT) }, lp(dp(44), dp(44)))
        codingJelly = JellyfishView(this)
        title.addView(codingJelly, lp(dp(30), dp(30)).apply { marginStart = dp(2) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(oceanText("Ultron Code", 15f, Color.WHITE, true))
        val subtitle = oceanText("", 10.5f, CodeTheme.MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        codingSubtitle = subtitle
        titles.addView(subtitle)
        title.addView(titles, lp(0, -2, 1f).apply { marginStart = dp(8) })
        val micGlyph = IconView(this, Icons.MIC, Color.WHITE)
        codingMicIcon = micGlyph
        title.addView(barButton(micGlyph, "Ultron voice") { toggleVoice() }, lp(dp(44), dp(44)))
        title.addView(barButton(BarGlyphView(this, 0, CodeTheme.GREEN), "Run preview") { showCodingPreview() }, lp(dp(44), dp(44)))
        val dotsBox = barButton(BarGlyphView(this, 1, Color.WHITE), "More") { }
        dotsBox.setOnClickListener { showCodingMenu(dotsBox) }
        title.addView(dotsBox, lp(dp(44), dp(44)))
        panel.addView(title, lp(-1, -2))

        // thin progress line while Ultron is generating
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(CodeTheme.ACCENT)
            visibility = View.INVISIBLE
        }
        codingProgress = progress
        panel.addView(progress, lp(-1, dp(3)))

        // ---------------- file tabs ----------------
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(CodeTheme.TAB_BAR)
        }
        codingTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabScroll.addView(codingTabs, ViewGroup.LayoutParams(-2, dp(36)))
        panel.addView(tabScroll, lp(-1, dp(36)))

        // ---------------- editor (line numbers, current-line highlight, VS Code colours) ----------------
        val editor = CodeEditText(this)
        codingEditor = editor
        editor.apply {
            hint = "Generated HTML / CSS / JavaScript appears here"
            textSize = 13f
            setTextColor(CodeTheme.TEXT)
            setHintTextColor(CodeTheme.MUTED)
            setBackgroundColor(CodeTheme.BG)
            gravity = Gravity.TOP or Gravity.START
            setLineSpacing(0f, 1.18f)
            isVerticalScrollBarEnabled = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            refreshGutter()
            onCursor = { line, col ->
                codingLine = line
                codingCol = col
                refreshCursorInfo()
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    refreshGutter()
                    if (codingLoading) return
                    this@MainActivity.handler.removeCallbacks(codingHl)
                    this@MainActivity.handler.postDelayed(codingHl, 450L)
                }
            })
        }
        panel.addView(editor, lp(-1, 0, 1f))

        // ---------------- symbol bar (only while typing code) ----------------
        val symbolScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(CodeTheme.TAB_BAR)
            visibility = View.GONE
        }
        val symbolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun insertSymbol(text: String, caretBack: Int) {
            val e = codingEditor
            val a = maxOf(e.selectionStart, 0)
            val b = maxOf(e.selectionEnd, 0)
            val st = minOf(a, b)
            e.text.replace(st, maxOf(a, b), text)
            e.setSelection((st + text.length - caretBack).coerceAtLeast(0))
        }
        val symbols = listOf(
            "TAB" to "  ", "<" to "<", ">" to ">", "/" to "/", "{ }" to "{}", "( )" to "()", "[ ]" to "[]",
            "\" \"" to "\"\"", "' '" to "''", ";" to ";", ":" to ":", "=" to "=", "#" to "#", "." to ".", "," to ",", "\$" to "\$"
        )
        for ((label, ins) in symbols) {
            val pairLike = ins in setOf("{}", "()", "[]", "\"\"", "''")
            symbolRow.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.MONOSPACE
                setTextColor(CodeTheme.TEXT)
                minWidth = dp(40)
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener { insertSymbol(ins, if (pairLike) 1 else 0) }
            }, lp(-2, dp(36)))
        }
        symbolScroll.addView(symbolRow, ViewGroup.LayoutParams(-2, dp(36)))
        panel.addView(symbolScroll, lp(-1, -2))
        editor.setOnFocusChangeListener { _, focused -> symbolScroll.visibility = if (focused) View.VISIBLE else View.GONE }

        // ---------------- AI prompt dock ----------------
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CodeTheme.TITLE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        codingPrompt = EditText(this).apply {
            hint = "Ask Ultron to build or change the website…"
            textSize = 13.5f
            minLines = 1
            maxLines = 3
            setTextColor(Color.WHITE)
            setHintTextColor(CodeTheme.MUTED)
            background = oceanRect(10, CodeTheme.INPUT, CodeTheme.BORDER)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.CENTER_VERTICAL
        }
        dock.addView(codingPrompt, lp(0, -2, 1f))
        codingGenBtn = jellyBtn("Generate", 0) { requestCoding(false) }
        codingUpdateBtn = jellyBtn("Update", 1) {
            if (CodingEngine.isBusy) { codingStopAt = System.currentTimeMillis(); CodingEngine.cancel() }
            else if (System.currentTimeMillis() - codingStopAt > 1200L) requestCoding(true)
        }
        dock.addView(codingGenBtn, lp(dp(86), dp(40)).apply { marginStart = dp(8) })
        dock.addView(codingUpdateBtn, lp(dp(70), dp(40)).apply { marginStart = dp(6) })
        panel.addView(dock, lp(-1, -2))
        // kept for refreshCodingUi (the ZIP action now lives in the ⋮ menu)
        codingDownloadBtn = jellyBtn("Download ZIP", 1) { downloadCodingZip() }

        // ---------------- status bar ----------------
        val sbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(24)
            setBackgroundColor(CodeTheme.ACCENT)
            setPadding(dp(10), 0, dp(10), 0)
        }
        codingStatusBar = sbar
        codingStatus = oceanText("Ready", 10.5f, Color.WHITE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        codingStatus.setOnClickListener {
            if (!CodingEngine.isBusy && CodingEngine.partial != null) {
                commitCodingEditor()
                CodingEngine.adoptPartial()
                refreshCodingUi()
                Toast.makeText(this, "Partial output editor mein khul gaya (project complete nahi hai)", Toast.LENGTH_LONG).show()
            }
        }
        sbar.addView(codingStatus, lp(0, -2, 1f))
        val cursorInfo = oceanText("", 10.5f, Color.WHITE).apply { maxLines = 1 }
        codingCursorInfo = cursorInfo
        sbar.addView(cursorInfo, lp(-2, -2).apply { marginStart = dp(8) })
        panel.addView(sbar, lp(-1, -2))

        codingLastStage = CodingEngine.stage
        loadCodingEditor()
        refreshCodingUi()
        return panel
    }

    private var codeColorRow: Row? = null

    /** Settings > Code colour: colour of the live code shown while Ultron builds a website. */
    private var languageRow: Row? = null
    private var emotionLevelRow: Row? = null
    private var keepChatRow: Row? = null

    /** Settings > Emotion level: slide to increase / decrease how much emotion Ultron shows (all three styles). */
    private fun showEmotionLevelDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(18), dp(24), dp(6)) }
        val label = TextView(this).apply { textSize = 16f; setPadding(0, 0, 0, dp(14)) }
        val bar = android.widget.SeekBar(this).apply { max = 4; progress = UltronEmotion.level(this@MainActivity) - 1 }
        label.text = UltronEmotion.levelLabel(bar.progress + 1)
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) { label.text = UltronEmotion.levelLabel(p + 1) }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        box.addView(label)
        box.addView(bar)
        AlertDialog.Builder(this)
            .setTitle("Emotion level")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val lv = bar.progress + 1
                prefs.edit().putInt(UltronEmotion.PREF_LEVEL, lv).apply()
                emotionLevelRow?.sub?.text = UltronEmotion.levelLabel(lv)
                if (active) { client.stop(); client.connectAndStart() }
                Toast.makeText(this, "Emotion level: ${UltronEmotion.levelLabel(lv)}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Settings > Language: Ultron speaks the chosen language in every emotion style (Normal / Agent / Girlfriend). */
    private fun showLanguageDialog() {
        AlertDialog.Builder(this)
            .setTitle("Language")
            .setSingleChoiceItems(UltronLanguage.labels(), UltronLanguage.index(this)) { d, which ->
                val lang = UltronLanguage.ALL[which]
                prefs.edit().putString(UltronLanguage.PREF, lang.id).apply()
                languageRow?.sub?.text = lang.label
                if (active) { client.stop(); client.connectAndStart() }
                Toast.makeText(this, "Language: ${lang.label}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCodeColorDialog() {
        AlertDialog.Builder(this)
            .setTitle("Code colour")
            .setSingleChoiceItems(LiveCodeColors.names.toTypedArray(), LiveCodeColors.index(this)) { d, which ->
                prefs.edit().putInt(LiveCodeColors.PREF, which).apply()
                codeColorRow?.sub?.text = LiveCodeColors.names[which]
                if (::liveCodeView.isInitialized) liveCodeView.setTextColor((LiveCodeColors.values[which] and 0x00FFFFFF) or (0xA0 shl 24))
                Toast.makeText(this, "Code colour: ${LiveCodeColors.names[which]}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshCodingSubtitle() {
        val n = CodingEngine.project.files.size
        codingSubtitle?.text = if (n == 0) "No project yet" else "$n file${if (n == 1) "" else "s"} • " + CodingEngine.project.files.keys.joinToString(", ")
    }

    private fun refreshCursorInfo() {
        codingCursorInfo?.text = "Ln $codingLine, Col $codingCol   ${CodeTheme.language(codingActiveFile)}   UTF-8"
    }

    private fun showCodingMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Copy file")
        pm.menu.add(0, 2, 1, "Copy all files")
        pm.menu.add(0, 3, 2, "Download ZIP")
        pm.menu.add(0, 4, 3, "Back to Chat")
        pm.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> copyCodingFile()
                2 -> copyCodingAll()
                3 -> downloadCodingZip()
                4 -> setWorkMode(WorkMode.CHAT)
            }
            true
        }
        pm.show()
    }

    // ---- full-screen coding mode ----

    /** The Coding workspace takes the whole screen (no header, no tab pill, no bottom nav). */
    private fun codingFull(): Boolean = page == Page.CHAT && workMode == WorkMode.CODING

    private fun applyCodingFullscreen() {
        if (!::workContent.isInitialized || !::navBar.isInitialized || !::pagesHost.isInitialized) return
        val full = codingFull()
        chatHeaderView?.visibility = if (full) View.GONE else View.VISIBLE
        chatTabsView?.visibility = if (full) View.GONE else View.VISIBLE
        val side = if (full) 0 else dp(18)
        chatPageRoot?.setPadding(side, if (full) 0 else dp(8), side, if (full) 0 else dp(8))
        reapplyInsets()
        applySystemBars()
        if (full) { if (::liveCodeView.isInitialized) liveCodeView.visibility = View.GONE } else updateLiveCode()
    }

    /** Page padding / nav visibility from the stored system-bar insets (full-screen coding has no nav bar). */
    private fun reapplyInsets() {
        if (!::pagesHost.isInitialized || !::navBar.isInitialized) return
        val full = codingFull()
        val bottom = when {
            full -> if (imeVisible) insetBottom else 0
            imeVisible -> insetBottom + dp(8)
            else -> insetBottom + dp(104)
        }
        pagesHost.setPadding(0, if (full) 0 else insetTop, 0, bottom)
        (navBar.layoutParams as FrameLayout.LayoutParams).bottomMargin = insetBottom + dp(10)
        navBar.requestLayout()
        navBar.visibility = if (imeVisible || full) View.GONE else View.VISIBLE
        codingTitleBar?.setPadding(dp(6), if (full) insetTop else 0, dp(6), 0)
        codingStatusBar?.setPadding(dp(10), 0, dp(10), if (full && !imeVisible) insetBottom else 0)
    }

    /** After a voice/chat-started website build finishes, open its index.html preview by itself. */
    private fun maybeAutoPreview() {
        if (CodingEngine.autoPreviewRun < 0 || CodingEngine.autoPreviewRun != CodingEngine.runId) return
        if (CodingEngine.isBusy || CodingEngine.stage != CodingEngine.Stage.COMPLETED || !CodingEngine.project.complete) return
        if (!PreviewHost.foreground) return // onResume shows it as soon as Ultron is on screen again
        CodingEngine.autoPreviewRun = -1
        handler.postDelayed({ if (!isFinishing && !isDestroyed) showCodingPreview() }, 700L)
    }

    // ---- editor state ----

    private fun highlightCodingEditor() {
        if (!::codingEditor.isInitialized) return
        codingLoading = true
        try { CodeHighlighter.apply(codingEditor.text, codingActiveFile) } catch (_: Exception) { } finally { codingLoading = false }
    }

    /** Puts the active project file into the editor. */
    private fun loadCodingEditor() {
        val files = CodingEngine.project.files
        if (!files.containsKey(codingActiveFile)) codingActiveFile = files.keys.firstOrNull() ?: "index.html"
        codingSeenVersion = CodingEngine.projectVersion
        codingLoading = true
        codingEditor.setText(files[codingActiveFile].orEmpty())
        codingLoading = false
        codingEditor.refreshGutter()
        highlightCodingEditor()
        rebuildCodingTabs()
        refreshCodingSubtitle()
        refreshCursorInfo()
    }

    /** Saves editor text into the project. Skipped if the project was replaced and the editor has not reloaded yet. */
    private fun commitCodingEditor() {
        if (!::codingEditor.isInitialized || codingSeenVersion != CodingEngine.projectVersion) return
        if (CodingEngine.project.files.containsKey(codingActiveFile)) {
            CodingEngine.project.files[codingActiveFile] = codingEditor.text.toString()
        }
    }

    private fun rebuildCodingTabs() {
        codingTabs.removeAllViews()
        for (path in CodingEngine.project.files.keys) {
            val on = path == codingActiveFile
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(if (on) CodeTheme.BG else CodeTheme.TAB)
                setOnClickListener { switchCodingFile(path) }
            }
            tab.addView(View(this).apply { setBackgroundColor(if (on) CodeTheme.ACCENT else Color.TRANSPARENT) }, lp(-1, dp(2)))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CodeTheme.extColor(path)) }
            }
            row.addView(dot, lp(dp(8), dp(8)).apply { rightMargin = dp(8) })
            row.addView(TextView(this).apply {
                text = path
                textSize = 12.5f
                typeface = Typeface.MONOSPACE
                setTextColor(if (on) Color.WHITE else CodeTheme.MUTED)
            })
            tab.addView(row, lp(-2, 0, 1f))
            codingTabs.addView(tab, lp(-2, -1).apply { rightMargin = dp(1) })
        }
    }

    private fun switchCodingFile(path: String) {
        if (path == codingActiveFile) return
        commitCodingEditor()
        codingActiveFile = path
        loadCodingEditor()
    }

    private fun refreshCodingUi() {
        if (!::codingStatus.isInitialized) return
        val busy = CodingEngine.isBusy
        if (codingSeenVersion != CodingEngine.projectVersion) loadCodingEditor()
        codingEditor.isEnabled = !busy
        codingJelly.busy = busy

        codingGenBtn.text = if (busy) "Working…" else "Generate"
        setJellyBtn(codingGenBtn, 0, !busy)
        codingUpdateBtn.text = if (busy) "Stop" else "Update"
        setJellyBtn(codingUpdateBtn, if (busy) 2 else 1, true)
        codingDownloadBtn.alpha = if (CodingEngine.project.complete && !busy) 1f else 0.5f

        val st = CodingEngine.stage
        val secs = (System.currentTimeMillis() - CodingEngine.startedMs) / 1000
        val d = CodingEngine.detail
        var text = when (st) {
            CodingEngine.Stage.IDLE ->
                if (CodingEngine.project.complete) "Project ready • ${CodingEngine.project.files.size} file(s). Edit, Preview or Download."
                else "Describe your project and tap Generate."
            CodingEngine.Stage.PLANNING -> "Planning • $d"
            CodingEngine.Stage.GENERATING -> "Generating files • ${secs}s • $d"
            CodingEngine.Stage.CONTINUING -> "Generating files • ${secs}s • $d"
            CodingEngine.Stage.PREPARING -> "Preparing preview • $d"
            CodingEngine.Stage.COMPLETED -> "Completed • $d"
            CodingEngine.Stage.FAILED -> "Failed • $d"
            CodingEngine.Stage.CANCELLED -> d
        }
        if (st == CodingEngine.Stage.FAILED && CodingEngine.partial != null && !busy) text += "\nTap here to open the partial output."
        codingStatus.text = text.replace("\n", " · ")
        codingStatus.setTextColor(Color.WHITE)
        codingStatusBar?.setBackgroundColor(when {
            st == CodingEngine.Stage.FAILED -> CodeTheme.ERROR
            busy -> CodeTheme.BUSY
            else -> CodeTheme.ACCENT
        })
        codingProgress?.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        refreshCodingSubtitle()

        if (st == CodingEngine.Stage.COMPLETED && codingLastStage != st) {
            Toast.makeText(this, "Project ready ✓", Toast.LENGTH_SHORT).show()
        }
        codingLastStage = st

        updateHomeCodingCard()
        maybeAutoPreview()
        handler.removeCallbacks(codingTick)
        if (busy) handler.postDelayed(codingTick, 1000L)
    }

    // ---- home-screen progress card (only inside Ultron's Home page) ----

    private fun buildHomeCodingCard(): View {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(10)); visibility = View.GONE }
        card.background = oceanRect(18, Color.argb(225, 10, 22, 51), Color.argb(100, 76, 224, 245))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        homeJelly = JellyfishView(this)
        row.addView(homeJelly, lp(dp(36), dp(36)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homeCodingTitle = oceanText("", 13f, Ocean.TEXT, true)
        homeCodingSub = oceanText("", 11f, Ocean.MUTED).apply { maxLines = 2 }
        col.addView(homeCodingTitle)
        col.addView(homeCodingSub)
        row.addView(col, lp(0, -2, 1f).apply { marginStart = dp(8) })
        card.addView(row)
        homeShimmer = ShimmerBar(this)
        card.addView(homeShimmer, lp(-1, dp(3)).apply { topMargin = dp(8) })
        card.pressable {
            homeCodingDismissedRun = CodingEngine.runId
            show(Page.CHAT)
            setWorkMode(WorkMode.CODING)
            updateHomeCodingCard()
        }
        homeCodingCard = card
        return card
    }

    private fun updateLiveCode() {
        if (!::liveCodeView.isInitialized) return
        if (codingFull() || LiveCodeOverlay.canDraw(this)) { liveCodeView.visibility = View.GONE; return } // editor / system overlay already show the code
        val code = CodingEngine.liveCode
        if (!CodingEngine.isBusy || code.isBlank()) { liveCodeView.visibility = View.GONE; return }
        liveCodeView.text = code.lines().takeLast(40).joinToString("\n") { it.take(60) }
        liveCodeView.visibility = View.VISIBLE
    }

    private fun updateHomeCodingCard() {
        val card = homeCodingCard ?: return
        val st = CodingEngine.stage
        val busy = CodingEngine.isBusy
        val show = st != CodingEngine.Stage.IDLE && (busy || homeCodingDismissedRun != CodingEngine.runId)
        card.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val secs = (System.currentTimeMillis() - CodingEngine.startedMs) / 1000
        homeCodingTitle.text = when (st) {
            CodingEngine.Stage.PLANNING -> "Planning"
            CodingEngine.Stage.GENERATING, CodingEngine.Stage.CONTINUING -> "Generating files"
            CodingEngine.Stage.PREPARING -> "Preparing preview"
            CodingEngine.Stage.COMPLETED -> "Completed"
            CodingEngine.Stage.FAILED -> "Generation failed"
            CodingEngine.Stage.CANCELLED -> "Stopped"
            CodingEngine.Stage.IDLE -> ""
        }
        homeCodingSub.text = when (st) {
            CodingEngine.Stage.COMPLETED -> "Your project is ready. Tap to open Coding."
            CodingEngine.Stage.FAILED -> CodingEngine.detail.lineSequence().firstOrNull().orEmpty().take(110)
            CodingEngine.Stage.CANCELLED -> "Tap to open Coding."
            else -> "Coding in background • ${secs}s"
        }
        homeJelly.busy = busy
        homeShimmer.running = busy
    }

    /** Bottom sheet opened by the Home "Documents" chip: Resume, Biodata, Letters, Other. */
    // ================================================================= LOCATION TOOLS (Home > Location)

    /** Runs a location action on a worker thread (fingerprint/PIN prompts and Accessibility waits must never block the UI thread). */
    private fun runLocationAction(name: String, args: org.json.JSONObject, busy: String) {
        Toast.makeText(this, busy, Toast.LENGTH_SHORT).show()
        Thread {
            val r = try { ActionExecutor(this).execute(name, args) } catch (e: Exception) { ActionResult(false, e.message ?: "Action fail hua") }
            runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this, r.message, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun ensureLocationPermissionUi(): Boolean {
        val granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 94)
            Toast.makeText(this, "Location permission Allow karein, phir dobara dabayein", Toast.LENGTH_LONG).show()
        }
        return granted
    }

    private fun whereAmI() {
        if (!ensureLocationPermissionUi()) return
        Toast.makeText(this, "Location dhoondh raha hoon\u2026", Toast.LENGTH_SHORT).show()
        Thread {
            val r = try { ActionExecutor(this).execute("get_my_location", org.json.JSONObject()) } catch (e: Exception) { ActionResult(false, e.message ?: "fail") }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val b = AlertDialog.Builder(this).setTitle("Where am I?").setMessage(r.message).setNegativeButton("Close", null)
                val link = Regex("https://maps\\.google\\.com/\\?q=\\S+").find(r.message)?.value
                if (r.ok && link != null) {
                    b.setPositiveButton("Open in Maps") { _, _ -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } catch (_: Exception) { } }
                    b.setNeutralButton("Share") { _, _ ->
                        try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Meri location: $link"), "Share location")) } catch (_: Exception) { }
                    }
                }
                b.show()
            }
        }.start()
    }

    /** Row of equal-width selectable chips. */
    private fun choiceRow(options: List<String>, start: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this)
        val views = ArrayList<TextView>()
        fun paint(sel: Int) {
            views.forEachIndexed { i, v ->
                v.setTextColor(if (i == sel) cur.text else cur.muted)
                v.background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (i == sel) withAlpha(cur.accent, 48) else Color.TRANSPARENT)
                    setStroke(dp(1), withAlpha(cur.accent, if (i == sel) 150 else 60))
                }
            }
        }
        options.forEachIndexed { i, o ->
            val v = TextView(this).apply {
                text = o; textSize = 12f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(10), dp(4), dp(10)); maxLines = 1
                setOnClickListener { paint(i); onPick(i) }
            }
            views.add(v)
            row.addView(v, lp(0, -2, 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        paint(start)
        return row
    }

    private fun showLocationSheet() {
        if (isFinishing || isDestroyed) return
        ensureLocationPermissionUi()
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val wrap = FrameLayout(this).apply { setPadding(dp(10), 0, dp(10), dp(10)) }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(18)) }
        val solid = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(withAlpha(cur.surface, 248)) }
        val g = GlassDrawable(resources.displayMetrics.density, 28f).apply { level = 1.2f; glow = 0.5f; applyTheme(cur) }
        panel.background = LayerDrawable(arrayOf(solid, g))
        val handle = View(this).apply { background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(withAlpha(cur.muted, 120)) } }
        panel.addView(handle, lp(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        panel.addView(TextView(this).apply { text = "Live Location"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cur.text) })
        panel.addView(TextView(this).apply {
            text = "Voice se bhi bol sakte ho: \"Ajit ko WhatsApp par mera live location bhej do\" ya \"yahan se Delhi jana hai\"."
            textSize = 12.5f; setTextColor(cur.muted); setPadding(0, dp(4), 0, dp(14))
        })

        fun field(hint: String): EditText = EditText(this).apply {
            this.hint = hint; textSize = 14f; setSingleLine(true)
            setTextColor(cur.text); setHintTextColor(cur.muted)
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(withAlpha(cur.surface2, 200)); setStroke(dp(1), withAlpha(cur.accent, 70)) }
        }
        fun button(label: String, primary: Boolean, onClick: () -> Unit): View = tv(label, 13.5f, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), dp(13), dp(12), dp(13))
            if (primary) {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(cur.accent2, cur.accent)).apply { cornerRadius = dp(16).toFloat() }
                setTextColor(Color.WHITE)
            } else glass(this, 16, 0.8f, 0f)
            pressable(onClick)
        }

        // ---- send to a contact
        panel.addView(tv("SEND TO A CONTACT", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), 0, 0, dp(8)) })
        val contact = field("Contact name (jaise Ajit, Prabhat)")
        panel.addView(contact, lp(-1, dp(48)))
        var appIdx = 0
        val appKeys = listOf("whatsapp", "whatsapp business", "messenger")
        panel.addView(choiceRow(listOf("WhatsApp", "WA Business", "Messenger"), 0) { appIdx = it }, lp(-1, -2).apply { topMargin = dp(10) })
        var durIdx = 1
        val durMins = listOf(15, 60, 480)
        panel.addView(choiceRow(listOf("15 min", "1 hour", "8 hours"), 1) { durIdx = it }, lp(-1, -2).apply { topMargin = dp(8) })
        fun needContact(): String? {
            val c = contact.text.toString().trim()
            if (c.isEmpty()) Toast.makeText(this, "Pehle contact ka naam likho", Toast.LENGTH_SHORT).show()
            return c.takeIf { it.isNotEmpty() }
        }
        panel.addView(button("Send live location", true) {
            val c = needContact() ?: return@button
            if (!ensureLocationPermissionUi()) return@button
            dialog.dismiss()
            runLocationAction("send_live_location", org.json.JSONObject().put("app", appKeys[appIdx]).put("contact_name", c).put("duration_minutes", durMins[durIdx]), "Live location bhej raha hoon\u2026")
        }, lp(-1, -2).apply { topMargin = dp(12) })
        val two = LinearLayout(this)
        two.addView(button("Current spot link", false) {
            val c = needContact() ?: return@button
            if (!ensureLocationPermissionUi()) return@button
            dialog.dismiss()
            runLocationAction("send_location_message", org.json.JSONObject().put("app", appKeys[appIdx]).put("contact_name", c), "Location bhej raha hoon\u2026")
        }, lp(0, -2, 1f).apply { rightMargin = dp(5) })
        two.addView(button("Stop sharing", false) {
            val c = needContact() ?: return@button
            dialog.dismiss()
            runLocationAction("stop_live_location", org.json.JSONObject().put("app", appKeys[appIdx]).put("contact_name", c), "Sharing band kar raha hoon\u2026")
        }, lp(0, -2, 1f).apply { leftMargin = dp(5) })
        panel.addView(two, lp(-1, -2).apply { topMargin = dp(9) })

        // ---- navigation
        panel.addView(tv("NAVIGATE FROM HERE", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(20), 0, dp(8)) })
        val dest = field("Kahan jana hai? (Delhi, Kerala, Gujarat...)")
        panel.addView(dest, lp(-1, dp(48)))
        val quick = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val quickRow = LinearLayout(this)
        listOf("Delhi", "Kerala", "Gujarat", "Mumbai", "Home", "Office").forEach { place ->
            quickRow.addView(tv(place, 12.5f, bold = true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                glass(this, 14, 0.8f, 0f)
                pressable { dest.setText(place); dest.setSelection(place.length) }
            }, lp(-2, -2).apply { rightMargin = dp(7) })
        }
        quick.addView(quickRow)
        panel.addView(quick, lp(-1, -2).apply { topMargin = dp(9) })
        var modeIdx = 0
        val modeKeys = listOf("driving", "two_wheeler", "walking", "transit")
        panel.addView(choiceRow(listOf("Car", "Bike", "Walk", "Transit"), 0) { modeIdx = it }, lp(-1, -2).apply { topMargin = dp(9) })
        panel.addView(button("Start live navigation", true) {
            val d = dest.text.toString().trim()
            if (d.isEmpty()) { Toast.makeText(this, "Destination likho", Toast.LENGTH_SHORT).show(); return@button }
            dialog.dismiss()
            runLocationAction("navigate_to", org.json.JSONObject().put("place", d).put("mode", modeKeys[modeIdx]), "Route khol raha hoon\u2026")
        }, lp(-1, -2).apply { topMargin = dp(12) })

        // ---- extras
        panel.addView(tv("MORE", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(20), 0, dp(8)) })
        val place = field("Place ka naam (home, office...)")
        panel.addView(place, lp(-1, dp(48)))
        panel.addView(button("Save my current spot with this name", false) {
            val n = place.text.toString().trim()
            if (n.isEmpty()) { Toast.makeText(this, "Place ka naam likho", Toast.LENGTH_SHORT).show(); return@button }
            if (!ensureLocationPermissionUi()) return@button
            runLocationAction("save_place", org.json.JSONObject().put("name", n), "Save kar raha hoon\u2026")
        }, lp(-1, -2).apply { topMargin = dp(9) })
        val sos = field("Emergency contacts (comma se alag, max 3)")
        panel.addView(sos, lp(-1, dp(48)).apply { topMargin = dp(12) })
        val sosRow = LinearLayout(this)
        sosRow.addView(button("Save SOS contacts", false) {
            val n = sos.text.toString().trim()
            if (n.isEmpty()) { Toast.makeText(this, "Naam likho", Toast.LENGTH_SHORT).show(); return@button }
            runLocationAction("set_emergency_contact", org.json.JSONObject().put("contact_names", n), "Save kar raha hoon\u2026")
        }, lp(0, -2, 1f).apply { rightMargin = dp(5) })
        sosRow.addView(button("Send SOS location", false) {
            if (!ensureLocationPermissionUi()) return@button
            dialog.dismiss()
            runLocationAction("send_emergency_location", org.json.JSONObject(), "SOS bhej raha hoon\u2026")
        }, lp(0, -2, 1f).apply { leftMargin = dp(5) })
        panel.addView(sosRow, lp(-1, -2).apply { topMargin = dp(9) })
        panel.addView(tv("Live location bhejne se pehle fingerprint/PIN poochha jata hai. Ultron GPS fake/spoof nahi karti.", 11f, muted = true).apply { setPadding(dp(4), dp(14), dp(4), 0) })

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(panel) }
        wrap.addView(scroll, FrameLayout.LayoutParams(-1, -2))
        dialog.setContentView(wrap)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.BOTTOM)
            setLayout((resources.displayMetrics.widthPixels * .98f).toInt(), (resources.displayMetrics.heightPixels * .88f).toInt())
            attributes?.windowAnimations = android.R.style.Animation_InputMethod
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
    }

    private fun showDocumentsSheet() {
        if (isFinishing || isDestroyed) return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val wrap = FrameLayout(this).apply { setPadding(dp(10), 0, dp(10), dp(10)) }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(18)) }
        val solid = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(withAlpha(cur.surface, 248)) }
        val g = GlassDrawable(resources.displayMetrics.density, 28f).apply { level = 1.2f; glow = 0.5f; applyTheme(cur) }
        panel.background = LayerDrawable(arrayOf(solid, g))

        val handle = View(this).apply { background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(withAlpha(cur.muted, 120)) } }
        panel.addView(handle, lp(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        panel.addView(TextView(this).apply { text = "Documents"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cur.text) })
        panel.addView(TextView(this).apply {
            text = "Ultron step-by-step poochegi, phir modern PDF ban jayegi."
            textSize = 12.5f; setTextColor(cur.muted); setPadding(0, dp(4), 0, dp(14))
        })

        fun docCard(title: String, desc: String, icon: Int, type: String) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(13), dp(14), dp(13)) }
            card.addView(IconView(this, icon).themed { color = it.accent }, lp(dp(28), dp(28)).apply { rightMargin = dp(12) })
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(tv(title, 15f, bold = true))
            texts.addView(tv(desc, 11.5f, muted = true).apply { setPadding(0, dp(2), 0, 0) })
            card.addView(texts, lp(0, -2, 1f))
            card.addView(IconView(this, Icons.CHEVRON).themed { color = it.muted }, lp(dp(16), dp(16)))
            glass(card, 18, 0.8f, 0f)
            card.pressable { dialog.dismiss(); startDocumentWorkflow(type) }
            panel.addView(card, lp(-1, -2).apply { bottomMargin = dp(9) })
        }
        docCard("Resume / CV", "Modern 2-column professional resume", Icons.PROFILE, "Resume")
        docCard("Biodata", "Clean modern biodata with photo", Icons.BOOK, "Biodata")
        docCard("Applications & Letters", "Job, leave aur request letters", Icons.PEN, "Application")
        docCard("Other Documents", "Reports, forms aur custom documents", Icons.CHECK, "Other Document")
        if (docType.isNotBlank() && docAnswers.isNotEmpty()) {
            val resume = tv("Continue saved $docType draft", 13f, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener { dialog.dismiss(); resumeDocumentWorkflow() }
            }
            glass(resume, 14, 0.7f, 0f)
            panel.addView(resume, lp(-1, -2).apply { topMargin = dp(2) })
        }
        wrap.addView(panel, FrameLayout.LayoutParams(-1, -2))
        dialog.setContentView(wrap)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.BOTTOM)
            attributes?.windowAnimations = android.R.style.Animation_InputMethod
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun startDocumentWorkflow(type: String) {
        if (docType == type && docAnswers.isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("$type draft found")
                .setMessage("Aap saved draft continue karna chahte hain ya naya document banana?")
                .setPositiveButton("Continue") { _, _ -> resumeDocumentWorkflow() }
                .setNegativeButton("New") { _, _ -> beginDocument(type) }
                .setNeutralButton("Cancel", null).show()
        } else beginDocument(type)
    }

    private fun beginDocument(type: String) {
        docType = type
        docAnswers = LinkedHashMap()
        docFieldIndex = 0
        generatedDocument = ""
        docFields = when (type) {
            "Resume" -> listOf(
                DocField("name", "Full name"), DocField("phone", "Phone number", true),
                DocField("email", "Email address", true), DocField("city", "City / location", true),
                DocField("objective", "Career objective (or type Skip)", true),
                DocField("education", "Education / qualifications"), DocField("skills", "Skills"),
                DocField("experience", "Work experience / fresher", true),
                DocField("projects", "Projects / achievements", true),
                DocField("languages", "Languages known", true)
            )
            "Biodata" -> listOf(
                DocField("name", "Full name"), DocField("dob", "Date of birth", true),
                DocField("gender", "Gender", true), DocField("phone", "Phone number", true),
                DocField("address", "Address / city", true), DocField("education", "Education", true),
                DocField("occupation", "Occupation", true), DocField("family", "Family details", true),
                DocField("marital", "Marital status", true), DocField("other", "Other details (optional)", true)
            )
            "Application" -> listOf(
                DocField("name", "Applicant full name"), DocField("recipient", "Application kisko deni hai (e.g. Principal/Manager)"),
                DocField("organization", "School / company / organization name", true),
                DocField("subject", "Application subject"), DocField("reason", "Reason and required details"),
                DocField("dates", "Relevant dates / duration (if any)", true),
                DocField("language", "Language: Hindi or English", true)
            )
            else -> listOf(
                DocField("name", "Your name / document owner", true),
                DocField("kind", "Kis tarah ka document banana hai?"),
                DocField("purpose", "Document ka purpose aur required details"),
                DocField("language", "Language: Hindi or English", true)
            )
        }
        persistDocumentDraft()
        askDocumentField()
    }

    private fun resumeDocumentWorkflow() {
        if (docType.isBlank() || docFields.isEmpty()) { beginDocument("Resume"); return }
        askDocumentField()
    }

    private fun askDocumentField() {
        while (docFieldIndex < docFields.size && docAnswers.containsKey(docFields[docFieldIndex].key)) docFieldIndex++
        if (docFieldIndex >= docFields.size) { showGeneratedDocument(buildDocumentText()); return }
        val field = docFields[docFieldIndex]
        val input = EditText(this).apply {
            hint = field.hint.ifBlank { if (field.optional) "Optional — Skip kar sakte hain" else "Yahan type karein" }
            setText(docAnswers[field.key].orEmpty())
            setTextColor(cur.text); setHintTextColor(cur.muted)
            inputType = if (field.key in listOf("reason","education","skills","experience","projects","family","purpose","other","objective","address")) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_CLASS_TEXT
            minLines = if (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) 3 else 1
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(4)); addView(input, lp(-1, -2)) }
        val dialog = AlertDialog.Builder(this).setTitle("$docType • ${docFieldIndex + 1}/${docFields.size}")
            .setMessage(field.label).setView(wrap)
            .setPositiveButton(if (docFieldIndex == docFields.lastIndex) "Finish" else "Next", null)
            .setNegativeButton("Back", null)
            .setNeutralButton(if (field.optional) "Skip" else "Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                if (value.isBlank() && !field.optional) {
                    input.error = "Ye detail zaroori hai"; return@setOnClickListener
                }
                if (field.key == "email" && value.isNotBlank() && !android.util.Patterns.EMAIL_ADDRESS.matcher(value).matches()) {
                    input.error = "Valid email enter karein ya Skip karein"; return@setOnClickListener
                }
                if (field.key == "phone" && value.isNotBlank() && value.count { it.isDigit() } < 7) {
                    input.error = "Phone number check karein"; return@setOnClickListener
                }
                if (value.isNotBlank()) docAnswers[field.key] = value else docAnswers.remove(field.key)
                persistDocumentDraft()
                docFieldIndex++
                dialog.dismiss()
                askDocumentField()
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
                if (docFieldIndex > 0) { docFieldIndex--; askDocumentField() }
                else Toast.makeText(this, "Draft saved hai; baad mein continue kar sakte hain", Toast.LENGTH_SHORT).show()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (field.optional) {
                    docAnswers.remove(field.key); persistDocumentDraft(); docFieldIndex++; dialog.dismiss(); askDocumentField()
                } else {
                    dialog.dismiss()
                    Toast.makeText(this, "Required detail enter karein. Draft saved hai.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun persistDocumentDraft() {
        val json = org.json.JSONObject()
        docAnswers.forEach { (k, v) -> json.put(k, v) }
        prefs.edit().putString("tools_doc_type", docType).putString("tools_doc_answers", json.toString())
            .putInt("tools_doc_index", docFieldIndex).putString("tools_doc_generated", generatedDocument).apply()
    }

    private fun buildDocumentText(): String {
        fun v(k: String) = docAnswers[k].orEmpty().trim()
        val name = v("name").ifBlank { "Document" }
        val date = SimpleDateFormat("dd MMMM yyyy", Locale.getDefault()).format(Date())
        val result = when (docType) {
            "Resume" -> buildString {
                append(name.uppercase(Locale.getDefault())).append("\n")
                listOf(v("phone"), v("email"), v("city")).filter { it.isNotBlank() }.joinTo(this, "  | ").also { if (isNotEmpty()) append("\n") }
                append("\nCAREER OBJECTIVE\n").append(v("objective").ifBlank { "Objective not provided." }).append("\n\n")
                append("EDUCATION\n").append(v("education")).append("\n\n")
                append("SKILLS\n").append(v("skills")).append("\n\n")
                if (v("experience").isNotBlank()) append("EXPERIENCE\n").append(v("experience")).append("\n\n")
                if (v("projects").isNotBlank()) append("PROJECTS & ACHIEVEMENTS\n").append(v("projects")).append("\n\n")
                if (v("languages").isNotBlank()) append("LANGUAGES\n").append(v("languages")).append("\n")
            }
            "Biodata" -> buildString {
                append("BIODATA\n\n").append("Name: ").append(name).append("\n")
                listOf("Date of birth" to "dob", "Gender" to "gender", "Phone" to "phone", "Address" to "address",
                    "Education" to "education", "Occupation" to "occupation", "Family details" to "family",
                    "Marital status" to "marital", "Other details" to "other").forEach { (label, key) ->
                    if (v(key).isNotBlank()) append(label).append(": ").append(v(key)).append("\n")
                }
            }
            "Application" -> buildString {
                append(date).append("\n\nTo,\n").append(v("recipient")).append("\n")
                if (v("organization").isNotBlank()) append(v("organization")).append("\n")
                append("\nSubject: ").append(v("subject")).append("\n\n")
                append("Respected Sir/Madam,\n\n").append(v("reason")).append("\n")
                if (v("dates").isNotBlank()) append("\nRelevant dates/duration: ").append(v("dates")).append("\n")
                append("\nKindly consider my request.\n\nThank you.\n\nYours sincerely,\n").append(name).append("\n")
            }
            else -> buildString {
                append(v("kind").ifBlank { "DOCUMENT" }.uppercase(Locale.getDefault())).append("\n\n")
                if (name != "Document") append("Prepared for: ").append(name).append("\n")
                append("Date: ").append(date).append("\n\n").append(v("purpose")).append("\n")
            }
        }.trim()
        generatedDocument = result
        persistDocumentDraft()
        return result
    }

    private fun showGeneratedDocument(text: String) {
        generatedDocument = text
        persistDocumentDraft()
        val editor = EditText(this).apply {
            setText(text); setTextColor(cur.text); setHintTextColor(cur.muted)
            textSize = 14f; gravity = Gravity.TOP; minLines = 12; maxLines = 24
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            if (docType == "Resume" || docType == "Biodata") {
                val photoButton = TextView(this@MainActivity).apply {
                    setText(if (documentPhotoUri != null) "✓ Profile photo selected • Change photo" else "＋ Add profile photo (recommended)")
                    textSize = 13f; setTextColor(cur.accent); gravity = Gravity.CENTER
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    setOnClickListener {
                        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        }
                        try { startActivityForResult(pick, documentPhotoRequestCode) }
                        catch (_: Exception) { Toast.makeText(this@MainActivity, "Gallery open nahi hui", Toast.LENGTH_SHORT).show() }
                    }
                }
                glass(photoButton, 14, 0.8f, 0f)
                addView(photoButton, lp(-1, -2).apply { bottomMargin = dp(8) })
                val previewButton = TextView(this@MainActivity).apply {
                    setText("👁 Full preview (PDF jaisa poora dekhein)")
                    textSize = 13f; setTextColor(cur.accent); gravity = Gravity.CENTER
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    setOnClickListener {
                        val content = editor.text.toString().trim()
                        if (content.isBlank()) { editor.error = "Document khaali nahi ho sakta"; return@setOnClickListener }
                        generatedDocument = content; persistDocumentDraft()
                        showFullPreview(content)
                    }
                }
                glass(previewButton, 14, 0.8f, 0f)
                addView(previewButton, lp(-1, -2).apply { bottomMargin = dp(8) })
            }
            addView(editor, lp(-1, dp(330)))
        }
        val dialog = AlertDialog.Builder(this).setTitle("$docType Preview / Edit").setView(box)
            .setPositiveButton("Save edits", null).setNegativeButton("Export PDF", null).setNeutralButton("Regenerate", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val content = editor.text.toString().trim()
                if (content.isBlank()) { editor.error = "Document khaali nahi ho sakta"; return@setOnClickListener }
                generatedDocument = content; persistDocumentDraft(); dialog.dismiss()
                Toast.makeText(this, "Edits saved in draft", Toast.LENGTH_SHORT).show()
                showGeneratedDocument(generatedDocument)
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                val content = editor.text.toString().trim()
                if (content.isBlank()) { editor.error = "Document khaali nahi ho sakta"; return@setOnClickListener }
                generatedDocument = content; persistDocumentDraft()
                pendingPdfText = content
                pendingPdfTitle = (when (docType) { "Resume" -> "Resume"; "Biodata" -> "Biodata"; "Application" -> "Application"; else -> "Document" }) + ".pdf"
                dialog.dismiss()
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "application/pdf"
                    putExtra(Intent.EXTRA_TITLE, pendingPdfTitle)
                }
                try { startActivityForResult(intent, documentPdfRequestCode) }
                catch (_: Exception) { pendingPdfText = null; saveDocumentPdfToDownloads(content) }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                generatedDocument = buildDocumentText()
                showGeneratedDocument(generatedDocument)
            }
        }
        dialog.show()
    }

    /** Renders the real PDF layout to a temp file and shows every page full-screen (scrollable). */
    private fun showFullPreview(content: String) {
        Toast.makeText(this, "Preview ban raha hai...", Toast.LENGTH_SHORT).show()
        val type = docType
        val photo = documentPhotoUri
        Thread {
            val pages = ArrayList<android.graphics.Bitmap>()
            var error: String? = null
            try {
                val file = java.io.File(cacheDir, "ultron_preview.pdf")
                java.io.FileOutputStream(file).use { DocumentPdf.render(this, type, content, photo, it) }
                val pfd = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = android.graphics.pdf.PdfRenderer(pfd)
                val w = (resources.displayMetrics.widthPixels * 1.5f).toInt()
                for (i in 0 until renderer.pageCount) {
                    val page = renderer.openPage(i)
                    val h = (w * page.height.toFloat() / page.width).toInt()
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    pages.add(bmp)
                }
                renderer.close(); pfd.close()
            } catch (e: Throwable) {
                android.util.Log.e("UltronPdf", "Preview failed", e)
                error = e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                if (error != null || pages.isEmpty()) {
                    Toast.makeText(this, "Preview nahi bana: ${error ?: "empty"}", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                val column = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(64), dp(8), dp(24))
                }
                pages.forEach { bmp ->
                    column.addView(android.widget.ImageView(this).apply {
                        setImageBitmap(bmp); adjustViewBounds = true
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    }, lp(-1, -2).apply { bottomMargin = dp(12) })
                }
                val scroll = android.widget.ScrollView(this).apply { setBackgroundColor(Color.rgb(24, 26, 36)); addView(column) }
                val root = FrameLayout(this)
                root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
                val close = TextView(this).apply {
                    setText("✕  Close"); textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    setBackgroundColor(Color.argb(200, 20, 24, 48))
                    setPadding(dp(18), dp(10), dp(18), dp(10))
                    setOnClickListener { dlg.dismiss() }
                }
                root.addView(close, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(24); rightMargin = dp(14) })
                dlg.setContentView(root)
                dlg.setOnDismissListener { pages.forEach { it.recycle() } }
                dlg.show()
            }
        }.start()
    }

    private fun saveDocumentPdf(uri: Uri) {
        // pendingPdfText lives only in memory; if the activity was recreated while the picker was open,
        // fall back to the persisted draft (the same text is saved right before the picker opens).
        val content = pendingPdfText ?: generatedDocument.takeIf { it.isNotBlank() }
        pendingPdfText = null
        if (content == null) {
            Toast.makeText(this, "Export data nahi mila, dobara Export PDF dabayein", Toast.LENGTH_LONG).show()
            return
        }
        writeDocumentPdf(content, "PDF successfully saved") { contentResolver.openOutputStream(uri, "wt") }
    }

    /** Used when no system "save file" picker exists on the device. */
    private fun saveDocumentPdfToDownloads(content: String) {
        val name = pendingPdfTitle
        writeDocumentPdf(content, "PDF save ho gaya: $name (Downloads / Files app)") { openDownloadsStream(name) }
    }

    private fun openDownloadsStream(fileName: String, mime: String = "application/pdf"): java.io.OutputStream? {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val target = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            return target?.let { contentResolver.openOutputStream(it) }
        }
        val dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: filesDir
        dir.mkdirs()
        return java.io.FileOutputStream(java.io.File(dir, fileName))
    }

    private fun writeDocumentPdf(content: String, successMsg: String, openOut: () -> java.io.OutputStream?) {
        Thread {
            var error: String? = null
            try {
                if (docType == "Resume" || docType == "Biodata") {
                    val modernOut = openOut() ?: throw java.io.IOException("Save location open nahi hui")
                    modernOut.use { DocumentPdf.render(this, docType, content, documentPhotoUri, it) }
                    runOnUiThread { Toast.makeText(this, successMsg, Toast.LENGTH_LONG).show() }
                    return@Thread
                }
                val pdf = PdfDocument()
                val pageWidth = 595
                val pageHeight = 842
                val margin = 48f
                val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(35, 40, 52); textSize = 11f; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
                val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 65, 170); textSize = 17f; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 35, 55); textSize = 23f; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
                val lines = ArrayList<Pair<String, Boolean>>()
                content.lines().forEachIndexed { idx, raw ->
                    val isHeading = raw.isNotBlank() && raw.length < 42 && raw == raw.uppercase(Locale.getDefault()) && raw.any { it.isLetter() }
                    val paint = if (idx == 0) titlePaint else if (isHeading) heading else body
                    val maxWidth = pageWidth - margin * 2
                    if (raw.isBlank()) { lines.add("" to false); return@forEachIndexed }
                    var current = ""
                    raw.split(Regex("\\s+")).forEach { word ->
                        val candidate = if (current.isEmpty()) word else "$current $word"
                        if (paint.measureText(candidate) > maxWidth && current.isNotEmpty()) { lines.add(current to isHeading); current = word }
                        else current = candidate
                    }
                    if (current.isNotEmpty()) lines.add(current to isHeading)
                }
                var pageNum = 1
                var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                var canvas = page.canvas
                var y = 58f
                if (docType == "Resume" || docType == "Biodata") {
                    val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(31, 41, 85) }
                    canvas.drawRoundRect(28f, 24f, pageWidth - 28f, 166f, 16f, 16f, headerPaint)
                    val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(78, 205, 245) }
                    canvas.drawRoundRect(28f, 24f, 36f, 166f, 4f, 4f, accentPaint)
                    val bannerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textSize = 12f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        letterSpacing = 0.02f
                    }
                    canvas.drawText(if (docType == "Resume") "PROFESSIONAL PROFILE" else "PERSONAL BIODATA", 52f, 58f, bannerPaint)
                    titlePaint.color = Color.WHITE
                    heading.color = Color.rgb(72, 91, 190)
                    body.color = Color.rgb(35, 40, 52)
                    y = 174f
                    titlePaint.color = Color.rgb(30, 35, 55)
                }
                if ((docType == "Resume" || docType == "Biodata") && documentPhotoUri != null) {
                    try {
                        val bmp = contentResolver.openInputStream(documentPhotoUri!!)?.use { BitmapFactory.decodeStream(it) }
                        if (bmp != null) {
                            val dst = android.graphics.RectF(pageWidth - margin - 92f, 42f, pageWidth - margin, 154f)
                            val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                            canvas.drawRoundRect(dst, 9f, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(225, 229, 241) })
                            val srcRect = if (bmp.width.toFloat() / bmp.height > dst.width() / dst.height()) {
                                val w = (bmp.height * dst.width() / dst.height()).toInt().coerceAtMost(bmp.width)
                                android.graphics.Rect((bmp.width-w)/2, 0, (bmp.width+w)/2, bmp.height)
                            } else {
                                val h = (bmp.width * dst.height() / dst.width()).toInt().coerceAtMost(bmp.height)
                                android.graphics.Rect(0, (bmp.height-h)/2, bmp.width, (bmp.height+h)/2)
                            }
                            canvas.save()
                            val path = android.graphics.Path().apply { addRoundRect(dst, 9f, 9f, android.graphics.Path.Direction.CW) }
                            canvas.clipPath(path)
                            canvas.drawBitmap(bmp, srcRect, dst, photoPaint)
                            canvas.restore()
                            bmp.recycle()
                        }
                    } catch (_: Exception) { }
                }
                lines.forEach { (line, isHeading) ->
                    val paint = if (line == content.lines().firstOrNull()) titlePaint else if (isHeading) heading else body
                    val step = if (paint === titlePaint) 34f else if (isHeading) 25f else 18f
                    if (y + step > pageHeight - margin) {
                        pdf.finishPage(page); pageNum++
                        page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                        canvas = page.canvas; y = 58f
                        titlePaint.color = Color.rgb(30, 35, 55)
                    }
                    if (line.isNotEmpty()) canvas.drawText(line, margin, y, paint)
                    y += step
                }
                pdf.finishPage(page)
                val output = openOut() ?: throw java.io.IOException("Save location open nahi hui")
                output.use { pdf.writeTo(it) }
                pdf.close()
            } catch (e: Throwable) {
                android.util.Log.e("UltronPdf", "PDF export failed", e)
                error = e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                if (error == null) Toast.makeText(this, successMsg, Toast.LENGTH_LONG).show()
                else Toast.makeText(this, "PDF save nahi hua: $error", Toast.LENGTH_LONG).show()
            }
        }.start()
    }
    private fun setWorkMode(mode: WorkMode) {
        workMode = mode
        if (!::workContent.isInitialized) return
        chatPanel.visibility = if (mode == WorkMode.CHAT) View.VISIBLE else View.GONE
        codingPanel.visibility = if (mode == WorkMode.CODING) View.VISIBLE else View.GONE
        workTabViews.forEach { (tabMode, tab) ->
            if (tabMode == mode) {
                tab.setTextColor(Color.WHITE)
                tab.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cur.accent2, cur.accent)).apply { cornerRadius = dp(15).toFloat() }
            } else {
                tab.setTextColor(cur.muted)
                tab.background = null
            }
        }
        applyCodingFullscreen()
    }

    private fun requestCoding(update: Boolean) {
        if (CodingEngine.isBusy) {
            Toast.makeText(this, "Generation already chal raha hai", Toast.LENGTH_SHORT).show()
            return
        }
        val request = codingPrompt.text.toString().trim()
        if (request.isBlank()) {
            Toast.makeText(this, "Pehle website ya game ka prompt likho", Toast.LENGTH_SHORT).show()
            return
        }
        commitCodingEditor()
        hideKeyboard()
        if (!CodingEngine.start(applicationContext, request, update)) {
            Toast.makeText(this, if (!LicenseManager.isUnlocked(this)) LicenseConfig.LOCKED_NOTICE else "Generation start nahi ho saka", Toast.LENGTH_LONG).show()
            return
        }
        refreshCodingUi()
    }

    private fun copyToClipboard(label: String, text: String) {
        if (text.length > 500_000) {
            Toast.makeText(this, "File bahut badi hai, copy nahi ho sakti. ZIP download karo.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Copy nahi ho saka", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyCodingFile() {
        commitCodingEditor()
        copyToClipboard(codingActiveFile, CodingEngine.project.files[codingActiveFile].orEmpty())
    }

    private fun copyCodingAll() {
        commitCodingEditor()
        val sb = StringBuilder()
        for ((path, content) in CodingEngine.project.files) sb.append("===== ").append(path).append(" =====\n").append(content).append("\n")
        copyToClipboard("All files", sb.toString())
    }

    private fun downloadCodingZip() {
        if (CodingEngine.isBusy) {
            Toast.makeText(this, "Generation abhi chal raha hai, complete hone do", Toast.LENGTH_SHORT).show()
            return
        }
        commitCodingEditor()
        if (!CodingEngine.project.complete) {
            Toast.makeText(this, "Project abhi complete nahi hai. Pehle Generate complete karo, tab ZIP download hoga.", Toast.LENGTH_LONG).show()
            return
        }
        pendingZipFiles = LinkedHashMap(CodingEngine.project.files)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, CodingEngine.zipName())
        }
        try { startActivityForResult(intent, zipRequestCode) }
        catch (_: Exception) {
            pendingZipFiles = null
            Toast.makeText(this, "File save picker available nahi hai", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveCodingZip(uri: Uri) {
        val files = pendingZipFiles
        pendingZipFiles = null
        if (files == null || files.isEmpty()) {
            Toast.makeText(this, "ZIP save nahi hua: koi file nahi mili", Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            var err: String? = null
            try {
                val out = contentResolver.openOutputStream(uri, "w") ?: throw java.io.IOException("Save location open nahi hui")
                out.use { CodingZip.write(it, files) }
            } catch (e: Exception) {
                err = e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                if (err == null) Toast.makeText(this, "ZIP saved (${files.size} files)", Toast.LENGTH_LONG).show()
                else Toast.makeText(this, "ZIP save nahi hua: $err", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** Methods the preview page can call (window.print / blob downloads are routed here). */
    private inner class UltronWebBridge {
        @android.webkit.JavascriptInterface
        fun printPage(title: String?) { runOnUiThread { printCodingPreview(title) } }

        @android.webkit.JavascriptInterface
        fun saveFile(dataUrl: String?, name: String?, mime: String?) { saveDataUrlToDownloads(dataUrl, name, mime) }

        @android.webkit.JavascriptInterface
        fun toast(msg: String?) { runOnUiThread { Toast.makeText(this@MainActivity, msg ?: "", Toast.LENGTH_LONG).show() } }
    }

    /** Opens the system print sheet for the preview page; choose "Save as PDF" there. */
    private fun printCodingPreview(title: String? = null) {
        try {
            val job = (title?.takeIf { it.isNotBlank() } ?: "Ultron Document").replace(Regex("[^A-Za-z0-9 _-]"), "_").trim().take(60).ifBlank { "Ultron Document" }
            val pm = getSystemService(Context.PRINT_SERVICE) as android.print.PrintManager
            val attrs = android.print.PrintAttributes.Builder()
                .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4).build()
            pm.print(job, codingPreview.createPrintDocumentAdapter(job), attrs)
            Toast.makeText(this, "Destination me \"Save as PDF\" chunein", Toast.LENGTH_LONG).show()
        } catch (e: Throwable) {
            android.util.Log.e("UltronPdf", "Print failed", e)
            Toast.makeText(this, "PDF export nahi hua: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveDataUrlToDownloads(dataUrl: String?, name: String?, mime: String?) {
        Thread {
            var err: String? = null
            var saved = ""
            try {
                val url = dataUrl ?: throw java.io.IOException("empty file")
                val comma = url.indexOf(',')
                if (!url.startsWith("data:") || comma < 0) throw java.io.IOException("bad file data")
                val header = url.substring(5, comma)
                val payload = url.substring(comma + 1)
                val bytes = if (header.contains(";base64")) android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                            else java.net.URLDecoder.decode(payload, "UTF-8").toByteArray()
                val type = mime?.takeIf { it.isNotBlank() } ?: header.substringBefore(';').ifBlank { "application/pdf" }
                var fname = (name?.takeIf { it.isNotBlank() } ?: "Ultron_Document").replace(Regex("[\\\\/:*?\"<>|]"), "_")
                if (!fname.contains('.')) fname += if (type.contains("pdf")) ".pdf" else ""
                val out = openDownloadsStream(fname, type) ?: throw java.io.IOException("Save location open nahi hui")
                out.use { it.write(bytes) }
                saved = fname
            } catch (e: Throwable) {
                android.util.Log.e("UltronPdf", "Download save failed", e)
                err = e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                if (err == null) Toast.makeText(this, "Save ho gaya: $saved (Downloads / Files app)", Toast.LENGTH_LONG).show()
                else Toast.makeText(this, "Download save nahi hua: $err", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showCodingPreview() {
        commitCodingEditor()
        PreviewHost.dismiss() // never stack two previews
        var snapshot = LinkedHashMap(CodingEngine.project.files)
        val entry = CodingPreview.entryFile(snapshot)
        if (entry == null) {
            Toast.makeText(this, "Preview ke liye index.html chahiye", Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = Dialog(this)
        PreviewHost.dialog = java.lang.ref.WeakReference(dialog)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        container.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Ocean.DEEP, Ocean.NAVY)).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), Color.argb(90, 76, 224, 245))
        }
        container.addView(oceanText("Website Preview", 17f, Ocean.TEXT, true).apply { setPadding(0, 0, 0, dp(6)) })
        val err = oceanText("", 11.5f, Ocean.DANGER).apply { visibility = View.GONE; maxLines = 3; setPadding(0, 0, 0, dp(6)) }
        container.addView(err)

        val wv = WebView(this)
        wv.setBackgroundColor(Color.WHITE)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                request?.url?.let { CodingPreview.serve(snapshot, it) }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val host = request?.url?.host
                if (host == CodingPreview.HOST) return false
                Toast.makeText(this@MainActivity, "External links preview mein block hain", Toast.LENGTH_SHORT).show()
                return true
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    err.text = "Page load error: ${error?.description ?: "unknown"}"
                    err.visibility = View.VISIBLE
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                val u = request?.url
                if (errorResponse?.statusCode == 404 && u != null && u.host == CodingPreview.HOST) {
                    err.text = "File not found: ${u.path?.trimStart('/')} (index.html mein path check karo)"
                    err.visibility = View.VISIBLE
                }
            }
        }
        wv.addJavascriptInterface(UltronWebBridge(), "UltronAndroid")
        wv.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val fname = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            when {
                url.startsWith("blob:") -> wv.evaluateJavascript(
                    "window.__ultronSave&&window.__ultronSave(" + org.json.JSONObject.quote(url) + "," + org.json.JSONObject.quote(fname) + ")", null)
                url.startsWith("data:") -> saveDataUrlToDownloads(url, fname, mimeType)
                else -> Toast.makeText(this, "Is download ka support nahi hai", Toast.LENGTH_SHORT).show()
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    err.text = "JS error: ${cm.message()} (${cm.sourceId().orEmpty().substringAfterLast('/')}:${cm.lineNumber()})"
                    err.visibility = View.VISIBLE
                }
                return true
            }
        }
        codingPreview = wv
        val frame = FrameLayout(this)
        frame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat()) }
        }
        frame.clipToOutline = true
        frame.addView(wv, FrameLayout.LayoutParams(-1, -1))
        container.addView(frame, lp(-1, 0, 1f))

        fun load() {
            err.visibility = View.GONE
            wv.loadUrl(CodingPreview.ORIGIN + (CodingPreview.entryFile(snapshot) ?: "index.html"))
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(jellyBtn("Run / Refresh", 0) {
            snapshot = LinkedHashMap(CodingEngine.project.files) // always the latest project, never stale generated content
            load()
        }, lp(0, dp(42), 1f).apply { rightMargin = dp(4) })
        buttons.addView(jellyBtn("Export PDF", 0) { printCodingPreview(CodingEngine.project.files[CodingPreview.entryFile(snapshot) ?: "index.html"]?.let { Regex("<title>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(it)?.groupValues?.get(1)?.trim() }) },
            lp(0, dp(42), 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        buttons.addView(jellyBtn("Back", 1) { dialog.dismiss() }, lp(0, dp(42), 1f).apply { leftMargin = dp(4) })
        container.addView(buttons, lp(-1, dp(42)).apply { topMargin = dp(10) })

        // pages switcher (index.html / admin.html ...)
        val htmlPages = snapshot.keys.filter { it.endsWith(".html", true) }
        if (htmlPages.size > 1) {
            val pageRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (f in htmlPages) {
                pageRow.addView(jellyBtn(f, 1) { err.visibility = View.GONE; wv.loadUrl(CodingPreview.ORIGIN + f) }, lp(-2, dp(34)).apply { rightMargin = dp(6) })
            }
            container.addView(pageRow, 1, lp(-1, -2).apply { bottomMargin = dp(6) })
        }
        dialog.setOnDismissListener {
            if (PreviewHost.dialog?.get() === dialog) PreviewHost.dialog = null
            try {
                wv.stopLoading()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            } catch (_: Exception) { }
        }
        dialog.setContentView(container)
        load()
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.98f).toInt(), (resources.displayMetrics.heightPixels * 0.92f).toInt())
    }

    private fun addBubble(user: Boolean, s: String): TextView {
        chatEmpty?.let { chatList.removeView(it); chatEmpty = null }
        val b = TextView(this).apply {
            text = s
            tag = if (user) "user" else "ultron"
            textSize = 14.5f
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            setLineSpacing(0f, 1.1f)
        }
        if (user) {
            gradientBg(b, 20)
            b.setTextColor(Color.WHITE)
        } else {
            glass(b, 20, 1f, 0f)
            b.themed { setTextColor(it.text) }
        }
        chatList.addView(b, lp(-2, -2).apply {
            gravity = if (user) Gravity.END else Gravity.START
            topMargin = dp(6)
            bottomMargin = dp(2)
        })
        while (chatList.childCount > 80) chatList.removeViewAt(0)
        b.alpha = 0f
        b.translationY = dp(10).toFloat()
        b.animate().alpha(1f).translationY(0f).setDuration(220).start()
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        return b
    }

    /** Live transcripts are cumulative per turn, so update the current bubble instead of stacking new ones. */
    private fun noteChat(user: Boolean, s: String) {
        if (s.isBlank()) return
        val lb = lastBubble
        if (lb != null && lastBubbleUser == user && lb.parent != null) {
            val old = lb.text.toString()
            if (s == old) return
            if (old.isEmpty() || s.startsWith(old.take(6))) {
                lb.text = s
                schedulePersist()
                chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
                return
            }
        }
        lastBubble = addBubble(user, s)
        lastBubbleUser = user
        schedulePersist()
    }

    // ================================================================= THEMES

    private fun buildThemes(): View {
        val (sv, col) = scrollPage()
        col.addView(header("Themes Studio", "Choose your theme, Ultron avatar or voice button"))
        themeTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val tabs = themeTabs
        glass(tabs, 22, 1.1f, .18f)
        val labels = listOf("Themes", "Avatar", "Mic")
        labels.forEachIndexed { index, label ->
            val tab = TextView(this).apply {
                text = label; textSize = 13f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(12), dp(8), dp(12)); isAllCaps = false
            }
            tab.tag = index
            tabs.addView(tab, lp(0, dp(42), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
            tab.setOnClickListener { themeTab = index; refreshThemeTabs(tabs) }
        }
        col.addView(tabs, lp(-1, -2).apply { bottomMargin = dp(14) })
        themeTabContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(themeTabContent, lp(-1, -2))
        refreshThemeTabs(tabs)
        return sv
    }

    private fun refreshThemeTabs(tabs: LinearLayout) {
        for (i in 0 until tabs.childCount) {
            val v = tabs.getChildAt(i) as TextView
            val selected = i == themeTab
            v.setTextColor(if (selected) cur.text else cur.muted)
            v.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (selected) withAlpha(cur.accent, 48) else Color.TRANSPARENT)
                if (selected) setStroke(dp(1), withAlpha(cur.accent, 150))
            }
        }
        val content = themeTabContent ?: return
        // Theme cards are rebuilt when tabs change; discard detached preview references first.
        themeBgs.clear()
        themeChecks.clear()
        content.removeAllViews()
        when (themeTab) {
            0 -> buildOrbStyles(content)
            1 -> buildAvatarStyles(content)
            else -> buildMicStyles(content)
        }
    }

    private val orbThemeMap = listOf(3, 7, 4, 2, 0, 10, 11, 4, 12, 13, 5, 6, 8, 9, 1)
    private fun orbTheme(i: Int): UltronTheme = themes[orbThemeMap[i.coerceIn(0, orbThemeMap.lastIndex)]]

    private fun buildOrbStyles(content: LinearLayout) {
        content.addView(tv("APP-WIDE COLOR THEMES", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), 0, 0, dp(10)) })
        content.addView(tv("Clean colour previews, without orb circles.", 11f, muted = true).apply { setPadding(dp(4), 0, dp(4), dp(12)) })
        var appThemeIndex = 0
        while (appThemeIndex < themes.size) {
            if (appThemeIndex == UltronThemes.PREMIUM_START) {
                content.addView(tv("\u2728 PREMIUM COLLECTION", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(10), 0, dp(10)) })
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (colIndex in 0..1) {
                val index = appThemeIndex + colIndex
                if (index < themes.size) {
                    row.addView(themeCard(index), lp(0, dp(180), 1f).apply {
                        leftMargin = if (colIndex == 1) dp(7) else 0
                        rightMargin = if (colIndex == 0) dp(7) else 0
                    })
                } else row.addView(View(this), lp(0, dp(180), 1f))
            }
            content.addView(row, lp(-1, -2).apply { bottomMargin = dp(10) })
            appThemeIndex += 2
        }
        content.addView(customThemeCard(), lp(-1, dp(92)).apply { topMargin = dp(8); bottomMargin = dp(18) })
        refreshThemeCards() // show the check/outline on the active theme as soon as the tab opens
    }

    private fun buildAvatarStyles(content: LinearLayout) {
        content.addView(tv("AVATAR STUDIO", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), 0, 0, dp(10)) })
        content.addView(tv("Original Ultron is selected by default. Pick a particle sphere or one of the 12 Ultron logo orbs below to replace the Ultron character on Home; pick Original Ultron to go back.", 11f, muted = true).apply { setPadding(dp(4), 0, dp(4), dp(12)) })
        val ultronSelected = avatarCircle < 0
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)) }
        glass(row, 24, if (ultronSelected) 1.8f else 1f, if (ultronSelected) .30f else .12f)
        val resId = resources.getIdentifier("avatar_base", "drawable", packageName).takeIf { it != 0 }
            ?: resources.getIdentifier("ultron_character", "drawable", packageName)
        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (resId != 0) setImageResource(resId)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(preview, lp(dp(110), dp(110)))
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        text.addView(tv("Original Ultron", 16f, bold = true))
        text.addView(tv("Animated character with blinking, lip-sync and emotions", 10.5f, muted = true).apply { setPadding(0, dp(4), 0, 0) })
        text.addView(tv(if (ultronSelected) "SELECTED \u2022 DEFAULT" else "TAP TO USE ORIGINAL ULTRON", 9.5f, bold = true, muted = true).apply { setPadding(0, dp(8), 0, 0) })
        row.addView(text, lp(0, -2, 1f))
        row.pressable {
            setAvatarCircle(-1)
            Toast.makeText(this, "Original Ultron active", Toast.LENGTH_SHORT).show()
        }
        content.addView(row, lp(-1, -2).apply { bottomMargin = dp(14) })

        val circleNames = listOf("Neon Particle Sphere", "Deep Blue Star Sphere")
        content.addView(tv("PARTICLE SPHERES", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(4), 0, dp(6)) })
        content.addView(tv("Rotating particle spheres that swell and shimmer with your voice and Ultron's voice. Tap one to replace the Ultron character on Home.", 11f, muted = true).apply { setPadding(dp(4), 0, dp(4), dp(12)) })
        for (idx in circleNames.indices) {
            val selected = avatarCircle == idx
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)) }
            glass(r, 24, if (selected) 1.8f else 1f, if (selected) .30f else .12f)
            val pv = ParticleSphereView(this).apply {
                setStyle(idx); radiusFactor = .40f; active = true; voiceState = VoiceState.LISTENING
                micLevelSource = { .34f + .22f * Math.abs(Math.sin(System.nanoTime() / 4.0e8)).toFloat() }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            r.addView(pv, lp(dp(110), dp(110)))
            val lb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            lb.addView(tv(circleNames[idx], 15f, bold = true))
            lb.addView(tv(if (idx == 0) "Pink-blue glitter sphere that spins and shimmers with sound" else "Dark blue sphere with cyan sparkles and a glowing rim", 10.5f, muted = true).apply { setPadding(0, dp(4), 0, 0) })
            lb.addView(tv(if (selected) "SELECTED \u2022 HOME AVATAR" else "TAP TO REPLACE ULTRON ON HOME", 9.5f, bold = true, muted = true).apply { setPadding(0, dp(7), 0, 0) })
            r.addView(lb, lp(0, -2, 1f))
            r.pressable { setAvatarCircle(idx); Toast.makeText(this, "${circleNames[idx]} applied on Home", Toast.LENGTH_SHORT).show() }
            content.addView(r, lp(-1, -2).apply { bottomMargin = dp(10) })
        }

        // 12 Ultron logo orbs: dark glass core, glowing ring and an original M mark. On Home their animation runs to every corner.
        content.addView(tv("ULTRON LOGO ORBS", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(10), 0, dp(6)) })
        content.addView(tv("12 glowing logo orbs with their own colours. Tap one to put it in the centre of Home: its waves and ripples run across the whole screen up to the corners, and it reacts to your voice and Ultron's voice.", 11f, muted = true).apply { setPadding(dp(4), 0, dp(4), dp(12)) })
        for (i in 0 until LogoOrbView.COUNT) {
            val idx = i + 2
            val selected = avatarCircle == idx
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)) }
            glass(r, 24, if (selected) 1.8f else 1f, if (selected) .30f else .12f)
            val pv = LogoOrbView(this).apply {
                setStyle(i); radiusFactor = .27f; active = true; voiceState = VoiceState.LISTENING
                micLevelSource = { .34f + .22f * Math.abs(Math.sin(System.nanoTime() / 4.0e8)).toFloat() }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            r.addView(pv, lp(dp(110), dp(110)))
            val lb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            lb.addView(tv(LogoOrbView.NAMES[i], 15f, bold = true))
            lb.addView(tv(LogoOrbView.HINTS[i], 10.5f, muted = true).apply { setPadding(0, dp(4), 0, 0) })
            lb.addView(tv(if (selected) "SELECTED • HOME AVATAR" else "TAP TO USE ON HOME", 9.5f, bold = true, muted = true).apply { setPadding(0, dp(7), 0, 0) })
            r.addView(lb, lp(0, -2, 1f))
            r.pressable { setAvatarCircle(idx); Toast.makeText(this, "${LogoOrbView.NAMES[i]} orb applied on Home", Toast.LENGTH_SHORT).show() }
            content.addView(r, lp(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    /** 0 = original Ultron, 1 = particle sphere, 2 = full-screen Ultron logo orb. */
    private fun visualModeFor(idx: Int): Int = when {
        idx >= 2 -> 2
        idx >= 0 -> 1
        else -> 0
    }

    private fun setAvatarCircle(idx: Int) {
        avatarCircle = idx
        prefs.edit().putInt("home_avatar_circle", idx).apply()
        homeVisualMode = visualModeFor(idx)
        if (idx in 0..1) {
            if (::homeEnergyOrb.isInitialized) homeEnergyOrb.setStyle(idx)
        } else if (idx >= 2) {
            if (::homeLogoOrb.isInitialized) homeLogoOrb.setStyle(idx - 2)
        }
        applyHomeVisualMode()
        refreshThemeTabs(themeTabs)
    }

    /** Where the orb sits: the centre of the Home stage, in the full-screen layer's own coordinates. */
    private fun homeOrbCenter(): PointF? {
        if (!::stage.isInitialized || !::homeLogoOrb.isInitialized || stage.width == 0) return null
        stage.getLocationInWindow(orbLocStage)
        homeLogoOrb.getLocationInWindow(orbLocLayer)
        orbCenterPt.set(
            orbLocStage[0] - orbLocLayer[0] + stage.width / 2f,
            orbLocStage[1] - orbLocLayer[1] + stage.height / 2f
        )
        return orbCenterPt
    }

    private fun applyHomeVisualMode() {
        if (::homeLogoOrb.isInitialized) {
            val showLayer = homeVisualMode == 2 && page == Page.HOME
            if (showLayer) {
                homeLogoOrb.animate().cancel()
                if (homeLogoOrb.visibility != View.VISIBLE) { homeLogoOrb.alpha = 0f; homeLogoOrb.visibility = View.VISIBLE }
                homeLogoOrb.animate().alpha(1f).setDuration(240).start()
            } else if (homeLogoOrb.visibility == View.VISIBLE) {
                homeLogoOrb.animate().cancel()
                homeLogoOrb.animate().alpha(0f).setDuration(170).withEndAction {
                    if (!(homeVisualMode == 2 && page == Page.HOME)) homeLogoOrb.visibility = View.GONE
                }.start()
            }
        }
        if (!::portal.isInitialized || !::homeEnergyOrb.isInitialized) return
        portal.visibility = if (homeVisualMode == 0) View.VISIBLE else View.GONE
        homeEnergyOrb.visibility = if (homeVisualMode == 1) View.VISIBLE else View.GONE
    }

    private fun applyMicChoice() {
        if (!::micButton.isInitialized || !::micOrb.isInitialized) return
        val logoOn = logoMicChoice in 0..8 && ::logoMic.isInitialized
        if (logoOn) { logoMic.setStyle(logoMicChoice); logoMic.active = active; logoMic.voiceState = voiceState }
        if (::logoMic.isInitialized) logoMic.visibility = if (logoOn) View.VISIBLE else View.GONE
        val orbOn = !logoOn && micChoice in 1..3
        micButton.visibility = if (orbOn || logoOn) View.GONE else View.VISIBLE
        micOrb.visibility = if (orbOn) View.VISIBLE else View.GONE
        if (orbOn) {
            val st = micOrbStyleMap[micChoice - 1]
            micOrb.setTheme(orbTheme(st)); micOrb.setStyle(st)
        }
        micOrb.active = active
        micOrb.voiceState = voiceState
    }

    private fun buildMicStyles(content: LinearLayout) {
        content.addView(tv("VOICE BUTTON", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), 0, 0, dp(10)) })
        content.addView(tv("Pick what sits at the bottom centre. Logo mics have no mic icon: tap to talk. They animate with your real voice and Ultron's real speech.", 11f, muted = true).apply { setPadding(dp(4), 0, dp(4), dp(12)) })

        content.addView(tv("PREMIUM LOGO MICS", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(4), 0, dp(6)) })
        content.addView(tv("No mic icon - a glowing Ultron logo. It animates when you speak and when Ultron speaks. Tap one to put it as the bottom voice button.", 11f, muted = true).apply { setPadding(dp(4), 0, dp(4), dp(12)) })
        for (idx in LogoMicView.NAMES.indices) {
            val selected = logoMicChoice == idx
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)) }
            glass(r, 24, if (selected) 1.8f else 1f, if (selected) .30f else .12f)
            val pv = LogoMicView(this).apply {
                setStyle(idx); radiusFactor = .27f; active = true; voiceState = VoiceState.LISTENING
                micLevelSource = { .34f + .22f * Math.abs(Math.sin(System.nanoTime() / 4.0e8)).toFloat() }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            r.addView(pv, lp(dp(104), dp(104)))
            val lb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            lb.addView(tv(LogoMicView.NAMES[idx], 15f, bold = true))
            lb.addView(tv(LogoMicView.HINTS[idx], 10.5f, muted = true).apply { setPadding(0, dp(4), 0, 0) })
            lb.addView(tv(if (selected) "SELECTED \u2022 HOME VOICE BUTTON" else "TAP TO REPLACE THE BOTTOM MIC", 9.5f, bold = true, muted = true).apply { setPadding(0, dp(7), 0, 0) })
            r.addView(lb, lp(0, -2, 1f))
            r.pressable {
                logoMicChoice = idx
                prefs.edit().putInt("logo_mic_choice", idx).apply()
                applyMicChoice(); refreshThemeTabs(themeTabs)
                Toast.makeText(this, "${LogoMicView.NAMES[idx]} applied on Home", Toast.LENGTH_SHORT).show()
            }
            content.addView(r, lp(-1, -2).apply { bottomMargin = dp(10) })
        }
        content.addView(tv("CLASSIC", 10.5f, bold = true, muted = true).apply { setPadding(dp(4), dp(10), 0, dp(10)) })
        data class MicOpt(val choice: Int, val name: String, val hint: String)
        val opts = listOf(
            MicOpt(0, "Classic Pulse Mic", "The original glass mic core with voice waves")
        )
        opts.forEach { o ->
            val selected = micChoice == o.choice
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)) }
            glass(row, 24, if (selected) 1.8f else 1f, if (selected) .30f else .12f)
            val preview: View = if (o.choice == 0) {
                EnergyCoreView(this).apply {
                    setTheme(themes[orbThemeMap[0]]); setMicStyle(0); active = true; voiceState = VoiceState.LISTENING
                    micLevelSource = { .38f }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            } else {
                PremiumAvatarOrbView(this).apply {
                    val st = micOrbStyleMap[o.choice - 1]
                    setTheme(orbTheme(st)); setStyle(st); radiusFactor = .30f
                    active = true; voiceState = VoiceState.LISTENING
                    micLevelSource = { .38f }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            }
            row.addView(preview, lp(dp(100), dp(100)))
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            labels.addView(tv(o.name, 15f, bold = true))
            labels.addView(tv(o.hint, 10.5f, muted = true).apply { setPadding(0, dp(4), 0, 0) })
            labels.addView(tv(if (selected) "SELECTED \u2022 HOME VOICE BUTTON" else "TAP TO REPLACE THE BOTTOM MIC", 9.5f, bold = true, muted = true).apply { setPadding(0, dp(7), 0, 0) })
            row.addView(labels, lp(0, -2, 1f))
            row.pressable {
                micChoice = o.choice
                logoMicChoice = -1
                prefs.edit().putInt("mic_choice", o.choice).putInt("logo_mic_choice", -1).apply()
                applyMicChoice()
                refreshThemeTabs(themeTabs)
                Toast.makeText(this, "${o.name} applied to the bottom button", Toast.LENGTH_SHORT).show()
            }
            content.addView(row, lp(-1, -2).apply { bottomMargin = dp(10) })
        }
        content.addView(tv("The choice is saved and restored on every launch.", 11f, muted = true).apply { setPadding(dp(4), dp(5), dp(4), dp(12)) })
    }

    private fun customThemeCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(cur.surface2, cur.surface)).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), withAlpha(cur.accent, 170))
            }
        }
        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(withAlpha(cur.accent, 45)) }
            addView(IconView(this@MainActivity, Icons.PEN).themed { color = it.accent }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        card.addView(iconWrap, lp(dp(46), dp(46)))
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        textCol.addView(tv("Custom Theme", 15f, bold = true))
        textCol.addView(tv("Gallery se apni image background banao", 11f, muted = true))
        card.addView(textCol, lp(0, -2, 1f))
        card.addView(tv("CHOOSE", 11f, bold = true).themed { setTextColor(it.accent) })
        card.setOnClickListener { openCustomThemePicker() }
        binders.add { t ->
            card.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(t.surface2, t.surface)).apply { cornerRadius = dp(22).toFloat(); setStroke(dp(1), withAlpha(t.accent, 170)) }
        }
        return card
    }

    private fun openCustomThemePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, customThemeRequestCode) }
        catch (_: Exception) { Toast.makeText(this, "Gallery picker available nahi hai", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Legacy activity result is used for minSdk 26 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == zipRequestCode) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) saveCodingZip(uri)
            else { pendingZipFiles = null; Toast.makeText(this, "ZIP save cancel ho gaya", Toast.LENGTH_SHORT).show() }
            return
        }
        if (requestCode == documentPhotoRequestCode) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                documentPhotoUri = uri
                try {
                    val flags = (data?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, flags)
                } catch (_: Exception) { }
                prefs.edit().putString("tools_doc_photo_uri", uri.toString()).apply()
                Toast.makeText(this, "Profile photo selected. PDF export karein.", Toast.LENGTH_SHORT).show()
                if (generatedDocument.isNotBlank()) showGeneratedDocument(generatedDocument)
            }
            return
        }
        if (requestCode == documentPdfRequestCode) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) saveDocumentPdf(uri)
            else { pendingPdfText = null; Toast.makeText(this, "PDF export cancel ho gaya", Toast.LENGTH_SHORT).show() }
            return
        }
        if (requestCode == customThemeRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            prefs.edit().putString("custom_theme_image_uri", uri.toString()).apply()
            aurora.setCustomImage(uri)
            Toast.makeText(this, "Custom theme image applied", Toast.LENGTH_SHORT).show()
        } else if (requestCode == profilePhotoRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            saveProfilePhoto(uri)
        }
    }

    private fun themeCard(i: Int): View {
        val t = themes[i]
        val card = FrameLayout(this)
        val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.bgTop, t.bgBottom)).apply { cornerRadius = dp(26).toFloat() }
        card.background = bg
        themeBgs.add(bg)
        card.addView(ThemeRibbonView(this, t), FrameLayout.LayoutParams(-1, dp(104), Gravity.TOP))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(10), dp(14)) }
        info.addView(TextView(this).apply { text = t.name; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(t.text) })
        info.addView(TextView(this).apply { text = t.tagline; textSize = 11f; setTextColor(t.muted); setPadding(0, dp(2), 0, 0) })
        card.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        val check = FrameLayout(this)
        val cg = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(t.accent) }
        check.background = cg
        check.addView(IconView(this, Icons.CHECK, if (t.isLight) Color.WHITE else t.bgTop), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
        card.addView(check, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply { topMargin = dp(12); rightMargin = dp(12) })
        themeChecks.add(check)
        card.pressable { switchTheme(i) }
        return card
    }

    private fun refreshThemeCards() {
        for (i in themeBgs.indices) {
            val sel = i == themeIndex
            themeBgs[i].setStroke(dp(if (sel) 2 else 1), if (sel) themes[i].accent else withAlpha(Color.WHITE, 55))
            themeChecks[i].visibility = if (sel) View.VISIBLE else View.GONE
        }
    }

    // ================================================================= SETTINGS

    private fun settingRow(icon: Int, title: String, sub: String, onClick: () -> Unit): Row {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)) }
        val ic = FrameLayout(this)
        val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        ic.background = circle
        binders.add { circle.setColor(withAlpha(it.accent2, 60)) }
        circle.setColor(withAlpha(cur.accent2, 60))
        ic.addView(IconView(this, icon).themed { color = it.accent }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        r.addView(ic, lp(dp(44), dp(44)).apply { rightMargin = dp(14) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 15f, bold = true))
        val subV = tv(sub, 12f, muted = true).apply { setPadding(0, dp(2), 0, 0) }
        col.addView(subV)
        r.addView(col, lp(0, -2, 1f))
        val badge = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }
        r.addView(badge, lp(-2, -2).apply { rightMargin = dp(6) })
        r.addView(IconView(this, Icons.CHEVRON).themed { color = it.muted }, lp(dp(18), dp(18)))
        glass(r, 22, 1f, 0.1f)
        r.pressable(onClick)
        return Row(r, subV, badge)
    }

    private fun setBadge(b: TextView, on: Boolean) {
        b.visibility = View.VISIBLE
        b.text = if (on) "ON" else "OFF"
        val col = if (on) Color.rgb(70, 225, 150) else cur.muted
        b.setTextColor(col)
        b.background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(withAlpha(col, 40)) }
    }

    private fun cycle(key: String, options: List<String>, default: String): String {
        val now = prefs.getString(key, default) ?: default
        val next = options[(options.indexOf(now) + 1) % options.size]
        prefs.edit().putString(key, next).apply()
        if (active) { client.stop(); client.connectAndStart() }
        return next
    }

    private fun buildSettings(): View {
        val (sv, col) = scrollPage()
        col.addView(header("Settings", "Everything about Ultron, in one place"))

        // profile card: name + photo, taps through to Creator Hub
        val pc = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(14)) }
        glass(pc, 28, 1.3f, 0.3f)
        settingsProfilePhoto = profileAvatar(60)
        pc.addView(settingsProfilePhoto, lp(dp(60), dp(60)).apply { rightMargin = dp(14) })
        val pcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        settingsNameLabel = gradientText(tv(currentUserName(), 19f, bold = true)).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        pcol.addView(settingsNameLabel)
        pcol.addView(tv("Profile, links & memory", 12f, muted = true).apply { setPadding(0, dp(3), 0, 0) })
        pc.addView(pcol, lp(0, -2, 1f))
        pc.addView(IconView(this, Icons.CHEVRON).themed { color = it.muted }, lp(dp(18), dp(18)))
        pc.pressable { show(Page.CREATOR) }
        col.addView(pc, lp(-1, -2))
        refreshProfilePhotos()

        rowTheme = settingRow(Icons.THEMES, "Themes", cur.name) { show(Page.THEMES) }
        rowVoice = settingRow(Icons.WAVE, "Voice", "") {
            val style = prefs.getString("ultron_style", ApiConfig.STYLES[0]) ?: ApiConfig.STYLES[0]
            val voice = ApiConfig.voiceForStyle(style)
            rowVoice.sub.text = "$voice · locked to $style"
            Toast.makeText(this, "$voice voice is locked to $style mode. Change Emotion style to switch voice.", Toast.LENGTH_LONG).show()
        }
        rowEmotion = settingRow(Icons.HEART, "Emotion style", "") {
            val current = prefs.getString("ultron_style", ApiConfig.STYLES[0]) ?: ApiConfig.STYLES[0]
            val index = ApiConfig.STYLES.indexOf(current).let { if (it < 0) 0 else it }
            val st = ApiConfig.STYLES[(index + 1) % ApiConfig.STYLES.size]
            val voice = ApiConfig.voiceForStyle(st)
            prefs.edit().putString("ultron_style", st).putString("ultron_voice", voice).apply()
            rowEmotion.sub.text = st
            rowVoice.sub.text = "$voice · locked to $st"
            if (active) { client.stop(); client.connectAndStart() }
            Toast.makeText(this, "Emotion style: $st · Voice: $voice", Toast.LENGTH_SHORT).show()
        }
        languageRow = settingRow(Icons.WAVE, "Language", UltronLanguage.selected(this).label) { showLanguageDialog() }
        emotionLevelRow = settingRow(Icons.HEART, "Emotion level", UltronEmotion.levelLabel(UltronEmotion.level(this))) { showEmotionLevelDialog() }
        keepChatRow = settingRow(Icons.CHAT, "Keep chatting", if (UltronEmotion.chatty(this)) "ON · Ultron khud baat jaari rakhti hai" else "OFF · Ultron tabhi bolti hai jab aap bolo") {
            val on = !UltronEmotion.chatty(this)
            prefs.edit().putBoolean(UltronEmotion.PREF_CHATTY, on).apply()
            keepChatRow?.sub?.text = if (on) "ON · Ultron khud baat jaari rakhti hai" else "OFF · Ultron tabhi bolti hai jab aap bolo"
            Toast.makeText(this, if (on) "Keep chatting ON" else "Keep chatting OFF", Toast.LENGTH_SHORT).show()
        }
        rowA11y = settingRow(Icons.ACCESS, "Phone control", "Accessibility service") { showAccessibilityDialog() }
        rowMsg = settingRow(Icons.CHAT, "Message reading", "WhatsApp / SMS notifications") { showMessageReadingDialog() }
        val rowAutoReply = settingRow(Icons.CHAT, "AI Auto-Reply", "Direct replies · OFF by default") { showAutoReplySettings() }
        rowWakeEntry = settingRow(Icons.WAVE, "Hey Ultron", "") { show(Page.WAKE) }

        col.addView(sectionLabel("AI & VOICE"))
        col.addView(settingsGroup(
            rowWakeEntry,
            settingRow(Icons.KEY, "Gemini API Key", "Paste, test aur save karo") { openApi() },
            rowVoice, rowEmotion, emotionLevelRow!!, keepChatRow!!, languageRow!!
        ))
        col.addView(sectionLabel("APPEARANCE"))
        codeColorRow = settingRow(Icons.PEN, "Code colour", LiveCodeColors.names[LiveCodeColors.index(this)]) { showCodeColorDialog() }
        col.addView(settingsGroup(rowTheme, codeColorRow!!))
        col.addView(sectionLabel("PHONE CONTROL"))
        col.addView(settingsGroup(
            rowA11y,
            settingRow(Icons.ACCESS, "Screen Lock Automation", "Lock phone by voice \u2022 secure unlock stays protected") { showScreenLockInfo() },
            rowMsg,
            rowAutoReply
        ))
        col.addView(View(this), lp(1, dp(96)))
        refreshSettings()
        return sv
    }

    /** The Hey Ultron settings (on/off, model, voice lock, in-place) live on one page; the Settings list shows a summary. */
    private fun refreshWake() {
        if (::rowWakeEntry.isInitialized) {
            setBadge(rowWakeEntry.badge, UltronWakeWordService.isEnabled(this))
            rowWakeEntry.sub.text = "Bolo: \"" + UltronWakeWordService.wakeWord(this) + "\""
        }
        if (!::rowWake.isInitialized) return
        setBadge(rowWake.badge, UltronWakeWordService.isEnabled(this))
        val wakeProblem = UltronWakeWordService.problem(this)
        rowWake.sub.text = "\"${UltronWakeWordService.wakeWord(this)}\" bolne par Ultron on ho \u2022 " +
            (if (wakeProblem != null) "\u26A0 $wakeProblem" else "Abhi: " + UltronWakeWordService.status)
        if (::rowModel.isInitialized) {
            val ready = UltronWakeWordService.modelReady(this)
            setBadge(rowModel.badge, ready)
            rowModel.sub.text = UltronWakeWordService.modelLine(this)
        }
        if (::rowLock.isInitialized) {
            val enrolled = VoiceLock.enrolled(this)
            setBadge(rowLock.badge, VoiceLock.active(this))
            rowLock.sub.text = if (!enrolled) "Awaaz save nahi hai \u2022 pehle neeche 'Meri awaaz record karo'"
                else if (VoiceLock.enabled(this)) "ON \u2022 sirf meri awaaz se Ultron on hogi aur kaam karegi \u2022 tap = OFF"
                else "OFF \u2022 koi bhi awaaz chalegi \u2022 tap = ON"
        }
        if (::rowEnrol.isInitialized) {
            rowEnrol.sub.text = (if (VoiceLock.enrolled(this)) "Awaaz save hai \u2713 \u2022 tap = dobara record" else "Tap karo, 6 baar bolna hai (~1 min)") +
                (if (VoskShared.speakerBusy) " \u2022 voice model download ${VoskShared.speakerPct}%"
                 else if (!VoskShared.speakerReady(this)) " \u2022 voice model (~13 MB) pehle download hoga" else "")
        }
        if (::rowLevel.isInitialized) {
            rowLevel.sub.text = VoiceLock.LEVEL_NAMES[VoiceLock.level(this)] + " \u2022 tap = badlo" +
                (if (VoiceLock.lastNote.isNotBlank()) "\n" + VoiceLock.lastNote else "")
        }
        if (::rowInPlace.isInitialized) {
            val inPlace = UltronInPlaceSession.enabled(this)
            setBadge(rowInPlace.badge, inPlace)
            rowInPlace.sub.text = if (inPlace) "ON \u2022 wake word par Ultron usi screen par aati hai (form, website, lock screen), app nahi khulta \u2022 tap = band"
                else "OFF \u2022 wake word par Ultron app khulta hai \u2022 tap = ON"
        }
    }

    private fun buildWake(): View {
        val (sv, col) = scrollPage()
        col.addView(header("Hey Ultron", "Wake word, model aur voice lock") { show(Page.SETTINGS) })
        rowWake = settingRow(Icons.WAVE, "Ultron on karna (ON/OFF)", "Wake word bolne par Ultron apne aap on ho") { toggleWakeWord() }
        rowInPlace = settingRow(Icons.WAVE, "Usi screen par chalao", "") {
            UltronInPlaceSession.setEnabled(this, !UltronInPlaceSession.enabled(this))
            Toast.makeText(this, if (UltronInPlaceSession.enabled(this)) "Ab Ultron usi screen par on hogi (app nahi khulega)" else "Ab wake word par Ultron app khulega", Toast.LENGTH_SHORT).show()
            refreshWake()
        }
        rowModel = settingRow(Icons.WAVE, "Offline wake model", "") {
            if (UltronWakeWordService.modelReady(this)) Toast.makeText(this, "Model pehle se install hai \u2713", Toast.LENGTH_SHORT).show()
            else {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 94)
                UltronWakeWordService.setEnabled(this, true)   // starts the service, which downloads the model
                UltronWakeWordService.downloadModel(this)
                Toast.makeText(this, "Model download shuru (internet chalu rakho)", Toast.LENGTH_SHORT).show()
            }
            refreshWake()
        }
        rowLock = settingRow(Icons.WAVE, "Voice lock (meri awaaz)", "") {
            if (!VoiceLock.enrolled(this)) { startVoiceEnrol() }
            else {
                VoiceLock.setEnabled(this, !VoiceLock.enabled(this))
                UltronWakeWordService.reload()
                Toast.makeText(this, if (VoiceLock.enabled(this)) "Voice lock ON \u2014 sirf meri awaaz" else "Voice lock OFF \u2014 koi bhi awaaz", Toast.LENGTH_SHORT).show()
            }
            refreshWake()
        }
        rowEnrol = settingRow(Icons.WAVE, "Meri awaaz record karo", "") { startVoiceEnrol() }
        rowLevel = settingRow(Icons.WAVE, "Voice lock strictness", "") {
            VoiceLock.setLevel(this, (VoiceLock.level(this) + 1) % 3)
            UltronWakeWordService.reload()
            refreshWake()
        }
        col.addView(settingsGroup(rowWake, rowModel, rowLock, rowEnrol, rowLevel, rowInPlace))
        col.addView(View(this), lp(1, dp(96)))
        refreshWake()
        return sv
    }

    private fun refreshSettings() {
        if (!::rowMsg.isInitialized) return
        rowTheme.sub.text = cur.name
        val selectedStyle = prefs.getString("ultron_style", ApiConfig.STYLES[0]) ?: ApiConfig.STYLES[0]
        val selectedVoice = ApiConfig.voiceForStyle(selectedStyle)
        rowVoice.sub.text = "$selectedVoice · locked to $selectedStyle"
        rowEmotion.sub.text = selectedStyle
        languageRow?.sub?.text = UltronLanguage.selected(this).label
        emotionLevelRow?.sub?.text = UltronEmotion.levelLabel(UltronEmotion.level(this))
        setBadge(rowA11y.badge, UltronAccessibilityService.isEnabled(this))
        setBadge(rowMsg.badge, UltronNotificationListener.isEnabled(this))
        refreshWake()
    }

    // ================================================================= API KEY

    private fun buildApi(): View {
        val (sv, col) = scrollPage()
        col.addView(header("Gemini API Key", "Key sirf is device par save hoti hai") { show(Page.SETTINGS) })

        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)) }
        glass(card, 28, 1.2f, 0.5f)
        val badge = FrameLayout(this)
        gradientBg(badge, 26, oval = true)
        badge.addView(IconView(this, Icons.KEY, Color.WHITE), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        card.addView(badge, lp(dp(52), dp(52)))
        card.addView(tv("Paste your Gemini API key", 17f, bold = true).apply { setPadding(0, dp(14), 0, dp(4)) })
        card.addView(tv("Key save hone ke baad Ultron isi se Gemini Live se connect hoti hai.\n\nTip: quota (429) khatam ho jaye to alag Google account se aur free keys banao aur yahan comma (,) laga ke ek hi jagah daal do. Auto-Reply aur Coding dono apne aap agli key par chale jayenge.", 12.5f, muted = true).apply { setPadding(0, 0, 0, dp(14)) })

        apiInput = EditText(this).apply {
            hint = "Key1,Key2,Key3 (comma se alag, quota khatam par agli chalegi)"
            textSize = 14f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(16), 0, dp(16), 0)
        }.themed { setTextColor(it.text); setHintTextColor(it.muted) }
        glass(apiInput, 18, 0.8f, 0f)
        card.addView(apiInput, lp(-1, dp(56)))

        val test = tv("Test Key", 14f, bold = true).apply { gravity = Gravity.CENTER }
        glass(test, 18, 1.2f, 0.15f)
        test.pressable {
            val k = UltronLiveClient.sanitizeKey(apiInput.text.toString())
            if (k.isBlank()) {
                Toast.makeText(this, "Pehle API key paste karo", Toast.LENGTH_SHORT).show()
            } else {
                apiResult.visibility = View.VISIBLE
                apiResult.text = "Testing…"
                KeyTester.test(k, ApiConfig.MODEL) { msg -> runOnUiThread { apiResult.text = msg } }
            }
        }
        card.addView(test, lp(-1, dp(48)).apply { topMargin = dp(12) })
        apiResult = tv("", 12.5f, muted = true).apply { setPadding(dp(4), dp(10), dp(4), 0); visibility = View.GONE }
        card.addView(apiResult, lp(-1, -2))

        val row = LinearLayout(this)
        val cancel = tv("Cancel", 14f, bold = true).apply { gravity = Gravity.CENTER }
        glass(cancel, 20, 1f, 0f)
        cancel.pressable { show(Page.SETTINGS) }
        val save = TextView(this).apply { text = "Save API"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setTextColor(Color.WHITE) }
        gradientBg(save, 20)
        save.pressable {
            val keys = GeminiKeys.parse(apiInput.text.toString())
            if (keys.isEmpty()) {
                Toast.makeText(this, "API key enter karo", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putString("gemini_api_key", keys.joinToString(",")).apply()
                GeminiKeys.clearBlocks()
                Toast.makeText(this, "${keys.size} Gemini API key saved ✓ (quota khatam hone par agli key apne aap chalegi)", Toast.LENGTH_LONG).show()
                show(Page.SETTINGS)
            }
        }
        row.addView(cancel, lp(0, dp(52), 1f).apply { rightMargin = dp(6) })
        row.addView(save, lp(0, dp(52), 1f).apply { leftMargin = dp(6) })
        card.addView(row, lp(-1, -2).apply { topMargin = dp(16) })
        col.addView(card)
        return sv
    }

    /** Access key entry: no key = Ultron only talks; a valid key from the website unlocks everything for the plan's duration. */


    private fun openApi() {
        apiInput.setText(prefs.getString("gemini_api_key", "").orEmpty())
        apiInput.setSelection(apiInput.text.length)
        apiResult.visibility = View.GONE
        show(Page.API)
    }


    // ================================================================= CREATOR HUB / LOCAL PROFILE

    private fun profileAvatar(@Suppress("UNUSED_PARAMETER") sizeDp: Int): ImageView {
        val ring = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(cur.surface)
            setStroke(dp(1), cur.accent)
        }
        binders.add { t -> ring.setColor(t.surface); ring.setStroke(dp(1), t.accent) }
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = ring
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            contentDescription = "Profile photo"
            setImageResource(android.R.drawable.ic_menu_myplaces)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
    }

    private fun smallAction(label: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(cur.text)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(withAlpha(cur.surface, 180))
                setStroke(dp(1), cur.accent)
            }
            setOnClickListener { action() }
        }

    private fun chooseProfilePhoto() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, profilePhotoRequestCode) }
        catch (_: Exception) { Toast.makeText(this, "Gallery open nahi ho paayi", Toast.LENGTH_SHORT).show() }
    }

    /** Profile photo lives in the app's private storage, so it survives restarts even when the picker gave no persistable permission. */
    private fun profilePhotoFile() = java.io.File(filesDir, "profile_photo.jpg")

    /** Decodes [uri] down to at most [maxDim] px (memory-safe) and applies the EXIF rotation. Returns null if undecodable. */
    private fun decodeScaledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val degrees = try {
            contentResolver.openInputStream(uri)?.use { st ->
                when (ExifInterface(st).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Exception) { 0f }
        val m = Matrix()
        if (degrees != 0f) m.postRotate(degrees)
        val longest = max(decoded.width, decoded.height)
        if (longest > maxDim) { val f = maxDim.toFloat() / longest; m.postScale(f, f) }
        if (m.isIdentity) return decoded
        val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (out !== decoded) decoded.recycle()
        return out
    }

    /** Copies the picked photo into private storage (background thread), then refreshes Home + Creator Hub. */
    private fun saveProfilePhoto(uri: Uri, toastOnDone: Boolean = true) {
        Thread {
            val saved = try {
                val bmp = decodeScaledBitmap(uri, 640)
                if (bmp == null) false else {
                    val tmp = java.io.File(filesDir, "profile_photo.tmp")
                    java.io.FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    bmp.recycle()
                    val dst = profilePhotoFile()
                    if (dst.exists()) dst.delete()
                    tmp.renameTo(dst)
                }
            } catch (_: Throwable) { false }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (saved) {
                    prefs.edit().remove("profile_photo_uri").apply()
                    refreshProfilePhotos()
                    if (toastOnDone) Toast.makeText(this, "Profile photo saved on this device", Toast.LENGTH_SHORT).show()
                } else if (toastOnDone) {
                    Toast.makeText(this, "Photo load nahi ho paayi, doosri image try karo", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Earlier build stored only a content:// URI (can become unreadable). Copy it into private storage once. */
    private fun migrateLegacyProfilePhoto() {
        val legacy = prefs.getString("profile_photo_uri", null) ?: return
        if (profilePhotoFile().exists()) { prefs.edit().remove("profile_photo_uri").apply(); return }
        try { saveProfilePhoto(Uri.parse(legacy), toastOnDone = false) } catch (_: Exception) { }
    }

    private fun removeProfilePhoto() {
        try { profilePhotoFile().delete() } catch (_: Exception) { }
        prefs.edit().remove("profile_photo_uri").apply()
        refreshProfilePhotos()
    }

    private fun refreshProfilePhotos() {
        val file = profilePhotoFile()
        val bmp = if (file.exists()) {
            try { BitmapFactory.decodeFile(file.absolutePath) } catch (_: Throwable) { null }
        } else null
        listOfNotNull(homeProfilePhoto, creatorProfilePhoto, settingsProfilePhoto).forEach { image ->
            if (bmp != null) {
                image.setPadding(0, 0, 0, 0)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                image.setImageBitmap(bmp)
            } else {
                image.setImageResource(android.R.drawable.ic_menu_myplaces)
                image.setPadding(dp(10), dp(10), dp(10), dp(10))
            }
            // Home corner: show the photo only when there is one (otherwise the vector profile icon underneath is visible).
            if (image === homeProfilePhoto) image.visibility = if (bmp != null) View.VISIBLE else View.GONE
        }
    }

    private fun currentUserName(): String = LocalMemory.userName(this)

    private fun profileField(hintText: String, key: String): EditText {
        return EditText(this).apply {
            hint = hintText
            textSize = 14f
            setSingleLine(true)
            setText(prefs.getString(key, "").orEmpty())
            setPadding(dp(14), 0, dp(14), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }.themed { setTextColor(it.text); setHintTextColor(it.muted) }.also {
            glass(it, 16, 0.85f, 0f)
            creatorFields[key] = it
        }
    }

    /** Turns what the user typed (URL, domain or @handle) into an https link, or null if it cannot be a valid link. */
    private fun normalizeSocialLink(key: String, rawIn: String): String? =
        SocialAnalyzer.normalize(key.removePrefix("social_"), rawIn)

    /** Small round icon in the Home top-right corner. Tap = dialog to save/edit the link, with an Open button. */
    private fun quickLinkChip(symbol: String, tint: Int, title: String, key: String, hintText: String, isSong: Boolean): View {
        val f = FrameLayout(this)
        glass(f, 16, 1.1f, 0.15f)
        f.addView(TextView(this).apply {
            text = symbol; textSize = 15f; setTextColor(tint); gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }, FrameLayout.LayoutParams(-1, -1))
        f.contentDescription = title
        f.pressable { linkDialog(title, key, hintText, isSong) }
        f.layoutParams = lp(dp(34), dp(34)).apply { rightMargin = dp(8) }
        return f
    }

    private fun openSavedLink(key: String, isSong: Boolean) {
        val raw = prefs.getString(key, "").orEmpty().trim()
        if (raw.isBlank()) { Toast.makeText(this, "Pehle link save karo", Toast.LENGTH_SHORT).show(); return }
        val uri = when {
            isSong && !raw.startsWith("http", true) ->
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(raw))
            isSong -> Uri.parse(raw)
            else -> normalizeSocialLink(key, raw)?.let { Uri.parse(it) }
        }
        if (uri == null) { Toast.makeText(this, "Link sahi nahi lag raha", Toast.LENGTH_SHORT).show(); return }
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        catch (_: Exception) { Toast.makeText(this, "Link open nahi hua", Toast.LENGTH_SHORT).show() }
    }

    private fun linkDialog(title: String, key: String, hintText: String, isSong: Boolean) {
        val input = EditText(this).apply {
            hint = hintText
            setSingleLine(true)
            setText(prefs.getString(key, "").orEmpty())
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(10), dp(22), 0); addView(input) }
        val b = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Save", null)
            .setNeutralButton("Open", null)
            .setNegativeButton("Cancel", null)
        if (isSong) b.setMessage("Bolo: \"mera favourite song bajao\" aur Ultron ye chala degi.")
        val d = b.create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val v = input.text.toString().trim()
            if (v.isNotEmpty() && !isSong && normalizeSocialLink(key, v) == null) {
                Toast.makeText(this, "Link sahi nahi lag raha (space nahi hona chahiye)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.edit().putString(key, v).apply()
            creatorFields[key]?.setText(v)
            Toast.makeText(this, if (v.isEmpty()) "Link hata diya" else "Save ho gaya", Toast.LENGTH_SHORT).show()
            d.dismiss()
        }
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val v = input.text.toString().trim()
            if (v.isNotEmpty()) prefs.edit().putString(key, v).apply()
            openSavedLink(key, isSong)
        }
    }

    // ---- Creator Hub (profile-style redesign) ----

    private var hubName: TextView? = null
    private var hubLinksChip: TextView? = null
    private val hubSocialKeys = listOf("social_youtube", "social_instagram", "social_facebook", "social_telegram")

    private fun hubLinksLabel(): String {
        val n = hubSocialKeys.count { prefs.getString(it, "").orEmpty().isNotBlank() }
        return if (n == 0) "No links yet" else "$n of 4 links"
    }

    private fun hubChip(label: String, tint: Int): TextView = TextView(this).apply {
        text = label
        textSize = 11f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(tint)
        gravity = Gravity.CENTER
        setPadding(dp(11), dp(5), dp(11), dp(5))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(withAlpha(tint, 38))
            setStroke(dp(1), withAlpha(tint, 90))
        }
    }

    private fun hubCard(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }.also { glass(it, 26, 1f, 0.12f) }

    private fun hubSection(icon: Int, title: String, sub: String): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(12)) }
        val ic = FrameLayout(this)
        val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        ic.background = circle
        binders.add { t -> circle.setColor(withAlpha(t.accent2, 60)) }
        circle.setColor(withAlpha(cur.accent2, 60))
        ic.addView(IconView(this, icon).themed { color = it.accent }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        row.addView(ic, lp(dp(36), dp(36)).apply { rightMargin = dp(12) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 16f, bold = true))
        col.addView(tv(sub, 11.5f, muted = true))
        row.addView(col, lp(0, -2, 1f))
        return row
    }

    private fun hubButton(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            if (primary) {
                setTextColor(Color.WHITE)
                gradientBg(this, 16)
            } else {
                themed { setTextColor(it.text) }
                glass(this, 16, 0.9f, 0f)
            }
            pressable(onClick)
        }

    /** One social account: brand badge + link field + "open" button. Returns the field. */
    private fun hubSocialRow(parent: LinearLayout, letter: String, brand: Int, hintText: String, key: String): EditText {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val badge = TextView(this).apply {
            text = letter
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(brand)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(withAlpha(brand, 45))
                setStroke(dp(1), withAlpha(brand, 120))
            }
        }
        row.addView(badge, lp(dp(42), dp(42)).apply { rightMargin = dp(10) })
        val field = profileField(hintText, key)
        row.addView(field, lp(0, dp(48), 1f))
        val openBtn = FrameLayout(this)
        glass(openBtn, 21, 1f, 0f)
        openBtn.addView(IconView(this, Icons.CHEVRON).themed { color = it.accent }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        openBtn.contentDescription = "Open"
        openBtn.pressable {
            val raw = field.text.toString().trim().ifBlank { prefs.getString(key, "").orEmpty().trim() }
            if (raw.isBlank()) {
                Toast.makeText(this, "Pehle link likho", Toast.LENGTH_SHORT).show()
            } else {
                val normalized = normalizeSocialLink(key, raw)
                if (normalized == null) {
                    Toast.makeText(this, "Link sahi nahi lag raha; URL check karo", Toast.LENGTH_SHORT).show()
                } else {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized))) }
                    catch (_: Exception) { Toast.makeText(this, "Link open nahi hua; URL check karo", Toast.LENGTH_SHORT).show() }
                }
            }
        }
        row.addView(openBtn, lp(dp(42), dp(42)).apply { leftMargin = dp(8) })
        parent.addView(row, lp(-1, -2).apply { bottomMargin = dp(10) })
        return field
    }

    private fun buildCreator(): View {
        val (sv, col) = scrollPage()
        col.addView(header("Creator Hub", "Profile, social links aur local memory") { show(Page.HOME) })

        // ================= profile hero =================
        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        glass(hero, 30, 1.1f, 0.2f)
        val r = dp(30).toFloat()
        val bannerBg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cur.accent2, cur.accent, cur.accent3)).apply {
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        binders.add { t -> bannerBg.colors = intArrayOf(t.accent2, t.accent, t.accent3) }
        val banner = View(this)
        banner.background = bannerBg
        hero.addView(banner, lp(-1, dp(92)))

        val halo = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cur.surface) }
        binders.add { t -> halo.setColor(t.surface) }
        val ringWrap = FrameLayout(this).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        ringWrap.background = halo
        val avatar = profileAvatar(88)
        creatorProfilePhoto = avatar
        ringWrap.addView(avatar, FrameLayout.LayoutParams(dp(88), dp(88)))
        hero.addView(ringWrap, lp(dp(96), dp(96)).apply { topMargin = -dp(48) })

        val nameView = tv(currentUserName().ifBlank { "Your name" }, 21f, bold = true).apply { gravity = Gravity.CENTER }
        hubName = nameView
        hero.addView(nameView, lp(-2, -2).apply { topMargin = dp(10) })
        hero.addView(tv("Ultron Creator", 12.5f, muted = true).apply { gravity = Gravity.CENTER }, lp(-2, -2).apply { topMargin = dp(2) })

        val chips = LinearLayout(this).apply { gravity = Gravity.CENTER }
        chips.addView(hubChip("Private · on-device", Color.rgb(70, 225, 150)), lp(-2, -2).apply { rightMargin = dp(8) })
        val linksChip = hubChip(hubLinksLabel(), cur.accent)
        hubLinksChip = linksChip
        chips.addView(linksChip, lp(-2, -2))
        hero.addView(chips, lp(-2, -2).apply { topMargin = dp(12) })

        val photoButtons = LinearLayout(this)
        photoButtons.addView(hubButton("Change Photo", true) { chooseProfilePhoto() }, lp(0, dp(44), 1f).apply { rightMargin = dp(6) })
        photoButtons.addView(hubButton("Remove", false) {
            removeProfilePhoto()
            Toast.makeText(this, "Profile photo removed", Toast.LENGTH_SHORT).show()
        }, lp(0, dp(44), 1f).apply { leftMargin = dp(6) })
        hero.addView(photoButtons, lp(-1, -2).apply { topMargin = dp(16); leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(18) })
        col.addView(hero, lp(-1, -2).apply { bottomMargin = dp(14) })

        // ================= about you =================
        val about = hubCard()
        about.addView(hubSection(Icons.PROFILE, "About you", "Naam aur private details"))
        val name = profileField("Your name", "profile_user_name").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        about.addView(name, lp(-1, dp(52)).apply { bottomMargin = dp(10) })
        about.addView(settingRow(Icons.PROFILE, "Personal Details", "Encrypted private details · edit, export or delete") {
            showPersonalDetailsDialog()
        }.view, lp(-1, dp(62)))
        col.addView(about, lp(-1, -2).apply { bottomMargin = dp(14) })

        // ================= social presence =================
        val social = hubCard()
        social.addView(hubSection(Icons.SPARK, "Social presence", "Accounts link karo — Ultron inhe open aur analyse karti hai"))
        val youtube = hubSocialRow(social, "YT", Color.rgb(255, 72, 72), "YouTube channel URL or @handle", "social_youtube")
        val instagram = hubSocialRow(social, "IG", Color.rgb(236, 82, 150), "Instagram profile URL", "social_instagram")
        val facebook = hubSocialRow(social, "FB", Color.rgb(90, 150, 255), "Facebook Page URL", "social_facebook")
        val telegram = hubSocialRow(social, "TG", Color.rgb(60, 180, 240), "Telegram channel/profile URL", "social_telegram")
        col.addView(social, lp(-1, -2).apply { bottomMargin = dp(14) })

        // ================= favourite song =================
        val songCard = hubCard()
        songCard.addView(hubSection(Icons.MUSIC, "Favourite song", "Bolo \"mera favourite song bajao\" to Ultron isse play karegi"))
        val favSong = profileField("Song ka link ya naam", "fav_song")
        songCard.addView(favSong, lp(-1, dp(52)))
        col.addView(songCard, lp(-1, -2).apply { bottomMargin = dp(14) })

        val save = hubButton("Save Profile & Links", true) {
            val cleanName = name.text.toString().trim().take(40)
            prefs.edit()
                .putString("profile_user_name", cleanName)
                .putString("social_youtube", youtube.text.toString().trim())
                .putString("social_instagram", instagram.text.toString().trim())
                .putString("social_facebook", facebook.text.toString().trim())
                .putString("social_telegram", telegram.text.toString().trim())
                .putString("fav_song", favSong.text.toString().trim())
                .apply()
            userLabel.text = currentUserName()
            settingsNameLabel?.text = currentUserName()
            hubName?.text = currentUserName().ifBlank { "Your name" }
            hubLinksChip?.text = hubLinksLabel()
            refreshProfilePhotos()
            Toast.makeText(this, "Profile aur links device par save ho gaye", Toast.LENGTH_SHORT).show()
        }
        save.textSize = 14.5f
        col.addView(save, lp(-1, dp(52)).apply { bottomMargin = dp(18) })

        // ================= analyze =================
        val insights = hubCard()
        insights.addView(hubSection(Icons.WAVE, "Analyze my accounts", "Public data se short summary (login / API ke bina)"))
        insights.addView(tv("YouTube, Telegram, Facebook aur Instagram ke saved links ka public data padhkar summary dikhata hai. Facebook/Instagram par aksar sirf title/description milta hai.", 12f, muted = true))
        val analysisOut = tv("", 12.5f).apply { setPadding(dp(14), dp(12), dp(14), dp(12)); visibility = View.GONE; setTextIsSelectable(true) }
        glass(analysisOut, 18, 0.9f, 0.1f)
        var analyzing = false
        val analyze = hubButton("Analyze My Links", true) {
            if (analyzing) return@hubButton
            // save what is typed first, so the user does not have to press Save separately
            prefs.edit()
                .putString("social_youtube", youtube.text.toString().trim())
                .putString("social_instagram", instagram.text.toString().trim())
                .putString("social_facebook", facebook.text.toString().trim())
                .putString("social_telegram", telegram.text.toString().trim())
                .apply()
            hubLinksChip?.text = hubLinksLabel()
            analyzing = true
            analysisOut.visibility = View.VISIBLE
            analysisOut.text = "Links padh raha hoon… (kuch second lag sakte hain)"
            Thread {
                val result = try { SocialAnalyzer.analyze(this, "all") } catch (e: Throwable) { "Analyze fail hua: ${e.message ?: e.javaClass.simpleName}" }
                runOnUiThread {
                    analyzing = false
                    if (!isFinishing && !isDestroyed) analysisOut.text = result
                }
            }.start()
        }
        insights.addView(analyze, lp(-1, dp(48)).apply { topMargin = dp(12) })
        insights.addView(analysisOut, lp(-1, -2).apply { topMargin = dp(10) })
        insights.addView(tv("Ultron se bhi bol sakte ho: \"mera YouTube channel analyse karo\" (voice session ON hona chahiye).", 12f, muted = true).apply { setPadding(0, dp(10), 0, 0) })
        col.addView(insights, lp(-1, -2).apply { bottomMargin = dp(14) })

        // ================= memory =================
        val memory = hubCard()
        memory.addView(hubSection(Icons.BOOK, "Local conversation memory", "Sirf is device par save hoti hai"))
        memory.addView(tv("Recent conversation is saved on this device and restored when Ultron opens again. App data clear/uninstall karne par backup ke bina delete ho sakta hai.", 12f, muted = true))
        val clear = hubButton("Clear Saved Conversation", false) {
            glassDialog("Clear conversation?", "Saved chat history is device se delete ho jayegi. Profile aur social links delete nahi honge.", "Clear") {
                prefs.edit().remove("conversation_history").apply()
                if (::chatList.isInitialized) {
                    chatList.removeAllViews()
                    chatEmpty = null
                    lastBubble = null
                    val empty = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(20), dp(28), dp(20), dp(28)) }
                    empty.addView(IconView(this, Icons.CHAT).themed { color = it.accent }, lp(dp(34), dp(34)))
                    empty.addView(tv("Abhi koi chat nahi", 16f, bold = true).apply { setPadding(0, dp(12), 0, dp(4)) })
                    empty.addView(tv("Mic dabao ya neeche type karo. Baatein yahan dikhengi.", 12.5f, muted = true).apply { gravity = Gravity.CENTER })
                    glass(empty, 26, 1f, 0.2f)
                    chatEmpty = empty
                    chatList.addView(empty, lp(-1, -2).apply { topMargin = dp(20) })
                }
                Toast.makeText(this, "Conversation memory cleared", Toast.LENGTH_SHORT).show()
            }
        }
        memory.addView(clear, lp(-1, dp(46)).apply { topMargin = dp(12) })
        col.addView(memory, lp(-1, -2).apply { bottomMargin = dp(8) })

        refreshProfilePhotos()
        return sv
    }

    private val persistRunnable = Runnable { persistChatHistory() }

    /** Live transcripts update many times per second; write them out at most once per 700 ms. */
    private fun schedulePersist() {
        handler.removeCallbacks(persistRunnable)
        handler.postDelayed(persistRunnable, 700L)
    }

    private fun persistChatHistory() {
        if (!::chatList.isInitialized) return
        val arr = org.json.JSONArray()
        for (i in 0 until chatList.childCount) {
            val v = chatList.getChildAt(i) as? TextView ?: continue
            val role = v.tag as? String ?: continue
            arr.put(org.json.JSONObject().put("role", role).put("text", v.text.toString()))
        }
        prefs.edit().putString("conversation_history", arr.toString()).apply()
    }

    private fun restoreChatHistory() {
        if (!::chatList.isInitialized) return
        val raw = prefs.getString("conversation_history", null) ?: return
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val text = item.optString("text").trim()
                if (text.isBlank()) continue
                addBubble(item.optString("role") == "user", text)
            }
        } catch (_: Exception) { }
    }

    // ================================================================= glass dialogs

    private fun glassDialog(title: String, message: String, positive: String? = null, onPositive: (() -> Unit)? = null) {
        if (isFinishing || isDestroyed) return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(20), dp(22), dp(18)) }
        val solid = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(withAlpha(cur.surface, 246)) }
        val g = GlassDrawable(resources.displayMetrics.density, 28f).apply { level = 1.2f; glow = 0.5f; applyTheme(cur) }
        panel.background = LayerDrawable(arrayOf(solid, g))
        panel.addView(TextView(this).apply { text = title; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cur.text) })
        panel.addView(TextView(this).apply { text = message; textSize = 13.5f; setTextColor(cur.muted); setLineSpacing(0f, 1.15f); setPadding(0, dp(10), 0, dp(18)) })
        val row = LinearLayout(this)
        fun button(label: String, primary: Boolean, click: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) Color.WHITE else cur.text)
            background = if (primary) {
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cur.accent2, cur.accent)).apply { cornerRadius = dp(18).toFloat() }
            } else {
                GlassDrawable(resources.displayMetrics.density, 18f).apply { applyTheme(cur) }
            }
            setOnClickListener { click() }
        }
        if (positive != null) {
            row.addView(button("Cancel", false) { dialog.dismiss() }, lp(0, dp(48), 1f).apply { rightMargin = dp(6) })
            row.addView(button(positive, true) { dialog.dismiss(); onPositive?.invoke() }, lp(0, dp(48), 1f).apply { leftMargin = dp(6) })
        } else {
            row.addView(button("OK", true) { dialog.dismiss() }, lp(-1, dp(48)))
        }
        panel.addView(row)
        dialog.setContentView(panel)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.attributes?.windowAnimations = android.R.style.Animation_Dialog
        dialog.show()
        dialog.window?.setLayout(dp(330), ViewGroup.LayoutParams.WRAP_CONTENT)
    }


    private fun showPersonalDetailsDialog() {
        if (!PersonalProfileStore.isReadable(this)) {
            glassDialog("Personal profile unavailable", "Saved encrypted details could not be decrypted. To protect your data, Ultron will not overwrite them. Check device security/backup state before clearing app data.", "OK")
            return
        }
        val fields = listOf(
            "name" to "Full name", "preferred_name" to "Preferred name",
            "age" to "Age", "date_of_birth" to "Date of birth",
            "class_or_education" to "Class / education", "course" to "Course",
            "school_or_college" to "School / college", "workplace" to "Workplace", "occupation" to "Occupation",
            "address" to "Address", "city" to "City", "state" to "State", "country" to "Country",
            "phone" to "Phone number", "email" to "Email", "languages" to "Languages",
            "interests" to "Interests", "emergency_contact" to "Emergency contact",
            "birthday" to "Birthday", "custom_notes" to "Custom notes", "about_me" to "Other details"
        )
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val inputs = linkedMapOf<String, EditText>()
        fields.forEach { (key, label) ->
            val input = EditText(this).apply {
                hint = label
                setSingleLine(true)
                setText(PersonalProfileStore.getField(this@MainActivity, key))
                textSize = 14f
            }
            inputs[key] = input
            box.addView(input, lp(-1, dp(48)).apply { bottomMargin = dp(5) })
        }
        val custom = EditText(this).apply {
            hint = "Custom fields (one per line: key=value)"
            minLines = 2
            maxLines = 4
            setText(PersonalProfileStore.customFields(this@MainActivity).entries.joinToString("\n") { "${it.key}=${it.value}" })
            textSize = 13f
        }
        box.addView(custom, lp(-1, dp(94)))
        box.addView(tv("Sabhi fields optional hain. Sirf relevant personal fields hi local AI context mein use hote hain.", 12f, muted = true).apply {
            setPadding(0, dp(8), 0, dp(4))
        })
        val deleteProfile = smallAction("Delete saved personal details") {
            glassDialog("Delete personal details?", "This permanently clears the encrypted personal-details profile. Your existing Ultron app profile, photo and chat history are not deleted.", "Delete") {
                PersonalProfileStore.clear(this)
                Toast.makeText(this, "Personal details deleted", Toast.LENGTH_SHORT).show()
            }
        }
        box.addView(deleteProfile, lp(-1, dp(42)).apply { topMargin = dp(8) })
        val scroll = ScrollView(this).apply { addView(box) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Personal Details")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNeutralButton("Export", null)
            .setNegativeButton("Close", null)
            .create()
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * .92f).toInt(), (resources.displayMetrics.heightPixels * .82f).toInt())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                PersonalProfileStore.saveAll(this, inputs.mapValues { it.value.text.toString() })
                // Replace custom fields atomically from the submitted editor contents.
                PersonalProfileStore.customFields(this).keys.forEach { PersonalProfileStore.saveCustomField(this, it, "") }
                custom.text.toString().lines().forEach { line ->
                    val ix = line.indexOf('=')
                    if (ix > 0) {
                        val key = line.substring(0, ix).trim()
                        val value = line.substring(ix + 1).trim()
                        if (key.isNotBlank()) PersonalProfileStore.saveCustomField(this, key, value)
                    }
                }
                Toast.makeText(this, "Personal details securely saved on this device", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            } catch (_: Exception) {
                Toast.makeText(this, "Save nahi ho paya. Custom field names check karein.", Toast.LENGTH_LONG).show()
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_TEXT, PersonalProfileStore.exportJson(this@MainActivity))
            }
            try { startActivity(Intent.createChooser(share, "Export personal profile")) }
            catch (_: Exception) { Toast.makeText(this, "Export unavailable", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showAutoReplySettings() {
        val current = UltronAutoReplyModule.settings(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        box.addView(tv("Auto-Reply sends directly through supported notification reply actions. It stays OFF until you enable it and choose apps + permitted contacts.", 13f, muted = true))
        val enabled = CheckBox(this).apply { text = "Enable direct AI Auto-Reply"; isChecked = current.enabled }
        box.addView(enabled)
        val apps = linkedMapOf<String, CheckBox>()
        val appLabels = linkedMapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.apps.messaging" to "Google Messages / SMS",
            "com.android.mms" to "Android Messages",
            "com.samsung.android.messaging" to "Samsung Messages",
            "com.facebook.orca" to "Messenger",
            "org.thoughtcrime.securesms" to "Signal"
        )
        box.addView(tv("Allowed apps", 15f, bold = true).apply { setPadding(0, dp(10), 0, dp(4)) })
        appLabels.forEach { (pkg, label) ->
            val cb = CheckBox(this).apply { text = label; isChecked = pkg in current.allowedPackages }
            apps[pkg] = cb
            box.addView(cb)
        }
        val replyAll = CheckBox(this).apply { text = "Koi bhi message kare, sabko auto-reply karo"; isChecked = current.replyToAll }
        box.addView(replyAll, lp(-1, -2).apply { topMargin = dp(8) })
        val replyGroups = CheckBox(this).apply { text = "Groups me bhi reply karo (spam ho sakta hai)"; isChecked = current.replyGroups }
        box.addView(replyGroups)
        val senders = EditText(this).apply {
            hint = "Ya sirf in contacts ko (naam comma se alag)"
            setText(current.allowedSenders.joinToString(", "))
            textSize = 14f
        }
        box.addView(senders, lp(-1, dp(54)).apply { topMargin = dp(8) })
        box.addView(tv("Contact name notification mein jaisa dikhta hai waisa likho (capital/small farq nahi padta). Replies are blocked for OTP/security/banking/payment messages. Unsupported reply actions are never simulated.\n\nZaroori: WhatsApp me Settings > Notifications ON ho aur phone ko lock/silent chhodne se pehle us chat ko 'mute' na karein (muted chat ki notification nahi aati).", 12f, muted = true).apply {
            setPadding(0, dp(6), 0, 0)
        })
        val accessOn = UltronNotificationListener.isEnabled(this)
        box.addView(tv(
            if (accessOn) "Notification access: ON \u2713" else "\u26A0 Notification access OFF hai \u2014 Auto-Reply tab tak kaam nahi karega jab tak 'Ultron' ko Notification access na mile (neeche button).",
            12.5f, bold = !accessOn, muted = accessOn
        ).apply { setPadding(0, dp(8), 0, 0) })
        val lastErr = UltronAutoReplyModule.latestError(this)
        box.addView(tv("Last local status: ${UltronAutoReplyModule.statusText(UltronAutoReplyModule.latestStatus(this))}" +
            (if (lastErr.isNotBlank()) "\nAI error: $lastErr" else "") +
            "\n\nRecent events:\n" + UltronAutoReplyModule.recentEvents(this), 12f, muted = true).apply {
            setPadding(0, dp(8), 0, 0)
        })
        val scroll = ScrollView(this).apply { addView(box) }
        val dialog = AlertDialog.Builder(this).setTitle("AI Auto-Reply").setView(scroll)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null)
            .setNeutralButton("Notification access", null).create()
        dialog.show()
        box.addView(android.widget.Button(this).apply {
            text = "AI test karo (abhi)"
            setOnClickListener {
                isEnabled = false; text = "Test chal raha hai..."
                Thread {
                    val res = try { UltronAutoReplyModule.testNow(this@MainActivity) } catch (e: Exception) { "Error: ${e.javaClass.simpleName}" }
                    runOnUiThread {
                        isEnabled = true; text = "AI test karo (abhi)"
                        AlertDialog.Builder(this@MainActivity).setTitle("AI Test").setMessage(res).setPositiveButton("OK", null).show()
                    }
                }.start()
            }
        }, lp(-1, -2).apply { topMargin = dp(10) })
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
            catch (_: Exception) { Toast.makeText(this, "Settings > Notification access kholein", Toast.LENGTH_LONG).show() }
        }
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * .92f).toInt(), (resources.displayMetrics.heightPixels * .82f).toInt())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val allowedApps = apps.filterValues { it.isChecked }.keys
            val allowedSenders = senders.text.toString().split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
            if (enabled.isChecked && (allowedApps.isEmpty() || (allowedSenders.isEmpty() && !replyAll.isChecked))) {
                Toast.makeText(this, "Kam se kam ek app chunein, aur 'Sabhi contacts' ON karein ya ek contact naam likhein.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (enabled.isChecked && !UltronNotificationListener.isEnabled(this)) {
                Toast.makeText(this, "Pehle 'Notification access' button se Ultron ko ON karein, tabhi reply jayega.", Toast.LENGTH_LONG).show()
            }
            UltronAutoReplyModule.saveSettings(this, enabled.isChecked, allowedApps, allowedSenders, replyAll.isChecked, replyGroups.isChecked)
            // Ask Android to (re)bind the listener right now and keep Ultron alive in background.
            try {
                if (android.os.Build.VERSION.SDK_INT >= 24 && UltronNotificationListener.isEnabled(this))
                    android.service.notification.NotificationListenerService.requestRebind(android.content.ComponentName(this, UltronNotificationListener::class.java))
            } catch (_: Exception) { }
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                if (enabled.isChecked && !pm.isIgnoringBatteryOptimizations(packageName)) {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
                }
            } catch (_: Exception) { }
            Toast.makeText(this, if (enabled.isChecked) "AI Auto-Reply enabled" else "AI Auto-Reply OFF", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
    }

    private fun showMessageReadingDialog() {
        val on = UltronNotificationListener.isEnabled(this)
        val msg = if (on) {
            "Message Reading abhi ON hai ✓\n\nJab Ultron ka voice session chalu ho aur koi naya WhatsApp / SMS message aaye, " +
                "Ultron bolegi kisne kya bheja aur puchegi kya karun.\n\nBand karna ho to Notification access me OFF kar do."
        } else {
            "Ultron ko naye messages padhne ke liye ye ON karna hoga:\n\n" +
                "1. \"Open Settings\" dabao\n2. Ultron Message Reading ko ON karo aur Allow dabao\n\n" +
                "Agar option grey ho (Android 13+): Phone Settings > Apps > Ultron > ⋮ (3 dots) > Allow restricted settings, phir dobara try karo."
        }
        glassDialog("Message Reading", msg, "Open Settings") {
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            catch (_: Exception) { Toast.makeText(this, "Settings > Notification access manually kholo", Toast.LENGTH_LONG).show() }
        }
    }

    private fun showScreenLockInfo() {
        val enabled = UltronAccessibilityService.isEnabled(this)
        val status = if (enabled) "Ultron Phone Control: ON ✓" else "Ultron Phone Control: OFF"
        val message = "$status\n\n1. ‘Draw Pattern’ kholo aur apne phone wala pattern 3×3 grid par ungli se draw karo.\n2. Save Pattern dabao.\n3. ‘Ultron, lock karo’ screen lock karne ki request bhejega. ‘Ultron, unlock karo’ saved pattern gesture try karega.\n\nZaroori: Android/OPPO/Vivo secure lock screen accessibility gesture ko reject kar sakti hai. Isliye actual phone par test zaroor karna hoga; unlock ki guarantee nahi hai. Apna PIN/password yahan mat likhna."
        glassDialog("Screen Lock Automation", message, "Draw Pattern") { showPatternAutomationConfig() }
    }

    private fun showPatternAutomationConfig() {
        val p = getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(12)) }
        panel.addView(TextView(this).apply {
            text = "Apna screen-lock pattern draw karo"; setTextColor(cur.text); textSize = 17f; gravity = Gravity.CENTER
        })
        panel.addView(TextView(this).apply {
            text = "3×3 dots ko usi order mein connect karo jaise phone unlock karte waqt karte ho (kam se kam 4 dots)."; setTextColor(cur.muted); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(8))
        })
        val patternView = PatternDrawView(this, p.getString("screen_unlock_pattern", "").orEmpty())
        panel.addView(patternView, LinearLayout.LayoutParams(-1, dp(280)))
        val hint = TextView(this).apply { text = "Saved pattern: ${if (p.getString("screen_unlock_pattern", "").isNullOrEmpty()) "Not set" else "•••• (saved, hidden)"}"; setTextColor(cur.muted); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(5), 0, dp(8)) }
        panel.addView(hint)
        val clear = TextView(this).apply {
            text = "CLEAR / DRAW AGAIN"; gravity = Gravity.CENTER; setTextColor(cur.text); setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { patternView.clearPattern(); hint.text = "Pattern cleared — ab dobara draw karo" }
        }
        panel.addView(clear, lp(-1, dp(42)))
        fun field(label: String, value: String, hintText: String = ""): EditText {
            panel.addView(TextView(this).apply { text = label; setTextColor(cur.text); textSize = 12f; setPadding(0, dp(5), 0, dp(1)) })
            return EditText(this).apply { setText(value); this.hint = hintText; setTextColor(cur.text); setHintTextColor(cur.muted); setSingleLine(true); inputType = InputType.TYPE_CLASS_NUMBER; panel.addView(this, lp(-1, dp(42))) }
        }
        val x = field("Lock-screen pattern grid center X (% screen width)", p.getInt("screen_unlock_x", 50).toString())
        val y = field("Lock-screen pattern grid center Y (% screen height)", p.getInt("screen_unlock_y", 68).toString())
        val size = field("Pattern grid size (% of short screen side)", p.getInt("screen_unlock_size", 38).toString())
        val speed = field("Pattern drawing duration (ms)", p.getLong("screen_unlock_speed", 900L).toString())
        val enabledBox = android.widget.CheckBox(this).apply { text = "Enable saved-pattern unlock attempt"; setTextColor(cur.text); isChecked = p.getBoolean("screen_unlock_enabled", true); panel.addView(this) }
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val scroll = ScrollView(this).apply { addView(panel) }; dialog.setContentView(scroll); dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val save = TextView(this).apply {
            text = "SAVE DRAWN PATTERN"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(dp(12), dp(14), dp(12), dp(14)); setBackgroundColor(cur.accent)
            setOnClickListener {
                val seq = patternView.patternSequence()
                if (seq.length !in 4..9) { Toast.makeText(this@MainActivity, "Pattern mein kam se kam 4 dots draw karo", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                p.edit().putString("screen_unlock_pattern", seq)
                    .putInt("screen_unlock_x", (x.text.toString().toIntOrNull() ?: 50).coerceIn(10, 90))
                    .putInt("screen_unlock_y", (y.text.toString().toIntOrNull() ?: 62).coerceIn(10, 90))
                    .putInt("screen_unlock_size", (size.text.toString().toIntOrNull() ?: 38).coerceIn(15, 85))
                    .putLong("screen_unlock_speed", (speed.text.toString().toLongOrNull() ?: 700L).coerceIn(250L, 2500L))
                    .putBoolean("screen_unlock_enabled", true).apply()
                dialog.dismiss(); Toast.makeText(this@MainActivity, "Drawn pattern save ho gaya aur automatic unlock attempt ON hai", Toast.LENGTH_LONG).show()
            }
        }
        panel.addView(save, lp(-1, dp(48)))
        dialog.show(); dialog.window?.setLayout((resources.displayMetrics.widthPixels * .90f).toInt(), (resources.displayMetrics.heightPixels * .85f).toInt())
    }

    /** Touch-enabled 3×3 pattern drawing surface. Stores only dot order (1–9), not a PIN/password. */
    private inner class PatternDrawView(context: Context, initial: String) : View(context) {
        private val selected = ArrayList<Int>()
        private val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; strokeWidth = dp(4).toFloat(); color = cur.accent }
        private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.FILL }
        private fun cx(col: Int) = paddingLeft + (width - paddingLeft - paddingRight) * (col + 1) / 4f
        private fun cy(row: Int) = paddingTop + (height - paddingTop - paddingBottom) * (row + 1) / 4f
        init { initial.filter { it in '1'..'9' }.forEach { val n = it - '1'; if (n !in selected) selected.add(n) }; isFocusable = true }
        fun patternSequence() = selected.joinToString("") { (it + 1).toString() }
        fun clearPattern() { selected.clear(); invalidate() }
        private fun nearest(x: Float, y: Float): Int {
            var best = -1; var bestD = Float.MAX_VALUE
            for (i in 0..8) { val dx = x - cx(i % 3); val dy = y - cy(i / 3); val d = dx * dx + dy * dy; if (d < bestD) { bestD = d; best = i } }
            val threshold = minOf(width, height) * .16f
            return if (bestD <= threshold * threshold) best else -1
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val left = cx(0); val right = cx(2); val top = cy(0); val bottom = cy(2)
            fillPaint.color = cur.surface
            canvas.drawRoundRect(left - dp(32), top - dp(32), right + dp(32), bottom + dp(32), dp(20).toFloat(), dp(20).toFloat(), fillPaint)
            if (selected.size > 1) { val path = android.graphics.Path(); selected.forEachIndexed { idx, n -> if (idx == 0) path.moveTo(cx(n % 3), cy(n / 3)) else path.lineTo(cx(n % 3), cy(n / 3)) }; canvas.drawPath(path, linePaint) }
            for (i in 0..8) {
                val chosen = i in selected
                fillPaint.color = if (chosen) cur.accent else cur.muted
                canvas.drawCircle(cx(i % 3), cy(i / 3), if (chosen) dp(11).toFloat() else dp(6).toFloat(), fillPaint)
                if (chosen) { dotPaint.color = Color.WHITE; dotPaint.style = android.graphics.Paint.Style.STROKE; dotPaint.strokeWidth = dp(2).toFloat(); canvas.drawCircle(cx(i % 3), cy(i / 3), dp(16).toFloat(), dotPaint); dotPaint.style = android.graphics.Paint.Style.FILL }
            }
        }
        private fun addDotWithIntermediates(n: Int) {
            if (n !in 0..8 || n in selected) return
            if (selected.isNotEmpty()) {
                val prev = selected.last()
                val x1 = prev % 3; val y1 = prev / 3
                val x2 = n % 3; val y2 = n / 3
                val dx = x2 - x1; val dy = y2 - y1
                // Include a skipped middle dot when a straight stroke crosses it.
                if (kotlin.math.abs(dx) == 2 && dy == 0) {
                    val mid = y1 * 3 + (x1 + x2) / 2
                    if (mid !in selected) selected.add(mid)
                } else if (kotlin.math.abs(dy) == 2 && dx == 0) {
                    val mid = ((y1 + y2) / 2) * 3 + x1
                    if (mid !in selected) selected.add(mid)
                } else if (kotlin.math.abs(dx) == 2 && kotlin.math.abs(dy) == 2) {
                    val mid = ((y1 + y2) / 2) * 3 + (x1 + x2) / 2
                    if (mid !in selected) selected.add(mid)
                }
            }
            if (n !in selected) selected.add(n)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val n = nearest(event.x, event.y)
                    if (n >= 0) { addDotWithIntermediates(n); invalidate() }
                    return true
                }
                MotionEvent.ACTION_UP -> { performClick(); invalidate(); return true }
                MotionEvent.ACTION_CANCEL -> { invalidate(); return true }
            }
            return true
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }

    private fun showAccessibilityDialog() {
        val on = UltronAccessibilityService.isEnabled(this)
        val msg = if (on) {
            "Ultron Phone Control abhi ON hai ✓\n\nBand karna ho to Accessibility settings me OFF kar sakte ho."
        } else {
            "Ultron ko phone control (apps kholna, Back/Home, WhatsApp message...) karne ke liye ye ON karna hoga:\n\n" +
                "1. \"Open Settings\" dabao\n2. Installed apps / Downloaded apps > Ultron Phone Control\n3. ON karo aur Allow dabao\n\n" +
                "Agar option grey ho (Android 13+): Phone Settings > Apps > Ultron > ⋮ (3 dots) > Allow restricted settings, phir dobara try karo."
        }
        glassDialog("Accessibility", msg, "Open Settings") {
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch (_: Exception) { Toast.makeText(this, "Settings > Accessibility manually kholo", Toast.LENGTH_LONG).show() }
        }
    }

    // ================================================================= voice UI state

    private fun refreshDot() {
        if (!::statusDot.isInitialized) return
        statusDot.setColor(
            when (voiceState) {
                VoiceState.IDLE -> cur.muted
                VoiceState.LISTENING -> cur.accent
                VoiceState.THINKING -> cur.accent3
                VoiceState.SPEAKING -> cur.accent2
            }
        )
    }

    private fun setVoiceState(s: VoiceState) {
        voiceState = s
        if (::micButton.isInitialized) micButton.voiceState = s
        if (::micOrb.isInitialized) micOrb.voiceState = s
        if (::logoMic.isInitialized) logoMic.voiceState = s
        if (::homeEnergyOrb.isInitialized) homeEnergyOrb.voiceState = s
        if (::homeLogoOrb.isInitialized) homeLogoOrb.voiceState = s
        character.setState(s)
        fadeText(
            stateLabel,
            when (s) {
                VoiceState.IDLE -> "Tap to talk"
                VoiceState.LISTENING -> "Listening…"
                VoiceState.THINKING -> "Thinking…"
                VoiceState.SPEAKING -> "Speaking…"
            }
        )
        refreshDot()
    }

    private fun setVoiceMode(on: Boolean) {
        if (voiceMode == on) return
        voiceMode = on
        val from = stage.layoutParams.height
        val to = dp(if (on) 400 else 330)
        ValueAnimator.ofInt(from, to).apply {
            duration = 340L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                stage.layoutParams.height = it.animatedValue as Int
                stage.requestLayout()
            }
            start()
        }
        extras.animate().cancel()
        if (on) {
            extras.animate().alpha(0f).setDuration(200).withEndAction { if (voiceMode) extras.visibility = View.GONE }.start()
        } else {
            extras.visibility = View.VISIBLE
            extras.animate().alpha(1f).setDuration(280).start()
        }
    }

    private fun updateMicUi() {
        micButton.active = active
        if (::micOrb.isInitialized) micOrb.active = active
        if (::logoMic.isInitialized) logoMic.active = active
        if (::homeEnergyOrb.isInitialized) homeEnergyOrb.active = active
        if (::homeLogoOrb.isInitialized) homeLogoOrb.active = active
        codingMicIcon?.color = if (active) CodeTheme.GREEN else Color.WHITE
        setVoiceMode(active)
        getSharedPreferences("ultron_session", MODE_PRIVATE).edit().putBoolean("active", active).apply()
        if (active) UltronOverlayService.start(this) else UltronOverlayService.stop(this)
    }

    private fun setTranscript(prefix: String, text: String) {
        if (text.isBlank()) return
        transcript.text = "$prefix: $text"
        if (transcriptCard.visibility != View.VISIBLE) {
            transcriptCard.alpha = 0f
            transcriptCard.visibility = View.VISIBLE
            transcriptCard.animate().alpha(1f).setDuration(220).start()
        }
    }

    // ================================================================= voice logic (same calls as before)

    /** Camera tab: separate screen. It reuses this Home session if it is running (never closes or duplicates it). */
    private fun openCamera() {
        startActivity(Intent(this, CameraActivity::class.java))
    }

    private fun toggleVoice() {
        if (!active) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Ultron ke liye 'Display over other apps' permission ON karo", Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                }
                return
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 91)
                return
            }
            UltronInPlaceSession.stopIfRunning() // only ONE Live session: close the floating "Hey Ultron" one first
            if (!LicenseManager.isUnlocked(this)) Toast.makeText(this, "Chat-only mode: sirf baat hogi. Poora unlock karne ke liye Settings \u2192 Access key", Toast.LENGTH_LONG).show()
            active = true
            setVoiceState(VoiceState.LISTENING)
            updateMicUi()
            UltronOverlayService.hideOrb(this)
            client.connectAndStart()
        } else {
            active = false
            handler.removeCallbacks(thinkRunnable)
            handler.removeCallbacks(thinkTimeout)
            client.stop()
            setVoiceState(VoiceState.IDLE)
            updateMicUi()
            UltronOverlayService.stop(this)
        }
    }

    private fun sendQuick(text: String) {
        if (!active) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 91)
                return
            }
            UltronInPlaceSession.stopIfRunning()
            active = true
            setVoiceState(VoiceState.LISTENING)
            updateMicUi()
            client.connectAndStart()
        }
        setTranscript("You", text)
        noteChat(true, text)
        client.sendText(profileAwareTypedQuestion(text))
    }

    private fun profileAwareTypedQuestion(text: String): String {
        val q = text.lowercase()
        val personal = listOf("mere baare", "about me", "my details", "personal details", "meri class", "mera email",
            "mera naam", "meri age", "meri umar", "mera address", "mera phone", "mera number",
            "my class", "my email", "my name", "my age", "my address", "my phone", "my profile",
            "school ka naam", "college ka naam", "mera course", "meri job", "main kahan").any { q.contains(it) }
        if (!personal) return text
        val relevant = PersonalProfileStore.answerContextForQuestion(this, text)
        val missing = when {
            listOf("class", "course", "school", "college", "study", "padh").any { q.contains(it) } -> "class_or_education"
            listOf("email", "mail id").any { q.contains(it) } -> "email"
            listOf("phone", "mobile", "number").any { q.contains(it) } -> "phone"
            listOf("address", "kahan", "city", "state").any { q.contains(it) } -> "address/city/state"
            listOf("age", "umar", "birthday", "janamdin").any { q.contains(it) } -> "age/date_of_birth"
            listOf("naam", "name").any { q.contains(it) } -> "name/preferred_name"
            else -> ""
        }
        val scoped = if (relevant.isBlank()) "No matching saved profile fields were found." else relevant
        return text + "\n\n[PRIVATE PROFILE CONTEXT FOR THIS USER'S EXPLICIT QUESTION ONLY; never reveal it to another sender. Use only these facts, never guess. If missing, say it is not saved and ask if they want to add it.\n" +
            scoped + (if (missing.isNotBlank() && !relevant.contains(missing.substringBefore('/'))) "\nRequested field ($missing): NOT SAVED." else "") + "]"
    }

    private val ultronSpeaking get() = voiceState == VoiceState.SPEAKING

    /** A new chat/SMS notification arrived. Ultron only reads it out while her voice session is ON. */
    private fun handleIncomingMessage(m: IncomingMessage) {
        if (!active) return
        pendingMessages += m
        if (pendingMessages.size > 5) pendingMessages.removeAt(0)
        if (!ultronSpeaking) flushPendingMessages()
    }

    private fun flushPendingMessages() {
        if (!active || pendingMessages.isEmpty()) return
        val batch = ArrayList(pendingMessages)
        pendingMessages.clear()
        client.sendText(UltronNotificationListener.buildPrompt(batch, LocalMemory.userName(this)))
    }

    override fun onStatus(text: String, connected: Boolean) {
        runOnUiThread {
            status.text = text
            status.setTextColor(cur.muted)
            val st = when {
                !connected -> if (text.startsWith("Connecting") || text.startsWith("Setting") || text.startsWith("Reconnect")) VoiceState.THINKING else VoiceState.IDLE
                text.startsWith("Speaking") -> VoiceState.SPEAKING
                text.startsWith("Doing") -> VoiceState.THINKING
                else -> VoiceState.LISTENING
            }
            // Ignore late/stale "connected" callbacks that arrive after the user switched Ultron off.
            if (connected && client.isRunning) active = true
            if (text.startsWith("Speaking") || text.startsWith("Listening")) {
                handler.removeCallbacks(thinkRunnable)
                handler.removeCallbacks(thinkTimeout)
                softThinking = false
            }
            if (connected && text.startsWith("Listening")) flushPendingMessages()
            if (!(st == VoiceState.LISTENING && softThinking)) setVoiceState(st)
            updateMicUi()
        }
    }

    override fun onUserTranscript(text: String) {
        runOnUiThread {
            setTranscript("You", text)
            noteChat(true, text)
            character.onUserText(text)
            if (active && voiceState != VoiceState.SPEAKING) {
                handler.removeCallbacks(thinkRunnable)
                handler.postDelayed(thinkRunnable, 1200L)
            }
        }
    }

    override fun onUltronTranscript(text: String) {
        runOnUiThread {
            setTranscript("Ultron", text)
            noteChat(false, text)
            character.onUltronText(text)
        }
    }

    override fun onError(text: String) {
        runOnUiThread {
            status.text = "Needs attention"
            status.setTextColor(Color.rgb(255, 138, 128))
            micButton.showError()
            if (isFinishing) return@runOnUiThread
            setVoiceState(VoiceState.IDLE)
            glassDialog("Ultron", text)
        }
    }

    override fun onStopped() {
        runOnUiThread {
            active = false
            handler.removeCallbacks(thinkRunnable)
            handler.removeCallbacks(thinkTimeout)
            softThinking = false
            setVoiceState(VoiceState.IDLE)
            updateMicUi()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 91 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) toggleVoice()
        if (requestCode == 92 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) toggleWakeWord()
        if (requestCode == 94 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) refreshWake()
    }
}
