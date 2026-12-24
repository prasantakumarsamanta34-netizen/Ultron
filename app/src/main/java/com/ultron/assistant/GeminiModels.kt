package com.ultron.assistant

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Finds which Gemini text models THIS API key can really use. Model names change or get retired,
 * so a single hard-coded name is the most common reason for "AI not replying" / "coding failed".
 */
object GeminiModels {
    private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    @Volatile private var cache: List<String> = emptyList()
    @Volatile private var cacheAt = 0L
    @Volatile var goodCoding: String? = null

    fun discover(key: String): List<String> {
        val now = System.currentTimeMillis()
        if (cache.isNotEmpty() && now - cacheAt < 6 * 3600_000L) return cache
        return try {
            val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
                .header("x-goog-api-key", key).get().build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return emptyList()
                val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("models") ?: return emptyList()
                val out = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val name = m.optString("name").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                    var ok = false
                    for (j in 0 until methods.length()) if (methods.optString(j) == "generateContent") ok = true
                    if (!ok || !name.startsWith("gemini", true)) continue
                    if (Regex("(?i)live|tts|image|audio|embed|robotics|computer|learnlm|gemma").containsMatchIn(name)) continue
                    out.add(name)
                }
                // newest first; "pro" is slower, so flash models come before pro ones
                out.sortWith(compareBy<String> { if (it.contains("flash", true) && !it.contains("lite", true)) 0 else 1 }.thenByDescending { it })
                cache = out; cacheAt = now
                out
            }
        } catch (_: Exception) { emptyList() }
    }

    /** Models for Coding mode: configured model first, then what the key really offers. */
    fun codingCandidates(key: String): List<String> =
        (listOfNotNull(goodCoding, ApiConfig.CODING_MODEL) + discover(key).take(6) + listOf("gemini-flash-latest", "gemini-2.5-flash"))
            .distinct().take(8)
}


/**
 * Several API keys (comma / new-line separated) + quota awareness.
 * A key/model that returns 429 (quota) is skipped for a short time so the NEXT message goes straight to a working one.
 */
object GeminiKeys {
    fun parse(raw: String): List<String> =
        raw.split(Regex("[,;|\\r\\n]+"))
            .map { t -> t.filterNot { it.isWhitespace() || it == '"' || it == '\'' || it == '`' }.let { if (it.startsWith("key=", true)) it.substring(4) else it } }
            .filter { it.length >= 20 && !it.startsWith("PASTE_") }
            .distinct()

    fun all(ctx: Context): List<String> {
        val saved = ctx.applicationContext.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).getString("gemini_api_key", "").orEmpty()
        val l = parse(saved)
        return if (l.isNotEmpty()) l else parse(ApiConfig.GEMINI_API_KEY)
    }

    private val blocked = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun now() = System.currentTimeMillis()
    private fun kid(key: String) = key.takeLast(8)

    fun isBlocked(key: String, model: String): Boolean {
        val t = now()
        return t < (blocked[kid(key) + "|" + model] ?: 0L) || t < (blocked[kid(key) + "|*"] ?: 0L) || t < (blocked["*|" + model] ?: 0L)
    }

    fun clearBlocks() = blocked.clear()

    /** Remember why a (key, model) failed so we do not hammer it. */
    fun noteError(key: String, model: String, code: Int, msg: String) {
        val t = now()
        when {
            code == 429 -> blocked[kid(key) + "|" + model] = t + (if (msg.contains("per day", true) || msg.contains("PerDay", true)) 20 * 60_000L else 30_000L)
            code == 401 || code == 403 || msg.contains("api key", true) -> blocked[kid(key) + "|*"] = t + 10 * 60_000L
            code == 404 || (code == 400 && Regex("(?i)model|not found|not supported").containsMatchIn(msg)) -> blocked["*|" + model] = t + 6 * 3600_000L
        }
    }

    fun short(model: String) = model.removePrefix("gemini-")
}
