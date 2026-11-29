package app.switchboard.platform

import app.switchboard.core.Bridges
import app.switchboard.core.Mxc
import app.switchboard.core.Prefs
import app.switchboard.core.RoomSummary
import app.switchboard.core.Sb
import app.switchboard.ui.AppState
import app.switchboard.ui.common.colorFor
import app.switchboard.ui.common.initialOf
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlin.concurrent.thread

/**
 * Desktop notifications. The app keeps syncing while it runs, so instead of push it
 * watches each chat's notification count (which already follows your push rules,
 * mutes and mentions-only settings) and shows a notification through notify-send
 * when a count goes up. Clicking it opens the chat.
 */
object DesktopNotifier {
    private var job: Job? = null
    private val last = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val shownIds = ConcurrentHashMap<String, String>()
    private var primed = false
    private var startedAt = 0L

    /** Whether the Switchboard window has focus (set by Main). */
    @Volatile var windowFocused = true

    /** Asks Main to bring the window to the front. */
    val raiseRequests = MutableStateFlow(0)

    private val _available = MutableStateFlow(true)
    val available: StateFlow<Boolean> = _available

    private val reelLink = Regex("instagram\\.com/(?:[^/?#\\s]+/)?(?:reels?|p|tv)/", RegexOption.IGNORE_CASE)

    fun start() {
        if (job != null) return
        _available.value = Platform.has("notify-send")
        primed = false
        startedAt = System.currentTimeMillis()
        job = Sb.matrix.scope.launch {
            Sb.matrix.summaries.collect { all -> check(all) }
        }
    }

    suspend fun stop() {
        job?.cancel()
        job = null
        last.clear()
    }

    fun clear(roomId: String) {
        shownIds.remove(roomId)?.let { id ->
            // Closes the notification through the notification daemon.
            Platform.run(
                "gdbus", "call", "--session", "--dest", "org.freedesktop.Notifications",
                "--object-path", "/org/freedesktop/Notifications", "--method", "org.freedesktop.Notifications.CloseNotification", id,
            )
        }
    }

    private fun check(all: Map<String, RoomSummary>) {
        // Right after starting, the chat list fills in over several updates: that's what was
        // already there, so nothing is announced until it settles.
        if (!primed || System.currentTimeMillis() - startedAt < 20_000) {
            all.values.forEach { last[it.id] = it.notificationCount to it.lastTs }
            primed = all.isNotEmpty()
            return
        }
        for (s in all.values) {
            val before = last[s.id]
            last[s.id] = s.notificationCount to s.lastTs
            if (s.isSpace) continue
            val isNew = when {
                s.isInvite -> before == null
                before == null -> s.notificationCount > 0
                else -> s.notificationCount > before.first && s.lastTs > before.second
            }
            if (!isNew || !shouldNotify(s)) continue
            show(s)
        }
    }

    private fun shouldNotify(s: RoomSummary): Boolean {
        if (!Prefs.getBool(KEY_ENABLED, true)) return false
        if (s.isMuted || s.previewIsOwn) return false
        if (windowFocused && s.id == Platform.activeRoom) return false
        val until = Sb.matrix.accountData.plus.snoozedUntil(s.id)
        if (until != null && until > System.currentTimeMillis()) return false
        // Reels notify only in the Reels room, not in the Instagram chat they came from.
        val protocol = Bridges.get(s.id)?.protocol.orEmpty()
        val instagram = protocol.contains("instagram", true) || protocol.contains("meta", true)
        if (instagram && reelLink.containsMatchIn(s.preview.orEmpty())) return false
        return true
    }

    private fun show(s: RoomSummary) {
        if (!_available.value) return
        val name = Sb.matrix.accountData.plus.displayName(s)
        val showText = Prefs.getBool(KEY_SHOW_TEXT, true)
        val title: String
        val body: String
        when {
            s.isInvite -> { title = name; body = "${s.inviterName ?: "Someone"} invited you" }
            !showText -> { title = name; body = "New message" }
            s.isDirect || s.previewSender == null || s.previewSender == name -> { title = name; body = s.preview.orEmpty() }
            else -> { title = name; body = "${s.previewSender}: ${s.preview.orEmpty()}" }
        }
        thread(isDaemon = true, name = "notify") {
            val icon = runCatching { iconFor(s, name) }.getOrNull()
            val cmd = mutableListOf("notify-send", "-a", "Switchboard", "-h", "string:desktop-entry:switchboard", "-p", "-w", "--action=default=Open")
            if (icon != null) cmd += listOf("-i", icon.absolutePath)
            shownIds[s.id]?.let { cmd += listOf("-r", it) }
            if (s.hasMention) cmd += listOf("-u", "critical")
            cmd += listOf(title, body.take(400).ifBlank { " " })
            if (Prefs.getBool(KEY_SOUND, true)) playSound()
            try {
                val p = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                val out = p.inputStream.bufferedReader()
                out.readLine()?.trim()?.takeIf { it.all(Char::isDigit) }?.let { shownIds[s.id] = it }
                val action = out.readLine()?.trim()
                p.waitFor()
                if (action == "default") {
                    raiseRequests.value++
                    javax.swing.SwingUtilities.invokeLater { AppState.nav.openChat(s.id) }
                }
            } catch (e: Exception) {
                System.err.println("notify-send: ${e.message}")
            }
        }
    }

    private fun playSound() {
        val sound = listOf(
            "/usr/share/sounds/freedesktop/stereo/message-new-instant.oga",
            "/usr/share/sounds/freedesktop/stereo/message.oga",
        ).map(::File).firstOrNull { it.exists() } ?: return
        when {
            Platform.has("pw-play") -> Platform.run("pw-play", sound.absolutePath)
            Platform.has("paplay") -> Platform.run("paplay", sound.absolutePath)
        }
    }

    /** The chat's (or space's) picture as a round PNG for the notification, or its initial. */
    private fun iconFor(s: RoomSummary, name: String): File {
        val url = s.avatarUrl
            ?: Sb.matrix.spaceChildren.value.entries.firstOrNull { (_, kids) -> kids.any { it.roomId == s.id } }
                ?.key?.let { Sb.matrix.summary(it)?.avatarUrl }
        val dir = File(Platform.cacheDir, "notify-icons").apply { mkdirs() }
        val key = MessageDigest.getInstance("SHA-1").digest((url ?: "letter:$name").toByteArray()).joinToString("") { "%02x".format(it) }
        val out = File(dir, "$key.png")
        if (out.exists()) return out
        val size = 128
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        val picture = url?.let { u ->
            runCatching {
                val mxc = Mxc.avatar(u, size) ?: return@runCatching null
                val client = Sb.matrix.client ?: return@runCatching null
                val bytes = kotlinx.coroutines.runBlocking { client.getMediaThumbnail(mxc.source(), size.toULong(), size.toULong()) }
                ImageIO.read(ByteArrayInputStream(bytes))
            }.getOrNull()
        }
        g.clip = Ellipse2D.Float(0f, 0f, size.toFloat(), size.toFloat())
        if (picture != null) {
            g.drawImage(picture, 0, 0, size, size, null)
        } else {
            g.color = Color(colorFor(s.id).toArgb(), true)
            g.fillRect(0, 0, size, size)
            g.color = Color.WHITE
            g.font = Font(Font.SANS_SERIF, Font.BOLD, (size * 0.42).toInt())
            val text = initialOf(name)
            val fm = g.fontMetrics
            g.drawString(text, (size - fm.stringWidth(text)) / 2, (size - fm.height) / 2 + fm.ascent)
        }
        g.stroke = BasicStroke(1f)
        g.dispose()
        ImageIO.write(img, "png", out)
        return out
    }

    const val KEY_ENABLED = "desktop_notifications"
    const val KEY_SOUND = "desktop_notification_sound"
    const val KEY_SHOW_TEXT = "desktop_notification_text"
}
