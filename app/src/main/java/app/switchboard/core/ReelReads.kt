package app.switchboard.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.ReceiptType
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Reels belong to the Reels room. When a reel arrives in an Instagram chat that had
 * nothing else unread, that chat is marked read (privately, so Instagram doesn't
 * show "seen"); the reel stays unread in the Reels room. A regular message, or a
 * reel after unread messages, leaves the chat unread as usual.
 */
object ReelReads {
    private val reelLink = Regex("instagram\\.com/(?:[^/?#\\s]+/)?(?:reels?|p|tv)/", RegexOption.IGNORE_CASE)
    private val checked = ConcurrentHashMap<String, Long>()
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch {
            Sb.matrix.summaries.collect { all -> all.values.forEach { maybe(scope, it) } }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        checked.clear()
    }

    private fun isInstagram(s: RoomSummary): Boolean {
        val protocol = Bridges.get(s.id)?.protocol.orEmpty()
        return protocol.contains("instagram", true) || protocol.contains("meta", true) ||
            Bridges.guess(s.heroIds) == "Instagram"
    }

    private fun maybe(scope: CoroutineScope, s: RoomSummary) {
        if (s.isSpace || s.previewIsOwn || s.unreadMessages != 1L || s.markedUnread) return
        if (checked[s.id] == s.lastTs) return
        if (!isInstagram(s)) return
        checked[s.id] = s.lastTs
        scope.launch {
            runCatching {
                val id = URLEncoder.encode(s.id, "UTF-8")
                val filter = URLEncoder.encode("""{"types":["m.room.message"]}""", "UTF-8")
                val j = Api.get("/_matrix/client/v3/rooms/$id/messages?dir=b&limit=1&filter=$filter")
                val ev = j.optJSONArray("chunk")?.optJSONObject(0) ?: return@runCatching
                val content = ev.optJSONObject("content") ?: JSONObject()
                val isReel = reelLink.containsMatchIn(content.optString("external_url")) || reelLink.containsMatchIn(content.optString("body"))
                if (isReel) Sb.matrix.room(s.id)?.markAsRead(ReceiptType.READ_PRIVATE)
            }
        }
    }
}
