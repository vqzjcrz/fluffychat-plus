package app.switchboard.core

import app.switchboard.platform.MediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.AudioInfo
import org.matrix.rustcomponents.sdk.DelayedEventUpdateAction
import org.matrix.rustcomponents.sdk.FileInfo
import org.matrix.rustcomponents.sdk.ImageInfo
import org.matrix.rustcomponents.sdk.Mentions
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource
import org.matrix.rustcomponents.sdk.VideoInfo
import org.matrix.rustcomponents.sdk.EmoteMessageContent
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.RoomMessageEventContentWithoutRelation
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.messageEventContentFromHtml
import org.matrix.rustcomponents.sdk.messageEventContentFromHtmlAsEmote
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown
import org.matrix.rustcomponents.sdk.messageEventContentNew
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdownAsEmote
import java.io.File
import java.time.Duration

/** A file copied into the cache, ready to upload. */
data class LocalFile(val file: File, val name: String, val mime: String, val size: Long)

/** A file to send that may still need copying in (picked, shared or dropped). */
interface FileSource {
    val name: String
    suspend fun toLocal(): LocalFile
}

/** A file already on this device. */
class PathSource(private val file: File, private val mime: String) : FileSource {
    override val name: String get() = file.name
    override suspend fun toLocal() = LocalFile(file, file.name, mime, file.length())
}

object Sending {
    private fun params(f: File, replyTo: String?, caption: String? = null) =
        UploadParameters(UploadSource.File(f.absolutePath), caption, null, null, replyTo)

    /** Sends a picked file as the right kind of message. */
    suspend fun sendFile(timeline: Timeline, lf: LocalFile, replyTo: String?, caption: String? = null) = withContext(Dispatchers.IO) {
        when {
            lf.mime.startsWith("image/") && lf.mime != "image/svg+xml" -> {
                val size = MediaProbe.imageSize(lf.file)
                val info = ImageInfo(
                    height = size?.second?.toULong(), width = size?.first?.toULong(),
                    mimetype = lf.mime, size = lf.size.toULong(), thumbnailInfo = null, thumbnailSource = null,
                    blurhash = null, isAnimated = lf.mime == "image/gif",
                )
                timeline.sendImage(params(lf.file, replyTo, caption), null, info).join()
            }
            lf.mime.startsWith("video/") -> {
                val v = MediaProbe.video(lf.file)
                val info = VideoInfo(
                    duration = Duration.ofMillis(v.durationMs), height = v.height.toULong(), width = v.width.toULong(), mimetype = lf.mime,
                    size = lf.size.toULong(), thumbnailInfo = null, thumbnailSource = null, blurhash = null,
                )
                timeline.sendVideo(params(lf.file, replyTo, caption), v.thumbnail?.let { UploadSource.File(it.absolutePath) }, info).join()
            }
            lf.mime.startsWith("audio/") -> {
                val dur = MediaProbe.audioDurationMs(lf.file)
                timeline.sendAudio(params(lf.file, replyTo, caption), AudioInfo(Duration.ofMillis(dur), lf.size.toULong(), lf.mime)).join()
            }
            else -> timeline.sendFile(params(lf.file, replyTo, caption), FileInfo(lf.mime, lf.size.toULong(), null, null)).join()
        }
    }

    suspend fun sendVoice(timeline: Timeline, file: File, durationMs: Long, waveform: List<Float>, mime: String, replyTo: String?) =
        withContext(Dispatchers.IO) {
            timeline.sendVoiceMessage(
                UploadParameters(UploadSource.File(file.absolutePath), null, null, null, replyTo),
                AudioInfo(Duration.ofMillis(durationMs), file.length().toULong(), mime),
                waveform,
            ).join()
        }

    /** Builds the message content from what was typed (Markdown, /me). */
    fun content(text: String, mentions: List<String>) = run {
        val emote = text.startsWith("/me ")
        val c = if (emote) messageEventContentFromMarkdownAsEmote(text.removePrefix("/me ")) else messageEventContentFromMarkdown(text)
        c.withMentions(Mentions(mentions, text.contains("@room")))
    }

    /**
     * What I typed, in the chat's text mode. [mentions] are (display name, user ID) pairs
     * inserted with the @ picker. Markdown chats turn them into links; plain-text chats
     * send the text exactly as typed (*, _, ` and friends stay literal) and only wrap the
     * mentions themselves in links so they still ping.
     */
    fun compose(roomId: String?, text: String, mentions: List<Pair<String, String>>): RoomMessageEventContentWithoutRelation {
        val used = mentions.distinct().filter { (name, _) -> text.contains("@$name") }
        if (roomId == null || !Prefs.isPlainText(roomId)) {
            var md = text
            used.forEach { (name, id) -> md = md.replace("@$name", "[$name](https://matrix.to/#/$id)") }
            return content(md, used.map { it.second })
        }
        val emote = text.startsWith("/me ")
        val body = if (emote) text.removePrefix("/me ") else text
        val c = if (used.isEmpty()) {
            messageEventContentNew(
                if (emote) MessageType.Emote(EmoteMessageContent(body, null)) else MessageType.Text(TextMessageContent(body, null)),
            )
        } else {
            var html = escapeHtml(body)
            used.sortedByDescending { it.first.length }.forEach { (name, id) ->
                html = html.replace(escapeHtml("@$name"), "<a href=\"https://matrix.to/#/${escapeHtml(id)}\">${escapeHtml(name)}</a>")
            }
            html = html.replace("\n", "<br>")
            if (emote) messageEventContentFromHtmlAsEmote(body, html) else messageEventContentFromHtml(body, html)
        }
        return c.withMentions(Mentions(used.map { it.second }, body.contains("@room")))
    }

    private fun escapeHtml(s: String) = buildString(s.length) {
        s.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;")
                else -> append(ch)
            }
        }
    }
}

/** A message handed to the homeserver to send later (MSC4140 delayed events). */
data class Scheduled(val delayId: String, val roomId: String, val body: String, val sendAt: Long)

object ScheduledMessages {
    private const val KEY = "scheduled_messages"
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<Scheduled>> = _all

    private fun load(): List<Scheduled> {
        val a = Prefs.jsonArray(KEY)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Scheduled(o.optString("delay_id"), o.optString("room_id"), o.optString("body"), o.optLong("send_at"))
        }
    }

    private fun save(list: List<Scheduled>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("delay_id", it.delayId).put("room_id", it.roomId).put("body", it.body).put("send_at", it.sendAt)) }
        Prefs.putJsonArray(KEY, a)
        _all.value = list
    }

    fun forRoom(roomId: String, list: List<Scheduled> = _all.value): List<Scheduled> {
        val cutoff = System.currentTimeMillis() - 60_000
        return list.filter { it.roomId == roomId && it.sendAt > cutoff }.sortedBy { it.sendAt }
    }

    suspend fun supported(): Boolean = Api.unstableFeatures().optBoolean("org.matrix.msc4140")

    suspend fun schedule(room: Room, text: String, sendAt: Long) {
        val delay = (sendAt - System.currentTimeMillis()).coerceAtLeast(1000)
        val content = JSONObject().put("msgtype", "m.text").put("body", text)
        val id = room.sendDelayedEvent("m.room.message", content.toString(), delay.toULong(), null)
        save(_all.value + Scheduled(id, room.id(), text, sendAt))
    }

    suspend fun sendNow(s: Scheduled) {
        Sb.matrix.client?.updateDelayedEvent(s.delayId, DelayedEventUpdateAction.SEND, null)
        save(_all.value.filter { it.delayId != s.delayId })
    }

    suspend fun cancel(s: Scheduled) {
        runCatching { Sb.matrix.client?.updateDelayedEvent(s.delayId, DelayedEventUpdateAction.CANCEL, null) }
        save(_all.value.filter { it.delayId != s.delayId })
    }
}

/**
 * Read receipts. Reading a chat sends a private receipt (clears your unread count on
 * your own devices only), so bridged services don't see "seen". Sending something
 * first sends a normal receipt, so they see you read the chat when you reply.
 */
object Receipts {
    val readType: org.matrix.rustcomponents.sdk.ReceiptType
        get() = if (Prefs.publicReceipts.value) org.matrix.rustcomponents.sdk.ReceiptType.READ
        else org.matrix.rustcomponents.sdk.ReceiptType.READ_PRIVATE

    suspend fun beforeSending(t: org.matrix.rustcomponents.sdk.Timeline) {
        if (!Prefs.publicReceipts.value) runCatching { t.markAsRead(org.matrix.rustcomponents.sdk.ReceiptType.READ) }
    }
}
