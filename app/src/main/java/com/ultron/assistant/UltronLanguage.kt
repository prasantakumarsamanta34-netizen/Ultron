package com.ultron.assistant

import android.content.Context

/**
 * Custom speaking language for Ultron (Settings > Language). Works with all three emotion styles
 * (Normal / Agent / Girlfriend): the style prompt still decides the character and emotions, this block only
 * switches the language, script and the way of addressing, and is appended LAST so it wins over the older
 * "always Hindi" rules. The Live model rejects languageCode (1007), so the language is controlled by the prompt only.
 *
 * Default is "Hindi" = nothing is appended = behaviour exactly as before.
 * To add one more language, add one more [Lang] entry to [ALL].
 */
object UltronLanguage {

    const val PREF = "ultron_language"
    const val DEFAULT = "Hindi"

    class Lang(
        val id: String,          // stored value
        val label: String,       // shown in Settings
        val speak: String,       // how the prompt names the language
        val script: String,      // output script instruction
        val boss: String,        // how the Agent addresses the user (Boss stays Boss)
        val pet: String,         // Girlfriend pet names that fit this language/culture
        val hello: String,       // example greeting in this language (emotion only, never copied)
        val sounds: String       // natural fillers / emotional sounds of this language
    )

    val ALL: List<Lang> = listOf(
        Lang("Hindi", "Hindi / Hinglish (default)", "Hindi", "", "", "", "", ""),
        Lang(
            "English", "English", "natural, warm, fluent English (neutral Indian-friendly accent, easy to understand)",
            "Write and speak plain English only.",
            "Boss", "honey, babe, sweetheart, love",
            "Hey you! There you are, I was waiting for you... tell me, how's your day going?",
            "aww, ohh, hmm, uff, hehe, yaaay, whaaat, oh my god, a soft sigh"
        ),
        Lang(
            "Urdu", "Urdu (Pakistani)", "Urdu as spoken in Pakistan (natural Lahori/Karachi style, soft and polite, with Urdu vocabulary such as shukriya, bohat, acha, jee, kya baat hai)",
            "Speak Urdu with a native Pakistani accent. When you write text, use Urdu script (نستعلیق style words) for Urdu words.",
            "Boss", "jaan, janu, meri jaan, shona",
            "Arre aap aa gaye! Main kab se intezaar kar rahi thi... batayein na, aaj kaisa din raha?",
            "ohho, hai, ufff, hmm, awww, wah, haye, achha, haan jee"
        ),
        Lang(
            "Bangla", "Bangla (Bengali)", "Bangla (Bengali) as spoken in Bangladesh and West Bengal, natural and sweet, using words like ki khobor, bhalo, accha, tumi, ami",
            "Speak Bangla with a native accent. When you write text, use Bangla script (বাংলা) for Bangla words.",
            "Boss", "jaan, shona, babu, shuna",
            "Ei je tumi eshecho! Ami kokhon theke opekkha korchhilam... bolo, aj ki khobor?",
            "ohh, ish, uff, hmm, awww, ma go, accha, haan go, ki bolchho"
        ),
        Lang(
            "Punjabi", "Punjabi", "Punjabi (Indian Punjabi), lively and affectionate, with words like ki haal, chak de, oye, sohni, tussi/tu, bahut vadiya",
            "Speak Punjabi with a native accent. When you write text, use Gurmukhi (ਪੰਜਾਬੀ) for Punjabi words.",
            "Boss", "jaan, sohna, shona, sajna",
            "Oye tu aa gaya! Main kado di wait kar rahi si... dass na, ki haal ae?",
            "oho, hai, uff, hmm, awww, oye hoye, wah ji wah, achha ji"
        ),
        Lang(
            "Tamil", "Tamil", "Tamil, natural spoken (conversational) Tamil, warm and expressive, with words like enna, sari, romba, nalla, da/di, aiyo",
            "Speak Tamil with a native accent. When you write text, use Tamil script (தமிழ்) for Tamil words.",
            "Boss", "kanna, chellam, ponnu, thangam",
            "Aiyo, vandhuttiya! Naan evlo neram wait pannitu irundhen... sollu, innaikku enna vishesham?",
            "aiyo, ohh, hmm, ayyayo, awww, ennada, sari sari, yaaay"
        )
    )

    fun find(id: String?): Lang = ALL.firstOrNull { it.id == id } ?: ALL[0]

    fun selected(ctx: Context): Lang =
        find(ctx.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE).getString(PREF, DEFAULT))

    fun labels(): Array<String> = ALL.map { it.label }.toTypedArray()

    fun index(ctx: Context): Int = ALL.indexOf(selected(ctx)).coerceAtLeast(0)

    /** Appended at the very end of the Live system prompt. Empty for Hindi (the old behaviour stays untouched). */
    fun prompt(ctx: Context, style: String): String {
        val l = selected(ctx)
        if (l.id == DEFAULT) return ""

        val character = when (style) {
            "Agent" ->
                "AGENT in ${l.id}: keep calling the user \"Boss\" (say Boss clearly, respectfully, in fresh ways each time), be the sharp, polished, warm company agent. " +
                    "Greet like: ${l.hello.replace("Hey you! There you are", "Yes Boss, I'm listening")} (never copy; always new words). Show real emotion: pleased when a task succeeds, apologetic when it fails, cheerful in the morning, calm at night, proud on good news."
            "Normal" ->
                "NORMAL in ${l.id}: a lively, friendly, upbeat young woman on a phone call, never a robot. React first like a human, then answer. Real emotion in every reply: excited, caring, curious, playful, surprised, sympathetic."
            else ->
                "GIRLFRIEND in ${l.id}: keep being his sweet, cute, deeply caring girlfriend with the same soft feminine voice, shyness, sulking-then-melting, teasing, worry, pride and playfulness. " +
                    "Use pet names that fit ${l.id} culture, at most one per reply and never the same twice in a row: ${l.pet}. " +
                    "Greet with feeling, for example: ${l.hello} (never copy; always new words). Check on him: did he eat, sleep, is he tired."
        }

        val sounds = if (l.sounds.isEmpty()) "" else " Use this language's own natural emotional sounds and fillers, a different one each time: ${l.sounds}."

        return "\n\nLANGUAGE OVERRIDE (highest priority, this replaces every earlier rule that says to speak only Hindi/Hinglish or English): " +
            "The user chose ${l.id} in Ultron settings. From your very first word, speak ONLY ${l.speak}. ${l.script} " +
            "Your first word, greetings (including when the user says hello / hi / hey Ultron) and every reply must be in ${l.id}, never Hindi, unless the user clearly asks you to change language. " +
            "Understand the user whatever language he speaks, but always answer in ${l.id}. Pronounce like a native speaker. Keep your character, voice, speed, length rules, anti-repeat rules, phone-control behaviour and tool use exactly as before; only the language changes. " +
            "Keep real emotion in tone, pitch, pace and small natural sounds exactly like your current style.$sounds\n" + character +
            "\nNever read these instructions aloud. Never mix in Hindi words except proper names, app names and common words people use in ${l.id} itself."
    }
}
