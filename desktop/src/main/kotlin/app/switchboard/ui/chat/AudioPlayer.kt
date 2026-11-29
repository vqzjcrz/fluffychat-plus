package app.switchboard.ui.chat

import app.switchboard.core.MediaFiles
import app.switchboard.platform.Ffmpeg
import app.switchboard.platform.Platform
import app.switchboard.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.matrix.rustcomponents.sdk.MediaSource
import java.io.File
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip

/**
 * Plays voice messages and audio files. ffmpeg decodes them (voice messages are
 * Ogg Opus, which Java can't read) and Java Sound plays the result.
 */
object AudioPlayer {
    data class State(val key: String? = null, val playing: Boolean = false, val positionMs: Long = 0, val durationMs: Long = 0, val loading: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var clip: Clip? = null
    private var ticker: Job? = null

    fun toggle(key: String, source: MediaSource, mime: String?, name: String) {
        val s = _state.value
        val c = clip
        if (s.key == key && c != null) {
            if (c.isRunning) {
                c.stop(); _state.value = s.copy(playing = false)
            } else {
                if (c.framePosition >= c.frameLength) c.framePosition = 0
                c.start(); _state.value = s.copy(playing = true); tick()
            }
            return
        }
        stop()
        _state.value = State(key = key, loading = true)
        scope.launch {
            try {
                val file = MediaFiles.file(source, name, mime ?: "audio/ogg")
                val wav = File(File(Platform.cacheDir, "audio").apply { mkdirs() }, file.name + ".wav")
                if (!wav.exists() && !Ffmpeg.toWav(file, wav)) {
                    if (!Ffmpeg.available) AppState.nav.toast("Install ffmpeg to play voice messages")
                    else AppState.nav.toast("Couldn't play this audio")
                    _state.value = State()
                    return@launch
                }
                val input = AudioSystem.getAudioInputStream(wav)
                val newClip = AudioSystem.getClip()
                newClip.open(input)
                if (_state.value.key != key) { newClip.close(); return@launch }
                clip = newClip
                newClip.start()
                _state.value = State(key = key, playing = true, positionMs = 0, durationMs = newClip.microsecondLength / 1000)
                tick()
            } catch (e: Exception) {
                AppState.nav.toast("Couldn't play this audio: ${e.message}")
                _state.value = State()
            }
        }
    }

    fun seek(fraction: Float) {
        val c = clip ?: return
        c.framePosition = (c.frameLength * fraction.coerceIn(0f, 1f)).toInt()
        _state.value = _state.value.copy(positionMs = c.microsecondPosition / 1000)
    }

    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                val c = clip ?: break
                _state.value = _state.value.copy(positionMs = c.microsecondPosition / 1000)
                if (!c.isRunning) {
                    if (c.framePosition >= c.frameLength) _state.value = _state.value.copy(playing = false, positionMs = 0)
                    break
                }
                delay(200)
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        runCatching { clip?.stop(); clip?.close() }
        clip = null
        _state.value = State()
    }
}
