package com.ultron.assistant

import org.json.JSONArray

/**
 * Decides whether a piece of recognised speech is the wake word "Hey Ultron" (or just "Ultron") and returns the words that
 * follow it (the first command). Exact spellings the speech engine produces for "Ultron" are accepted.
 *
 * No voice print and no custom wake name: anybody saying "Hey Ultron" wakes Ultron.
 */
object WakeMatcher {
    const val DEFAULT_NAME = "Hey Ultron"

    /**
     * true = Ultron wakes ONLY on "Hey/Hi/Hello/Ok Ultron" (a greeting word + Ultron at the START of the sentence).
     * A bare "Ultron" (also inside normal talk: "Ultron ko bolo ...") does not wake. Set false to also accept a bare "Ultron".
     */
    const val REQUIRE_HEY = true

    private val ULTRON = Regex(
        "(?<![\\p{L}])(ultron|altron|ultrone|ultran|ultra|अल्ट्रॉन|अल्ट्रोन)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )
    private val FILLERS = setOf("hey", "hay", "hi", "hello", "ok", "okay", "oye", "are", "arre", "ae", "o", "हे", "हाय", "ओके", "अरे", "सुनो", "suno")

    /**
     * Returns the command after the wake word (possibly ""), or null when the wake word was not said.
     * [words] = recogniser word timings (final results only), used as a sanity check against clicks / noise.
     */
    fun match(heard: String, words: JSONArray? = null): String? {
        val text = heard.trim().replace(Regex("\\b(ultra|al) (on|tron|run)\\b", RegexOption.IGNORE_CASE), "ultron")
        if (text.isEmpty() || text == "[unk]") return null
        val toks = tokens(text)
        if (toks.isEmpty()) return null
        var i = 0
        while (i < toks.size && i < 2 && toks[i].lowercase() in FILLERS) i++
        if (i >= toks.size) return null
        if (REQUIRE_HEY && i == 0) return null     // no greeting word before "Ultron" -> not the wake phrase

        val tok = toks[i]
        if (!ULTRON.matches(tok)) return null
        if (words != null && words.length() > 0) {
            for (k in 0 until words.length()) {
                val w = words.optJSONObject(k) ?: continue
                if (!w.optString("word").equals(tok, true)) continue
                val dur = w.optDouble("end", 0.0) - w.optDouble("start", 0.0)
                val conf = w.optDouble("conf", 1.0)
                if (dur < 0.04 || dur > 2.5) return null      // only an obvious click / very long sound
                if (conf in 0.0001..0.2) return null
                break
            }
        }
        return after(toks, i + 1)
    }

    private fun after(toks: List<String>, from: Int): String =
        if (from >= toks.size) "" else toks.subList(from, toks.size).joinToString(" ")

    private fun tokens(s: String): List<String> =
        s.trim().split(Regex("[\\s,.!?;:\\-]+")).filter { it.isNotEmpty() }
}
