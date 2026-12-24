package com.ultron.assistant

/**
 * Pure (Android-free) decision rules for the Instagram Story upload flow used by AutomationEngine.postStory().
 * Everything here works on plain strings so it can be unit-tested on a JVM without a device.
 *
 * Safety principles:
 *  - a control is only accepted when its label matches a Story-specific label AND it is not subscription related;
 *  - generic "next" / "share" are accepted only when the screen context proves we are inside the Story composer;
 *  - a paywall is declared only on a COMBINATION of signals, never on a single word such as "Meta Verified".
 */
object StoryFlowRules {

    enum class Control { PUBLISH, NEXT, SHARE }

    /** Lower-cases, collapses whitespace and strips trailing punctuation so "Your Story " == "your story". */
    fun normalize(raw: String?): String =
        (raw ?: "").lowercase().replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
            .trimEnd('.', '…', ':', '!', ',', ' ')

    private val PUBLISH_LABELS = setOf(
        "your story", "your stories", "add to your story", "share to your story", "share to story",
        "share to stories", "share now", "share story", "add to story",
        "आपकी स्टोरी", "अपनी स्टोरी", "स्टोरी पर साझा करें", "आपकी स्टोरी में जोड़ें"
    )
    private val NEXT_LABELS = setOf("next", "अगला")
    private val SHARE_LABELS = setOf("share", "शेयर करें", "साझा करें")

    /** Words that make a control subscription / Meta Verified / paid-upgrade related. Never clickable by the Story flow. */
    private val FORBIDDEN_WORDS = listOf(
        "subscribe", "subscription", "meta verified", "get verified", "verified badge", "upgrade", "membership",
        "free trial", "premium"
    )
    private val FORBIDDEN_ID_PARTS = listOf(
        "subscri", "verified", "paywall", "upsell", "upgrade", "membership", "premium", "billing", "purchase", "payment"
    )
    /** View-id fragments that mean the node belongs to the home feed / stories tray / DM / comments, not the composer. */
    private val NON_COMPOSER_ID_PARTS = listOf(
        "row_feed", "tray", "comment", "tab_bar", "direct_thread", "profile_header"
    )

    fun isForbiddenControl(labels: List<String>, viewId: String?): Boolean {
        val id = normalize(viewId)
        if (FORBIDDEN_ID_PARTS.any { id.contains(it) }) return true
        return labels.any { l -> val n = normalize(l); FORBIDDEN_WORDS.any { n.contains(it) } }
    }

    fun isNonComposerId(viewId: String?): Boolean {
        val id = normalize(viewId)
        return id.isNotEmpty() && NON_COMPOSER_ID_PARTS.any { id.contains(it) }
    }

    /** Which Story control (if any) a single label represents. Exact (normalised) matches only. */
    fun classifyLabel(label: String?): Control? {
        val n = normalize(label)
        if (n.isEmpty()) return null
        return when (n) {
            in PUBLISH_LABELS -> Control.PUBLISH
            in NEXT_LABELS -> Control.NEXT
            in SHARE_LABELS -> Control.SHARE
            else -> null
        }
    }

    // ---------------------------------------------------------------- screen context

    private val COMPOSER_MARKERS = listOf(
        "close friends", "your story", "share to", "add to your story", "text", "stickers", "sticker", "effects",
        "draw", "music", "mention", "tag people", "add location", "who can see", "story settings", "save to camera roll",
        "आपकी स्टोरी", "क्लोज़ फ़्रेंड्स", "close friends"
    )
    private val FEED_MARKERS = listOf("home", "reels", "search and explore", "messages", "direct", "profile", "creation tab", "new post")

    /** Texts (lower-case, normalised) of everything visible on screen. */
    fun hasComposerContext(texts: List<String>): Boolean {
        val set = texts.map { normalize(it) }
        // Needs at least two distinct editor/share signals, or one very specific one.
        val strong = set.any { it == "close friends" || it == "share to your story" || it == "add to your story" || it == "who can see your story" }
        val hits = COMPOSER_MARKERS.count { m -> set.any { it == m } }
        return strong || hits >= 2
    }

    /** Home feed / profile tab bar visible => not inside the Story composer. */
    fun looksLikeHomeFeed(texts: List<String>): Boolean {
        val set = texts.map { normalize(it) }
        val hits = FEED_MARKERS.count { m -> set.any { it == m || it.startsWith("$m,") || it.startsWith("$m tab") } }
        return hits >= 3 && !hasComposerContext(texts)
    }

    private val ERROR_MARKERS = listOf(
        "couldn't share", "could not share", "couldn't post", "try again", "something went wrong", "failed to share",
        "upload failed", "can't share", "isn't available", "not available right now"
    )

    fun errorText(texts: List<String>): String? {
        for (t in texts) {
            val n = normalize(t)
            if (n.length <= 160 && ERROR_MARKERS.any { n.contains(it) }) return t.trim().take(120)
        }
        return null
    }

    private val PROGRESS_MARKERS = listOf("sharing", "uploading", "posting", "sending", "processing")
    fun inProgress(texts: List<String>): Boolean =
        texts.any { t -> val n = normalize(t); n.length <= 40 && PROGRESS_MARKERS.any { n.startsWith(it) } }

    // ---------------------------------------------------------------- paywall

    private val SUBSCRIPTION_TERMS = listOf(
        "meta verified", "get verified", "subscribe", "subscription", "upgrade plan", "payment required", "verified badge"
    )
    private val BILLING_SIGNALS = Regex(
        "(₹|\\$|€|£|rs\\.?)\\s?\\d|\\d\\s?(/|per )\\s?(mo|month|year|yr)|\\bper month\\b|\\bbilled\\b|\\bfree trial\\b|\\bcancel anytime\\b|\\bauto-?renew",
        RegexOption.IGNORE_CASE
    )
    private val PAYWALL_CTAS = setOf(
        "subscribe", "subscribe now", "get meta verified", "start free trial", "upgrade", "upgrade now", "continue to payment",
        "subscribe to meta verified"
    )

    /**
     * True only with STRONG evidence: a subscription term AND (a price/billing signal OR a paywall call-to-action button),
     * and the screen is not a normal Story composer with a confirmed publish control.
     * [visibleTexts] = all visible labels, [clickableLabels] = labels of clickable controls.
     */
    fun isPaywall(visibleTexts: List<String>, clickableLabels: List<String>): Boolean {
        val all = visibleTexts.map { normalize(it) }
        val hasTerm = all.any { t -> SUBSCRIPTION_TERMS.any { t.contains(it) } }
        if (!hasTerm) return false
        val hasBilling = visibleTexts.any { BILLING_SIGNALS.containsMatchIn(it) }
        val hasCta = clickableLabels.map { normalize(it) }.any { it in PAYWALL_CTAS }
        if (!(hasBilling || hasCta)) return false
        // A normal composer that merely shows a "Meta Verified" label next to a real publish control is NOT a paywall.
        val composerPublish = clickableLabels.any { classifyLabel(it) == Control.PUBLISH && !isForbiddenControl(listOf(it), null) } &&
            hasComposerContext(visibleTexts) && !hasCta
        return !composerPublish
    }
}
