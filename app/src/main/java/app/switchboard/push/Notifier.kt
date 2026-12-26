package app.switchboard.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.compose.ui.graphics.toArgb
import app.switchboard.ui.common.colorFor
import app.switchboard.ui.common.initialOf
import app.switchboard.MainActivity
import app.switchboard.R
import app.switchboard.core.Mxc
import app.switchboard.core.Previews
import app.switchboard.core.Sb
import app.switchboard.core.Sending
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.matrix.rustcomponents.sdk.NotificationEvent
import org.matrix.rustcomponents.sdk.NotificationItem
import org.matrix.rustcomponents.sdk.ReceiptType
import org.matrix.rustcomponents.sdk.TimelineEventContent

object Notifier {
    const val CH_MESSAGES = "messages"
    const val CH_QUIET = "messages_quiet"
    const val CH_INVITES = "invites"
    const val CH_REELS = "reels"
    private const val GROUP = "switchboard_messages"
    const val KEY_REPLY = "reply_text"
    const val ACTION_REPLY = "app.switchboard.REPLY"
    const val ACTION_READ = "app.switchboard.MARK_READ"
    const val ACTION_REACT = "app.switchboard.REACT"
    const val EXTRA_EMOJI = "emoji"
    /** Reel notifications buzz once per burst; a new burst starts after this long. */
    private const val REEL_BURST_MS = 3 * 60_000L

    /** The chat on screen right now; its messages don't notify. */
    @Volatile var activeRoom: String? = null
    /** Whether Switchboard is on screen. */
    @Volatile var appVisible = false

    private data class Line(val sender: String, val senderId: String, val text: String, val ts: Long, val icon: IconCompat?)
    private const val PIC = 128
    private val history = HashMap<String, MutableList<Line>>()
    /** Reels waiting in each room's notification, and when it last buzzed for one. */
    private val reelCount = HashMap<String, Int>()
    private val reelAlertAt = HashMap<String, Long>()

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "New messages and mentions"
        })
        nm.createNotificationChannel(NotificationChannel(CH_QUIET, "Quiet messages", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Messages your push rules mark as silent"
        })
        nm.createNotificationChannel(NotificationChannel(CH_INVITES, "Invites", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_REELS, "Reels", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Reels friends send you. Plays a sound but doesn't pop up; change or silence it here."
        })
    }

    private fun canPost(context: Context) =
        android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    suspend fun show(context: Context, item: NotificationItem, roomId: String, eventId: String) {
        // The open chat only stays quiet while Switchboard is on screen; once you leave the
        // app with a chat open, that chat notifies again.
        if (!canPost(context)) { PushLog.note("$roomId $eventId: notifications are off for Switchboard"); return }
        if (roomId == activeRoom && appVisible) { PushLog.note("$roomId $eventId: chat is open on screen"); return }
        val roomName = Sb.matrix.accountData.plus.nickname(roomId) ?: item.roomInfo.displayName
        val senderName = item.senderInfo.displayName ?: "Someone"
        val open = PendingIntent.getActivity(
            context, roomId.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROOM_ID, roomId).putExtra(MainActivity.EXTRA_EVENT_ID, eventId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        when (val ev = item.event) {
            is NotificationEvent.Invite -> {
                val pic = withTimeoutOrNull(3000) { picture(roomAvatarUrl(roomId, item), roomName, roomId) } ?: letter(roomName, roomId)
                val n = NotificationCompat.Builder(context, CH_INVITES)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setLargeIcon(pic)
                    .setContentTitle(roomName)
                    .setContentText("$senderName invited you")
                    .setContentIntent(open).setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                    .build()
                NotificationManagerCompat.from(context).notify(roomId.hashCode(), n)
            }
            is NotificationEvent.Timeline -> {
                val content = ev.event.content()
                val reel = runCatching { app.switchboard.core.ReelParse.fromRaw(item.rawEvent) }.getOrNull()
                if (reel != null) { showReel(context, item, roomId, roomName, eventId, reel, ev.event.timestamp().toLong()); return }
                val text = (content as? TimelineEventContent.MessageLike)?.content?.let { Previews.notificationBody(it) }
                    ?: run { PushLog.note("$roomId $eventId: not a message (${content.javaClass.simpleName})"); return }
                val senderId = ev.event.senderId()
                val senderPic = withTimeoutOrNull(3000) { picture(item.senderInfo.avatarUrl, senderName, senderId) } ?: letter(senderName, senderId)
                val icon = IconCompat.createWithBitmap(senderPic)
                // The chat's own picture (or its space's) stands in for the app icon.
                val chatPic = if (item.roomInfo.isDirect) null
                    else withTimeoutOrNull(3000) { picture(roomAvatarUrl(roomId, item), roomName, roomId) } ?: letter(roomName, roomId)
                val chatIcon = chatPic?.let { IconCompat.createWithBitmap(it) } ?: icon
                val shortcut = publishShortcut(
                    context, roomId, if (item.roomInfo.isDirect) senderName else roomName, chatIcon,
                    if (item.roomInfo.isDirect) Person.Builder().setName(senderName).setKey(senderId).setIcon(icon).build() else null,
                )
                val lines = synchronized(history) {
                    history.getOrPut(roomId) { mutableListOf() }.also {
                        it += Line(senderName, senderId, text, ev.event.timestamp().toLong(), icon)
                        while (it.size > 8) it.removeAt(0)
                    }.toList()
                }
                val me = Person.Builder().setName("You").setKey(Sb.matrix.userId ?: "me").build()
                val style = NotificationCompat.MessagingStyle(me)
                    .setGroupConversation(!item.roomInfo.isDirect)
                    .setConversationTitle(if (item.roomInfo.isDirect) null else roomName)
                lines.forEach { l ->
                    style.addMessage(l.text, l.ts, Person.Builder().setName(l.sender).setKey(l.senderId).setIcon(l.icon).build())
                }
                // Everything your server pushes alerts, like FluffyChat did. The server only marks
                // one-to-one rooms as "noisy", and bridged DMs have the bridge bot as a third
                // member, so they'd otherwise land silently in the shade. Mute or set a chat to
                // mentions-only to quiet it.
                val noisy = true
                val reply = NotificationCompat.Action.Builder(
                    R.drawable.ic_notification, "Reply",
                    PendingIntent.getBroadcast(
                        context, roomId.hashCode() + 1,
                        Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_REPLY).putExtra(MainActivity.EXTRA_ROOM_ID, roomId),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    ),
                ).addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Message").build())
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(true).build()
                val read = NotificationCompat.Action.Builder(
                    R.drawable.ic_notification, "Mark as read",
                    PendingIntent.getBroadcast(
                        context, roomId.hashCode() + 2,
                        Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_READ).putExtra(MainActivity.EXTRA_ROOM_ID, roomId),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).build()
                val n = NotificationCompat.Builder(context, if (noisy) CH_MESSAGES else CH_QUIET)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setStyle(style)
                    .apply {
                        if (shortcut) setShortcutId(roomId).setLocusId(LocusIdCompat(roomId))
                        if (android.os.Build.VERSION.SDK_INT < 30 || !shortcut) setLargeIcon(chatPic ?: senderPic)
                    }
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setGroup(GROUP)
                    .setOnlyAlertOnce(false)
                    .setSilent(!noisy)
                    .addAction(reply)
                    .addAction(read)
                    .setWhen(ev.event.timestamp().toLong())
                    .build()
                NotificationManagerCompat.from(context).notify(roomId.hashCode(), n)
                val summary = NotificationCompat.Builder(context, CH_MESSAGES)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setGroup(GROUP).setGroupSummary(true).setSilent(true).setAutoCancel(true)
                    .build()
                NotificationManagerCompat.from(context).notify(GROUP.hashCode(), summary)
            }
        }
    }

    /**
     * A reel from the reels hub: shown as the friend who sent it, with what they wrote (or the
     * caption) instead of the raw caption and links. Reels go to their own channel, buzz once
     * per burst and stack into one notification ("3 reels from Joshua M, Sam").
     */
    private suspend fun showReel(
        context: Context, item: NotificationItem, roomId: String, roomName: String, eventId: String,
        reel: app.switchboard.core.ReelInfo, ts: Long,
    ) {
        // If the last reel notification was swiped away, start a fresh stack.
        val showing = runCatching {
            context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == roomId.hashCode() }
        }.getOrDefault(true)
        if (!showing) synchronized(history) { history.remove(roomId); reelCount.remove(roomId) }
        val author = reel.author ?: item.senderInfo.displayName ?: "Someone"
        val authorKey = "reel:$author"
        val icon = IconCompat.createWithBitmap(letter(author, authorKey))
        val chatPic = withTimeoutOrNull(3000) { picture(roomAvatarUrl(roomId, item), roomName, roomId) } ?: letter(roomName, roomId)
        val shortcut = publishShortcut(context, roomId, roomName, IconCompat.createWithBitmap(chatPic), null)
        val now = System.currentTimeMillis()
        val (lines, count, alert) = synchronized(history) {
            val list = history.getOrPut(roomId) { mutableListOf() }
            list += Line(author, authorKey, reel.line(), ts, icon)
            while (list.size > 6) list.removeAt(0)
            val n = (reelCount[roomId] ?: 0) + 1
            reelCount[roomId] = n
            val last = reelAlertAt[roomId] ?: 0L
            val alert = now - last > REEL_BURST_MS
            if (alert) reelAlertAt[roomId] = now
            Triple(list.toList(), n, alert)
        }
        val names = lines.map { it.sender }.distinct().reversed()
        val who = names.take(2).joinToString(", ") + if (names.size > 2) " +${names.size - 2}" else ""
        val title = if (count > 1) "$count reels from $who" else roomName
        val me = Person.Builder().setName("You").setKey(Sb.matrix.userId ?: "me").build()
        val style = NotificationCompat.MessagingStyle(me).setGroupConversation(true).setConversationTitle(title)
        lines.forEach { l -> style.addMessage(l.text, l.ts, Person.Builder().setName(l.sender).setKey(l.senderId).setIcon(l.icon).build()) }

        // Tapping opens this reel full-screen.
        val open = PendingIntent.getActivity(
            context, roomId.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROOM_ID, roomId)
                .putExtra(MainActivity.EXTRA_OPEN_REEL, eventId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val emoji = app.switchboard.core.Prefs.doubleTapReaction.value.ifBlank { "\u2764\uFE0F" }
        val react = NotificationCompat.Action.Builder(
            R.drawable.ic_notification, emoji,
            PendingIntent.getBroadcast(
                context, roomId.hashCode() + 3,
                Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_REACT)
                    .putExtra(MainActivity.EXTRA_ROOM_ID, roomId).putExtra(MainActivity.EXTRA_EVENT_ID, eventId).putExtra(EXTRA_EMOJI, emoji),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_UP).setShowsUserInterface(false).build()
        // Replies are sent as a reply to the reel, so the hub knows which Instagram chat they go to.
        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_notification, "Reply to ${author.substringBefore(' ').ifBlank { author }}",
            PendingIntent.getBroadcast(
                context, roomId.hashCode() + 1,
                Intent(context, NotificationActionReceiver::class.java).setAction(ACTION_REPLY)
                    .putExtra(MainActivity.EXTRA_ROOM_ID, roomId).putExtra(MainActivity.EXTRA_EVENT_ID, eventId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            ),
        ).addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Reply to $author").build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(false).build()

        val n = NotificationCompat.Builder(context, CH_REELS)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .apply {
                if (shortcut) setShortcutId(roomId).setLocusId(LocusIdCompat(roomId))
                if (android.os.Build.VERSION.SDK_INT < 30 || !shortcut) setLargeIcon(chatPic)
            }
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setGroup(GROUP)
            .setOnlyAlertOnce(!alert)
            .addAction(react)
            .addAction(reply)
            .setWhen(ts)
            .build()
        // A new burst re-posts the notification so it buzzes again; within a burst it updates quietly.
        if (alert) NotificationManagerCompat.from(context).cancel(roomId.hashCode())
        NotificationManagerCompat.from(context).notify(roomId.hashCode(), n)
        PushLog.note("$roomId $eventId: reel from $author (${if (alert) "alerted" else "quiet update"}, $count waiting)")
    }

    /** A chat's picture: its own, else its space's (like a Discord server icon). */
    private fun roomAvatarUrl(roomId: String, item: NotificationItem): String? =
        item.roomInfo.avatarUrl ?: Sb.matrix.summary(roomId)?.avatarUrl
            ?: Sb.matrix.spaceChildren.value.entries.firstOrNull { (_, kids) -> kids.any { it.roomId == roomId } }
                ?.key?.let { Sb.matrix.summary(it)?.avatarUrl }

    /** Round picture from an mxc:// avatar, or null if there's none or it can't load. */
    private suspend fun picture(url: String?, name: String, key: String): Bitmap? {
        val mxc = Mxc.avatar(url, PIC) ?: return null
        val bytes = runCatching { Sb.matrix.client?.getMediaThumbnail(mxc.source(), PIC.toULong(), PIC.toULong()) }.getOrNull() ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return circle(bmp)
    }

    /** Initial on a colored circle, matching the avatars in the app. */
    private fun letter(name: String, key: String): Bitmap {
        val out = Bitmap.createBitmap(PIC, PIC, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawCircle(PIC / 2f, PIC / 2f, PIC / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorFor(key).toArgb() })
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = PIC * 0.42f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val y = PIC / 2f - (text.descent() + text.ascent()) / 2f
        canvas.drawText(initialOf(name), PIC / 2f, y, text)
        return out
    }

    /**
     * Publishes the chat as a conversation shortcut. Android then shows the chat's picture
     * on its notifications instead of the app icon, and lists it under Conversations.
     */
    private fun publishShortcut(context: Context, roomId: String, name: String, icon: IconCompat, person: Person?): Boolean = runCatching {
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_ROOM_ID, roomId)
        val label = name.ifBlank { "Chat" }
        val info = ShortcutInfoCompat.Builder(context, roomId)
            .setShortLabel(label.take(25))
            .setLongLabel(label)
            .setIcon(icon)
            .setIntent(intent)
            .setLongLived(true)
            .setLocusId(LocusIdCompat(roomId))
            .apply { if (person != null) setPerson(person) }
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, info)
        true
    }.getOrDefault(false)

    private fun circle(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val path = Path().apply { addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW) }
        canvas.clipPath(path)
        canvas.drawBitmap(src, ((size - src.width) / 2f), ((size - src.height) / 2f), Paint(Paint.ANTI_ALIAS_FLAG))
        return out
    }

    fun cancel(context: Context, roomId: String) {
        synchronized(history) { history.remove(roomId); reelCount.remove(roomId) }
        NotificationManagerCompat.from(context).cancel(roomId.hashCode())
    }

    fun cancelAll(context: Context) {
        synchronized(history) { history.clear(); reelCount.clear() }
        NotificationManagerCompat.from(context).cancelAll()
    }

    /** Adds the user's own reply to the notification so it doesn't look unanswered. */
    fun addOwnReply(context: Context, roomId: String, text: String) {
        synchronized(history) { history[roomId]?.add(Line("You", Sb.matrix.userId ?: "me", text, System.currentTimeMillis(), null)) }
        cancel(context, roomId)
    }
}

/** Handles Reply and Mark as read from notifications. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val roomId = intent.getStringExtra(MainActivity.EXTRA_ROOM_ID) ?: return
        val pending = goAsync()
        Sb.matrix.scope.launch {
            try {
                PushSetup.waitForClient() ?: return@launch
                val room = Sb.matrix.room(roomId) ?: Sb.matrix.client?.getRoom(roomId) ?: return@launch
                when (intent.action) {
                    Notifier.ACTION_REPLY -> {
                        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifier.KEY_REPLY)?.toString()?.trim()
                        if (!text.isNullOrEmpty()) {
                            val t = room.timeline()
                            app.switchboard.core.Receipts.beforeSending(t)
                            val content = Sending.compose(roomId, text, emptyList())
                            val replyTo = intent.getStringExtra(MainActivity.EXTRA_EVENT_ID)
                            if (replyTo != null) t.sendReply(content, replyTo) else t.send(content)
                            Notifier.addOwnReply(context, roomId, text)
                        }
                    }
                    Notifier.ACTION_REACT -> {
                        val eventId = intent.getStringExtra(MainActivity.EXTRA_EVENT_ID) ?: return@launch
                        val emoji = intent.getStringExtra(Notifier.EXTRA_EMOJI) ?: return@launch
                        // Sent straight to the room, so it works even if the reel isn't loaded yet.
                        val reaction = org.json.JSONObject().put(
                            "m.relates_to",
                            org.json.JSONObject().put("rel_type", "m.annotation").put("event_id", eventId).put("key", emoji),
                        )
                        room.sendRaw("m.reaction", reaction.toString())
                        Notifier.cancel(context, roomId)
                    }
                    Notifier.ACTION_READ -> {
                        runCatching { room.markAsRead(app.switchboard.core.Receipts.readType) }
                        Notifier.cancel(context, roomId)
                    }
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}

/** A short log of what happened to each push (in Share logs), to trace missing notifications. */
object PushLog {
    private val file get() = java.io.File(app.switchboard.core.Diagnostics.logDir(), "push.log")

    fun note(line: String) {
        runCatching {
            val f = file
            if (f.length() > 512_000) f.writeText("")
            f.appendText("${java.time.LocalDateTime.now()} $line\n")
        }
    }
}
