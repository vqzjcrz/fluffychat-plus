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

    // Discord role mention from the bridge: <font color="#rrggbb"><strong>@Role</strong></font>
    private val roleMention = Regex(
        "<font\\s+color=[\"']#([0-9a-fA-F]{6})[\"']>\\s*<strong>(@[^<]*)</strong>\\s*</font>",
        RegexOption.IGNORE_CASE,
    )

    // Link to a bridged channel's room: show it as #channel.
    private val roomLink = Regex(
        "(<a\\s+href=[\"']https://matrix\\.to/#/![^\"']*[\"'][^>]*>)\\s*#?([^<]*?)\\s*(</a>)",
        RegexOption.IGNORE_CASE,
    )

    // Mentions the bridge couldn't resolve come through as Discord's raw tags.
    // (written either escaped or as-is, depending on where they fall in the message)
    private val rawChannelNamed = Regex("(?:&lt;|<)#\\d+:\\d+:([^&<>]+)(?:&gt;|>)")
    private val rawChannel = Regex("(?:&lt;|<)#\\d+(?:&gt;|>)")
    private val rawRole = Regex("(?:&lt;|<)@(?:&amp;|&)\\d+(?:&gt;|>)")
    private val rawUser = Regex("(?:&lt;|<)@!?\\d+(?:&gt;|>)")

    /**
     * Tidies a bridged message's mentions for display:
     * - people: the name they use in this chat (server nickname) instead of their account name;
     * - roles: readable (roles without a color get the mention color, like Discord);
     * - channels: shown as #channel;
     * - anything the bridge couldn't resolve: #unknown-channel / @unknown-role instead of raw IDs.
     */
    fun rewriteMentions(html: String, roomId: String?, mentionColor: String): String {
        var out = html
        if (roomId != null && out.contains("matrix.to/#/@")) {
            out = mentionLink.replace(out) { m ->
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
        if (out.contains("<font", ignoreCase = true)) {
            out = roleMention.replace(out) { m ->
                val color = if (m.groupValues[1] == "000000") mentionColor else "#" + m.groupValues[1]
                "<font color=\"$color\"><strong>${m.groupValues[2]}</strong></font>"
            }
        }
        if (out.contains("matrix.to/#/!")) {
            out = roomLink.replace(out) { m -> m.groupValues[1] + "#" + m.groupValues[2] + m.groupValues[3] }
        }
        if (out.contains("&lt;#") || out.contains("&lt;@") || out.contains("<#") || out.contains("<@")) {
            out = rawChannelNamed.replace(out) { "<strong>#${it.groupValues[1]}</strong>" }
            out = rawChannel.replace(out, "<strong>#unknown-channel</strong>")
            out = rawRole.replace(out, "<font color=\"$mentionColor\"><strong>@unknown-role</strong></font>")
            out = rawUser.replace(out, "<strong>@unknown-user</strong>")
        }
        return out
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
