package com.ultron.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Coding mode brain. Lives for the whole process, so generation keeps running while the user
 * moves around inside Ultron. It uses Gemini REST generateContent (text) with the same API key the
 * Live client uses; the Live (voice) model is never involved.
 *
 * All callbacks to [listener] happen on the main thread.
 */
object CodingEngine {

    enum class Stage { IDLE, PLANNING, GENERATING, CONTINUING, PREPARING, COMPLETED, FAILED, CANCELLED }

    class Project(
        val files: LinkedHashMap<String, String> = LinkedHashMap(),
        /** True only when a generation finished with every file closed and a valid index.html. */
        var complete: Boolean = false,
        var title: String = ""
    )

    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val MAX_OUTPUT_TOKENS = 65536 // documented output limit of gemini-3.8-flash
    private const val MAX_CONTINUATIONS = 3
    private const val MAX_RETRIES = 5 // auto-retries for temporary Gemini errors (503 etc.)
    private const val MAX_FILES = 12
    private const val MAX_PATH = 80
    private val ALLOWED_EXT = setOf("html", "css", "js", "json", "svg", "txt", "md")
    private const val STORE_FILE = "ultron_coding_project.json"

    private val ui = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(420, TimeUnit.SECONDS) // non-streaming: the server is silent until the answer is ready
        .build()

    // ---- observable state (written on the main thread, readable anywhere) ----
    @Volatile var stage: Stage = Stage.IDLE; private set
    @Volatile var detail: String = ""; private set
    @Volatile var startedMs: Long = 0L; private set
    @Volatile var runId: Int = 0; private set
    /** Bumped whenever [project] was replaced by a finished generation (UI reloads the editor). */
    @Volatile var projectVersion: Int = 0; private set
    /** runId of a voice/chat-started build whose index.html preview should open automatically once it completes (-1 = none). */
    @Volatile var autoPreviewRun: Int = -1
    @Volatile private var appCtx: Context? = null

    var project: Project = starterProject(); private set
    /** Output of the last failed/incomplete run; never replaces [project] automatically. */
    var partial: Project? = null; private set
    var listener: (() -> Unit)? = null
    /** Tail of the code Gemini is writing right now (for the faint live-code overlay). */
    @Volatile var liveCode: String = ""; private set
    /** Light, frequent callback (main thread) fired while new code streams in. */
    var liveListener: (() -> Unit)? = null
    @Volatile private var liveBase = ""
    @Volatile private var lastLiveTick = 0L

    @Volatile private var activeCall: Call? = null
    @Volatile private var cancelled = false
    private var loaded = false
    private var lastRequest: String = ""

    val isBusy: Boolean get() = stage == Stage.PLANNING || stage == Stage.GENERATING ||
        stage == Stage.CONTINUING || stage == Stage.PREPARING

    private fun starterProject(): Project {
        val p = Project()
        p.files["index.html"] = "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>Ultron Coding</title>\n" +
            "<link rel=\"stylesheet\" href=\"style.css\">\n</head>\n<body>\n<h1>Hello from Ultron</h1>\n" +
            "<p>Apna prompt likho aur Generate dabao.</p>\n<script src=\"script.js\"></script>\n</body>\n</html>\n"
        p.files["style.css"] = "body {\n  font-family: system-ui, sans-serif;\n  padding: 24px;\n  background: #07122a;\n  color: #e6f3ff;\n}\n"
        p.files["script.js"] = "console.log('Ultron Coding ready');\n"
        p.complete = false
        return p
    }

    // ================================================================= public API (main thread)

    /** Starts a generation. Returns false (and does nothing) if one is already running or the request is blank. */
    @Synchronized
    fun start(ctx: Context, request: String, update: Boolean): Boolean {
        if (isBusy || request.isBlank()) return false
        val app = ctx.applicationContext
        if (!LicenseManager.isUnlocked(app)) return false // coding mode needs an access key
        appCtx = app
        val base: Map<String, String>? = if (update) LinkedHashMap(project.files) else null
        cancelled = false
        runId++
        val myRun = runId
        startedMs = System.currentTimeMillis()
        lastRequest = request.trim()
        partial = null
        setStage(Stage.PLANNING, "Preparing your request")
        executor.execute { runGeneration(app, request.trim(), base, myRun) }
        return true
    }

    fun cancel() {
        if (!isBusy) return
        cancelled = true
        activeCall?.cancel()
        setStage(Stage.CANCELLED, "Generation stopped. Your previous code is untouched.")
    }

    /** Suggested ZIP file name, always safe for storage providers. */
    fun zipName(): String {
        val titleRaw = Regex("(?is)<title[^>]*>(.*?)</title>").find(project.files["index.html"].orEmpty())?.groupValues?.get(1).orEmpty()
        var base = titleRaw.ifBlank { project.title.ifBlank { lastRequest } }
        base = base.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        if (base.length > 40) base = base.take(40).trim('-')
        if (base.isBlank()) base = "ultron-project"
        return "$base.zip"
    }

    /** Loads a partial result into the editor-visible project (never marked complete). */
    fun adoptPartial(): Boolean {
        val p = partial ?: return false
        project = Project(LinkedHashMap(p.files), false, p.title)
        partial = null
        projectVersion++
        return true
    }

    // ================================================================= persistence

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = File(ctx.applicationContext.filesDir, STORE_FILE)
            if (!f.exists()) return
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val fo = o.optJSONObject("files") ?: return
            val files = LinkedHashMap<String, String>()
            val it = fo.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (safePath(k) != null) files[k] = fo.optString(k, "")
            }
            if (files.isEmpty()) return
            project = Project(files, o.optBoolean("complete", false), o.optString("title", ""))
        } catch (_: Exception) {
            // Corrupt save: keep the starter project.
        }
    }

    fun save(ctx: Context) {
        try {
            val files = JSONObject()
            for ((k, v) in project.files) files.put(k, v)
            val o = JSONObject().put("files", files).put("complete", project.complete).put("title", project.title)
            val dest = File(ctx.applicationContext.filesDir, STORE_FILE)
            val tmp = File(ctx.applicationContext.filesDir, "$STORE_FILE.tmp")
            tmp.writeText(o.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(dest)) { dest.writeText(o.toString(), Charsets.UTF_8); tmp.delete() }
        } catch (_: Exception) {
            // Saving is best-effort; the in-memory project is still intact.
        }
    }

    // ================================================================= generation (worker thread)

    private class GeminiResult(val text: String, val finishReason: String)
    private class GenFailure(val userMessage: String) : Exception(userMessage)

    private fun runGeneration(app: Context, request: String, base: Map<String, String>?, myRun: Int) {
        try {
            val keys = GeminiKeys.all(app)
            if (keys.isEmpty()) {
                throw GenFailure("Gemini API key set nahi hai. ☰ Menu > Gemini API Key me apni key save karo.")
            }
            val prompt = buildPrompt(request, base)
            val raw = StringBuilder()
            liveBase = ""; liveCode = ""
            var rounds = 0
            var finish = ""
            while (true) {
                if (isStale(myRun)) return
                setStage(if (rounds == 0) Stage.GENERATING else Stage.CONTINUING,
                    if (rounds == 0) "Gemini is writing your files" else "Output was long, continuing (part ${rounds + 1})")
                val contents = JSONArray().put(turn("user", prompt))
                if (rounds > 0) {
                    contents.put(turn("model", raw.toString()))
                    contents.put(turn("user", "Continue EXACTLY where your previous output stopped. Do not repeat anything already written, do not restart a file, do not add commentary. Keep the same <<<FILE: ...>>> format and finish with <<<END PROJECT>>>."))
                }
                liveBase = raw.toString()
                val res = callGemini(keys, contents)
                if (isStale(myRun)) return
                raw.append(res.text)
                finish = res.finishReason
                if (finish == "MAX_TOKENS" && rounds < MAX_CONTINUATIONS) { rounds++; continue }
                break
            }
            if (isStale(myRun)) return
            setStage(Stage.PREPARING, "Checking files and preparing preview")
            val parsed = parse(raw.toString())
            val verdict = verify(parsed, finish)
            if (isStale(myRun)) return
            ui.post {
                if (runId != myRun || cancelled) return@post
                if (verdict == null) {
                    project = Project(LinkedHashMap(parsed.files), true, "")
                    projectVersion++
                    save(app)
                    setStage(Stage.COMPLETED, "${parsed.files.size} file(s) ready. Edit, Preview or Download.")
                } else {
                    partial = if (parsed.files.isNotEmpty()) Project(LinkedHashMap(parsed.files), false, "") else null
                    setStage(Stage.FAILED, verdict)
                }
            }
        } catch (e: GenFailure) {
            if (!isStale(myRun)) ui.post { if (runId == myRun && !cancelled) setStage(Stage.FAILED, e.userMessage) }
        } catch (e: IOException) {
            if (!isStale(myRun)) ui.post {
                if (runId == myRun && !cancelled) setStage(Stage.FAILED, "Network problem: ${redact(e.message ?: e.javaClass.simpleName, apiKey(app))}. Internet check karke dobara try karo.")
            }
        } catch (e: Exception) {
            if (!isStale(myRun)) ui.post {
                if (runId == myRun && !cancelled) setStage(Stage.FAILED, "Unexpected error: ${redact(e.message ?: e.javaClass.simpleName, apiKey(app))}")
            }
        }
    }

    private fun isStale(myRun: Int) = cancelled || runId != myRun

    private fun turn(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun callGemini(keys: List<String>, contents: JSONArray): GeminiResult {
        val models = GeminiModels.codingCandidates(keys.first())
        var maxTok = MAX_OUTPUT_TOKENS
        fun body(withConfig: Boolean): String {
            val o = JSONObject().put("contents", contents)
            if (withConfig) o.put("generationConfig", JSONObject().put("maxOutputTokens", maxTok))
            return o.toString()
        }
        // (model, key) pairs, model-major: quota is per model AND per key, so we walk through all of them before giving up.
        fun buildPairs(): List<Pair<String, String>> {
            val all = models.flatMap { m -> keys.map { k -> m to k } }
            return all.filterNot { GeminiKeys.isBlocked(it.second, it.first) }.ifEmpty { all }
        }
        var pairs = buildPairs()
        var pi = 0
        var withConfig = true
        var retries = 0
        var quotaRounds = 0
        while (true) {
            val (model, key) = pairs[pi]
            val keyNo = keys.indexOf(key) + 1
            note("Gemini se connect: ${GeminiKeys.short(model)} (key $keyNo/${keys.size})")
            val req = Request.Builder().url(ENDPOINT + model + ":streamGenerateContent?alt=sse")
                .header("x-goog-api-key", key)
                .post(body(withConfig).toRequestBody("application/json".toMediaType()))
                .build()
            val call = http.newCall(req)
            activeCall = call
            var streamed: GeminiResult? = null
            val (code, text) = try {
                call.execute().use { r ->
                    if (r.isSuccessful) { streamed = readStream(r); Pair(r.code, "") }
                    else Pair(r.code, r.body?.string().orEmpty())
                }
            } finally {
                activeCall = null
            }
            streamed?.let { GeminiModels.goodCoding = model; return it }
            val msg = redact(UltronLiveClient.extractErrorMessage(text), keys)
            // Output limit too high for this model: lower it step by step, last resort drop the config.
            if (code == 400 && withConfig && Regex("(?i)token|output|generation|max").containsMatchIn(msg) &&
                !Regex("(?i)model|not found|not supported").containsMatchIn(msg)) {
                if (maxTok > 32768) maxTok = 32768 else if (maxTok > 8192) maxTok = 8192 else withConfig = false
                continue
            }
            // Quota (429) / retired model (404) / bad key (401,403): move to the next model or key right away (no waiting).
            val moveOn = code == 429 || code == 404 || code == 401 || code == 403 ||
                (code == 400 && Regex("(?i)model|not found|not supported|unsupported|api key").containsMatchIn(msg))
            if (moveOn) {
                GeminiKeys.noteError(key, model, code, msg)
                if (pi + 1 < pairs.size) {
                    pi++
                    note("HTTP $code ${GeminiKeys.short(model)} -> agla model/key try kar raha hoon")
                    setStage(Stage.GENERATING, "HTTP $code: agla model/key try ho raha hai (${pi + 1}/${pairs.size})")
                    continue
                }
                // Everything failed this round. For quota, wait a little and run the whole round again.
                if (code == 429 && quotaRounds < 3) {
                    quotaRounds++
                    waitWithCountdown(20, "Sab key ka quota abhi full hai. Dobara try $quotaRounds/3")
                    GeminiKeys.clearBlocks(); pairs = buildPairs(); pi = 0
                    continue
                }
                throw GenFailure(friendly(code, msg) + if (keys.size == 1) "\nTip: ☰ > Gemini API Key me doosri key bhi comma (,) laga ke add karo." else "")
            }
            // Temporary server trouble (500/502/503/504): wait and retry the same model automatically.
            val transient = code == 503 || code == 500 || code == 502 || code == 504
            if (transient && retries < MAX_RETRIES) {
                retries++
                val waitSec = minOf(30, 3 * (1 shl (retries - 1))) + (0..2).random() // bounded exponential backoff plus jitter
                waitWithCountdown(waitSec, "Gemini busy hai (HTTP $code). Auto-retry $retries/$MAX_RETRIES")
                continue
            }
            throw GenFailure(friendly(code, msg))
        }
    }

    /** Waits [sec] seconds while updating the visible status every second, so the screen never looks frozen. */
    private fun waitWithCountdown(sec: Int, label: String) {
        var left = sec
        while (left > 0 && !cancelled) {
            setStage(Stage.GENERATING, "$label • ${left}s")
            note("$label • ${left}s")
            var t = 0
            while (t < 10 && !cancelled) { Thread.sleep(100); t++ }
            left--
        }
        if (cancelled) throw GenFailure("Generation stopped.")
    }

    /** Progress line in the live-code view while no code is streaming yet (connecting / switching model / waiting). */
    private fun note(msg: String) {
        val line = "// $msg"
        liveCode = (liveBase + line).takeLast(2400)
        ui.post {
            liveListener?.invoke()
            appCtx?.let { LiveCodeOverlay.update(it, liveCode) }
        }
    }

    /** Reads Gemini's SSE stream, publishing the growing code for the live overlay. */
    private fun readStream(r: okhttp3.Response): GeminiResult {
        val src = r.body?.source() ?: throw GenFailure("Gemini ne khaali response diya. Dobara try karo.")
        val sb = StringBuilder()
        var finish = ""
        var block = ""
        while (true) {
            val line = src.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val json = line.substring(5).trim()
            if (json.isEmpty()) continue
            val o = try { JSONObject(json) } catch (_: Exception) { continue }
            val b = o.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            if (b.isNotBlank()) block = b
            val c = o.optJSONArray("candidates")?.optJSONObject(0) ?: continue
            val parts = c.optJSONObject("content")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    if (p.optBoolean("thought", false)) continue // never mix reasoning text into code
                    sb.append(p.optString("text", ""))
                }
            }
            val f = c.optString("finishReason", "")
            if (f.isNotBlank()) finish = f
            publishLive(sb, false)
        }
        publishLive(sb, true)
        if (sb.isBlank()) {
            throw GenFailure(when {
                block.isNotBlank() -> "Gemini ne request block ki ($block). Prompt thoda badal ke try karo."
                finish == "SAFETY" || finish == "PROHIBITED_CONTENT" || finish == "BLOCKLIST" -> "Gemini ne safety ki wajah se jawab nahi diya. Prompt badal ke try karo."
                finish == "MAX_TOKENS" -> "Gemini ka output limit mein khatam ho gaya aur koi code nahi mila. Prompt chhota karke try karo."
                else -> "Gemini ne khaali response diya (${finish.ifBlank { "no reason" }}). Dobara try karo."
            })
        }
        return GeminiResult(sb.toString(), finish)
    }

    private fun publishLive(sb: StringBuilder, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastLiveTick < 150) return
        lastLiveTick = now
        liveCode = (liveBase + sb).takeLast(2400)
        ui.post {
            liveListener?.invoke()
            appCtx?.let { LiveCodeOverlay.update(it, liveCode) }
        }
    }

    private fun parseResponse(body: String): GeminiResult {
        val o = try { JSONObject(body) } catch (_: Exception) { throw GenFailure("Gemini ka response samajh nahi aaya (invalid JSON).") }
        val cands = o.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val block = o.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            throw GenFailure(if (block.isNotBlank()) "Gemini ne request block ki ($block). Prompt thoda badal ke try karo." else "Gemini ne khaali response diya. Dobara try karo.")
        }
        val c = cands.getJSONObject(0)
        val parts = c.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.optBoolean("thought", false)) continue // never mix reasoning text into code
                sb.append(p.optString("text", ""))
            }
        }
        val finish = c.optString("finishReason", "")
        if (sb.isBlank()) {
            throw GenFailure(when (finish) {
                "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST" -> "Gemini ne safety ki wajah se jawab nahi diya. Prompt badal ke try karo."
                "MAX_TOKENS" -> "Gemini ka output limit mein khatam ho gaya aur koi code nahi mila. Prompt chhota karke try karo."
                else -> "Gemini ne khaali response diya (${finish.ifBlank { "no reason" }}). Dobara try karo."
            })
        }
        return GeminiResult(sb.toString(), finish)
    }

    private fun friendly(code: Int, msg: String): String = when {
        code == 401 || code == 403 || msg.contains("api key", true) ->
            "API key reject ho gayi: $msg\nAI Studio (aistudio.google.com/apikey) se nayi key banao aur ☰ > Gemini API Key me save karo."
        code == 404 -> "Coding model '${ApiConfig.CODING_MODEL}' is key/project pe available nahi hai: $msg\nApiConfig.CODING_MODEL me available text model likho."
        code == 429 -> "Gemini quota khatam: $msg\nNayi API key add karo (comma se alag), ya thodi der / kal try karo."
        code in 500..599 -> "Gemini server abhi busy hai (HTTP $code). Thodi der baad dobara try karo."
        else -> "Gemini error (HTTP $code): $msg"
    }

    private fun apiKey(ctx: Context): String {
        val p = ctx.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
        val saved = p.getString("gemini_api_key", "").orEmpty()
        val raw = if (UltronLiveClient.sanitizeKey(saved).isNotBlank()) saved else ApiConfig.GEMINI_API_KEY
        return UltronLiveClient.sanitizeKey(raw)
    }

    private fun redact(s: String, keys: List<String>): String {
        var out = s
        for (k in keys) if (k.length >= 8) out = out.replace(k, "***")
        return out.take(400)
    }

    private fun redact(s: String, key: String): String {
        var out = s
        if (key.length >= 8) out = out.replace(key, "***")
        return out.take(400)
    }

    // ================================================================= prompt

    private fun buildPrompt(request: String, base: Map<String, String>?): String {
        val sb = StringBuilder()
        sb.append("You are Ultron Coding, an expert front-end engineer and UI designer. Build exactly what the user asks as a complete, WORKING web project using only HTML, CSS and JavaScript.\n")
        sb.append("The request may be in English, Hindi or Hinglish. Understand it, but write code, identifiers and on-screen text in clear English unless the user asks for another language.\n\n")
        sb.append("OUTPUT FORMAT (strict, parsed by a program):\n")
        sb.append("- Output ONLY files. No explanations, no markdown, no code fences.\n")
        sb.append("- Each file: a line `<<<FILE: path>>>`, then the complete file content, then a line `<<<END FILE>>>`.\n")
        sb.append("- After the last file output a line `<<<END PROJECT>>>`.\n")
        sb.append("- Always include index.html. Use style.css and script.js for most projects and link them with relative paths (`<link rel=\"stylesheet\" href=\"style.css\">`, `<script src=\"script.js\"></script>` at the end of body). Add extra .html/.css/.js/.json/.svg files only when really needed (max 8 files, no subfolders unless essential). No binary files.\n\n")
        sb.append("QUALITY RULES:\n")
        sb.append("- Every file must be COMPLETE. Never write placeholders such as \"...\", \"rest of code\" or \"TODO\". Never leave a file half-written.\n")
        sb.append("- No external dependencies: no CDN libraries, no web fonts, no remote images. Use a system font stack, inline SVG, CSS gradients and emoji instead.\n")
        sb.append("- Responsive, mobile-first layout with the viewport meta tag. Use CSS variables for a consistent palette, a clear type scale and spacing scale, subtle smooth animations, and respect prefers-reduced-motion.\n")
        sb.append("- Everything visible must work: buttons, menus, forms (with validation and a success state), tabs, filters, carts, modals. No dead links or decorative-only buttons.\n")
        sb.append("- Websites: modern, professional, polished design with real-looking content (no lorem ipsum).\n")
        sb.append("- Browser games: real gameplay with a requestAnimationFrame loop, keyboard AND touch controls (on-screen buttons or swipe), scoring, game over and restart, canvas that fits the screen.\n")
        sb.append("- Wrap any localStorage use in try/catch. Keep code readable and commented only where useful.\n\n")
        if (base != null && base.isNotEmpty()) {
            sb.append("CURRENT PROJECT FILES:\n")
            for ((path, content) in base) sb.append("<<<FILE: ").append(path).append(">>>\n").append(content.trimEnd('\n')).append("\n<<<END FILE>>>\n")
            sb.append("<<<END PROJECT>>>\n\n")
            sb.append("CHANGE REQUEST: ").append(request).append("\n\n")
            sb.append("Apply the change request to the project above. Output EVERY file of the updated project in full (unchanged files too), in the strict format.\n")
        } else {
            sb.append("USER REQUEST: ").append(request).append("\n")
        }
        return sb.toString()
    }

    // ================================================================= parsing / verification

    class Parsed(val files: LinkedHashMap<String, String>, val unclosed: List<String>, val skipped: List<String>, val sawEndProject: Boolean)

    private val FILE_START = Regex("<<<FILE:\\s*([^\\n>]+?)\\s*>>>[ \\t]*\\r?\\n?")
    private const val FILE_END = "<<<END FILE>>>"
    private const val PROJECT_END = "<<<END PROJECT>>>"

    fun safePath(p: String): String? {
        var s = p.trim().replace('\\', '/').removePrefix("./").trimStart('/')
        if (s.isEmpty() || s.length > MAX_PATH || s.contains("..") || s.contains("//")) return null
        if (!Regex("^[A-Za-z0-9._/-]+$").matches(s)) return null
        val ext = s.substringAfterLast('.', "").lowercase()
        if (ext !in ALLOWED_EXT) return null
        if (s.count { it == '/' } > 2) return null
        return s
    }

    private fun stripFences(text: String): String {
        var t = text.trim('\r', '\n')
        val lines = t.split("\n").toMutableList()
        if (lines.isNotEmpty() && lines.first().trim().startsWith("```")) lines.removeAt(0)
        if (lines.isNotEmpty() && lines.last().trim() == "```") lines.removeAt(lines.lastIndex)
        t = lines.joinToString("\n")
        return t.trimEnd() + "\n"
    }

    fun parse(raw: String): Parsed {
        val files = LinkedHashMap<String, String>()
        val unclosed = ArrayList<String>()
        val skipped = ArrayList<String>()
        val endProject = raw.contains(PROJECT_END)
        val starts = FILE_START.findAll(raw).toList()
        for ((i, m) in starts.withIndex()) {
            val rawPath = m.groupValues[1]
            val contentStart = m.range.last + 1
            val nextStart = if (i + 1 < starts.size) starts[i + 1].range.first else raw.length
            val endIdx = raw.indexOf(FILE_END, contentStart)
            val closed = endIdx >= 0 && endIdx < nextStart
            var body = if (closed) raw.substring(contentStart, endIdx) else raw.substring(contentStart, nextStart)
            if (!closed) body = body.substringBefore(PROJECT_END)
            val path = safePath(rawPath)
            if (path == null || files.size >= MAX_FILES) { skipped.add(rawPath); continue }
            files[path] = stripFences(body)
            if (!closed) unclosed.add(path)
        }
        if (files.isEmpty()) {
            // Model ignored the format: accept one fenced HTML document as index.html.
            val fence = Regex("(?s)```(?:html|HTML)?\\s*\\n(.*?)(?:```|$)").find(raw)
            val doc = (fence?.groupValues?.get(1) ?: raw).trim()
            if (doc.contains("<html", true) || doc.contains("<!doctype", true)) {
                files["index.html"] = doc + "\n"
                if (!doc.contains("</html>", true)) unclosed.add("index.html")
            }
        }
        return Parsed(files, unclosed, skipped, endProject)
    }

    /** Returns null when the project is complete, otherwise the user-facing reason it is not. */
    private fun verify(p: Parsed, finish: String): String? {
        if (p.files.isEmpty()) return "Gemini ke response mein koi usable code file nahi mili. Prompt thoda specific karke dobara try karo."
        val index = p.files["index.html"]
        if (index == null) return "index.html generate nahi hui. Partial output save hai (status par tap karke dekho)."
        if (p.unclosed.isNotEmpty()) {
            return "Output adhoora reh gaya (incomplete: ${p.unclosed.joinToString(", ")}). Partial output save hai, status par tap karke editor mein dekho; fir Update se complete karwao."
        }
        if (!index.contains("</html>", true)) return "index.html adhoori hai (</html> missing). Partial output save hai, dobara Generate karo."
        if (finish == "MAX_TOKENS") return "Output limit tak pahunch gaya, isliye project complete nahi maana gaya. Prompt chhota karo ya Update se continue karo."
        if (finish == "SAFETY" || finish == "RECITATION") return "Gemini ne output beech mein rok diya ($finish). Project complete nahi hai."
        return null
    }

    // ================================================================= helpers

    private fun setStage(s: Stage, d: String) {
        val apply = Runnable {
            stage = s
            detail = d
            if (!isBusy) appCtx?.let { LiveCodeOverlay.hide(it) }
            listener?.invoke()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else ui.post(apply)
    }
}
