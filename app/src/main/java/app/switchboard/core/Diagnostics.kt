package app.switchboard.core

import app.switchboard.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Helps find out why the app can't reach a homeserver. */
object Diagnostics {
    fun logDir() = File(Platform.dataDir, "logs").apply { mkdirs() }

    /** Tries the server with Android's own networking, to tell network trouble from SDK trouble. */
    suspend fun probe(server: String): String = withContext(Dispatchers.IO) {
        val host = server.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').ifEmpty { return@withContext "" }
        val url = "https://$host/_matrix/client/versions"
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000; conn.readTimeout = 8000
            val code = conn.responseCode
            conn.disconnect()
            "${Platform.name} itself reaches $host fine (HTTP $code), so the problem is inside Switchboard's network code. Tap Share logs and send them."
        } catch (e: Exception) {
            "${Platform.name} can't reach $host either (${e.javaClass.simpleName}: ${e.message}). This is the network or VPN, not your password."
        }
    }

    /** Zips the SDK logs and opens the share sheet (Android) or shows the file (Linux). */
    fun shareLogs() {
        val dir = logDir()
        val out = File(File(Platform.cacheDir, "shared").apply { mkdirs() }, "switchboard-logs.zip")
        ZipOutputStream(out.outputStream()).use { zip ->
            dir.listFiles()?.sortedBy { it.lastModified() }?.takeLast(6)?.forEach { f ->
                zip.putNextEntry(ZipEntry(f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        Platform.shareFile(out, "application/zip", "Share logs")
    }
}
