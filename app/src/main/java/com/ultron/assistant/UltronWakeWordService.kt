package com.ultron.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import java.io.File
import java.util.zip.ZipInputStream
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * "Hey Ultron" hands-free wake word (like Google Voice Access / "Hey Google").
 *
 * - Runs as a microphone foreground service (persistent notification) while the wake word toggle is ON.
 * - Listens continuously with Android's SpeechRecognizer (restarts itself after every result/silence).
 * - When it hears "ultron", "hey ultron", "ok ultron", "meera", "अल्ट्रॉन" ... it opens Ultron and starts the voice session.
 *   Anything said after the wake word ("Ultron YouTube kholo") is passed on as the first command.
 * - While a Ultron session is ON the mic belongs to Ultron (UltronLiveClient), so this service pauses itself
 *   and resumes automatically when the session is turned OFF.
 *
 * The wake word engine is isolated in this one class: it can be swapped for Vosk / Porcupine later
 * without touching the rest of the app.
 */
class UltronWakeWordService : Service() {

    companion object {
        const val PREF_ENABLED = "wake_word_enabled"
        const val EXTRA_WAKE = "ultron_wake"
        const val EXTRA_COMMAND = "ultron_wake_command"
        private const val CHANNEL_ID = "ultron_wake"
        private const val NOTIFICATION_ID = 4712
        private const val OLD_CUSTOM_PREF = "wake_custom_word"

        /** The wake word is fixed: "Hey Ultron". (Custom wake names were removed.) */
        fun wakeWord(@Suppress("UNUSED_PARAMETER") context: Context): String = WakeMatcher.DEFAULT_NAME

        @Volatile var modelPct = -1
        @Volatile var modelBusy = false
        @Volatile var modelError = ""
        /** Held while the owner records the voice samples: the wake mic must be closed. */
        @Volatile var enrolling = false

        /** One line for Settings: is the offline wake model on the phone? */
        fun modelLine(context: Context): String = when {
            modelReady(context) -> "\u2713 Install ho gaya (offline, ~36 MB) - ab internet ki zarurat nahi"
            modelBusy -> "Download ho raha hai... " + (if (modelPct in 0..100) "$modelPct%" else "shuru") + " (internet chalu rakho)"
            modelError.isNotBlank() -> "\u26A0 $modelError \u2022 tap = dobara download"
            else -> "\u26A0 Install nahi hua \u2022 tap = abhi download karo (~36 MB)"
        }

        /** Starts / retries the model download (also starts the listener service if it is not running). */
        fun downloadModel(context: Context) {
            val s = instance
            if (s == null) { start(context); return }
            s.handler.post { s.voskBroken = false; s.scheduleListen(0) }
        }

        /** Voice-lock enrolment: closes the wake mic (hold = true) or listens again (false). */
        fun holdMic(hold: Boolean) {
            enrolling = hold
            val s = instance ?: return
            s.handler.post { if (hold) s.pauseListening() else if (!s.destroyed && !s.sessionOn()) s.scheduleListen(0) }
        }

        /** True when the offline wake model (downloaded once, lost on uninstall / reinstall / clear data) is on the phone. */
        fun modelReady(context: Context): Boolean = File(File(context.applicationContext.filesDir, "vosk-model"), ".ok").exists()

        /** One line that says what is missing so "Hey Ultron" works (shown in Settings > Hey Ultron). null = everything fine. */
        fun problem(context: Context): String? {
            val c = context.applicationContext
            if (!isEnabled(c)) return "OFF hai - tap karke ON karo"
            if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                return "Microphone permission nahi hai (Settings > Apps > Ultron > Permissions > Microphone)"
            if (!running) return "Service chal nahi rahi - Ultron app khol kar ON/OFF karo"
            if (!modelReady(c)) return "Offline model abhi download nahi hua (~36 MB, internet chalu rakho, 1-2 min)"
            if (!Settings.canDrawOverlays(c)) return "'Display over other apps' OFF hai - lock screen / background me Ultron nahi khulegi"
            if (VoiceLock.enabled(c) && !VoiceLock.enrolled(c))
                return "Meri awaaz save nahi hai - isliye abhi KOI BHI 'Hey Ultron' bole to on hogi. Neeche 'Meri awaaz record karo' dabao"
            return null
        }

        /** Drops a custom name saved by an older version, so everyone is back on "Hey Ultron". */
        private fun clearOldCustomName(context: Context) {
            try {
                val p = context.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
                if (p.contains(OLD_CUSTOM_PREF)) p.edit().remove(OLD_CUSTOM_PREF).apply()
            } catch (_: Exception) { }
        }

        // Offline wake-word model (downloaded once, ~36 MB) so the mic can stay open continuously (no restarts, no beeps).
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
        private fun grammar(): String {
            val a = org.json.JSONArray()
            for (x in listOf("ultron", "hey ultron", "hi ultron", "ok ultron", "okay ultron", "hello ultron", "hey ultra", "hi ultra", "ok ultra", "hey ultra on", "ok ultra on", "अल्ट्रॉन")) a.put(x)
            // Decoys: with only wake phrases in the grammar the small model forces ANY speech into "ultron". Sound-alike and
            // everyday words give the decoder a better place to put other speech.
            for (x in DECOYS) a.put(x)
            a.put("[unk]")
            return a.toString()
        }
        // Only a few real sound-alikes as decoys. A long decoy list made the small model pick them instead of "ultron" for many accents,
        // which is why "Hey Ultron" stopped waking in v6.22.
        private val DECOYS = listOf("mera", "mere", "meri", "mirror", "miracle", "mare", "more", "maya", "mia", "kya", "hai", "the", "hello", "yes", "no")

        @Volatile var running = false
            private set

        /** Short human-readable state of the wake listener, shown in Settings > Hey Ultron (helps find why it did not react). */
        @Volatile var status: String = "\u2014"

        @Volatile private var instance: UltronWakeWordService? = null

        /** Settings changed: re-open the listener with the new settings (no service stop/start race). */
        fun reload() {
            val s = instance ?: return
            s.handler.post { if (!s.destroyed && !s.sessionOn()) { s.pauseListening(); s.scheduleListen(0) } }
        }

        fun isEnabled(context: Context) =
            context.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, false)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, on).apply()
            if (on) start(context) else stop(context)
        }

        /** Call only while the app is visible (Android 12+ forbids starting a mic foreground service from the background). */
        fun start(context: Context) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try {
                val app = context.applicationContext
                app.startForegroundService(Intent(app, UltronWakeWordService::class.java))
            } catch (_: Exception) { }
        }

        fun stop(context: Context) {
            try {
                val app = context.applicationContext
                app.stopService(Intent(app, UltronWakeWordService::class.java))
            } catch (_: Exception) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var fired = false
    private var lastPartial = ""
    private var errorStreak = 0
    private var mutedStreams = false
    private var destroyed = false

    // ---- screen-off / lock-screen reliability ----
    // With the screen off the CPU sleeps and the mic thread stalls unless a partial wake lock is held (this was why
    // "Hey Ultron" did not react on the lock screen). The lock is timed and renewed by the watchdog.
    private var cpuLock: PowerManager.WakeLock? = null
    private var staleSessionStrikes = 0
    private var deadListenerStrikes = 0
    private var deadResets = 0

    private fun acquireCpuLock() {
        try {
            val l = cpuLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ultron:HeyUltronListen").also { it.setReferenceCounted(false); cpuLock = it }
            l.acquire(30 * 60_000L)
        } catch (_: Exception) { }
    }

    private fun releaseCpuLock() {
        try { cpuLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        cpuLock = null
    }

    /**
     * Every 1.5 s: renew the CPU lock, free a "session active" flag that got stuck (it silently killed listening) and revive a
     * dead listener within ~3 s (it used to take 40 s: the "works only after a while" problem).
     */
    private var staleSince = 0L
    private var deadSince = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            if (destroyed) return
            try {
                val now = System.currentTimeMillis()
                acquireCpuLock()
                if (sessionOn()) {
                    deadSince = 0L
                    if (!sessionReallyAlive()) {
                        if (staleSince == 0L) staleSince = now
                        else if (now - staleSince > 12_000L) {
                            staleSince = 0L
                            fired = false
                            getSharedPreferences("ultron_session", MODE_PRIVATE).edit().putBoolean("active", false).apply()
                            scheduleListen(100)
                        }
                    } else staleSince = 0L
                } else {
                    staleSince = 0L
                    if (voskRun && lastBeatAt != 0L && now - lastBeatAt > 10_000L) {
                        // mic loop is alive on paper but reads nothing: restart the whole listener
                        lastBeatAt = 0L; voskBroken = false; voskFailures = 0
                        stopVosk(); fired = false; scheduleListen(100)
                    } else if (!voskRun && !listening && !downloading && !restartQueued) {
                        // dead listener (also when "fired" got stuck after a wake that never became a session)
                        if (deadSince == 0L) deadSince = now
                        else if (now - deadSince > 2_500L) {
                            deadSince = 0L; fired = false; voskBroken = false
                            if (++deadResets >= 4) { // still dead after several plain restarts: rebuild the native models too
                                deadResets = 0
                                VoskShared.reset()
                            }
                            scheduleListen(50)
                        }
                    } else { deadSince = 0L; if (voskRun) deadResets = 0 }
                }
            } catch (_: Exception) { }
            handler.postDelayed(this, 1_500L)
        }
    }

    // ---- continuous offline engine (Vosk) ----
    @Volatile private var voskRun = false
    @Volatile private var lastBeatAt = 0L        // last time the mic loop read audio (stuck / dead-listener detection)
    private fun sessionReallyAlive() = UltronInPlaceSession.running || (UltronLiveClient.shared?.isRunning == true)
    @Volatile private var voskGen = 0            // every mic thread owns one generation: an old thread can never act for a new one
    private var voskFailures = 0
    private var voskThread: Thread? = null
    private var voskBroken = false
    @Volatile private var downloading = false

    private fun modelRoot() = File(filesDir, "vosk-model")
    private fun voskReady() = !voskBroken && File(modelRoot(), ".ok").exists()

    private fun sessionOn() = getSharedPreferences("ultron_session", MODE_PRIVATE).getBoolean("active", false)

    // Ultron session ON -> release the mic; Ultron session OFF -> listen for the wake word again.
    private val sessionListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "active") handler.post {
            if (sessionOn()) { status = "Ultron session chal raha hai"; pauseListening() }
            else { voskFailures = 0; voskBroken = false; fired = false; deadListenerStrikes = 0; scheduleListen(0) }
        }
    }

    private val partialFire = Runnable { /* Wait for final result so the complete utterance can be speaker-checked. */ }
    @Volatile private var restartQueued = false
    private val restart = Runnable { restartQueued = false; startListening() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        clearOldCustomName(this)
        instance = this
        getSharedPreferences("ultron_session", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(sessionListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Hey Ultron wake word", NotificationManager.IMPORTANCE_LOW)
            )
            val open = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Ultron ready")
                .setContentText("\"${wakeWord(this)}\" bolo — Ultron on ho jayegi")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(open)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            // Android refused to start the mic service from the background (e.g. after the system restarted it): tell the owner.
            notifyStopped()
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (!isEnabled(this) || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        acquireCpuLock()
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, 1_500L)
        if (sessionOn()) pauseListening() else scheduleListen(200)
        return START_STICKY
    }

    /** Normal notification (not a mic service): tapping it opens Ultron, which switches "Hey Ultron" on again. */
    private fun notifyStopped() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel("ultron_wake_alert", "Hey Ultron alert", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(this, "ultron_wake_alert")
                .setContentTitle("Hey Ultron ruk gaya")
                .setContentText("Tap karo - Ultron dobara sunna shuru kar degi")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            manager.notify(4714, n)
        } catch (_: Exception) { }
    }

    override fun onDestroy() {
        destroyed = true
        running = false
        if (instance === this) instance = null
        releaseCpuLock()
        UltronInPlaceSession.stopIfRunning() // Hey Ultron switched OFF: the floating session ends with it
        handler.removeCallbacksAndMessages(null)
        try { getSharedPreferences("ultron_session", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(sessionListener) } catch (_: Exception) { }
        stopVosk()
        cachedBusy = false; dropCachedRec()
        VoskShared.reset()
        releaseRecognizer()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ recognizer loop

    private fun scheduleListen(delayMs: Long) {
        if (destroyed) return
        handler.removeCallbacks(restart)
        restartQueued = true
        handler.postDelayed(restart, delayMs)
    }

    private fun pauseListening() {
        stopVosk()
        handler.removeCallbacks(restart)
        restartQueued = false
        handler.removeCallbacks(partialFire)
        releaseRecognizer()
    }

    private fun startListening() {
        if (destroyed || sessionOn() || listening || voskRun || enrolling) return
        if (voskReady()) { startVosk(); return }
        ensureModel() // not downloaded yet: use the system recogniser meanwhile
        if (VoiceLock.active(this)) {
            // The system recogniser cannot check whose voice it is, so with the voice lock ON it must not wake Ultron at all.
            status = "Voice lock ON - offline model ready hone tak Hey Ultron band (model download chal raha hai, internet rakho)"
            scheduleListen(3000)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            // No speech service right now (no Google app / Speech Services): do NOT kill the service - the offline model may arrive soon.
            status = "Speech service nahi mili aur offline model abhi download ho raha hai - internet chalu rakho"
            scheduleListen(15000)
            return
        }
        try {
            val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(listener)
                recognizer = it
            }
            fired = false
            lastPartial = ""
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            muteBeeps(true)
            listening = true
            r.startListening(intent)
        } catch (_: Exception) {
            listening = false
            releaseRecognizer()
            scheduleListen(2500)
        }
    }

    // ------------------------------------------------------------------ Vosk: ONE continuous mic stream

    @Volatile private var silentSince = 0L

    // The wake recogniser takes a noticeable time to build. It is built ONCE and only reset() on every restart, so after a session
    // is switched OFF the wake name is listened for again almost at once.
    private var cachedRec: Recognizer? = null
    private var cachedKey = 0
    private var cachedModel: Model? = null
    @Volatile private var cachedBusy = false
    private fun dropCachedRec() {
        val c = cachedRec; cachedRec = null; cachedModel = null; cachedKey = 0
        if (c != null && !cachedBusy) { try { c.close() } catch (_: Throwable) { } }
    }

    private fun startVosk() {
        silentSince = 0L
        lastBeatAt = System.currentTimeMillis()
        val gen = ++voskGen
        voskRun = true
        fired = false
        val t = Thread {
            var rec: AudioRecord? = null
            var ns: android.media.audiofx.NoiseSuppressor? = null
            var r: Recognizer? = null
            val agc = AudioAgc()
            fun alive() = voskRun && voskGen == gen
            try {
                val model = VoskShared.model(this@UltronWakeWordService)
                // "Hey Ultron": small grammar recogniser (fast, accurate). With the voice lock ON it also computes the speaker print.
                val spkModel = if (VoiceLock.active(this@UltronWakeWordService) && VoskShared.speakerReady(this@UltronWakeWordService))
                    try { VoskShared.speaker(this@UltronWakeWordService) } catch (_: Throwable) { null } else null
                val lockOn = spkModel != null
                // Voice lock is ON and a voice is saved, but the voice model is not usable (not downloaded yet): the wake word must NOT work
                // for everybody meanwhile. Fetch the model, then reload (see below) - until then wake stays closed.
                val lockPending = !lockOn && VoiceLock.active(this@UltronWakeWordService)
                var lastDlTry = 0L
                fun fetchSpeaker() {
                    if (VoskShared.speakerBusy || VoskShared.speakerReady(this@UltronWakeWordService)) return   // nothing to fetch (or already fetching)
                    lastDlTry = System.currentTimeMillis()
                    Thread {
                        VoskShared.downloadSpeaker(this@UltronWakeWordService)
                        if (VoskShared.speakerReady(this@UltronWakeWordService)) reload()
                    }.start()
                }
                if (lockPending) fetchSpeaker()
                val key = if (lockOn) 3 else 1      // (lockPending uses the plain recogniser too, but never fires - see below)
                val cached = cachedRec
                if (cached != null && !cachedBusy && cachedKey == key && cachedModel === model) {
                    try { cached.reset(); r = cached } catch (_: Throwable) { dropCachedRec() }
                }
                if (r == null) {
                    val nr = Recognizer(model, 16000f, grammar())
                    if (spkModel != null) nr.setSpeakerModel(spkModel)
                    nr.setWords(true)
                    r = nr
                    if (!cachedBusy) { dropCachedRec(); cachedRec = nr; cachedKey = key; cachedModel = model }
                }
                if (r === cachedRec) cachedBusy = true
                val eng: Recognizer = r ?: throw IllegalStateException("recognizer missing")
                val min = AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, 6400) * 2
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("mic busy")
                // the phone's own noise suppressor (when it has one) cleans fan / traffic / crowd noise before the engine hears it
                try { if (android.media.audiofx.NoiseSuppressor.isAvailable()) ns = android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true } } catch (_: Throwable) { }
                rec.startRecording()
                voskFailures = 0
                status = "Sun rahi hai \u2713 (\"${WakeMatcher.DEFAULT_NAME}\" bolo)"
                val buf = ByteArray(1600)   // 50 ms per read: quicker reaction than the old 100 ms
                var badReads = 0
                var lastShown = ""
                var lastShownAt = 0L
                while (alive()) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) {
                        badReads++
                        if (badReads >= 8) throw IllegalStateException("AudioRecord read failed: $n")
                        continue
                    }
                    badReads = 0
                    lastBeatAt = System.currentTimeMillis()
                    // A mic taken away by the system returns pure zeros without any error: detect it and reopen the mic.
                    var nz = false
                    for (k in 0 until n) if (buf[k].toInt() != 0) { nz = true; break }
                    if (nz) silentSince = 0L
                    else {
                        if (silentSince == 0L) silentSince = lastBeatAt
                        else if (lastBeatAt - silentSince > 20_000L) { silentSince = 0L; throw IllegalStateException("mic silenced") }
                    }
                    // Loudness of the raw chunk -> noise gate. Noise-only chunks become silence, speech gets a smooth gain.
                    var sq = 0.0; var q = 0; var z = 0
                    while (z + 1 < n) { val sv = ((buf[z + 1].toInt() shl 8) or (buf[z].toInt() and 0xFF)).toShort().toInt(); sq += sv.toDouble() * sv; q++; z += 2 }
                    val rawRms = if (q > 0) Math.sqrt(sq / q) else 0.0
                    // No noise gate for the wake word: it cut soft / far "Hey Ultron" and chopped the start of the word. Only level boost.
                    agc.process(buf, n)

                    val isFinal = eng.acceptWaveForm(buf, n)
                    var text: String
                    var words: org.json.JSONArray? = null
                    var spk: FloatArray? = null
                    var spkFrames = 0
                    try {
                        if (isFinal) {
                            val j = JSONObject(eng.result); text = j.optString("text"); words = j.optJSONArray("result")
                            if (lockOn) { spk = VoiceLock.parseSpk(j); spkFrames = j.optInt("spk_frames", 0) }
                        }
                        else text = JSONObject(eng.partialResult).optString("partial")
                    } catch (_: Exception) { text = "" }
                    val nowMs = System.currentTimeMillis()
                    val command = if (text.isNotBlank()) WakeMatcher.match(text, words) else null
                    if (text.isNotBlank() && text != "[unk]" && text != lastShown && nowMs - lastShownAt > 400L) {
                        lastShown = text; lastShownAt = nowMs
                        status = "Suna: \"${text.take(40)}\"" + (if (command != null) " \u2713 wake" else "")
                    }
                    if (command == null) continue
                    // Wake only on the FINISHED sentence (with word timings + confidence + voice print). A partial result is a
                    // half-heard guess: noise / TV / other talk used to switch Ultron on by itself from partials.
                    if (!isFinal) continue
                    if (lockPending) {
                        // Voice lock ON but the voice model is not usable: nobody can be verified, so nobody wakes Ultron.
                        status = "Voice lock ON - voice model " + (if (VoskShared.speakerBusy) "download ho raha hai (${VoskShared.speakerPct.coerceAtLeast(0)}%)" else "ready nahi hai") + ", tab tak Hey Ultron band"
                        if (nowMs - lastDlTry > 60_000L) fetchSpeaker()
                        continue
                    }
                    if (lockOn) {
                        // Voice lock: only the owner's voice wakes Ultron
                        if (!VoiceLock.allowWake(this@UltronWakeWordService, spk, spkFrames)) {
                            status = "Awaaz match nahi hui \u2022 " + VoiceLock.lastNote
                            continue
                        }
                    }
                    voskRun = false
                    handler.post { fire(command) }
                }
            } catch (_: Throwable) {
                cachedBusy = false; handler.post { dropCachedRec() }
                if (alive()) { voskRun = false; handler.post { onVoskFailure() } }
            } finally {
                try { rec?.stop() } catch (_: Exception) { }
                try { rec?.release() } catch (_: Exception) { }
                try { ns?.release() } catch (_: Exception) { }
                if (r != null && r === cachedRec) cachedBusy = false      // kept for the next start (instant re-listen)
                else try { r?.close() } catch (_: Exception) { }
            }
        }
        voskThread = t
        t.start()
    }

    /** The mic / model could not start (e.g. the mic was still being released after OFF->ON). Retry quickly. */
    private fun onVoskFailure() {
        if (destroyed) return
        voskFailures++
        status = "Mic start nahi ho paya (koshish $voskFailures) - dobara try ho raha hai"
        if (voskFailures == 15) { dropCachedRec(); VoskShared.reset() } // maybe a broken native model: rebuild it on the next start
        if (voskFailures >= 40 && !voskBroken) {
            voskBroken = true
            handler.postDelayed({ voskBroken = false; voskFailures = 0; if (!destroyed && !sessionOn()) scheduleListen(200) }, 10_000L)
        }
        scheduleListen(if (voskBroken) 10_000L else minOf(40L + 40L * voskFailures, 400L))
    }

    private fun stopVosk() {
        voskRun = false // thread exits within ~100 ms and releases the mic
        voskGen++       // and an old thread can never mistake a NEW start for its own
        val t = voskThread
        voskThread = null
        try { if (t != null && t !== Thread.currentThread()) t.join(1500) } catch (_: Exception) { }
    }

    /** Downloads and unpacks the offline models once (wake word model ~36 MB). Listening switches over automatically. */
    private fun ensureModel() {
        if (downloading) return
        if (voskBroken) return
        if (File(modelRoot(), ".ok").exists()) return
        downloading = true
        modelBusy = true; modelPct = 0; modelError = ""
        Thread {
            try {
                status = "Wake-word model download ho raha hai (~36 MB, ek baar)..."
                VoskShared.downloadZip(this, MODEL_URL, modelRoot()) { modelPct = it; status = "Wake-word model download: $it%" }
                modelPct = 100
                status = "Model ready - sun rahi hai"
                handler.post { if (!destroyed && !sessionOn()) { pauseListening(); scheduleListen(0) } }
            } catch (e: Throwable) {
                modelError = "Download fail: ${(e.message ?: e.javaClass.simpleName).take(50)} - internet check karo"
                status = "Model $modelError, dobara koshish ho rahi hai"
                File(filesDir, "vosk-model.tmp").deleteRecursively()
                try { Thread.sleep(8000) } catch (_: InterruptedException) { }
            } finally { downloading = false; modelBusy = false }
        }.start()
    }

    private fun releaseRecognizer() {
        listening = false
        try { recognizer?.cancel() } catch (_: Exception) { }
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
        muteBeeps(false)
    }

    /** The recogniser's start/stop beep would sound every few seconds; silence the system/notification streams meanwhile. */
    private fun muteBeeps(mute: Boolean) {
        if (mute == mutedStreams) return
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            for (s in intArrayOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)) am.adjustStreamVolume(s, dir, 0)
            mutedStreams = mute
        } catch (_: Exception) { mutedStreams = mute }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { errorStreak = 0 }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isBlank() || fired) return
            // Partial text is not used: the system recogniser wakes on its final result only.
        }

        override fun onResults(results: Bundle?) {
            listening = false
            handler.removeCallbacks(partialFire)
            val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val hit = all.firstNotNullOfOrNull { WakeMatcher.match(it) }
            // (no voice check possible here: with the voice lock ON this recogniser never wakes Ultron)
            if (hit != null && !fired && !VoiceLock.active(this@UltronWakeWordService)) fire(hit) else if (!fired) scheduleListen(120)
        }

        override fun onError(error: Int) {
            listening = false
            handler.removeCallbacks(partialFire)
            if (fired || destroyed) return
            errorStreak++
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stopSelf(); return }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> releaseRecognizer()
            }
            // Silence / no match is normal: restart quickly. Real failures back off to save battery.
            val delay = when {
                error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 150L
                errorStreak > 5 -> 8000L
                else -> 1200L
            }
            scheduleListen(delay)
        }
    }

    // ------------------------------------------------------------------ wake

    private fun fire(command: String) {
        if (fired || sessionOn()) {
            if (!sessionReallyAlive()) { // stale flag: nothing is running, so listen again instead of staying deaf
                fired = false
                getSharedPreferences("ultron_session", MODE_PRIVATE).edit().putBoolean("active", false).apply()
                scheduleListen(300)
            }
            return
        }
        fired = true
        handler.removeCallbacks(partialFire)
        pauseListening() // free the mic for the Live session before Ultron starts recording
        openUltron(command)
        // If Ultron could not start a session (no API key, permission...), take the mic back and keep listening.
        scheduleListen(8000)
    }

    private fun openUltron(command: String) {
        // Default: Ultron runs ON TOP of whatever is on screen (form, website, lock screen ...) - the app is NOT opened.
        // Settings > Hey Ultron > "Usi screen par chalao" OFF = old behaviour (open the Ultron app).
        if (UltronInPlaceSession.enabled(this)) {
            try {
                if (UltronInPlaceSession.start(this, command)) return
            } catch (_: Throwable) {
                UltronInPlaceSession.stop()
            }
            // could not start in place (e.g. no mic permission): fall through to the old way
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            putExtra(EXTRA_WAKE, true)
            if (command.isNotBlank()) putExtra(EXTRA_COMMAND, command)
        }
        try {
            // Allowed from the background because Ultron holds "Display over other apps".
            if (Settings.canDrawOverlays(this)) {
                startActivity(intent)
                return
            }
        } catch (_: Exception) { }
        // Fallback: full-screen-intent notification (works on lock screen / when direct launch is blocked).
        try {
            val pi = PendingIntent.getActivity(
                this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Ultron")
                .setContentText("Tap to talk to Ultron")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setCategory(Notification.CATEGORY_CALL)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .build()
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(4713, n)
        } catch (_: Exception) { }
    }
}
