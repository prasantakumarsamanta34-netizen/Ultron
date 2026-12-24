package com.ultron.assistant

import android.content.Context
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Voice lock: Ultron reacts only to the OWNER's voice.
 *
 *  - Enrol (Settings > Hey Ultron > "Meri awaaz record karo"): 6 spoken samples -> x-vectors (Vosk speaker model) kept on this phone only.
 *  - Wake: with the lock ON, "Hey Ultron" wakes Ultron only when the voice matches.
 *  - Session: every sentence the mic hears is judged in the background ([feed]); a phone-control tool runs only when the latest
 *    judged voice is the owner's ([allowTool]). Typing in the app counts as the owner.
 *  - Three zones: clear owner / gray / clear stranger. Gray and very short sentences are accepted ONLY as continuation of an
 *    owner heard clearly in the last 60 s with no stranger since.
 */
object VoiceLock {
    private const val PREF = "ultron_voicelock"
    private const val MIN_FRAMES = 25          // less speech than this cannot be judged at all
    private const val SOLID_FRAMES = 60        // a voice is declared "stranger" only with at least this much speech (short audio is noisy)
    private const val GRAY = 0.22              // distance band above the threshold that is "not sure" (owner on another mic / hoarse / far)
    private const val CONTINUE_MS = 300_000L   // owner heard (wake / typed / session start / near-match) -> trusted this long, refreshed on every match
    private const val STRANGER_BLOCK_MS = 15_000L
    private const val BOOT_MS = 45_000L        // after a verified start the first sentences teach the session-mic voice print
    private const val BOOT_MAX_DIST = 0.95     // ... but only when they are not completely different from the saved voice
    private const val MAX_SESSION_PRINTS = 12
    // ---- wake word judging (stricter than the session: a wrong wake lets a stranger start Ultron) ----
    private const val WAKE_NEAR = 0.10         // just above the limit = "near miss": accepted only when the owner repeats "Hey Ultron" and both attempts sound alike
    private const val RETRY_MS = 30_000L       // the repeat must come within this time
    private const val RETRY_SAME = 0.35        // two near-miss attempts must be this close to each other (same speaker)
    private const val MAX_WAKE_PRINTS = 10     // clearly-matching wake utterances learned (same mic + same short phrase as the next wake)
    private val LEVELS = doubleArrayOf(0.40, 0.55, 0.70)   // Strict, Normal, Loose
    val LEVEL_NAMES = arrayOf("Strict", "Normal", "Loose")

    enum class Verdict { OWNER, GRAY, STRANGER, TOO_SHORT }

    @Volatile var lastOwnerAt = 0L
        private set
    @Volatile var lastStrangerAt = 0L
        private set
    @Volatile var lastDistance = -1.0
        private set
    @Volatile var lastNote = ""
        private set
    @Volatile private var inUtterance = false
    @Volatile private var lastFinalAt = 0L
    @Volatile private var judging = false
    @Volatile private var bootUntil = 0L

    // ------------------------------------------------------------------ settings + saved print

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun enabled(c: Context) = p(c).getBoolean("on", true)
    fun setEnabled(c: Context, on: Boolean) { p(c).edit().putBoolean("on", on).apply() }
    fun level(c: Context) = p(c).getInt("level", 1).coerceIn(0, 2)
    fun setLevel(c: Context, l: Int) { p(c).edit().putInt("level", l.coerceIn(0, 2)).apply() }
    fun threshold(c: Context) = LEVELS[level(c)]

    private var cacheFor: String? = null
    private var cache: List<FloatArray> = emptyList()
    private var centroid: FloatArray? = null
    private val session = ArrayList<FloatArray>()      // voice prints learned from the live session mic (saved on the phone too)
    private var sessionLoaded = false
    private val wakePrints = ArrayList<FloatArray>()   // owner's wake utterances learned on the WAKE mic (never mixed with session prints)
    private var wakeLoaded = false
    private var nearMiss: FloatArray? = null
    private var nearMissAt = 0L

    @Synchronized
    private fun loadWake(c: Context) {
        if (wakeLoaded) return
        wakeLoaded = true
        try {
            val arr = JSONArray(p(c).getString("wake", "").orEmpty().ifBlank { "[]" })
            wakePrints.clear()
            for (i in 0 until arr.length()) wakePrints += toVec(arr.getJSONArray(i))
        } catch (_: Exception) { }
    }

    @Synchronized
    private fun saveWake(c: Context) {
        try {
            val arr = JSONArray()
            wakePrints.forEach { v -> arr.put(JSONArray().also { a -> v.forEach { x -> a.put(x.toDouble()) } }) }
            p(c).edit().putString("wake", arr.toString()).apply()
        } catch (_: Exception) { }
    }

    @Synchronized
    private fun loadSession(c: Context) {
        if (sessionLoaded) return
        sessionLoaded = true
        try {
            val arr = JSONArray(p(c).getString("sess", "").orEmpty().ifBlank { "[]" })
            session.clear()
            for (i in 0 until arr.length()) session += toVec(arr.getJSONArray(i))
        } catch (_: Exception) { }
    }

    @Synchronized
    private fun saveSession(c: Context) {
        try {
            val arr = JSONArray()
            session.forEach { v -> arr.put(JSONArray().also { a -> v.forEach { x -> a.put(x.toDouble()) } }) }
            p(c).edit().putString("sess", arr.toString()).apply()
        } catch (_: Exception) { }
    }

    @Synchronized
    private fun samples(c: Context): List<FloatArray> {
        val raw = p(c).getString("samples", "").orEmpty()
        if (raw == cacheFor) return cache
        val out = ArrayList<FloatArray>()
        try {
            val arr = JSONArray(raw.ifBlank { "[]" })
            for (i in 0 until arr.length()) out += toVec(arr.getJSONArray(i))
        } catch (_: Exception) { }
        cacheFor = raw; cache = out; centroid = if (out.isEmpty()) null else mean(out)
        return out
    }

    fun enrolled(c: Context) = samples(c).size >= 3
    /** Lock is really protecting: switched ON and a voice is saved. */
    fun active(c: Context) = enabled(c) && enrolled(c)

    @Synchronized
    fun saveSamples(c: Context, list: List<FloatArray>) {
        val arr = JSONArray()
        list.forEach { v -> arr.put(JSONArray().also { a -> v.forEach { x -> a.put(x.toDouble()) } }) }
        p(c).edit().putString("samples", arr.toString()).remove("sess").remove("wake").putBoolean("on", true).apply()
        sessionLoaded = true
        session.clear(); lastOwnerAt = 0L; lastStrangerAt = 0L
        wakeLoaded = true; wakePrints.clear(); nearMiss = null
    }

    @Synchronized
    fun clear(c: Context) {
        p(c).edit().remove("samples").remove("sess").remove("wake").apply()
        sessionLoaded = true
        session.clear(); lastOwnerAt = 0L; lastStrangerAt = 0L
        wakeLoaded = true; wakePrints.clear(); nearMiss = null
    }

    // ------------------------------------------------------------------ maths

    fun parseSpk(j: JSONObject): FloatArray? {
        val a = j.optJSONArray("spk") ?: return null
        return toVec(a)
    }
    private fun toVec(a: JSONArray) = FloatArray(a.length()) { a.optDouble(it, 0.0).toFloat() }
    private fun mean(l: List<FloatArray>): FloatArray {
        val n = l[0].size; val m = FloatArray(n)
        for (v in l) for (i in 0 until n) m[i] += v[i] / l.size
        return m
    }
    fun cosDist(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size || a.isEmpty()) return 2.0
        var d = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        if (na == 0.0 || nb == 0.0) return 2.0
        return 1.0 - d / (Math.sqrt(na) * Math.sqrt(nb))
    }

    /** Distance to the saved enrolment voice only (no learned prints): the anchor that learning is checked against. */
    @Synchronized
    private fun enrolDistance(c: Context, v: FloatArray): Double {
        val s = samples(c)
        if (s.isEmpty()) return 2.0
        var best = centroid?.let { cosDist(v, it) } ?: 2.0
        for (x in s) best = minOf(best, cosDist(v, x))
        return best
    }

    /**
     * [forWake] = the wake word check: enrolment samples + prints learned on the wake mic. The session prints are NOT used there
     * (they come from another mic path and a stranger heard right after a wake could have been learned into them).
     */
    @Synchronized
    private fun distance(c: Context, v: FloatArray, forWake: Boolean = false): Double {
        val s = samples(c)
        if (s.isEmpty()) return 2.0
        var best = centroid?.let { cosDist(v, it) } ?: 2.0
        for (x in s) best = minOf(best, cosDist(v, x))
        if (forWake) {
            loadWake(c)
            for (x in wakePrints) best = minOf(best, cosDist(v, x))
        } else {
            loadSession(c)
            for (x in session) best = minOf(best, cosDist(v, x))
        }
        return best
    }

    // ------------------------------------------------------------------ judging

    fun judge(c: Context, spk: FloatArray?, frames: Int, forWake: Boolean = false): Verdict {
        if (spk == null || frames < MIN_FRAMES) { lastNote = "Awaaz bahut chhoti thi (judge nahi hui)"; return Verdict.TOO_SHORT }
        val d = distance(c, spk, forWake)
        lastDistance = d
        val t = threshold(c)
        val v = when {
            d <= t -> Verdict.OWNER
            d <= t + GRAY -> Verdict.GRAY
            frames < SOLID_FRAMES -> Verdict.GRAY          // little speech: never call it a stranger, too unreliable
            else -> Verdict.STRANGER
        }
        lastNote = String.format(java.util.Locale.US, "Awaaz distance %.2f (limit %.2f) - %s", d, t,
            when (v) { Verdict.OWNER -> "meri awaaz \u2713"; Verdict.GRAY -> "lagbhag meri"; else -> "dusri awaaz" })
        return v
    }

    @Synchronized
    private fun learnSession(c: Context, v: FloatArray) {
        loadSession(c)
        if (session.size >= MAX_SESSION_PRINTS) session.removeAt(0)
        session += v
        saveSession(c)
    }

    @Synchronized
    private fun sessionCount(c: Context): Int { loadSession(c); return session.size }

    private fun ownerRecently(now: Long) = now - lastOwnerAt < CONTINUE_MS && lastStrangerAt <= lastOwnerAt

    @Synchronized
    private fun learnWake(c: Context, v: FloatArray) {
        loadWake(c)
        if (wakePrints.size >= MAX_WAKE_PRINTS) wakePrints.removeAt(0)
        wakePrints += v
        saveWake(c)
    }

    /**
     * Wake word decision. true = wake Ultron. Only the owner's voice passes:
     *  - distance <= limit                          -> owner, wake (and a clearly-matching print is learned for next time)
     *  - just above the limit (near miss)           -> wake only when "Hey Ultron" is repeated within 30 s and both attempts sound alike
     *  - clearly different / too short to judge     -> no wake
     * (Before, the gray band of +0.22 and "owner heard in the last 5 min" let almost any voice through.)
     */
    @Synchronized
    fun allowWake(c: Context, spk: FloatArray?, frames: Int): Boolean {
        val now = System.currentTimeMillis()
        val v = judge(c, spk, frames, forWake = true)
        if (spk == null || v == Verdict.TOO_SHORT) return false       // cannot tell whose voice: never wake
        val t = threshold(c)
        val d = lastDistance
        if (v == Verdict.OWNER) {
            nearMiss = null
            lastOwnerAt = now
            // learn only clearly-matching, new-sounding wakes, checked against the SAVED voice (no drifting towards someone else)
            if (d > 0.12 && enrolDistance(c, spk) <= t * 0.85) learnWake(c, spk)
            return true
        }
        if (d <= t + WAKE_NEAR) {
            val prev = nearMiss
            if (prev != null && now - nearMissAt <= RETRY_MS && cosDist(prev, spk) <= RETRY_SAME) {
                nearMiss = null
                lastOwnerAt = now
                return true
            }
            nearMiss = spk; nearMissAt = now
            lastNote += " • thoda aur saaf 'Hey Ultron' dobara bolo"
            return false
        }
        nearMiss = null
        if (v == Verdict.STRANGER) lastStrangerAt = now
        return false
    }

    /** Typing in the app / a verified wake command (the phone is in the owner's hand) counts as the owner. */
    fun markTyped() {
        val now = System.currentTimeMillis()
        lastOwnerAt = now; lastStrangerAt = 0L; bootUntil = now + BOOT_MS
    }

    /**
     * A tool may run unless a stranger was clearly heard. Waits (max ~2.5 s) until the sentence that just ended has been judged.
     * The owner is trusted for [CONTINUE_MS] after every wake / typed / matched sentence, so normal use never gets "awaaz match nahi".
     */
    fun allowTool(c: Context): Boolean {
        if (!active(c)) return true
        if (!VoskShared.speakerReady(c)) return true            // cannot judge without the speaker model (it is being downloaded)
        val end = System.currentTimeMillis() + 2500L
        while ((inUtterance || judging || queue.isNotEmpty()) && System.currentTimeMillis() < end) {
            try { Thread.sleep(60) } catch (_: InterruptedException) { break }
        }
        // the sentence just ended: its verdict is computed by the worker a moment later
        if (workerRunning) try { Thread.sleep(300) } catch (_: InterruptedException) { }
        while ((judging || queue.isNotEmpty()) && System.currentTimeMillis() < end) {
            try { Thread.sleep(60) } catch (_: InterruptedException) { break }
        }
        val now = System.currentTimeMillis()
        if (lastStrangerAt > lastOwnerAt && now - lastStrangerAt < STRANGER_BLOCK_MS) return false
        // stranger flag is stale (older than the block time): forget it, the owner is trusted again
        if (lastStrangerAt > lastOwnerAt) { lastOwnerAt = now; lastStrangerAt = 0L; return true }
        return now - lastOwnerAt < CONTINUE_MS
    }

    // ------------------------------------------------------------------ session guard (background judge of the live mic)

    private val queue = ArrayBlockingQueue<ByteArray>(60)
    @Volatile private var workerRunning = false

    /** Called by the session mic loop with every chunk (16 kHz mono PCM16). Cheap: only queues the bytes. */
    fun feed(c: Context, buf: ByteArray, n: Int) {
        if (n <= 0 || !active(c) || !VoskShared.speakerReady(c)) return
        if (!queue.offer(buf.copyOf(n))) { queue.poll(); queue.offer(buf.copyOf(n)) }
        if (!workerRunning) {
            workerRunning = true
            val app = c.applicationContext
            try { Thread { runGuard(app) }.start() } catch (_: Throwable) { workerRunning = false }
        }
    }

    /** New session: forget the previous queue so old audio is not judged. */
    fun sessionStarted() {
        queue.clear(); inUtterance = false
        // A session starts only from the owner: verified wake word or the mic button in the app.
        val now = System.currentTimeMillis()
        lastOwnerAt = now; lastStrangerAt = 0L; bootUntil = now + BOOT_MS
    }

    private fun runGuard(app: Context) {
        var rec: Recognizer? = null
        try {
            rec = Recognizer(VoskShared.model(app), 16000f)
            rec.setSpeakerModel(VoskShared.speaker(app))
            val agc = AudioAgc()      // same level handling as wake / enrolment mic, so the voice print "shape" is comparable
            var lastData = System.currentTimeMillis()
            while (true) {
                val b = queue.poll(500, TimeUnit.MILLISECONDS)
                if (b == null) {
                    if (System.currentTimeMillis() - lastData > 20_000L || !active(app)) break   // session over: free the engine
                    continue
                }
                lastData = System.currentTimeMillis()
                agc.process(b, b.size)
                if (rec.acceptWaveForm(b, b.size)) {
                    judging = true
                    inUtterance = false
                    try {
                        val j = JSONObject(rec.result)
                        lastFinalAt = System.currentTimeMillis()
                        val spk = parseSpk(j)
                        if (spk != null) onSessionSentence(app, spk, j.optInt("spk_frames", 0))
                    } finally { judging = false }
                } else {
                    val partial = try { JSONObject(rec.partialResult).optString("partial") } catch (_: Exception) { "" }
                    inUtterance = partial.isNotBlank()
                }
            }
        } catch (_: Throwable) {
            lastNote = "Voice check chalu nahi ho paya"
        } finally {
            inUtterance = false
            try { rec?.close() } catch (_: Throwable) { }
            queue.clear()
            workerRunning = false
        }
    }

    private fun onSessionSentence(app: Context, spk: FloatArray, frames: Int) {
        val now = System.currentTimeMillis()
        val t = threshold(app)
        val boot = now < bootUntil && sessionCount(app) < 6     // right after a verified start: the speaker IS the owner
        when (judge(app, spk, frames)) {
            Verdict.OWNER -> {
                lastOwnerAt = now
                // learn how the owner sounds on the session mic (it is processed differently from the wake mic)
                if (lastDistance > 0.05 && (lastDistance <= t * 0.9 || boot)) learnSession(app, spk)
            }
            Verdict.GRAY -> {
                // Close but not sure: the owner on the session mic. Keep trusting while the owner was heard recently.
                if (ownerRecently(now) || boot) {
                    lastOwnerAt = now
                    if (lastDistance <= BOOT_MAX_DIST && (boot || sessionCount(app) < 4)) learnSession(app, spk)
                }
            }
            Verdict.STRANGER -> {
                if (boot && lastDistance <= BOOT_MAX_DIST && sessionCount(app) < 3) {
                    // first sentences after a verified wake: only the session mic differs from the enrolment mic. Learn it.
                    lastOwnerAt = now
                    learnSession(app, spk)
                } else lastStrangerAt = now
            }
            Verdict.TOO_SHORT -> { /* continuity rule in allowTool */ }
        }
    }

    // ------------------------------------------------------------------ enrolment

    /**
     * Records [count] samples of the owner speaking and stores their voice print. Blocking (worker thread); the wake service must
     * have released the mic first. [say] shows a prompt (sample index, retry flag). Returns null when OK, else an error text.
     */
    fun enrol(c: Context, count: Int, say: (Int, String) -> Unit): String? {
        val app = c.applicationContext
        val got = ArrayList<FloatArray>()
        var rec: AudioRecord? = null
        var r: Recognizer? = null
        try {
            r = Recognizer(VoskShared.model(app), 16000f)
            r.setSpeakerModel(VoskShared.speaker(app))
            val min = AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400) * 2)
            if (rec.state != AudioRecord.STATE_INITIALIZED) return "Mic nahi khula (koi aur app mic use kar raha hai?)"
            rec.startRecording()
            val buf = ByteArray(3200)
            val agc = AudioAgc()
            var idx = 0
            var fails = 0
            while (idx < count) {
                // Different ways of speaking so the owner is recognised however he says it (soft, quick, from a distance ...)
                val style = when (idx) {
                    0, 1 -> "normal awaaz me"
                    2 -> "thoda dheere (halki awaaz me)"
                    3 -> "thoda jaldi, rozmarra ke andaaz me"
                    4 -> "phone se haath bhar door se"
                    else -> "thoda tez / khulkar"
                }
                say(idx + 1, if (fails == 0) "Ab bolo: \"Hey Ultron, aaj mausam kaisa hai\" (3-4 second, $style)" else "Thoda lamba aur saaf bolo (3-4 second)")
                r.reset()
                val end = System.currentTimeMillis() + 9000L
                var spk: FloatArray? = null; var frames = 0
                while (System.currentTimeMillis() < end) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    agc.process(buf, n)
                    if (r.acceptWaveForm(buf, n)) { val j = JSONObject(r.result); spk = parseSpk(j); frames = j.optInt("spk_frames", 0); break }
                }
                if (spk == null) { // time ran out while still speaking / only noise: close the sentence by force
                    try { val j = JSONObject(r.finalResult); spk = parseSpk(j); frames = j.optInt("spk_frames", 0) } catch (_: Exception) { }
                }
                if (spk != null && frames >= 60) { got += spk; idx++; fails = 0 }
                else { fails++; if (fails >= 4) return "Awaaz theek se record nahi hui. Shaant jagah par mic ke paas bolkar dobara koshish karo." }
            }
        } catch (e: Throwable) {
            return "Record fail: ${(e.message ?: e.javaClass.simpleName).take(60)}"
        } finally {
            try { rec?.stop() } catch (_: Exception) { }
            try { rec?.release() } catch (_: Exception) { }
            try { r?.close() } catch (_: Throwable) { }
        }
        // drop odd samples (cough, someone else talking): keep those close to the average
        var keep: List<FloatArray> = got
        val m = mean(got)
        val close = got.filter { cosDist(it, m) <= 0.60 }
        if (close.size >= 4) keep = close
        if (close.size < 3 || keep.size < 4) return "Samples ek jaise nahi aaye. Shaant jagah par, ek hi awaaz me dobara record karo."
        saveSamples(app, keep)
        return null
    }
}
