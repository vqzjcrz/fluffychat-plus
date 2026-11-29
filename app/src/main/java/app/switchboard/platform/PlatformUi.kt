package app.switchboard.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.emoji2.emojipicker.EmojiPickerView
import app.switchboard.R
import app.switchboard.core.FileSource
import app.switchboard.core.PathSource
import app.switchboard.ui.theme.Sbt
import java.io.File

/** Back gesture / back button handling (Escape on Linux). */
@Composable
fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit) = BackHandler(enabled, onBack)

/** The Switchboard logo (Patch S). */
@Composable
fun LogoMark(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.logo_mark), null, modifier)
}

/** Picks files to send: photos and videos, a camera picture, or any file. */
class AttachmentPicker(
    val pickMedia: () -> Unit,
    val takePhoto: (() -> Unit)?,
    val pickFiles: () -> Unit,
)

@Composable
fun rememberAttachmentPicker(onPicked: (List<FileSource>) -> Unit): AttachmentPicker {
    val context = LocalContext.current
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) onPicked(uris.map { UriSource(it) })
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onPicked(uris.map { UriSource(it) })
    }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        if (ok && f != null) onPicked(listOf(PathSource(f, "image/jpeg")))
    }
    return AttachmentPicker(
        pickMedia = { pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        takePhoto = {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
            cameraFile = f
            takePicture.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", f))
        },
        pickFiles = { pickFile.launch(arrayOf("*/*")) },
    )
}

/** Picks one picture (profile and chat pictures). Returns the function that opens the picker. */
@Composable
fun rememberImagePicker(onPicked: (FileSource) -> Unit): () -> Unit {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPicked(UriSource(uri))
    }
    return { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/** Microphone access for voice messages. */
class MicAccess(val granted: () -> Boolean, val request: () -> Unit)

@Composable
fun rememberMicAccess(): MicAccess {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return MicAccess(
        granted = { ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
        request = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
    )
}

/**
 * Full-height emoji picker. It's a plain dialog rather than a bottom sheet: a sheet's
 * drag gesture fights the picker's own scrolling, so the list couldn't scroll.
 */
@Composable
fun EmojiPickerSheet(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val c = Sbt.c
    val light = c.isLight
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.85f).padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(20.dp)).background(c.surface),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Pick an emoji", style = Sbt.body, color = c.text, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close", tint = c.textMuted) }
            }
            AndroidView(
                factory = { ctx ->
                    val themed = android.view.ContextThemeWrapper(ctx, if (light) app.switchboard.R.style.Theme_Switchboard_PickerLight else app.switchboard.R.style.Theme_Switchboard_Picker)
                    EmojiPickerView(themed).apply {
                        setOnEmojiPickedListener { item -> onPick(item.emoji); onDismiss() }
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}


/** Records voice messages as Ogg Opus (or AAC on older phones). */
class VoiceRecorder {
    private val context: Context get() = Platform.app
    data class Result(val file: File, val durationMs: Long, val waveform: List<Float>, val mime: String)

    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var started = 0L
    private var mime = "audio/ogg"
    private val levels = mutableListOf<Float>()
    private var sampler: Thread? = null

    fun start(): Boolean = try {
        val dir = File(context.cacheDir, "voice").apply { mkdirs() }
        val useOpus = Build.VERSION.SDK_INT >= 29
        val f = File(dir, "voice_${System.currentTimeMillis()}." + if (useOpus) "ogg" else "m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        if (useOpus) {
            r.setOutputFormat(MediaRecorder.OutputFormat.OGG); r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS); mime = "audio/ogg"
        } else {
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); mime = "audio/mp4"
        }
        r.setAudioSamplingRate(48000)
        r.setAudioEncodingBitRate(48000)
        r.setOutputFile(f.absolutePath)
        r.prepare(); r.start()
        rec = r; file = f; started = System.currentTimeMillis()
        levels.clear()
        sampler = Thread {
            try {
                while (rec != null) {
                    val amp = runCatching { rec?.maxAmplitude ?: 0 }.getOrDefault(0)
                    synchronized(levels) { levels += (amp / 32767f).coerceIn(0f, 1f) }
                    Thread.sleep(100)
                }
            } catch (_: InterruptedException) {}
        }.also { it.start() }
        true
    } catch (e: Exception) {
        rec = null; false
    }

    fun stop(): Result? {
        val r = rec ?: return null
        rec = null
        sampler?.interrupt()
        return try {
            r.stop(); r.release()
            val f = file ?: return null
            val wf = synchronized(levels) { levels.toList() }
            Result(f, System.currentTimeMillis() - started, wf.ifEmpty { listOf(0.2f) }, mime)
        } catch (_: Exception) {
            runCatching { r.release() }; null
        }
    }

    fun cancel() {
        val r = rec ?: return
        rec = null
        sampler?.interrupt()
        runCatching { r.stop() }; runCatching { r.release() }
        file?.delete()
    }
}
