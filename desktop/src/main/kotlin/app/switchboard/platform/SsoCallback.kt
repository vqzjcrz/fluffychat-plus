package app.switchboard.platform

import app.switchboard.core.Sb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Single sign-on on Linux: the browser is sent back to a one-time web server on
 * 127.0.0.1, which hands the login token to the SDK.
 */
object SsoCallback {
    private var server: ServerSocket? = null

    suspend fun start(): String = withContext(Dispatchers.IO) {
        runCatching { server?.close() }
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        server = s
        val base = "http://127.0.0.1:${s.localPort}"
        thread(isDaemon = true, name = "sso-callback") {
            try {
                s.soTimeout = 10 * 60 * 1000
                s.accept().use { sock ->
                    val line = sock.getInputStream().bufferedReader().readLine().orEmpty()
                    val path = line.split(' ').getOrNull(1).orEmpty()
                    val page = """
                        <!doctype html><html><head><meta charset="utf-8"><title>Switchboard</title>
                        <style>body{background:#000;color:#eee;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0}</style>
                        </head><body><div><h2>Signed in</h2><p>You can close this tab and go back to Switchboard.</p></div></body></html>
                    """.trimIndent()
                    val bytes = page.toByteArray()
                    sock.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes); flush()
                    }
                    if (path.contains("loginToken=")) {
                        Sb.matrix.scope.launch {
                            try { Sb.matrix.finishSso(base + path) } catch (e: Exception) {
                                app.switchboard.ui.AppState.nav.toast("Couldn't finish signing in: ${e.message}")
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { s.close() }
            }
        }
        "$base/sso"
    }
}
