package app.switchboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.switchboard.core.Bridges
import app.switchboard.core.PlusTypes
import app.switchboard.core.Prefs
import app.switchboard.core.RoomSummary
import app.switchboard.core.Sb
import app.switchboard.core.SpaceChildRef
import app.switchboard.platform.FileStore
import app.switchboard.ui.LocalNav
import app.switchboard.ui.LoginScreen
import app.switchboard.ui.Nav
import app.switchboard.ui.chat.Body
import app.switchboard.ui.chat.MessageCallbacks
import app.switchboard.ui.chat.MessageItem
import app.switchboard.ui.chat.ReactionGroup
import app.switchboard.ui.chat.ReplyPreview
import app.switchboard.ui.chat.TEvent
import app.switchboard.ui.common.ScreenHeader
import app.switchboard.ui.home.HomeScreen
import app.switchboard.ui.home.LocalRoomUi
import app.switchboard.ui.home.RoomUi
import app.switchboard.ui.settings.SettingsStyleScreen
import app.switchboard.ui.theme.Sbt
import app.switchboard.ui.theme.SwitchboardTheme
import org.jetbrains.skia.EncodedImageFormat
import org.json.JSONArray
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.EventOrTransactionId
import org.matrix.rustcomponents.sdk.EventTimelineItem
import org.matrix.rustcomponents.sdk.LazyTimelineItemProvider
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.MessageContent
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeContent
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.ProfileDetails
import org.matrix.rustcomponents.sdk.RoomNotificationMode
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.UserProfile
import java.io.File

/**
 * Renders the main screens with sample data to PNGs, without a window or an
 * account: `switchboard --screenshots <dir>`. Used by CI to check the layout.
 */
object Screens {
    private val now = System.currentTimeMillis()

    private fun room(
        id: String, name: String, preview: String? = null, sender: String? = null, minsAgo: Long = 5,
        unread: Long = 0, mention: Boolean = false, direct: Boolean = false, space: Boolean = false,
        muted: Boolean = false, heroes: List<String> = emptyList(), members: Long = 6,
    ) = RoomSummary(
        id = id, realName = name, avatarUrl = null, isSpace = space, isDirect = direct, membership = Membership.JOINED,
        notificationCount = unread, highlightCount = if (mention) 1 else 0, unreadMessages = unread, unreadMentions = if (mention) 1 else 0,
        markedUnread = false, notificationMode = if (muted) RoomNotificationMode.MUTE else null, lastTs = now - minsAgo * 60_000,
        preview = preview, previewSender = sender, previewIsOwn = sender == "You", isEncrypted = false, canSendMessages = true,
        canEditSpace = true, canPin = true, joinedCount = members, topic = null, alias = null, heroIds = heroes,
        serviceMembers = emptyList(), inviterName = null, isFavourite = false, isLowPriority = false, directUserId = null,
    )

    private fun setUp(dir: File) {
        Prefs.init(FileStore(File(dir, "settings.json")))
        val rooms = listOf(
            room("!reels", "Reels", "Maria · DM — no way 😂", "Reels hub", 2, unread = 3),
            room("!maria", "Maria Lopez", "did you see the reel I sent?", "Maria", 5, unread = 1, direct = true, members = 2, heroes = listOf("@instagram_1:hs")),
            room("!squad", "Squad Chat", "@you range day moved to Friday", "Jay", 18, unread = 2, mention = true, heroes = listOf("@signal_a:hs")),
            room("!ann", "announcements", "Patch 4.2 notes are up", "Mod", 60, heroes = listOf("@discord_1:hs"), members = 340),
            room("!alex", "Alex", "sounds good, see you there", "You", 180, direct = true, members = 2),
            room("!lab", "Home Lab Alerts", "ntfy: Paperless upload finished", "ntfy", 300, muted = true),
            room("!dad", "Dad", "Call me when you get a chance", "Dad", 60 * 30, direct = true, members = 2),
            room("!general", "general", "anyone on tonight?", "Kev", 3, unread = 12, heroes = listOf("@discord_2:hs"), members = 340),
            room("!lfg", "lfg", "@you need one more", "Sam", 9, unread = 1, mention = true, heroes = listOf("@discord_3:hs")),
            room("!clips", "clips", "clip from last night", "Ana", 120, heroes = listOf("@discord_4:hs")),
            room("!rules", "rules", "Read before posting", "Mod", 60 * 24 * 3, heroes = listOf("@discord_5:hs")),
            room("!gaming", "Gaming Hub", space = true, members = 340),
            room("!work", "Work", space = true, members = 12),
            room("!fam", "Family", space = true, members = 5),
        )
        val children = mapOf(
            "!gaming" to listOf("!ann", "!general", "!lfg", "!clips", "!rules").map { SpaceChildRef(it, null, false) },
            "!fam" to listOf("!dad").map { SpaceChildRef(it, null, false) },
        )
        Sb.matrix.setSampleState(rooms.associateBy { it.id }, rooms.map { it.id }, children, UserProfile("@you:hs", "You", null, null, null))
        val prefs = JSONObject()
            .put("pins", JSONObject().put("!gaming", JSONArray().put("!ann")))
            .put("categories", JSONObject().put("!gaming", JSONArray()
                .put(JSONObject().put("id", "c1").put("name", "Info").put("collapsed", false))
                .put(JSONObject().put("id", "c2").put("name", "Squad").put("collapsed", false))))
            .put("category_of", JSONObject().put("!gaming", JSONObject().put("!rules", "c1").put("!lfg", "c2").put("!clips", "c2")))
            .put("chats_pos", JSONObject().put("!gaming", 2))
        Sb.matrix.accountData.setSample(mapOf(PlusTypes.SPACE_PREFS to prefs))
        listOf("!ann", "!general", "!lfg", "!clips", "!rules", "!gaming").forEach { Bridges.setSample(it, "discord", "Discord") }
        Bridges.setSample("!squad", "signal", "Signal")
    }

    private fun ev(key: String, sender: String, name: String, text: String, own: Boolean, minsAgo: Long, reactions: List<ReactionGroup> = emptyList(), reply: ReplyPreview? = null): TEvent {
        val content = TimelineItemContent.MsgLike(
            MsgLikeContent(MsgLikeKind.Message(MessageContent(MessageType.Text(TextMessageContent(text, null)), text, false, null)), null, null, null),
        )
        val item = EventTimelineItem(
            isRemote = true, eventOrTransactionId = EventOrTransactionId.EventId("\$$key"), sender = sender,
            senderProfile = ProfileDetails.Ready(name, false, null, null, null), forwarder = null, forwarderProfile = null,
            isOwn = own, isEditable = own, content = content, reactions = emptyList(), eventTypeRaw = null,
            timestamp = (now - minsAgo * 60_000).toULong(), localSendState = null, editSendState = null, redactionSendState = null,
            redactionReason = null, localCreatedAt = null, readReceipts = emptyMap(), origin = null, canBeRepliedTo = true,
            lazyProvider = LazyTimelineItemProvider(NoHandle),
        )
        return TEvent(key, item, "\$$key", item.eventOrTransactionId, sender, name, null, own, now - minsAgo * 60_000,
            Body.Text(text, null), reactions, reply, false, false, false, if (own) listOf("@jay:hs") else emptyList(), true, own, 0)
    }

    @Composable
    private fun Providers(nav: Nav = Nav(), content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalNav provides nav, LocalRoomUi provides RoomUi()) {
            SwitchboardTheme { Box(Modifier.fillMaxSize().background(Sbt.c.background)) { content() } }
        }
    }

    @Composable
    private fun SampleChat() {
        val events = listOf(
            ev("1", "@jay:hs", "Jay", "Range day got moved 👀 @you it's Friday now, 0700", false, 30),
            ev("2", "@jay:hs", "Jay", "bring eye pro https://example.com/range-rules", false, 29),
            ev("3", "@you:hs", "You", "copy, I'll bring the extra mags", true, 25, listOf(ReactionGroup("👍", 3, false, emptyList()))),
            ev("4", "@sam:hs", "Sam", "this is literally us", false, 12, reply = ReplyPreview("\$3", "You", "copy, I'll bring the extra mags")),
            ev("5", "@you:hs", "You", "😂", true, 10),
        )
        val cb = MessageCallbacks({}, {}, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> })
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Squad Chat", kicker = "Signal", onBack = {})
            events.forEachIndexed { i, e -> MessageItem(e, events.getOrNull(i - 1), events.getOrNull(i + 1), false, false, cb) }
        }
    }

    @Composable
    private fun TwoPane(nav: Nav, right: @Composable () -> Unit) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(400.dp).fillMaxHeight()) { HomeScreen() }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Sbt.c.line))
            Box(Modifier.weight(1f).fillMaxHeight()) { right() }
        }
    }

    private fun shoot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(1.25f)) { content() }
        try {
            var img = scene.render(0)
            repeat(3) { img = scene.render((it + 1) * 500_000_000L) }
            val png = img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(dir, "$name.png").writeBytes(png)
            println("wrote $name.png")
        } finally {
            scene.close()
        }
    }

    fun render(dir: File) {
        dir.mkdirs()
        setUp(dir)
        shoot(dir, "1_login", 900, 760) { SwitchboardTheme { LoginScreen() } }
        shoot(dir, "2_chats", 1440, 900) { val nav = Nav(); Providers(nav) { TwoPane(nav) { SampleChat() } } }
        shoot(dir, "3_space", 1440, 900) {
            val nav = Nav().apply { selectedSpace.value = "!gaming" }
            Providers(nav) { TwoPane(nav) { SampleChat() } }
        }
        shoot(dir, "4_style", 1440, 900) { val nav = Nav(); Providers(nav) { TwoPane(nav) { SettingsStyleScreen() } } }
    }
}
