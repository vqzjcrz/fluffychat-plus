package app.switchboard.ui.chat

import app.switchboard.core.Sending
import app.switchboard.core.FileSource
import app.switchboard.platform.EmojiPickerSheet
import app.switchboard.platform.VoiceRecorder
import app.switchboard.platform.rememberAttachmentPicker
import app.switchboard.platform.rememberMicAccess
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.switchboard.core.Prefs
import app.switchboard.core.Sb
import app.switchboard.ui.common.ActionSheet
import app.switchboard.ui.common.Avatar
import app.switchboard.ui.common.SheetAction
import app.switchboard.ui.theme.Inter
import app.switchboard.ui.theme.Sbt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.matrix.rustcomponents.sdk.RoomMember
import java.io.File

/** What the composer is doing besides writing a new message. */
class ComposerState {
    var text by mutableStateOf(TextFieldValue(""))
    var replyTo by mutableStateOf<TEvent?>(null)
    var editing by mutableStateOf<TEvent?>(null)
    /** Display names inserted as mentions, with their user IDs. */
    val mentions = mutableStateListOf<Pair<String, String>>()

    fun startEdit(ev: TEvent) {
        editing = ev; replyTo = null
        val t = ev.plainText
        text = TextFieldValue(t, TextRange(t.length))
    }

    fun clear() { text = TextFieldValue(""); replyTo = null; editing = null; mentions.clear() }

    /** What to send in [roomId]: Markdown, or exactly as typed if the chat is set to plain text. */
    fun content(roomId: String) = Sending.compose(roomId, text.text.trim(), mentions.toList())

    /** The text to send, with mentions turned into Markdown links. */
    fun markdown(): Pair<String, List<String>> {
        var t = text.text.trim()
        val ids = mutableListOf<String>()
        mentions.distinct().forEach { (name, id) ->
            val token = "@$name"
            if (t.contains(token)) {
                t = t.replace(token, "[$name](https://matrix.to/#/$id)")
                ids += id
            }
        }
        return t to ids
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Composer(
    state: ComposerState,
    hint: String,
    members: List<RoomMember>,
    onSend: () -> Unit,
    onSendLater: () -> Unit,
    onTyping: (Boolean) -> Unit,
    onPickedFiles: (List<FileSource>) -> Unit,
    onVoice: (File, Long, List<Float>, String) -> Unit,
) {
    val c = Sbt.c
    val scope = rememberCoroutineScope()
    var attachMenu by remember { mutableStateOf(false) }
    var emojiPicker by remember { mutableStateOf(false) }
    val sendOnEnter by Prefs.sendOnEnter.collectAsState()
    val recorder = remember { VoiceRecorder() }
    var recording by remember { mutableStateOf(false) }
    var recordStart by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    val picker = rememberAttachmentPicker(onPickedFiles)
    val mic = rememberMicAccess()

    LaunchedEffect(recording) {
        while (recording) { elapsed = System.currentTimeMillis() - recordStart; delay(200) }
    }

    // Mention suggestions while typing @name
    val query = remember(state.text) { mentionQuery(state.text) }
    val suggestions = remember(query, members) {
        if (query == null) emptyList() else members.filter {
            val n = (it.displayName ?: it.userId).lowercase()
            n.contains(query.lowercase()) || it.userId.lowercase().contains(query.lowercase())
        }.take(6)
    }

    Column(Modifier.fillMaxWidth().background(c.background)) {
        if (suggestions.isNotEmpty()) {
            LazyColumn(Modifier.heightIn(max = 240.dp).padding(horizontal = 12.dp).clip(RoundedCornerShape(14.dp)).background(c.surface)) {
                items(suggestions, key = { it.userId }) { m ->
                    Row(
                        Modifier.fillMaxWidth().clickable { insertMention(state, m) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(m.avatarUrl, m.displayName ?: m.userId, size = 30.dp, key = m.userId)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(m.displayName ?: m.userId, fontFamily = Inter, fontWeight = FontWeight.SemiBold, color = c.text, fontSize = 14.sp)
                            Text(m.userId, style = Sbt.tiny, color = c.textFaint)
                        }
                    }
                }
            }
        }
        val banner = state.editing ?: state.replyTo
        if (banner != null) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (state.editing != null) Icons.Filled.Edit else Icons.AutoMirrored.Filled.Reply, null, tint = c.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (state.editing != null) "Editing" else "Replying to ${banner.senderName}", fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = c.accent)
                    Text(banner.plainText, style = Sbt.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).clickable {
                    if (state.editing != null) state.text = TextFieldValue("")
                    state.editing = null; state.replyTo = null
                }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Cancel", tint = c.textMuted) }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(28.dp))
                .background(c.surface).border(1.dp, c.line, RoundedCornerShape(28.dp)).padding(start = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (recording) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { recorder.cancel(); recording = false }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Delete, "Discard", tint = c.danger)
                }
                Box(Modifier.size(10.dp).clip(CircleShape).background(c.danger))
                Spacer(Modifier.width(8.dp))
                Text("Recording  ${duration(elapsed)}", style = Sbt.body, color = c.text, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(c.accent).clickable {
                        val r = recorder.stop()
                        recording = false
                        if (r != null && r.durationMs > 700) onVoice(r.file, r.durationMs, r.waveform, r.mime)
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Send voice message", tint = c.onAccent, modifier = Modifier.size(20.dp)) }
                return@Row
            }
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { attachMenu = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, "Attach", tint = c.textMuted)
            }
            Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                if (state.text.text.isEmpty()) Text(hint, style = Sbt.body.copy(fontSize = 16.sp), color = c.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    value = state.text,
                    onValueChange = {
                        val wasEmpty = state.text.text.isEmpty()
                        state.text = it
                        if (wasEmpty != it.text.isEmpty() || it.text.isNotEmpty()) onTyping(it.text.isNotEmpty())
                    },
                    textStyle = TextStyle(fontFamily = Inter, fontSize = 16.sp, color = c.text),
                    cursorBrush = SolidColor(c.accent),
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = if (sendOnEnter) ImeAction.Send else ImeAction.Default,
                    ),
                    keyboardActions = KeyboardActions(onSend = { if (state.text.text.isNotBlank()) onSend() }),
                    // Hardware keyboards (and Linux): Enter sends, Shift+Enter starts a new line.
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                        if (sendOnEnter && e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed) {
                            if (state.text.text.isNotBlank()) onSend()
                            true
                        } else false
                    },
                )
            }
            Box(Modifier.size(40.dp).clip(CircleShape).clickable { emojiPicker = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.EmojiEmotions, "Emoji", tint = c.textMuted)
            }
            val canSend = state.text.text.isNotBlank()
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(c.accent)
                    .then(
                        if (canSend) Modifier.combinedClickable(onClick = onSend, onLongClick = { if (state.editing == null) onSendLater() })
                        else Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                if (!mic.granted()) {
                                    mic.request()
                                    waitForUpOrCancellation()
                                    return@awaitEachGesture
                                }
                                if (recorder.start()) { recording = true; recordStart = System.currentTimeMillis() }
                                waitForUpOrCancellation()
                                // Holding records; a quick tap leaves the recorder running with send/discard buttons.
                            }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (canSend) Icons.AutoMirrored.Filled.Send else Icons.Filled.Mic, if (canSend) "Send (hold to send later)" else "Record a voice message", tint = c.onAccent, modifier = Modifier.size(20.dp))
            }
        }
    }

    if (attachMenu) {
        ActionSheet(
            title = null,
            actions = listOfNotNull(
                SheetAction("Photos and videos", Icons.Outlined.PhotoLibrary) { picker.pickMedia() },
                picker.takePhoto?.let { take -> SheetAction("Camera", Icons.Outlined.PhotoCamera) { take() } },
                SheetAction("File", Icons.Outlined.AttachFile) { picker.pickFiles() },
            ),
            onDismiss = { attachMenu = false },
        )
    }
    if (emojiPicker) {
        EmojiPickerSheet(onDismiss = { emojiPicker = false }) { emoji ->
            val t = state.text
            val sel = t.selection
            val newText = t.text.substring(0, sel.start) + emoji + t.text.substring(sel.end)
            state.text = TextFieldValue(newText, TextRange(sel.start + emoji.length))
        }
    }
}

private fun mentionQuery(v: TextFieldValue): String? {
    val before = v.text.substring(0, v.selection.start.coerceIn(0, v.text.length))
    val at = before.lastIndexOf('@')
    if (at < 0) return null
    if (at > 0 && !before[at - 1].isWhitespace()) return null
    val q = before.substring(at + 1)
    if (q.contains(' ') || q.length > 30) return null
    return q
}

private fun insertMention(state: ComposerState, m: RoomMember) {
    val v = state.text
    val cursor = v.selection.start
    val before = v.text.substring(0, cursor)
    val at = before.lastIndexOf('@')
    val name = m.displayName ?: m.userId.removePrefix("@").substringBefore(':')
    val newText = v.text.substring(0, at) + "@$name " + v.text.substring(cursor)
    state.text = TextFieldValue(newText, TextRange(at + name.length + 2))
    state.mentions += name to m.userId
}

/** Shown instead of the message box where the user can't or doesn't want to post. */
@Composable
fun ReadOnlyNote(canPost: Boolean, onAllow: () -> Unit) {
    val c = Sbt.c
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).clip(RoundedCornerShape(16.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Lock, null, tint = c.textMuted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(if (canPost) "Read-only" else "You can't post in this chat", style = Sbt.small, color = c.textMuted, modifier = Modifier.weight(1f))
        if (canPost) TextButton(onClick = onAllow) { Text("Allow posting", color = c.accent, fontFamily = Inter, fontWeight = FontWeight.Bold) }
    }
}
