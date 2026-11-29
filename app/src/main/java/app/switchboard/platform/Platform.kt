package app.switchboard.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import app.switchboard.BuildConfig
import app.switchboard.core.MediaFiles
import app.switchboard.push.Notifier
import app.switchboard.push.PushSetup
import app.switchboard.ui.AppState
import org.matrix.rustcomponents.sdk.MediaSource
import java.io.File

/**
 * Everything the shared code needs from the operating system. The Linux app has its
 * own file with this same object (desktop/src/.../platform/Platform.kt).
 */
object Platform {
    lateinit var app: Context

    const val isDesktop = false
    const val name = "Android"
    const val deviceName = "Switchboard (Android)"
    const val SSO_REDIRECT = "app.switchboard://sso"

    val dataDir: File get() = app.filesDir
    val cacheDir: File get() = app.cacheDir

    val appVersion: String get() = BuildConfig.VERSION_NAME

    /** Where the server sends the browser back to after single sign-on. */
    suspend fun ssoRedirect(): String = SSO_REDIRECT

    fun openUrl(url: String) {
        runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun copyText(text: String) {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("message", text))
    }

    fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        app.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Hands a file to another app (open with / share). */
    fun shareFile(file: File, mime: String, title: String, view: Boolean = false) {
        val shared = File(app.cacheDir, "shared").apply { mkdirs() }
        val out = if (file.parentFile == shared) file else File(shared, file.name).also { file.copyTo(it, overwrite = true) }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", out)
        val i = if (view) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        app.startActivity(Intent.createChooser(i, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Downloads an attachment and opens it in another app. */
    suspend fun openAttachment(source: MediaSource, name: String, mime: String) {
        try {
            val f = MediaFiles.file(source, name, mime)
            val shared = File(app.cacheDir, "shared").apply { mkdirs() }
            val out = File(shared, name.replace('/', '_'))
            f.copyTo(out, overwrite = true)
            shareFile(out, mime, name, view = true)
        } catch (e: Exception) {
            AppState.nav.toast("Couldn't open the file: ${e.message}")
        }
    }

    fun openNotificationSettings() {
        val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(i) }
    }

    /** The chat on screen, which doesn't get notifications. */
    var activeRoom: String?
        get() = Notifier.activeRoom
        set(v) { Notifier.activeRoom = v }

    /** A chat was opened: its notifications are read. */
    fun clearNotifications(roomId: String) = Notifier.cancel(app, roomId)

    /** Signed in and syncing: set up push notifications. */
    fun onSyncStarted() = PushSetup.ensureRegistered(app)

    /** Signing out: stop push notifications for this device. */
    suspend fun onLogout() = PushSetup.unregister(app)
}
