package com.ultron.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Gemini Live client (raw WebSocket).
 *
 * Fixes in this version:
 * - Gemini Live sends JSON inside BINARY WebSocket frames. The old code only handled
 *   text frames, so `setupComplete` was never seen and the app hung on "Connecting…".
 * - Real server errors (bad key, model not available, quota) are now shown to the user
 *   instead of looping forever silently.
 * - AudioTrack is resumed after an interruption (it used to stay paused => Ultron went mute).
 * - Mic uses VOICE_COMMUNICATION + echo canceller so Ultron does not hear/interrupt herself.
 * - Text sent before the session is ready is queued instead of being dropped.
 */
class UltronLiveClient(initialListener: Listener) {

    /** Current event receiver. Swappable so another screen (Camera) can reuse this ONE session instead of opening a second one. */
    @Volatile private var listener: Listener = initialListener

    /** Installs [l] as the receiver and returns the previous one (restore it when you are done). */
    fun swapListener(l: Listener): Listener {
        val old = listener
        listener = l
        return old
    }

    // ---- speech loudness (for avatar lip-sync) ----
    @Volatile private var outLevel = 0f
    @Volatile private var outLevelAt = 0L
    @Volatile private var inLevel = 0f
    @Volatile private var inLevelAt = 0L

    private fun noteLevel(b: ByteArray, off: Int, len: Int) {
        var sum = 0.0
        var cnt = 0
        var i = off
        val end = off + len - 1
        while (i < end) {
            val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()
            sum += (s * s).toDouble()
            cnt++
            i += 2
        }
        if (cnt > 0) {
            outLevel = (Math.sqrt(sum / cnt) / 32768.0 * 3.2).toFloat().coerceIn(0f, 1f)
            outLevelAt = System.nanoTime()
        }
    }

    /** 0..1 loudness of the user's microphone right now (0 when silent or not recording). Level only, no audio kept. */
    fun micLevel(): Float {
        val ageMs = (System.nanoTime() - inLevelAt) / 1_000_000L
        return if (ageMs > 260L) 0f else inLevel
    }

    /** 0..1 loudness of what Ultron is saying right now (0 when silent). */
    fun speechLevel(): Float {
        val ageMs = (System.nanoTime() - outLevelAt) / 1_000_000L
        return if (ageMs > 260L) 0f else outLevel
    }

    interface Listener {
        fun context(): Context
        fun onStatus(text: String, connected: Boolean)
        fun onUserTranscript(text: String)
        fun onUltronTranscript(text: String)
        fun onError(text: String)
        /** Called when the client stopped by itself (fatal error). */
        fun onStopped() {}
    }

    companion object {
        private const val TAG = "UltronLive"

        /** The Home screen's client. The Camera screen reuses it (one Live session only, never a duplicate). */
        @Volatile var shared: UltronLiveClient? = null
        private const val WS_BASE =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        /** v1alpha is needed for affective dialog (the voice follows the user's emotion). */
        private const val WS_BASE_ALPHA =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent"
        private const val INPUT_RATE = 16_000
        private const val OUTPUT_RATE = 24_000
        private const val INPUT_BYTES_32MS = 512 * 2 // 512 samples * 2 bytes = 32 ms @ 16 kHz
        private const val PLAY_SLICE_BYTES = 4_800   // 100 ms @ 24 kHz mono 16-bit
        private const val MAX_RECONNECT_DELAY_MS = 8_000L
        private const val MAX_RECONNECT_ATTEMPTS = 40 // survive network blips / background instead of switching Ultron off
        private const val MAX_MIC_RETRIES = 15

        // ---- mic capture tuning ----
        private const val IN_TARGET_RMS = 2800f   // software AGC: lift quiet speech up to about this level
        private const val IN_GAIN_MAX = 3.5f      // never boost more than 3.5x: higher gain amplified noise and made words unclear
        private const val IN_NOISE_FLOOR = 120f   // below this it is just room noise: do not amplify it
        private const val FOCUS_PROMPT = "\n\nAUDIO RULES: Listen to and answer ONLY the main user, the person speaking closest to the phone. " +
            "Ignore background noise, TV / music / videos and other people talking in the background or far away; never answer them. " +
            "If the main user's words are unclear or cut off, politely ask them to repeat instead of guessing. " +
            "Always give a spoken reply to the main user's clear request."
        private const val ECHO_GATE_RMS = 700f    // while Ultron talks, mic must be louder than this to count as the user
        private const val USE_NOISE_SUPPRESSOR = false // NS on top of VOICE_COMMUNICATION chops soft words

        // ---- speaker tuning ----
        // Pitch shifting / heavy gain on streamed speech is what made the voice sound robotic and
        // buzzy. The Gemini voice is now played untouched (pitch 1.0) with only a mild, clean boost.
        private const val OUT_PITCH = 1.0f        // 1.0 = natural voice, no time-stretch artefacts
        private const val OUT_GAIN = 1.25f        // gentle boost with soft limiter (no harsh clipping)
        private const val OUT_ENHANCER_MB = 300   // LoudnessEnhancer: +3 dB (millibels)
        /** Server needs a moment to free the previous Live session; reopening sooner gives 1008 "already connected". */
        private const val MIN_REOPEN_GAP_MS = 1_200L

        /** Removes spaces/newlines/quotes that often sneak in when pasting a key. */
        fun sanitizeKey(raw: String): String {
            // The key field may hold several keys (comma / new-line separated); single-key callers use the first one.
            val first = raw.split(Regex("[,;|\\r\\n]+"))
                .map { t -> t.filterNot { it.isWhitespace() || it == '"' || it == '\'' || it == '`' } }
                .firstOrNull { it.isNotBlank() } ?: ""
            return if (first.startsWith("key=", ignoreCase = true)) first.substring(4) else first
        }

        fun extractErrorMessage(body: String): String = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            body.take(200)
        }

        fun friendlyError(detail: String): String {
            val d = detail.lowercase()
            return when {
                "api key" in d || "api_key" in d || "credential" in d || "unauthenticated" in d ||
                    "permission" in d || "suspended" in d || "denied" in d || "http 401" in d || "http 403" in d ->
                    "API key reject ho gayi:\n$detail\n\nAI Studio (aistudio.google.com/apikey) se nayi key banao, " +
                        "☰ > Gemini API Key me save karo aur \"Test Key\" dabao."
                "quota" in d || "exhausted" in d || "http 429" in d ->
                    "Quota / limit khatam ho gaya:\n$detail\n\nThodi der baad try karo ya billing/limits check karo."
                "not found" in d || "not supported" in d || "http 404" in d ->
                    "Ye model is key/project pe available nahi hai:\n$detail\n\n" +
                        "☰ > Gemini API Key > Test Key dabao, wahan available Live models dikhenge."
                else -> detail
            }
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .readTimeout(0, TimeUnit.MILLISECONDS) // websocket: no read timeout
        .pingInterval(20, TimeUnit.SECONDS)    // keep-alive on mobile networks
        .build()
    private val audioExecutor = Executors.newSingleThreadExecutor()
    private val playbackExecutor = Executors.newSingleThreadExecutor()
    private val reconnectExecutor = Executors.newSingleThreadScheduledExecutor()
    private val lock = Any()
    private val toolExecutor = Executors.newSingleThreadExecutor() // phone-control function calls

    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var userWantsRunning = false
    @Volatile private var reconnectScheduled = false
    @Volatile private var lastCloseMs = 0L
    @Volatile private var sessionHandle: String? = null
    @Volatile private var pendingText: String? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var recorder: AudioRecord? = null
    private val appContextForLock: Context? get() = try { listener.context().applicationContext } catch (_: Throwable) { null }
    @Volatile private var aec: AcousticEchoCanceler? = null
    @Volatile private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile private var speaking = false
    // Keep-chatting: after a silence Ultron continues the conversation herself (max 2 nudges until the user speaks again).
    private var nudgeTask: ScheduledFuture<*>? = null
    @Volatile private var nudgeCount = 0
    @Volatile private var toolUsedThisTurn = false
    @Volatile private var loudness: LoudnessEnhancer? = null
    @Volatile private var inGain = 1f

    // Each mic session gets its own token, so a dying old mic loop can never stop a new one.
    private val recordingGen = AtomicInteger(0)
    @Volatile private var micActive = false
    @Volatile private var micRestarts = 0
    private val connectionGeneration = AtomicInteger(0)
    @Volatile private var playbackGeneration = 0L
    private var flushedGeneration = -1L // only touched on playbackExecutor
    @Volatile private var reconnectAttempt = 0
    private var reconnectTask: ScheduledFuture<*>? = null

    // Transcript accumulation (server sends small fragments)
    private val userBuf = StringBuilder()
    private val ultronBuf = StringBuilder()
    @Volatile private var latestUserTranscript: String = ""
    private var turnFinished = true
    @Volatile private var directUnlockHandledForTurn = false
    /** The model asked for unlock_phone itself and got the real result: no extra spoken report needed. */
    @Volatile private var unlockAnsweredByTool = false
    /** Real result of the direct unlock attempt of this turn (so the model never reports a refused/failed unlock as started). */
    @Volatile private var directUnlockOutcome: ActionResult? = null

    /** Emotion-aware voice. Switched off automatically (and remembered) if the server rejects it. */
    @Volatile private var affectiveOn: Boolean = true

    private fun affectiveAllowed(): Boolean {
        val prefs = listener.context().getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        return affectiveOn && !prefs.getBoolean("affective_rejected", false)
    }

    /** Stage 2 fallback: if the server still says 1007, the tuned listening values are sent in their old, known-good form. */
    @Volatile private var tunedVadOn: Boolean = true

    private fun tunedVadAllowed(): Boolean {
        val prefs = listener.context().getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        return tunedVadOn && !prefs.getBoolean("tunedvad_rejected", false)
    }

    private fun apiKey(): String {
        val prefs = listener.context().getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        val saved = prefs.getString("gemini_api_key", "").orEmpty()
        val raw = if (sanitizeKey(saved).isNotBlank()) saved else ApiConfig.GEMINI_API_KEY
        return sanitizeKey(raw)
    }

    /** True while the user wants a session (connected, connecting or waiting to reconnect). */
    val isRunning: Boolean get() = userWantsRunning

    /** True once the Live setup finished and audio/video/text can be sent right away. */
    val isReady: Boolean get() = ready

    fun connectAndStart() {
        // Already connecting/connected/waiting to reconnect: never open a second Live session.
        if (userWantsRunning && (socket != null || reconnectScheduled)) return
        userWantsRunning = true
        reconnectAttempt = 0
        reconnectScheduled = false
        VoiceLock.sessionStarted()
        connectNow()
    }

    private fun connectNow() {
        if (!userWantsRunning) return

        val key = apiKey()
        if (key.isBlank() || key.startsWith("PASTE_")) {
            fatalStop("Gemini API key set nahi hai. ☰ Menu > Gemini API Key me apni key save karo.")
            return
        }

        val generation = connectionGeneration.incrementAndGet()
        ready = false
        stopRecording()
        closeSocketOnly()
        // Previous session was closed a moment ago: wait until the server has released it.
        val wait = MIN_REOPEN_GAP_MS - (android.os.SystemClock.elapsedRealtime() - lastCloseMs)
        if (wait > 0) {
            reconnectTask?.cancel(false)
            reconnectScheduled = true
            try {
                reconnectTask = reconnectExecutor.schedule({
                    reconnectScheduled = false
                    if (userWantsRunning) connectNow()
                }, wait, TimeUnit.MILLISECONDS)
            } catch (_: Exception) { reconnectScheduled = false }
            return
        }
        listener.onStatus(if (reconnectAttempt == 0) "Connecting…" else "Reconnecting…", false)

        // Auth: API key as query parameter (works for AIza… and the new AQ.… auth keys).
        val url = (if (affectiveAllowed()) WS_BASE_ALPHA else WS_BASE) + "?key=" + URLEncoder.encode(key, "UTF-8")
        val request = Request.Builder().url(url).build()

        socket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (generation != connectionGeneration.get()) return
                listener.onStatus("Setting up Ultron…", false)
                sendSetup(webSocket)
            }

            // Text frames
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (generation != connectionGeneration.get()) return
                handleServerMessage(text)
            }

            // Binary frames  <-- Gemini Live sends its JSON like this. This was the main bug.
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (generation != connectionGeneration.get()) return
                handleServerMessage(bytes.utf8())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code ?: 0
                val body = try { response?.body?.string().orEmpty() } catch (_: Exception) { "" }
                val serverMsg = extractErrorMessage(body)
                val detail = if (code != 0) {
                    "HTTP $code" + if (serverMsg.isNotBlank()) ": $serverMsg" else ""
                } else {
                    t.message ?: t.javaClass.simpleName
                }
                // 4xx during handshake = key / permission / model problem: retrying will not help.
                linkDown(generation, detail, fatal = code in 400..499 && code != 408 && code != 429)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                val detail = "Server ne connection band kiya ($code)" +
                    if (reason.isNotBlank()) ": $reason" else ""
                val duplicate = reason.contains("already connected", true) ||
                    reason.contains("existing client", true)
                // 1008 "already connected" is a stale-session race, not a bad key: retry after cleanup.
                val fatal = (code == 1002 || code == 1003 || code == 1007 || code == 1008 ||
                    code == 1009 || code == 1010) && !duplicate
                linkDown(generation, detail, fatal)
                try { webSocket.close(1000, null) } catch (_: Exception) { }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                linkDown(generation, "Connection closed ($code)", fatal = false)
            }
        })
    }

    /** Called when the socket died. Idempotent per connection generation. */
    private fun linkDown(generation: Int, detail: String, fatal: Boolean) {
        synchronized(lock) {
            if (generation != connectionGeneration.get()) return
            connectionGeneration.incrementAndGet() // ignore any further callbacks of this socket
        }
        Log.w(TAG, "link down: $detail (fatal=$fatal)")
        lastCloseMs = android.os.SystemClock.elapsedRealtime()
        val wasReady = ready
        ready = false
        stopRecording()
        invalidatePlayback()
        if (!wasReady) sessionHandle = null // a stale resume handle may be what got rejected
        if (!userWantsRunning) return

        // Optional voice features rejected by the server (1007 invalid argument): switch them off one stage at a
        // time (affective dialog first, then tuned listening values), remember it and reconnect, instead of
        // stopping Ultron. Works whether the close came before or after setup finished.
        var fatal = fatal
        val keyProblem = detail.contains("HTTP 401") || detail.contains("HTTP 403") || detail.contains("API key", true)
        if (!keyProblem && (detail.contains("1007") || detail.contains("invalid argument", true) ||
                detail.contains("HTTP 404") || detail.contains("affective", true))) {
            val prefs = listener.context().getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
            if (affectiveAllowed()) {
                affectiveOn = false
                prefs.edit().putBoolean("affective_rejected", true).apply()
                fatal = false
            } else if (tunedVadAllowed()) {
                tunedVadOn = false
                prefs.edit().putBoolean("tunedvad_rejected", true).apply()
                fatal = false
            }
        }

        if (fatal) {
            fatalStop(friendlyError(detail))
        } else {
            listener.onStatus("Reconnecting…", false)
            scheduleReconnect(detail)
        }
    }

    private fun fatalStop(message: String) {
        stop()
        listener.onError(message)
        listener.onStopped()
    }

    private fun scheduleReconnect(lastDetail: String) {
        if (!userWantsRunning || reconnectScheduled) return
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            fatalStop("Connect nahi ho pa raha. Internet check karo aur dobara try karo.\n($lastDetail)")
            return
        }
        reconnectScheduled = true
        val delay = (500L shl reconnectAttempt.coerceAtMost(4)).coerceAtMost(MAX_RECONNECT_DELAY_MS)
        reconnectAttempt++
        reconnectTask?.cancel(false)
        try {
            reconnectTask = reconnectExecutor.schedule({
                reconnectScheduled = false
                if (userWantsRunning) connectNow()
            }, delay, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            reconnectScheduled = false
        }
    }

    private fun sendSetup(ws: WebSocket) {
        val setup = JSONObject().apply {
            put("setup", JSONObject().apply {
                val prefs = listener.context().getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
                val storedStyle = prefs.getString("ultron_style", ApiConfig.STYLES[0]) ?: ApiConfig.STYLES[0]
                val style = storedStyle.takeIf { it in ApiConfig.STYLES } ?: ApiConfig.STYLES[0]
                val voice = ApiConfig.voiceForStyle(style)
                put("model", "models/${ApiConfig.MODEL}")
                // Phone control: functions Gemini may call (executed by ActionExecutor).
                // Locked (no valid access key): no tools at all, the model can only talk.
                val unlocked = LicenseManager.isUnlocked(listener.context())
                if (unlocked) {
                    put("tools", JSONArray().put(JSONObject().apply {
                        put("functionDeclarations", ActionExecutor.functionDeclarations())
                    }))
                }
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    // Affective dialog: voice picks up the user's tone and answers with matching emotion.
                    if (affectiveAllowed()) put("enableAffectiveDialog", true)
                    // Higher temperature = more varied wording, so replies are not repeated word for word.
                    if (tunedVadAllowed()) put("temperature", 1.1)
                    put("speechConfig", JSONObject().apply {
                        // languageCode is NOT sent: the Live model rejects it (1007). Language is controlled by the prompt.
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().apply {
                                put("voiceName", voice)
                            })
                        })
                    })
                })
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", ApiConfig.systemPrompt(style) + LocalMemory.prompt(listener.context()) + UltronPersonalizationPrompt.baseInstructions(listener.context()) + (if (unlocked) ActionExecutor.TOOL_PROMPT else ActionExecutor.LOCKED_PROMPT) + ApiConfig.languageReminder() + FOCUS_PROMPT + UltronEmotion.prompt(listener.context(), style) + UltronLanguage.prompt(listener.context(), style))
                    }))
                })
                put("inputAudioTranscription", JSONObject())
                put("outputAudioTranscription", JSONObject())
                put("realtimeInputConfig", JSONObject().apply {
                    put("automaticActivityDetection", JSONObject().apply {
                        put("disabled", false)
                        // HIGH start sensitivity + 250 ms prefix padding: the first word is no longer
                        // swallowed (this was the main "voice not captured properly" cause).
                        // Echo is handled by AEC + the mic gate in the capture loop instead.
                        // HIGH end sensitivity + short silence = Ultron starts replying much sooner.
                        put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                        // LOW end sensitivity: Ultron waits until the user has really finished the sentence,
                        // so words are no longer cut in half (this caused wrong / mixed-language replies).
                        put("endOfSpeechSensitivity", if (tunedVadAllowed()) "END_SENSITIVITY_LOW" else "END_SENSITIVITY_HIGH")
                        put("prefixPaddingMs", 300)
                        // Wait through ordinary thinking/breath pauses so Ultron is less likely to cut the user off.
                        put("silenceDurationMs", if (tunedVadAllowed()) 900 else 650)
                    })
                })
                put("sessionResumption", JSONObject().apply {
                    sessionHandle?.let { put("handle", it) }
                })
                put("contextWindowCompression", JSONObject().apply {
                    put("slidingWindow", JSONObject())
                })
            })
        }
        ws.send(setup.toString())
    }

    private fun startRecording() {
        if (!userWantsRunning || !ready || micActive) return
        micActive = true
        val myGen = recordingGen.incrementAndGet()

        try {
            val minBuffer = AudioRecord.getMinBufferSize(
                INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(INPUT_BYTES_32MS)

            // VOICE_COMMUNICATION enables the platform echo canceller so Ultron's own voice
            // coming out of the speaker is not treated as the user interrupting her.
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer * 2
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                throw IllegalStateException("Mic initialize nahi hua (permission check karo ya koi dusra app mic use kar raha hai)")
            }
            attachAudioEffects(rec.audioSessionId)
            rec.startRecording()
            recorder = rec
            Log.d(TAG, "mic started (gen=$myGen)")

            audioExecutor.execute {
                val focus = VoiceFocus(true)   // noise gate + "nearest / strongest voice wins" (no voice print)
                val buffer = ByteArray(INPUT_BYTES_32MS)
                while (recordingGen.get() == myGen && userWantsRunning) {
                    val count = try {
                        rec.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    } catch (_: Exception) { -1 }
                    if (count > 0) {
                        val chunk = if (count == buffer.size) buffer else buffer.copyOf(count)
                        val rms = processMic(chunk, count)
                        inLevel = Math.sqrt(((rms - 100f) / 2800f).coerceIn(0f, 1f).toDouble()).toFloat()
                        inLevelAt = System.nanoTime()
                        // Ultron is talking: only let real (loud) user speech through, send silence otherwise,
                        // so her own voice leaking from the speaker never interrupts her.
                        val ultronTalking = speaking || speechLevel() > 0f
                        // Voice lock hears the clean mic (before the noise gate / echo gate chop it into silence). Not while Ultron
                        // talks: her own voice from the speaker must never be judged as a "stranger".
                        val lockCopy = if (ultronTalking) null else chunk.copyOf(count)
                        if (ultronTalking) {
                            if (rms < ECHO_GATE_RMS) java.util.Arrays.fill(chunk, 0, count, 0.toByte())
                        } else if (!focus.pass(rms.toDouble(), 32)) {
                            // room noise / TV / people talking far away: Gemini gets silence instead, so it answers only the main user
                            java.util.Arrays.fill(chunk, 0, count, 0.toByte())
                        }
                        sendAudio(chunk)
                        try { if (lockCopy != null) appContextForLock?.let { VoiceLock.feed(it, lockCopy, count) } } catch (_: Throwable) { }   // voice lock: judge whose voice this is
                    } else if (count < 0) {
                        // Only react if this loop still owns the mic (not if it was stopped on purpose).
                        if (recordingGen.get() == myGen) onMicFailure("read error $count")
                        break
                    }
                }
            }
        } catch (e: Exception) {
            micActive = false
            // Mic can be briefly unavailable (background start, another app holding it): retry, don't switch Ultron off.
            if (micRestarts >= MAX_MIC_RETRIES) {
                fatalStop("Microphone start failed: ${e.message}")
            } else {
                micRestarts++
                try {
                    reconnectExecutor.schedule({ if (userWantsRunning && ready) startRecording() }, 1000, TimeUnit.MILLISECONDS)
                } catch (_: Exception) { }
            }
        }
    }

    /** Mic died while the session is still alive: restart it a few times before giving up. */
    private fun onMicFailure(detail: String) {
        Log.w(TAG, "mic failure: $detail")
        stopRecording()
        if (!userWantsRunning || !ready) return
        if (micRestarts >= MAX_MIC_RETRIES) {
            fatalStop("Microphone band ho gaya ($detail). Mic button dabakar dobara start karo.")
            return
        }
        micRestarts++
        listener.onStatus("Mic restart…", true)
        try {
            reconnectExecutor.schedule({ if (userWantsRunning && ready) startRecording() }, 1000, TimeUnit.MILLISECONDS)
        } catch (_: Exception) { }
    }

    /**
     * Software AGC for the microphone: quiet speech is lifted (up to IN_GAIN_MAX), loud speech is left alone.
     * Gain drops fast and rises slowly so there is no pumping. Works in place; returns the RMS BEFORE gain.
     */
    private fun processMic(b: ByteArray, len: Int): Float {
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < len) {
            val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()
            sum += s.toDouble() * s
            n++
            i += 2
        }
        if (n == 0) return 0f
        val rms = Math.sqrt(sum / n).toFloat()
        val want = if (rms < IN_NOISE_FLOOR) 1f else (IN_TARGET_RMS / rms).coerceIn(1f, IN_GAIN_MAX)
        inGain = if (want < inGain) want else inGain + (want - inGain) * 0.15f
        val g = inGain
        if (g > 1.02f) {
            i = 0
            while (i + 1 < len) {
                val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()
                val v = (s * g).toInt().coerceIn(-32768, 32767)
                b[i] = (v and 0xFF).toByte()
                b[i + 1] = ((v shr 8) and 0xFF).toByte()
                i += 2
            }
        }
        return rms
    }

    private fun attachAudioEffects(sessionId: Int) {
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.also { it.enabled = true }
            }
        } catch (_: Exception) { }
        try {
            if (USE_NOISE_SUPPRESSOR && NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.also { it.enabled = true }
            }
        } catch (_: Exception) { }
    }

    private fun sendAudio(data: ByteArray) {
        val ws = socket ?: return
        if (!ready || !micActive) return
        val b64 = Base64.encodeToString(data, Base64.NO_WRAP)
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("audio", JSONObject().apply {
                    put("data", b64)
                    put("mimeType", "audio/pcm;rate=16000")
                })
            })
        }
        ws.send(msg.toString())
    }

    private fun handleServerMessage(raw: String) {
        try {
            val root = JSONObject(raw)

            root.optJSONObject("sessionResumptionUpdate")?.let { update ->
                if (update.optBoolean("resumable", false)) {
                    sessionHandle = update.optString("newHandle").takeIf { it.isNotBlank() }
                }
            }

            if (root.has("goAway") && userWantsRunning) {
                scheduleReconnect("Server ne reconnect maanga")
            }

            if (root.has("setupComplete")) {
                ready = true
                reconnectAttempt = 0
                micRestarts = 0
                Log.d(TAG, "setupComplete")
                UltronKeepAliveService.start(listener.context())
                listener.onStatus("Listening…", true)
                startRecording()
                pendingText?.let { pendingText = null; sendText(it) }
                return
            }

            root.optJSONObject("toolCall")?.let { handleToolCall(it) }

            val server = root.optJSONObject("serverContent") ?: return

            val input = server.optJSONObject("inputTranscription")?.optString("text")
            if (!input.isNullOrBlank()) {
                if (turnFinished) { userBuf.clear(); ultronBuf.clear(); turnFinished = false; directUnlockHandledForTurn = false; unlockAnsweredByTool = false }
                userBuf.append(input)
                cancelNudge(); nudgeCount = 0
                val recognizedUserText = userBuf.toString().trim()
                latestUserTranscript = recognizedUserText
                listener.onUserTranscript(recognizedUserText)
                // Do not rely on Gemini choosing a function call for this safety-critical
                // local command. Route a clear spoken unlock command directly to the executor.
                if (!directUnlockHandledForTurn && isDirectUnlockCommand(recognizedUserText)) {
                    directUnlockHandledForTurn = true
                    directUnlockOutcome = null
                    invalidatePlayback()
                    try {
                        toolExecutor.execute {
                            listener.onStatus("Doing: saved pattern unlock…", true)
                            val result = ActionExecutor(listener.context()).execute("unlock_phone", JSONObject())
                            directUnlockOutcome = result
                            Log.d(TAG, "direct unlock -> ${result.ok}: ${result.message}")
                            listener.onStatus(result.message, true)
                            // Make sure the user hears the REAL (Android-verified) result, even if the model did not call the tool.
                            val spoken = if (result.ok) "Haan, phone unlock ho gaya."
                                else "Unlock nahi ho paya, aap manually unlock kar lijiye."
                            Thread {
                                try { Thread.sleep(2500) } catch (_: InterruptedException) { }
                                if (!unlockAnsweredByTool) sendText("PHONE EVENT (automatic): the unlock attempt has finished and Android verified the result. " +
                                    "Say exactly this one short sentence to the user, nothing else: \"$spoken\"")
                            }.start()
                        }
                    } catch (_: Exception) { }
                }
            }

            val output = server.optJSONObject("outputTranscription")?.optString("text")
            if (!output.isNullOrBlank()) {
                if (turnFinished) { userBuf.clear(); ultronBuf.clear(); turnFinished = false }
                ultronBuf.append(output)
                listener.onUltronTranscript(ultronBuf.toString().trim())
            }

            // Invalidate queued audio immediately when the user barges in.
            if (server.optBoolean("interrupted", false)) {
                Log.d(TAG, "interrupted by server")
                invalidatePlayback()
            }

            val parts = server.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inline = part.optJSONObject("inlineData") ?: continue
                    val mime = inline.optString("mimeType")
                    val audio = inline.optString("data")
                    if (audio.isNotBlank() && mime.contains("audio/pcm")) {
                        if (!speaking) {
                            speaking = true
                            cancelNudge()
                            listener.onStatus("Speaking…", true)
                        }
                        playPcm(Base64.decode(audio, Base64.DEFAULT))
                    }
                }
            }

            if (server.optBoolean("turnComplete", false)) {
                speaking = false
                turnFinished = true
                listener.onStatus("Listening…", true)
                scheduleNudge()
            }
        } catch (e: Exception) {
            listener.onStatus("Response parse error: ${e.message}", true)
        }
    }

    /**
     * Gemini asked us to run phone-control functions. Runs them one by one on a worker thread
     * (some need to wait for another app's screen) and answers with a single toolResponse.
     */
    private fun isDirectUnlockCommand(text: String): Boolean {
        val normalized = text.lowercase(java.util.Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (normalized.isBlank()) return false
        val mentionsUltron = normalized.contains("ultron")
        val unlockVerb = listOf("unlock", "un lock", "unlock kar", "unlock karo", "unlock kar do", "kholo", "khol do", "अनलॉक", "खोलो", "खोल दो")
            .any { normalized.contains(it) }
        val phoneMention = listOf("phone", "mobile", "screen", "फोन", "मोबाइल", "स्क्रीन")
            .any { normalized.contains(it) }
        return unlockVerb && (mentionsUltron || phoneMention || normalized.contains("unlock karo") || normalized.contains("unlock kar do"))
    }

    private fun isPostOrReelIntent(raw: String): Boolean {
        val t = raw.lowercase(java.util.Locale.ROOT)
        val asksPost = listOf("post", "feed post", "पोस्ट", "feed mein", "feed par", "photo upload", "video upload", "upload photo", "upload video").any { t.contains(it) }
        val asksReel = listOf("reel", "रील", "reels", "short video").any { t.contains(it) }
        val explicitlyRejectsStory = listOf("not story", "no story", "story mat", "story nahi", "story nahin", "स्टोरी मत", "स्टोरी नहीं", "story ke bajay", "instead of story").any { t.contains(it) }
        val asksStory = listOf("story", "stories", "स्टोरी", "कहानी").any { t.contains(it) } && !explicitlyRejectsStory
        return (asksPost || asksReel) && !asksStory
    }

    private fun handleToolCall(toolCall: JSONObject) {
        val calls = toolCall.optJSONArray("functionCalls") ?: return
        val generation = connectionGeneration.get()
        val requests = ArrayList<Triple<String, String, JSONObject>>()
        for (i in 0 until calls.length()) {
            val fc = calls.optJSONObject(i) ?: continue
            val callName = fc.optString("name")
            if (callName == "unlock_phone" && directUnlockHandledForTurn) {
                requests += Triple(fc.optString("id"), "unlock_already_attempted", JSONObject())
            } else {
                requests += Triple(fc.optString("id"), callName, fc.optJSONObject("args") ?: JSONObject())
            }
        }
        if (requests.isEmpty()) return
        toolUsedThisTurn = true
        cancelNudge()
        try {
            toolExecutor.execute {
                val responses = JSONArray()
                for ((callId, callName, callArgs) in requests) {
                    listener.onStatus("Doing: ${callName.replace('_', ' ')}…", true)
                    val result = try {
                        if (callName == "unlock_already_attempted") {
                            unlockAnsweredByTool = true
                            directUnlockOutcome ?: ActionResult(true, "Saved-pattern unlock attempt was already started for this voice command.")
                        } else if ((callName == "instagram_story" || callName == "facebook_story") && isPostOrReelIntent(latestUserTranscript)) {
                            ActionResult(false, "ROUTING_GUARD: User asked for a feed post or Reel, not a Story. Do NOT call any story tool again. Use describe_screen, then tap only a clearly labelled Create/New post or Reel option; verify the composer says Post or Reel before proceeding. If no correct option is visible, stop and explain instead of opening Story.")
                        } else {
                            ActionExecutor(listener.context()).execute(callName, callArgs)
                        }
                    } catch (e: Exception) {
                        ActionResult(false, "Action failed: ${e.message}")
                    }
                    Log.d(TAG, "tool $callName -> ${result.ok}: ${result.message}")
                    if (!result.ok) listener.onStatus("${callName.replace('_', ' ')} nahi hua: ${result.message.take(90)}", true)
                    responses.put(JSONObject().apply {
                        put("id", callId)
                        put("name", callName)
                        put("response", JSONObject().apply {
                            put(if (result.ok) "result" else "error", result.message)
                        })
                    })
                }
                // Drop the answer if the session was restarted/stopped meanwhile.
                if (generation == connectionGeneration.get() && ready) {
                    val msg = JSONObject().apply {
                        put("toolResponse", JSONObject().apply { put("functionResponses", responses) })
                    }
                    socket?.send(msg.toString())
                }
            }
        } catch (_: Exception) { /* executor already shut down */ }
    }

    private fun ensureTrack(): AudioTrack {
        track?.let { return it }
        val min = AudioTrack.getMinBufferSize(
            OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val size = maxOf(min, OUTPUT_RATE) // about 0.5 s of buffer; avoids choppy audio
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUTPUT_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(size)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) // faster first sound
            .build()
        t.setVolume(1f)
        // Gentle pitch lift (speed stays 1.0). Silently ignored on devices that do not support it.
        try {
            t.playbackParams = android.media.PlaybackParams().setSpeed(1f).setPitch(OUT_PITCH)
        } catch (_: Exception) { }
        // Extra loudness on top of the software gain.
        try {
            loudness = LoudnessEnhancer(t.audioSessionId).also {
                it.setTargetGain(OUT_ENHANCER_MB)
                it.enabled = true
            }
        } catch (_: Exception) { }
        track = t
        return t
    }

    /** Louder voice without ugly distortion: gain followed by a tanh soft limiter. */
    private fun amplify(pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size)
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val x = s * OUT_GAIN / 32768f
            val v = (Math.tanh(x.toDouble()) * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i] = (v and 0xFF).toByte()
            out[i + 1] = ((v shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun playPcm(pcm: ByteArray) {
        val generationAtQueue = playbackGeneration
        try {
            playbackExecutor.execute {
                if (!userWantsRunning || generationAtQueue != playbackGeneration) return@execute
                try {
                    val t = ensureTrack()
                    val loud = amplify(pcm) // lip-sync level below still uses the original pcm
                    // First chunk after an interruption: drop leftovers, then resume playback.
                    if (flushedGeneration != generationAtQueue) {
                        t.pause()
                        t.flush()
                        flushedGeneration = generationAtQueue
                    }
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play() // <-- was missing: Ultron stayed mute
                    var off = 0
                    while (off < pcm.size && generationAtQueue == playbackGeneration && userWantsRunning) {
                        val len = minOf(PLAY_SLICE_BYTES, pcm.size - off)
                        // NON_BLOCKING: the playback thread can never get stuck in a blocked write,
                        // so an interruption (pause + flush) can never freeze Ultron's voice.
                        val n = t.write(loud, off, len, AudioTrack.WRITE_NON_BLOCKING)
                        if (n < 0) throw IllegalStateException("AudioTrack write error $n")
                        if (n == 0) Thread.sleep(8) else { noteLevel(pcm, off, n); off += n }
                    }
                } catch (e: Exception) {
                    if (generationAtQueue == playbackGeneration) {
                        listener.onStatus("Audio playback error: ${e.message}", true)
                    }
                }
            }
        } catch (_: Exception) { /* executor already shut down */ }
    }

    private fun invalidatePlayback() {
        playbackGeneration++
        speaking = false
        try {
            track?.pause()
            track?.flush()
        } catch (_: Exception) { }
    }

    private fun stopRecording() {
        micActive = false
        recordingGen.incrementAndGet() // any running mic loop notices and exits
        val rec = recorder
        recorder = null
        try { aec?.release() } catch (_: Exception) { }
        try { noiseSuppressor?.release() } catch (_: Exception) { }
        aec = null
        noiseSuppressor = null
        try { rec?.stop() } catch (_: Exception) { }
        try { rec?.release() } catch (_: Exception) { }
    }

    private fun closeSocketOnly() {
        val old = socket
        socket = null
        if (old != null) {
            lastCloseMs = android.os.SystemClock.elapsedRealtime()
            try { old.close(1000, "Reconnect") } catch (_: Exception) { }
        }
    }

    /**
     * Sends text to Ultron. If the session is not ready yet the text is queued and sent
     * automatically as soon as the connection is ready. Returns true only if sent right now.
     */
    private fun cancelNudge() {
        nudgeTask?.cancel(false)
        nudgeTask = null
    }

    /** After Ultron finishes a normal answer and the user stays quiet, she carries the conversation on (Settings > Keep chatting). */
    private fun scheduleNudge() {
        cancelNudge()
        val usedTool = toolUsedThisTurn
        toolUsedThisTurn = false
        try {
            if (usedTool || nudgeCount >= 2 || !userWantsRunning || UltronInPlaceSession.running) return
            if (!UltronEmotion.chatty(listener.context())) return
            val delayMs = if (nudgeCount == 0) 9000L else 22000L
            nudgeTask = reconnectExecutor.schedule({
                if (ready && !speaking && userWantsRunning && !UltronInPlaceSession.running) {
                    nudgeCount++
                    sendText(UltronEmotion.nudgeText(nudgeCount))
                }
            }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) { }
    }

    fun sendText(text: String): Boolean {
        if (text.isBlank()) return false
        // text typed by the user (or the already voice-verified wake command) is the owner; automatic events are not
        if (!text.startsWith("PHONE EVENT")) VoiceLock.markTyped()
        val ws = socket
        if (ws == null || !ready) {
            pendingText = text
            return false
        }
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply { put("text", text) })
        }
        return ws.send(msg.toString())
    }

    /** Sends one camera frame (JPEG bytes) for Gemini's visual understanding. Returns false if the session is not ready. */
    fun sendVideoFrame(jpeg: ByteArray): Boolean {
        val ws = socket
        if (ws == null || !ready) return false
        val msg = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("video", JSONObject().apply {
                    put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                    put("mimeType", "image/jpeg")
                })
            })
        }
        return ws.send(msg.toString())
    }

    fun stop() {
        userWantsRunning = false
        connectionGeneration.incrementAndGet() // ignore callbacks from the socket we are closing
        reconnectScheduled = false
        reconnectTask?.cancel(false)
        reconnectTask = null
        cancelNudge()
        ready = false
        sessionHandle = null
        pendingText = null
        turnFinished = true
        stopRecording()
        invalidatePlayback()
        val old = track
        track = null
        val oldLoud = loudness
        loudness = null
        try {
            playbackExecutor.execute {
                try { oldLoud?.release() } catch (_: Exception) { }
                try { old?.stop() } catch (_: Exception) { }
                try { old?.release() } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
        closeSocketOnly()
        UltronKeepAliveService.stop(listener.context())
        listener.onStatus("Ready", false)
    }

    fun destroy() {
        stop()
        audioExecutor.shutdownNow()
        playbackExecutor.shutdown() // let the queued release() run
        reconnectExecutor.shutdownNow()
        toolExecutor.shutdownNow()
        httpClient.dispatcher.executorService.shutdown()
    }
}
