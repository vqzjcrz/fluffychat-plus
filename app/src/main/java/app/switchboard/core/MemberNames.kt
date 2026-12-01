package app.switchboard.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * People's names as they appear in a specific chat. Bridges write mentions with the
 * person's account-wide name (a Discord username); this swaps in the name they have
 * in that chat (their server nickname), like Discord itself shows.
 */
object MemberNames {
    private val names = ConcurrentHashMap<String, String>()
    private val pending: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val _version = MutableStateFlow(0)
    /** Goes up whenever a new name arrives, so messages re-render. */
    val version: StateFlow<Int> = _version

    private val mentionLink = Regex(
        "(<a\\s+href=[\"']https://matrix\\.to/#/(@[^\"'?/]+)[^\"']*[\"'][^>]*>)(.*?)(</a>)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun get(roomId: String, userId: String): String? = names["$roomId|$userId"]

    private fun request(roomId: String, userId: String) {
        val key = "$roomId|$userId"
        if (names.containsKey(key) || !pending.add(key)) return
        Sb.matrix.scope.launch {
            val name = runCatching { Sb.matrix.room(roomId)?.memberDisplayName(userId) }.getOrNull()
            if (!name.isNullOrBlank()) {
                names[key] = name
                _version.value++
            }
        }
    }

    /** Rewrites user mentions in a message's HTML to the names used in this chat. */
    fun rewriteMentions(html: String, roomId: String?): String {
        if (roomId == null || !html.contains("matrix.to/#/@")) return html
        return mentionLink.replace(html) { m ->
            val userId = java.net.URLDecoder.decode(m.groupValues[2], "UTF-8")
            val name = get(roomId, userId)
            if (name == null) {
                request(roomId, userId)
                m.value
            } else {
                m.groupValues[1] + escape(name) + m.groupValues[4]
            }
        }
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
