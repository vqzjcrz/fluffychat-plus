package app.switchboard.core

import org.json.JSONObject

/**
 * A reel reposted by the reels hub (or bridged straight from Instagram), read the same way
 * everywhere: the reel card, notifications, the chat list and the widget.
 *
 * The hub writes the caption as:
 *   🎞️ Joshua M · Squad        <- who sent it · which chat (DM for one-to-one)
 *   caption text…
 *   [https://instagram.com/reel/…](https://instagram.com/reel/…?id=…)   <- link(s), dropped
 *   💬 lmao this is you        <- what they wrote with the reel
 */
data class ReelInfo(
    val url: String,
    /** The friend who sent it, from the hub's header; null when there's no header. */
    val author: String?,
    /** Group chat it came from; null for DMs. */
    val origin: String?,
    val note: String,
    val caption: String,
) {
    /** One line for notifications and previews: what they said, else the caption, else "Sent a reel". */
    fun line(): String {
        val first = caption.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val main = note.ifBlank { if (first.length > 80) first.take(79).trimEnd() + "…" else first }.ifBlank { "Sent a reel" }
        return if (origin != null) "$main · in $origin" else main
    }

    /** For the chat list and widget, where the sender shown is the hub: "Joshua M: …". */
    fun preview(): String {
        val who = author ?: return line()
        val hasText = note.isNotBlank() || caption.isNotBlank()
        return if (hasText) "$who: ${line()}" else "$who sent a reel" + (origin?.let { " · in $it" } ?: "")
    }
}

object ReelParse {
    val reelUrl = Regex("instagram\\.com/(?:[^/?#\\s]+/)?(?:reels?|p|tv)/", RegexOption.IGNORE_CASE)
    private val hubHeader = Regex("^\\x{1F39E}\\x{FE0F}?\\s*")
    private val instaMarkdownLink = Regex("\\[[^\\]]*]\\([^)\\s]*instagram\\.com[^)\\s]*\\)", RegexOption.IGNORE_CASE)
    private val instaBareLink = Regex("(?:https?://)?(?:www\\.)?instagram\\.com/\\S*", RegexOption.IGNORE_CASE)
    private const val NOTE = "\uD83D\uDCAC"

    /** From a raw event's JSON (as a push gives it). Only m.video events with a reel link count. */
    fun fromRaw(rawEvent: String?): ReelInfo? {
        if (rawEvent.isNullOrEmpty()) return null
        val content = runCatching {
            JSONObject(rawEvent).optJSONObject("content")?.let { it.optJSONObject("m.new_content") ?: it }
        }.getOrNull() ?: return null
        return fromContent(content)
    }

    /** From an event's content (m.new_content already unwrapped). */
    fun fromContent(content: JSONObject): ReelInfo? {
        val msgtype = content.optString("msgtype")
        if (msgtype.isNotEmpty() && msgtype != "m.video") return null
        val url = content.optString("external_url")
        if (url.isEmpty() || !reelUrl.containsMatchIn(url)) return null
        val body = content.optString("body")
        val filename = content.optString("filename").ifEmpty { null }
        // Bridged videos without a caption use the file name as the body.
        val text = if (body.isNotEmpty() && filename != null && filename != body) body else ""
        return parse(url, text)
    }

    /** From caption text alone (chat list, where there's no raw event): needs the hub's header. */
    fun fromCaption(caption: String?): ReelInfo? {
        if (caption.isNullOrBlank() || !hubHeader.containsMatchIn(caption)) return null
        val url = instaBareLink.find(caption)?.value.orEmpty()
        return parse(url, caption)
    }

    private fun parse(url: String, text: String): ReelInfo {
        var lines = if (text.isEmpty()) emptyList() else text.split('\n')
        var author: String? = null
        var origin: String? = null
        if (lines.isNotEmpty() && hubHeader.containsMatchIn(lines.first())) {
            val header = lines.first().replace(hubHeader, "").trim()
            val sep = header.lastIndexOf(" · ")
            if (sep > 0) { author = header.substring(0, sep).trim(); origin = header.substring(sep + 3).trim() } else author = header
            lines = lines.drop(1)
        }
        val note = lines.filter { it.trimStart().startsWith(NOTE) }
            .joinToString("\n") { it.trimStart().removePrefix(NOTE).trim() }
        val caption = lines.filterNot { it.trimStart().startsWith(NOTE) }
            .map { it.replace(instaMarkdownLink, "").replace(instaBareLink, "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        return ReelInfo(
            url = url,
            author = author?.ifBlank { null },
            origin = origin?.takeIf { it.isNotBlank() && !it.equals("DM", ignoreCase = true) },
            note = note,
            caption = caption,
        )
    }
}
