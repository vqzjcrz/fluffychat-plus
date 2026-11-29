package app.switchboard

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadXmlImageVector
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.switchboard.core.Diagnostics
import app.switchboard.core.Prefs
import app.switchboard.core.Sb
import app.switchboard.platform.BackDispatcher
import app.switchboard.platform.DesktopNotifier
import app.switchboard.platform.FileStore
import app.switchboard.platform.MediaLoader
import app.switchboard.platform.Platform
import app.switchboard.ui.AppState
import app.switchboard.ui.SwitchboardApp
import coil3.compose.setSingletonImageLoaderFactory
import kotlinx.coroutines.flow.MutableStateFlow
import org.matrix.rustcomponents.sdk.LogLevel
import org.matrix.rustcomponents.sdk.TracingConfiguration
import org.matrix.rustcomponents.sdk.TracingFileConfiguration
import org.matrix.rustcomponents.sdk.initPlatform
import org.xml.sax.InputSource
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Set by a second launch (or a notification) to bring the window back. */
private val showRequests = MutableStateFlow(0)

fun main(args: Array<String>) {
    // CI check that the native SDK loads and matches its bindings.
    if ("--self-test" in args) {
        (System.getProperty("switchboard.libdir") ?: System.getProperty("compose.application.resources.dir"))
            ?.let { System.setProperty("jna.library.path", it) }
        val sha = org.matrix.rustcomponents.sdk.sdkGitSha()
        val md = org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown("**ok**")
        println("Matrix SDK loaded: $sha ${md.javaClass.simpleName}")
        exitProcess(0)
    }
    if (args.firstOrNull() == "--screenshots") {
        Screens.render(File(args.getOrNull(1) ?: "screens"))
        exitProcess(0)
    }
    // Only one Switchboard at a time: launching it again shows the running one.
    if (signalRunningInstance()) exitProcess(0)
    listenForOtherLaunches()

    // The Matrix SDK's native library ships next to the app (or comes from the
    // project's sdk folder when run from source).
    (System.getProperty("switchboard.libdir") ?: System.getProperty("compose.application.resources.dir"))
        ?.let { System.setProperty("jna.library.path", it) }

    val store = FileStore(File(Platform.configDir, "settings.json"))
    val fresh = store.isNew
    Prefs.init(store)
    if (fresh) Prefs.setSendOnEnter(true)
    Runtime.getRuntime().addShutdownHook(Thread { store.flush() })

    runCatching {
        initPlatform(
            TracingConfiguration(
                logLevel = LogLevel.INFO,
                traceLogPacks = emptyList(),
                extraTargets = emptyList(),
                writeToStdoutOrSystem = false,
                writeToFiles = TracingFileConfiguration(
                    path = Diagnostics.logDir().absolutePath, filePrefix = "switchboard", fileSuffix = "log",
                    maxTotalSizeBytes = 20_000_000u, maxAgeSeconds = 3u * 24u * 3600u,
                ),
            ),
            true,
        )
    }.onFailure { System.err.println("Matrix SDK logging: ${it.message}") }

    Sb.matrix.restore()
    Sb.matrix.onForeground()

    // The mouse's back button goes back, like Escape.
    Toolkit.getDefaultToolkit().addAWTEventListener({ e ->
        if (e is MouseEvent && e.id == MouseEvent.MOUSE_PRESSED && e.button == 4) {
            if (!BackDispatcher.back()) AppState.nav.pop()
        }
    }, AWTEvent.MOUSE_EVENT_MASK)

    application {
        val state = rememberWindowState(
            size = DpSize(Prefs.getLong("window_w", 1240).toInt().dp, Prefs.getLong("window_h", 820).toInt().dp),
            position = WindowPosition.PlatformDefault,
            placement = if (Prefs.getBool("window_max")) WindowPlacement.Maximized else WindowPlacement.Floating,
        )
        val visible = remember { androidx.compose.runtime.mutableStateOf(true) }
        val density = LocalDensity.current
        val icon = remember(density) {
            Platform::class.java.getResourceAsStream("/logo_mark.xml")!!.use { loadXmlImageVector(InputSource(it), density) }
        }
        Window(
            onCloseRequest = {
                Prefs.putLong("window_w", state.size.width.value.toLong())
                Prefs.putLong("window_h", state.size.height.value.toLong())
                Prefs.putBool("window_max", state.placement == WindowPlacement.Maximized)
                if (Prefs.getBool(KEY_BACKGROUND, true)) visible.value = false else exitApplication()
            },
            visible = visible.value,
            title = "Switchboard",
            icon = rememberVectorPainter(icon),
            state = state,
            onKeyEvent = { e ->
                when {
                    e.type != KeyEventType.KeyDown -> false
                    e.key == Key.Escape -> BackDispatcher.back() || AppState.nav.pop()
                    e.isCtrlPressed && e.key == Key.Q -> { exitApplication(); true }
                    else -> false
                }
            },
        ) {
            setSingletonImageLoaderFactory { MediaLoader.newImageLoader(it) }
            LaunchedEffect(Unit) {
                window.minimumSize = java.awt.Dimension(420, 560)
                window.addWindowFocusListener(object : WindowAdapter() {
                    override fun windowGainedFocus(e: WindowEvent?) {
                        DesktopNotifier.windowFocused = true
                        Sb.matrix.onForeground()
                        Platform.activeRoom?.let { DesktopNotifier.clear(it) }
                    }
                    override fun windowLostFocus(e: WindowEvent?) { DesktopNotifier.windowFocused = false }
                })
            }
            LaunchedEffect(Unit) {
                kotlinx.coroutines.flow.merge(showRequests, DesktopNotifier.raiseRequests).collect { n ->
                    if (n == 0) return@collect
                    visible.value = true
                    if (state.isMinimized) state.isMinimized = false
                    window.toFront()
                    window.requestFocus()
                }
            }
            SwitchboardApp()
        }
    }
    exitProcess(0)
}

const val KEY_BACKGROUND = "keep_running_in_background"

private val portFile get() = File(Platform.cacheDir, "instance.port")

/** If Switchboard is already running, asks it to show its window. */
private fun signalRunningInstance(): Boolean {
    val port = runCatching { portFile.readText().trim().toInt() }.getOrNull() ?: return false
    return runCatching {
        Socket(InetAddress.getLoopbackAddress(), port).use { s ->
            s.soTimeout = 2000
            s.getOutputStream().write("show switchboard\n".toByteArray())
            s.getInputStream().bufferedReader().readLine() == "ok"
        }
    }.getOrDefault(false)
}

private fun listenForOtherLaunches() {
    val server = runCatching { ServerSocket(0, 4, InetAddress.getLoopbackAddress()) }.getOrNull() ?: return
    portFile.writeText(server.localPort.toString())
    thread(isDaemon = true, name = "single-instance") {
        while (true) {
            val s = runCatching { server.accept() }.getOrNull() ?: break
            runCatching {
                s.use {
                    it.soTimeout = 2000
                    if (it.getInputStream().bufferedReader().readLine() == "show switchboard") {
                        it.getOutputStream().write("ok\n".toByteArray())
                        showRequests.value++
                    }
                }
            }
        }
    }
}
