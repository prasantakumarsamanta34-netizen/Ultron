package com.ultron.assistant

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Reads the PUBLIC web page of the profile/channel links saved in Creator Hub and builds a short factual summary
 * (name, description, follower/subscriber counts when the page exposes them, recent post/video titles).
 *
 * Limits (be honest about them in the UI): no login, no official API keys. YouTube and Telegram public pages usually work.
 * Facebook and Instagram often show only a login wall or a short preview; then only title/description are available.
 * Nothing is posted anywhere. All text read from a page is untrusted data.
 */
object SocialAnalyzer {
    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private const val PREVIEW_UA = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"
    private const val MAX_BYTES = 1_800_000

    val PLATFORMS = listOf("youtube", "telegram", "facebook", "instagram")

    private fun savedLink(context: Context, platform: String): String =
        context.getSharedPreferences("ultron_settings", Context.MODE_PRIVATE)
            .getString("social_$platform", "").orEmpty().trim()

    /** Same normalisation rules as the Creator Hub "open" buttons. Returns null for unusable input. */
    fun normalize(platform: String, rawIn: String): String? {
        val raw = rawIn.trim()
        if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) return raw
        if (raw.startsWith("@")) {
            val h = raw.removePrefix("@")
            if (h.isEmpty()) return null
            return when (platform) {
                "youtube" -> "https://www.youtube.com/@$h"
                "instagram" -> "https://www.instagram.com/$h"
                "facebook" -> "https://www.facebook.com/$h"
                "telegram" -> "https://t.me/$h"
                else -> null
            }
        }
        return "https://$raw"
    }

    /** Runs on the caller's (background) thread. [only] = one platform name, or null/"all" for every saved link. */
    fun analyze(context: Context, only: String?): String {
        if (!LicenseManager.isUnlocked(context)) return LicenseConfig.LOCKED_NOTICE
        val wanted = if (only.isNullOrBlank() || only.equals("all", true)) PLATFORMS else listOf(only.trim().lowercase())
        val out = StringBuilder()
        var any = false
        for (p in wanted) {
            if (p !in PLATFORMS) { out.append("• $p: ye platform supported nahi hai\n\n"); continue }
            val raw = savedLink(context, p)
            if (raw.isEmpty()) continue
            any = true
            val url = normalize(p, raw)
            out.append("● ").append(p.uppercase()).append("  (").append(raw).append(")\n")
            if (url == null) { out.append("  Link sahi nahi hai (space ya galat format).\n\n"); continue }
            val text = try {
                when (p) {
                    "youtube" -> youtube(url)
                    "telegram" -> telegram(url)
                    else -> ogPreview(url)
                }
            } catch (e: Exception) {
                "Page load nahi hua: ${e.message ?: e.javaClass.simpleName}. Internet ya link check karo."
            }
            out.append(text.trim().prependIndent("  ")).append("\n\n")
        }
        if (!any) return "Koi saved link nahi mila. Creator Hub me YouTube / Telegram / Facebook / Instagram link save karo."
        out.append("Note: ye sirf public page se padha gaya hai (login ya official API ke bina). Jo number page me nahi dikha wo yahan nahi hai.")
        return out.toString().trim()
    }

    // ------------------------------------------------------------------ fetching + parsing helpers

    private fun fetch(url: String, ua: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", "CONSENT=YES+1; SOCS=CAI")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val stream = resp.body?.byteStream() ?: return ""
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (buf.size() < MAX_BYTES) {
                val n = stream.read(chunk)
                if (n < 0) break
                buf.write(chunk, 0, n)
            }
            return buf.toString("UTF-8")
        }
    }

    private fun decode(s: String): String {
        var t = s
        t = Regex("\\\\u([0-9a-fA-F]{4})").replace(t) { m -> m.groupValues[1].toInt(16).toChar().toString() }
        t = t.replace("\\n", " ").replace("\\\"", "\"").replace("\\/", "/").replace("\\\\", "\\")
        t = t.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        t = Regex("&#(\\d+);").replace(t) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: "" }
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun stripTags(s: String): String = decode(s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ").replace(Regex("<[^>]+>"), " "))

    private fun meta(html: String, prop: String): String? {
        val a = Regex("<meta[^>]+(?:property|name)=[\"']$prop[\"'][^>]*content=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE).find(html)
        val b = Regex("<meta[^>]+content=[\"']([^\"']*)[\"'][^>]*(?:property|name)=[\"']$prop[\"']", RegexOption.IGNORE_CASE).find(html)
        return (a ?: b)?.groupValues?.get(1)?.let { decode(it) }?.takeIf { it.isNotBlank() }
    }

    private fun clip(s: String, n: Int) = if (s.length <= n) s else s.take(n - 1) + "…"

    // ------------------------------------------------------------------ Facebook / Instagram (public preview tags only)

    private fun ogPreview(url: String): String {
        val html = fetch(url, PREVIEW_UA)
        val title = meta(html, "og:title")
        val desc = meta(html, "og:description") ?: meta(html, "description")
        if (title == null && desc == null) {
            return "Public preview nahi mila (page login maang raha hai ya profile private hai)."
        }
        val sb = StringBuilder()
        if (title != null) sb.append("Naam/Title: ").append(clip(title, 120)).append('\n')
        if (desc != null) sb.append("Description: ").append(clip(desc, 400)).append('\n')
        if (title != null && title.contains("log in", true) || title != null && title.contains("login", true)) {
            sb.append("(Ye login page ka title lag raha hai: asli profile data public nahi hai.)\n")
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ Telegram (public channels: t.me/s/<name>)

    private fun telegramName(url: String): String? {
        val m = Regex("(?:t\\.me|telegram\\.me|telegram\\.dog)/(?:s/)?([A-Za-z0-9_]{4,})", RegexOption.IGNORE_CASE).find(url)
        val name = m?.groupValues?.get(1) ?: return null
        return if (name.equals("joinchat", true) || name.equals("addstickers", true)) null else name
    }

    private fun telegram(url: String): String {
        val name = telegramName(url)
            ?: return "Ye Telegram link public channel/profile ka nahi lag raha (invite link private hota hai, analyse nahi ho sakta)."
        val html = fetch("https://t.me/s/$name", BROWSER_UA)
        if (!html.contains("tgme_channel_info") && !html.contains("tgme_widget_message")) {
            val t = meta(html, "og:title")
            val d = meta(html, "og:description")
            return buildString {
                append("Is link ka public channel preview nahi mila (profile/bot ya private channel ho sakta hai).\n")
                if (t != null) append("Title: ").append(clip(t, 100)).append('\n')
                if (d != null) append("Description: ").append(clip(d, 300)).append('\n')
            }
        }
        val sb = StringBuilder()
        Regex("tgme_channel_info_header_title[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL).find(html)?.let {
            sb.append("Channel: ").append(clip(stripTags(it.groupValues[1]), 100)).append('\n')
        }
        Regex("tgme_channel_info_counter\"?>\\s*<span class=\"counter_value\">(.*?)</span>\\s*<span class=\"counter_type\">(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).forEach { sb.append(stripTags(it.groupValues[2])).append(": ").append(stripTags(it.groupValues[1])).append('\n') }
        Regex("tgme_channel_info_description[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL).find(html)?.let {
            sb.append("Description: ").append(clip(stripTags(it.groupValues[1]), 300)).append('\n')
        }
        val posts = Regex("tgme_widget_message_text[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL).findAll(html)
            .map { stripTags(it.groupValues[1]) }.filter { it.isNotBlank() }.toList().takeLast(5)
        val views = Regex("tgme_widget_message_views\">([^<]+)<").findAll(html).map { it.groupValues[1] }.toList().takeLast(5)
        if (posts.isNotEmpty()) {
            sb.append("Recent posts (latest last):\n")
            posts.forEachIndexed { i, p ->
                val v = views.getOrNull(views.size - posts.size + i)
                sb.append("- ").append(clip(p, 160)).append(if (v != null) "  [views: $v]" else "").append('\n')
            }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ YouTube (public channel page + /videos)

    private fun youtube(urlIn: String): String {
        val base = urlIn.substringBefore('?').trimEnd('/')
            .removeSuffix("/videos").removeSuffix("/featured").removeSuffix("/about")
        val home = fetch(base, BROWSER_UA)
        val title = meta(home, "og:title")
        val desc = meta(home, "og:description")
        val subs = Regex("\"([0-9][0-9.,]*\\s?[KMBkmb]?)\\s+subscribers?\"").find(home)?.groupValues?.get(1)
        val vids = Regex("\"([0-9][0-9,]*)\\s+videos?\"").find(home)?.groupValues?.get(1)
        if (title == null && subs == null) {
            return "YouTube channel page padha nahi ja saka (link galat ho sakta hai ya YouTube ne page block kiya)."
        }
        val sb = StringBuilder()
        if (title != null) sb.append("Channel: ").append(clip(title, 100)).append('\n')
        if (subs != null) sb.append("Subscribers: ").append(subs).append('\n')
        if (vids != null) sb.append("Total videos: ").append(vids).append('\n')
        if (desc != null) sb.append("Description: ").append(clip(desc, 300)).append('\n')
        val list = try {
            val vp = fetch("$base/videos", BROWSER_UA)
            val items = ArrayList<String>()
            Regex("\"videoRenderer\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"").findAll(vp).forEach { m ->
                if (items.size >= 8) return@forEach
                val chunk = vp.substring(m.range.first, minOf(vp.length, m.range.first + 2500))
                val t = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"(.*?)\"\\}").find(chunk)?.groupValues?.get(1)?.let { decode(it) }
                val v = Regex("\"viewCountText\":\\{\"simpleText\":\"(.*?)\"").find(chunk)?.groupValues?.get(1)?.let { decode(it) }
                val d = Regex("\"publishedTimeText\":\\{\"simpleText\":\"(.*?)\"").find(chunk)?.groupValues?.get(1)?.let { decode(it) }
                if (t != null) items += "- ${clip(t, 90)}" + listOfNotNull(v, d).joinToString(prefix = " [", postfix = "]").let { if (v == null && d == null) "" else it }
            }
            items
        } catch (_: Exception) { emptyList<String>() }
        if (list.isNotEmpty()) {
            sb.append("Recent videos:\n")
            list.forEach { sb.append(it).append('\n') }
        } else {
            sb.append("(Recent videos ki list page se nahi mili.)\n")
        }
        return sb.toString()
    }
}
