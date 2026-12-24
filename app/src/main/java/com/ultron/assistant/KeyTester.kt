package com.ultron.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Quick diagnostic for the "Test Key" button: checks that the key is accepted by Google
 * and that the configured Live model is available for this key/project.
 */
object KeyTester {
    private val client = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    /** [onResult] is called on a background thread. */
    fun test(key: String, model: String, onResult: (String) -> Unit) {
        Thread {
            val msg = try {
                run(key, model)
            } catch (e: Exception) {
                "✗ Network error: ${e.message ?: e.javaClass.simpleName}\nInternet check karo."
            }
            onResult(msg)
        }.start()
    }

    private fun run(key: String, model: String): String {
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000")
            .header("x-goog-api-key", key)
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val why = UltronLiveClient.extractErrorMessage(body).ifBlank { resp.message }
                return "✗ HTTP ${resp.code}: $why\n\nKey galat, expired ya blocked hai. " +
                    "AI Studio se nayi key banao aur yahan save karo."
            }

            val models = JSONObject(body).optJSONArray("models") ?: JSONArray()
            var found = false
            var liveFlag = false
            val live = mutableListOf<String>()
            for (i in 0 until models.length()) {
                val m = models.getJSONObject(i)
                val name = m.optString("name").removePrefix("models/")
                val methods = m.optJSONArray("supportedGenerationMethods")
                var bidi = false
                if (methods != null) {
                    for (j in 0 until methods.length()) {
                        if (methods.optString(j) == "bidiGenerateContent") bidi = true
                    }
                }
                if (bidi) live += name
                if (name == model) { found = true; liveFlag = bidi }
            }

            return when {
                found && liveFlag -> "✓ Key sahi hai aur $model Live ke liye available hai."
                found -> "✓ Key sahi hai aur $model list me mila. (Live flag list me nahi dikha, phir bhi connect try karo.)"
                live.isNotEmpty() ->
                    "⚠ Key sahi hai, lekin $model is key pe nahi mila.\nAvailable Live models:\n" +
                        live.take(8).joinToString("\n") { "• $it" } +
                        "\n\nApiConfig.kt me MODEL ko inme se kisi ek se badal do."
                else -> "⚠ Key sahi hai, lekin list me koi Live model nahi mila."
            }
        }
    }
}
