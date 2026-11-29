package app.switchboard.platform

import app.switchboard.core.MediaFiles
import app.switchboard.ui.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MediaSource
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/**
 * Everything the shared code needs from the operating system, for Linux. The
 * Android app has its own file with this same object.
 */
object Platform {
    const val isDesktop = true
    const val name = "Linux"
    const val deviceName = "Switchboard (Linux)"

    private fun xdg(env: String, fallback: String): File {
        val base = System.getenv(env)?.takeIf { it.isNotBlank() }?.let { File(it) } ?: File(System.getProperty("user.home"), fallback)
        return File(base, "switchboard").apply { mkdirs() }
    }

    val dataDir: File by lazy { xdg("XDG_DATA_HOME", ".local/share") }
    val cacheDir: File by lazy { xdg("XDG_CACHE_HOME", ".cache") }
    val configDir: File by lazy { xdg("XDG_CONFIG_HOME", ".config") }

    val appVersion: String by lazy {
        Platform::class.java.getResourceAsStream("/version.txt")?.bufferedReader()?.readText()?.trim()?.ifEmpty { null } ?: "dev"
    }

    /** The chat on screen, which doesn't get notifications while the window is focused. */
    @Volatile var activeRoom: String? = null

    /** Single sign-on comes back to a small web server on this computer. */
    suspend fun ssoRedirect(): String = SsoCallback.start()

    fun openUrl(url: String) = run("xdg-open", url)

    fun copyText(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    /** There's no share sheet on Linux, so text is copied instead. */
    fun shareText(text: String) {
        copyText(text)
        AppState.nav.toast("Copied to the clipboard")
    }

    /** Opens a file with its default app, or shows where it was saved. */
    fun shareFile(file: File, mime: String, title: String, view: Boolean = false) {
        if (view) run("xdg-open", file.absolutePath)
        else {
            run("xdg-open", file.parentFile.absolutePath)
            AppState.nav.toast("$title: ${file.absolutePath}")
        }
    }

    /** Downloads an attachment and opens it with its default app. */
    suspend fun openAttachment(source: MediaSource, name: String, mime: String) {
        try {
            val f = MediaFiles.file(source, name, mime)
            val dir = File(cacheDir, "opened").apply { mkdirs() }
            val out = File(dir, name.replace('/', '_').ifBlank { "file" })
            withContext(Dispatchers.IO) { f.copyTo(out, overwrite = true) }
            run("xdg-open", out.absolutePath)
        } catch (e: Exception) {
            AppState.nav.toast("Couldn't open the file: ${e.message}")
        }
    }

    fun openNotificationSettings() {
        AppState.nav.push(app.switchboard.ui.Screen.SettingsNotifications)
    }

    fun clearNotifications(roomId: String) = DesktopNotifier.clear(roomId)

    fun onSyncStarted() = DesktopNotifier.start()

    suspend fun onLogout() = DesktopNotifier.stop()

    /** Runs a command without waiting for it. */
    fun run(vararg cmd: String): Boolean = try {
        ProcessBuilder(*cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        true
    } catch (e: Exception) {
        System.err.println("Couldn't run ${cmd.first()}: ${e.message}")
        false
    }

    /** Whether a command is installed. */
    fun has(cmd: String): Boolean =
        System.getenv("PATH").orEmpty().split(':').any { File(it, cmd).canExecute() }

    /** The user's Downloads folder. */
    val downloadsDir: File by lazy {
        val fromXdg = runCatching {
            ProcessBuilder("xdg-user-dir", "DOWNLOAD").start().inputStream.bufferedReader().readText().trim()
        }.getOrNull()?.takeIf { it.isNotBlank() && it != System.getProperty("user.home") }
        File(fromXdg ?: (System.getProperty("user.home") + "/Downloads")).apply { mkdirs() }
    }
}
