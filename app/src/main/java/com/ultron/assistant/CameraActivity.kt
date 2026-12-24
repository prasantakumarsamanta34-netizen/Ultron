package com.ultron.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Separate Camera screen (opened from the Home "Camera" tab).
 *  - camera + Gemini Live vision start automatically (no button needed)
 *  - live camera preview (Camera2, no extra libraries), smooth front/back switch
 *  - ONE Gemini Live session only: if the Home session is already running it is reused (frames are added to it,
 *    nothing is reconnected or stopped); otherwise this screen starts the session and stops only that one on exit
 *  - "Describe": one tap -> Ultron describes the current camera view
 * It does not touch the Home character section.
 */
class CameraActivity : Activity(), UltronLiveClient.Listener, TextureView.SurfaceTextureListener {

    override fun context(): Context = this

    companion object {
        const val EXTRA_AUTO = "ultron_camera_auto"
        const val REQ_CAMERA = 92
        const val REQ_MIC = 93
        const val FRAME_INTERVAL_MS = 1000L
        const val FRAME_MAX_SIDE = 640

        /** The camera screen that is currently open (null when closed). Lets a voice command close it. */
        @Volatile private var current: java.lang.ref.WeakReference<CameraActivity>? = null

        /** "Camera band karo": closes the camera screen and returns to Ultron Home. False if it was not open. */
        fun closeFromVoice(): Boolean {
            val a = current?.get() ?: return false
            if (a.isFinishing || a.isDestroyed) return false
            a.runOnUiThread { a.returnHome() }
            return true
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    // ---- Gemini Live session handling (single session, never duplicated) ----
    private var client: UltronLiveClient? = null
    private var ownClient = false                       // fallback only: no Home client existed
    private var prevListener: UltronLiveClient.Listener? = null
    private var forwardTo: UltronLiveClient.Listener? = null // Home keeps receiving its events while Camera is on top
    private var ownsSession = false                     // true only if THIS screen started the Live session
    private var attached = false
    private lateinit var host: FrameLayout
    private lateinit var texture: TextureView
    private lateinit var statusText: TextView
    private lateinit var captionText: TextView
    private lateinit var describeButton: TextView

    private var camThread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSize: Size? = null
    private var useFront = false
    private var opening = false
    private var switching = false
    private var pendingDescribe = false
    private var describeWaitMs = 0L

    // Voice-opened mode ("camera kholo" / "ye dekho Ultron"): look and answer; the camera stays on until "camera band karo" (close_camera).
    private var autoMode = false
    private var injected = false
    private var awaitingAnswer = false
    private var spoke = false
    private val goHome = Runnable { returnHome() }

    internal fun returnHome() {
        if (isFinishing) return
        ui.removeCallbacks(goHome)
        finish()
        try {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (_: Exception) { }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    // ================================================================ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        autoMode = intent?.getBooleanExtra(EXTRA_AUTO, false) == true
        current = java.lang.ref.WeakReference(this)
        buildUi()
    }

    /** Voice said "camera on karo" again while this screen already exists: re-arm it, no manual tap needed. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        current = java.lang.ref.WeakReference(this)
        if (intent?.getBooleanExtra(EXTRA_AUTO, false) == true) {
            autoMode = true
            injected = false
            awaitingAnswer = false
            spoke = false
            startCameraThread()
            if (hasCamera()) {
                if (cameraDevice == null && texture.isAvailable) openCamera()
                attachSession()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        startCameraThread()
        if (hasCamera()) {
            if (texture.isAvailable) openCamera()
            attachSession() // auto-start: camera + Gemini Live vision, no manual button
        } else {
            setStatus("Camera permission chahiye")
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onPause() {
        closeCamera()
        stopCameraThread()
        // Leaving for good (back / Home): hand the session back right away so Home is normal again at once.
        if (isFinishing) detachSession()
        super.onPause()
    }

    override fun onStop() {
        detachSession() // also covers switching to another app / screen off
        super.onStop()
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        ui.removeCallbacksAndMessages(null)
        detachSession()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_CAMERA -> if (granted) {
                startCameraThread()
                if (texture.isAvailable) openCamera()
                attachSession()
            } else {
                setStatus("Camera permission chahiye")
                Toast.makeText(this, "Camera permission ON karo", Toast.LENGTH_LONG).show()
            }
            REQ_MIC -> if (granted) attachSession() else {
                setStatus("Mic permission chahiye (Ultron se baat karne ke liye)")
                Toast.makeText(this, "Mic permission chahiye", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ================================================================ UI

    private fun glass(v: View, radiusDp: Int, fill: Int = 0x66101636, stroke: Int = 0x8836E4FF.toInt()) {
        v.background = GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF020619.toInt())

        host = FrameLayout(this).apply { clipChildren = true }
        texture = TextureView(this).apply { surfaceTextureListener = this@CameraActivity }
        host.addView(texture, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview() }
        root.addView(host, FrameLayout.LayoutParams(-1, -1))

        // top bar: back + title + status
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        val back = FrameLayout(this)
        glass(back, 22)
        back.addView(IconView(this, Icons.BACK, Color.WHITE), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        back.setOnClickListener { finish() }
        top.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(TextView(this).apply {
            text = "Ultron Camera"; textSize = 18f; setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            setShadowLayer(dp(4).toFloat(), 0f, 0f, Color.BLACK)
        })
        statusText = TextView(this).apply {
            text = "Starting camera…"; textSize = 11.5f; setTextColor(0xFFB9C6FF.toInt())
            setShadowLayer(dp(4).toFloat(), 0f, 0f, Color.BLACK)
        }
        titles.addView(statusText)
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // bottom: caption + controls
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(22)) }
        captionText = TextView(this).apply {
            textSize = 13.5f; setTextColor(Color.WHITE); maxLines = 4
            setPadding(dp(14), dp(10), dp(14), dp(10)); visibility = View.GONE
        }
        glass(captionText, 18, 0x99080C26.toInt())
        bottom.addView(captionText, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val flip = FrameLayout(this)
        glass(flip, 28)
        flip.addView(IconView(this, Icons.FLIP, Color.WHITE), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        flip.setOnClickListener { switchCamera() }
        controls.addView(flip, LinearLayout.LayoutParams(dp(56), dp(56)))

        describeButton = pill("Describe what you see")
        describeButton.setOnClickListener { describeNow() }
        controls.addView(describeButton, LinearLayout.LayoutParams(0, dp(56), 1f).apply { leftMargin = dp(12) })
        bottom.addView(controls)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            val t = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val b = insets.systemWindowInsetBottom
            top.setPadding(dp(14), t + dp(8), dp(14), dp(8))
            bottom.setPadding(dp(16), 0, dp(16), b + dp(22))
            insets
        }
        setContentView(root)
        root.post { root.requestApplyInsets() }
    }

    private fun pill(label: String): TextView {
        val t = TextView(this).apply {
            text = label; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            compoundDrawablePadding = dp(8)
        }
        glass(t, 28)
        return t
    }

    private fun setStatus(s: String) { statusText.text = s }

    private fun showCaption(prefix: String, text: String) {
        if (text.isBlank()) return
        captionText.text = "$prefix: $text"
        captionText.visibility = View.VISIBLE
    }

    // ================================================================ Gemini Live vision (single shared session)

    /** Joins the Home Live session if it is running, otherwise starts the one session. Never opens a duplicate. */
    private fun attachSession() {
        if (attached) return
        val shared = UltronLiveClient.shared
        val c = shared ?: UltronLiveClient(this).also { ownClient = true }
        if (c.isRunning) {
            // Home session already live: reuse it, do not reconnect, do not stop it later.
            client = c
            ownsSession = false
            prevListener = c.swapListener(this)
            forwardTo = if (ownClient) null else prevListener
            attached = true
            setStatus("Live vision • connected")
        } else {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (ownClient) { c.destroy(); ownClient = false }
                setStatus("Mic permission chahiye")
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                return
            }
            client = c
            ownsSession = true
            prevListener = c.swapListener(this)
            forwardTo = null // Home is not running a session, so it must not be told about this one
            attached = true
            setStatus("Connecting…")
            c.connectAndStart()
        }
        ui.removeCallbacks(frameLoop)
        ui.postDelayed(frameLoop, FRAME_INTERVAL_MS)
    }

    /** Gives the session back to Home exactly as it was. Stops it only if this screen started it. */
    private fun detachSession() {
        ui.removeCallbacks(frameLoop)
        ui.removeCallbacks(describeLoop)
        pendingDescribe = false
        if (!attached) return
        attached = false
        val c = client
        client = null
        if (c != null) {
            if (ownsSession && c.isRunning) c.stop()
            prevListener?.let { c.swapListener(it) }
            if (ownClient) c.destroy()
        }
        ownClient = false
        ownsSession = false
        forwardTo = null
        prevListener = null
    }

    /** Streams roughly one frame per second while the session is ready. */
    private val frameLoop = object : Runnable {
        override fun run() {
            if (!attached) return
            val c = client
            if (c != null && c.isReady) {
                val frame = grabFrame()
                if (frame != null) {
                    c.sendVideoFrame(frame)
                    if (autoMode && !injected) {
                        injected = true
                        awaitingAnswer = true
                        spoke = false
                        c.sendText("Ultron ka camera ab on hai aur frames aa rahe hain. User ne jo camera ke baare me kaha ya poocha (jaise 'ye dekho', 'ye kya hai') uska jawab ab jo dikh raha hai use dekh kar short me do. Agar kuch specific nahi poocha to short me batao kya dikh raha hai. Camera on hi rahega; user 'camera band karo' bole tab close_camera call karna.")
                    }
                }
            }
            ui.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    private fun describeNow() {
        if (!attached) attachSession()
        if (!attached) return // waiting for a permission
        pendingDescribe = true
        describeWaitMs = 0L
        showCaption("Ultron", "Dekh rahi hoon…")
        ui.removeCallbacks(describeLoop)
        ui.post(describeLoop)
    }

    private val describeLoop = object : Runnable {
        override fun run() {
            if (!pendingDescribe) return
            val c = client
            if (c != null && c.isReady) {
                val jpg = grabFrame()
                if (jpg != null) {
                    c.sendVideoFrame(jpg)
                    c.sendText("Meri camera me abhi jo dikh raha hai use short me describe karo.")
                    pendingDescribe = false
                    return
                }
            }
            describeWaitMs += 400L
            if (describeWaitMs > 15000L) {
                pendingDescribe = false
                showCaption("Ultron", "Connect nahi ho paya. API key / internet check karo.")
                return
            }
            ui.postDelayed(this, 400L)
        }
    }

    /** Current preview as a small JPEG (not mirrored, so Gemini sees the real scene). */
    private fun grabFrame(): ByteArray? {
        if (!texture.isAvailable || texture.width <= 0 || texture.height <= 0) return null
        val scale = FRAME_MAX_SIDE.toFloat() / max(texture.width, texture.height)
        val w = max(2, (texture.width * scale).roundToInt())
        val h = max(2, (texture.height * scale).roundToInt())
        return try {
            val bmp: Bitmap = texture.getBitmap(w, h) ?: return null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
            bmp.recycle()
            out.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }

    override fun onStatus(text: String, connected: Boolean) {
        forwardTo?.onStatus(text, connected)
        runOnUiThread { if (attached) setStatus(if (connected) "Live vision • $text" else text) }
    }

    override fun onUserTranscript(text: String) {
        forwardTo?.onUserTranscript(text)
        runOnUiThread { showCaption("You", text) }
    }

    override fun onUltronTranscript(text: String) {
        forwardTo?.onUltronTranscript(text)
        runOnUiThread { showCaption("Ultron", text) }
    }

    override fun onError(text: String) {
        forwardTo?.onError(text)
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            showCaption("Ultron", text)
            setStatus("Needs attention")
        }
    }

    override fun onStopped() {
        forwardTo?.onStopped()
        runOnUiThread { setStatus("Live vision stopped") }
    }

    // ================================================================ Camera2

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCameraThread() {
        if (camThread != null) return
        camThread = HandlerThread("UltronCamera").also { it.start(); camHandler = Handler(it.looper) }
    }

    private fun stopCameraThread() {
        camThread?.quitSafely()
        camThread = null
        camHandler = null
    }

    private fun switchCamera() {
        if (switching || opening || !hasCamera()) return
        val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val target = try { pickCameraId(mgr, !useFront) } catch (_: Exception) { null }
        if (target == null) {
            Toast.makeText(this, if (useFront) "Back camera nahi mila" else "Front camera nahi mila", Toast.LENGTH_SHORT).show()
            return
        }
        switching = true
        useFront = !useFront
        texture.animate().alpha(0.15f).setDuration(120L).start()
        closeCamera()
        // small gap so the previous camera is fully released before the next one opens (avoids "camera in use")
        ui.postDelayed({
            if (!isFinishing) {
                if (texture.isAvailable) openCamera() else switching = false
            } else switching = false
        }, 180L)
    }

    private fun pickCameraId(mgr: CameraManager, front: Boolean = useFront): String? {
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        for (id in mgr.cameraIdList) {
            if (mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == want) return id
        }
        return null
    }

    private fun choosePreviewSize(mgr: CameraManager, id: String): Size {
        val map = mgr.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: return Size(1280, 960)
        // prefer 4:3 up to 1280 wide, otherwise the closest to 4:3
        val target = 4f / 3f
        return sizes.filter { it.width <= 1280 }.minByOrNull {
            abs(it.width.toFloat() / it.height - target) * 10f + (1280 - it.width) / 1280f
        } ?: sizes.minByOrNull { it.width }!!
    }

    private fun openCamera() {
        if (opening || cameraDevice != null || !hasCamera()) return
        val handler = camHandler ?: return
        val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val id = pickCameraId(mgr)
            if (id == null) {
                setStatus(if (useFront) "Front camera nahi mila" else "Back camera nahi mila")
                texture.alpha = 1f; switching = false
                return
            }
            previewSize = choosePreviewSize(mgr, id)
            runOnUiThread {
                texture.scaleX = if (useFront) -1f else 1f // mirror preview for selfie; sent frames stay un-mirrored
                fitPreview()
            }
            opening = true
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    opening = false
                    cameraDevice = device
                    startPreview(device)
                }

                override fun onDisconnected(device: CameraDevice) {
                    opening = false
                    device.close()
                    cameraDevice = null
                }

                override fun onError(device: CameraDevice, error: Int) {
                    opening = false
                    device.close()
                    cameraDevice = null
                    runOnUiThread { setStatus("Camera open nahi ho paya ($error)"); texture.alpha = 1f; switching = false }
                }
            }, handler)
        } catch (e: SecurityException) {
            opening = false; texture.alpha = 1f; switching = false
        } catch (e: CameraAccessException) {
            opening = false; texture.alpha = 1f; switching = false
            setStatus("Camera access error")
        } catch (e: Exception) {
            opening = false; texture.alpha = 1f; switching = false
            setStatus("Camera error")
        }
    }

    @Suppress("DEPRECATION")
    private fun startPreview(device: CameraDevice) {
        val size = previewSize ?: return
        val st = texture.surfaceTexture ?: return
        st.setDefaultBufferSize(size.width, size.height)
        val surface = Surface(st)
        try {
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (cameraDevice == null) { s.close(); return }
                    session = s
                    try { s.setRepeatingRequest(req.build(), null, camHandler) } catch (_: Exception) { }
                    runOnUiThread {
                        texture.animate().alpha(1f).setDuration(240L).start()
                        switching = false
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    runOnUiThread { setStatus("Preview start nahi hua"); texture.alpha = 1f; switching = false }
                }
            }, camHandler)
        } catch (_: Exception) {
            runOnUiThread { setStatus("Preview start nahi hua") }
        }
    }

    private fun closeCamera() {
        try { session?.close() } catch (_: Exception) { }
        session = null
        try { cameraDevice?.close() } catch (_: Exception) { }
        cameraDevice = null
        opening = false
    }

    /** Scale/crop the TextureView so the (portrait) preview fills the screen without stretching. */
    private fun fitPreview() {
        val size = previewSize ?: return
        val hw = host.width
        val hh = host.height
        if (hw <= 0 || hh <= 0) return
        // portrait phone: sensor buffer is landscape, so the displayed aspect is height/width
        val aspect = size.height.toFloat() / size.width.toFloat()
        var w = hw
        var h = (hw / aspect).roundToInt()
        if (h < hh) { h = hh; w = (hh * aspect).roundToInt() }
        val lp = texture.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w; lp.height = h; lp.gravity = Gravity.CENTER
            texture.layoutParams = lp
        }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (hasCamera()) openCamera()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}
