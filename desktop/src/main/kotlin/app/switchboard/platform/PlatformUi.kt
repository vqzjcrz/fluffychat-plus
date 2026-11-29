package app.switchboard.platform

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadXmlImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.switchboard.core.FileSource
import app.switchboard.core.PathSource
import app.switchboard.ui.theme.Inter
import app.switchboard.ui.theme.Sbt
import kotlinx.coroutines.launch
import org.xml.sax.InputSource
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.RandomAccessFile
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.sqrt

// ---- Back: Escape key, the mouse's back button, and Back buttons in the UI ----

/** Handlers registered by [PlatformBackHandler], newest last. */
object BackDispatcher {
    class Handler(var enabled: Boolean, var onBack: () -> Unit)

    private val handlers = mutableStateListOf<Handler>()

    fun add(h: Handler) { handlers.add(h) }
    fun remove(h: Handler) { handlers.remove(h) }

    /** Runs the newest enabled handler; false if there was none. */
    fun back(): Boolean {
        val h = handlers.lastOrNull { it.enabled } ?: return false
        h.onBack()
        return true
    }
}

@Composable
fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current by rememberUpdatedState(onBack)
    val handler = remember { BackDispatcher.Handler(enabled) { current() } }
    handler.enabled = enabled
    DisposableEffect(handler) {
        BackDispatcher.add(handler)
        onDispose { BackDispatcher.remove(handler) }
    }
}

// ---- Logo ----

@Composable
fun LogoMark(modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val vector = remember(density) {
        Platform::class.java.getResourceAsStream("/logo_mark.xml")!!.use { loadXmlImageVector(InputSource(it), density) }
    }
    Image(rememberVectorPainter(vector), null, modifier)
}

// ---- Files ----

/** Opens the system file chooser (GTK through XWayland). */
fun chooseFiles(title: String, multiple: Boolean, imagesOnly: Boolean = false): List<File> {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    dialog.isMultipleMode = multiple
    if (imagesOnly) dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "gif", "webp") }
    dialog.isVisible = true
    return dialog.files?.toList().orEmpty().filter { it.isFile }
}

/** Picks files to send: photos and videos, or any file. There's no camera on Linux. */
class AttachmentPicker(
    val pickMedia: () -> Unit,
    val takePhoto: (() -> Unit)?,
    val pickFiles: () -> Unit,
)

@Composable
fun rememberAttachmentPicker(onPicked: (List<FileSource>) -> Unit): AttachmentPicker {
    val current by rememberUpdatedState(onPicked)
    return remember {
        fun pick(title: String) {
            val files = chooseFiles(title, multiple = true)
            if (files.isNotEmpty()) current(files.map { PathSource(it, mimeOf(it)) })
        }
        AttachmentPicker(pickMedia = { pick("Send photos or videos") }, takePhoto = null, pickFiles = { pick("Send files") })
    }
}

/** Picks one picture (profile and chat pictures). Returns the function that opens the picker. */
@Composable
fun rememberImagePicker(onPicked: (FileSource) -> Unit): () -> Unit {
    val current by rememberUpdatedState(onPicked)
    return remember {
        {
            chooseFiles("Choose a picture", multiple = false, imagesOnly = true).firstOrNull()
                ?.let { current(PathSource(it, mimeOf(it))) }
        }
    }
}

/** Microphone access: Linux doesn't ask per app. */
class MicAccess(val granted: () -> Boolean, val request: () -> Unit)

@Composable
fun rememberMicAccess(): MicAccess = remember { MicAccess(granted = { true }, request = {}) }

// ---- Emoji picker ----

private data class Emoji(val group: String, val char: String, val words: String)

private val emojiList: List<Emoji> by lazy {
    Platform::class.java.getResourceAsStream("/emoji.tsv")!!.bufferedReader().readLines().mapNotNull { line ->
        val p = line.split('\t')
        if (p.size >= 3) Emoji(p[0], p[1], p[2].lowercase()) else null
    }
}

/** Searchable emoji picker with category tabs. */
@Composable
fun EmojiPickerSheet(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val c = Sbt.c
    var query by remember { mutableStateOf("") }
    val groups = remember { emojiList.map { it.group }.distinct() }
    val shown = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emojiList else emojiList.filter { it.words.contains(q) }
    }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    PlatformBackHandler { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(420.dp).height(520.dp).clip(RoundedCornerShape(20.dp)).background(c.surface).padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, placeholder = { Text("Search emoji") },
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close", tint = c.textMuted) }
            }
            if (query.isBlank()) {
                LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    items(groups) { g ->
                        Text(
                            g, fontFamily = Inter, fontSize = 12.sp, color = c.textMuted,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                val i = shown.indexOfFirst { it.group == g }
                                if (i >= 0) scope.launch { grid.scrollToItem(i) }
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            LazyVerticalGrid(GridCells.Adaptive(40.dp), state = grid, modifier = Modifier.fillMaxSize()) {
                items(shown, key = { it.char + it.group }) { e ->
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).clickable { onPick(e.char); onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) { Text(e.char, fontSize = 24.sp) }
                }
            }
        }
    }
}

// ---- Voice messages ----

/**
 * Records voice messages from the default microphone (PipeWire/PulseAudio through
 * Java Sound), then encodes them as Ogg Opus with ffmpeg when it's installed.
 */
class VoiceRecorder {
    data class Result(val file: File, val durationMs: Long, val waveform: List<Float>, val mime: String)

    private val format = AudioFormat(48000f, 16, 1, true, false)
    private var line: TargetDataLine? = null
    private var wav: File? = null
    private var started = 0L
    private val levels = mutableListOf<Float>()
    private var worker: Thread? = null

    fun start(): Boolean = try {
        val dir = File(Platform.cacheDir, "voice").apply { mkdirs() }
        val f = File(dir, "voice_${System.currentTimeMillis()}.wav")
        val l = AudioSystem.getTargetDataLine(format)
        l.open(format)
        l.start()
        line = l; wav = f; started = System.currentTimeMillis()
        synchronized(levels) { levels.clear() }
        worker = thread(name = "voice-recorder") {
            RandomAccessFile(f, "rw").use { out ->
                out.setLength(0)
                out.write(ByteArray(44))
                val buf = ByteArray(4800 * 2)
                var total = 0L
                while (line != null) {
                    val n = l.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    out.write(buf, 0, n)
                    total += n
                    var sum = 0.0
                    var i = 0
                    while (i + 1 < n) {
                        val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort() / 32768.0
                        sum += s * s; i += 2
                    }
                    val rms = sqrt(sum / (n / 2).coerceAtLeast(1)).toFloat()
                    synchronized(levels) { levels += (rms * 3f).coerceIn(0f, 1f) }
                }
                writeWavHeader(out, total)
            }
        }
        true
    } catch (e: Exception) {
        System.err.println("Microphone: ${e.message}")
        line = null; false
    }

    private fun writeWavHeader(out: RandomAccessFile, dataLen: Long) {
        fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        out.seek(0)
        out.write("RIFF".toByteArray()); out.write(le32(36 + dataLen)); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); out.write(le32(16)); out.write(le16(1)); out.write(le16(1))
        out.write(le32(48000)); out.write(le32(48000L * 2)); out.write(le16(2)); out.write(le16(16))
        out.write("data".toByteArray()); out.write(le32(dataLen))
    }

    private fun finishLine(): File? {
        val l = line ?: return null
        line = null
        runCatching { l.stop(); l.close() }
        worker?.join(2000)
        return wav
    }

    fun stop(): Result? {
        val f = finishLine() ?: return null
        val dur = System.currentTimeMillis() - started
        val wf = synchronized(levels) { levels.toList() }.ifEmpty { listOf(0.2f) }
        // Keep the waveform to about 100 points, like phones send.
        val step = (wf.size / 100).coerceAtLeast(1)
        val waveform = wf.chunked(step) { it.max() }
        val opus = File(f.parentFile, f.nameWithoutExtension + ".ogg")
        return if (Ffmpeg.available && Ffmpeg.toOpus(f, opus)) {
            f.delete()
            Result(opus, dur, waveform, "audio/ogg")
        } else Result(f, dur, waveform, "audio/wav")
    }

    fun cancel() {
        finishLine()?.delete()
    }
}
