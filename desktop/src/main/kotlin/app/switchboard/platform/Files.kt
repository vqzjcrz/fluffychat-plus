package app.switchboard.platform

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/** Guesses a file's MIME type from the system's database, then its extension. */
fun mimeOf(f: File): String {
    runCatching { Files.probeContentType(f.toPath()) }.getOrNull()?.let { return it }
    return when (f.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "heic" -> "image/heic"
        "svg" -> "image/svg+xml"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        "ogg", "opus", "oga" -> "audio/ogg"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "txt", "log" -> "text/plain"
        else -> "application/octet-stream"
    }
}

/** Runs ffmpeg/ffprobe (if installed) and returns stdout, or null. */
object Ffmpeg {
    val available: Boolean by lazy { Platform.has("ffmpeg") }

    fun run(vararg args: String, timeoutSec: Long = 120): String? = try {
        val p = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader().readText()
        if (p.waitFor(timeoutSec, TimeUnit.SECONDS) && p.exitValue() == 0) out else null
    } catch (_: Exception) { null }

    /** Decodes any audio file to a 16-bit WAV that Java can play. */
    fun toWav(input: File, out: File): Boolean =
        run("ffmpeg", "-v", "error", "-y", "-i", input.absolutePath, "-ac", "1", "-ar", "48000", "-sample_fmt", "s16", "-f", "wav", out.absolutePath) != null && out.length() > 44

    /** Encodes a WAV recording as Ogg Opus, the format phones expect for voice messages. */
    fun toOpus(input: File, out: File): Boolean =
        run("ffmpeg", "-v", "error", "-y", "-i", input.absolutePath, "-c:a", "libopus", "-b:a", "32k", "-application", "voip", out.absolutePath) != null && out.length() > 0
}

/** Reads sizes and lengths of media files before they're sent. */
object MediaProbe {
    data class Video(val width: Int, val height: Int, val durationMs: Long, val thumbnail: File?)

    fun imageSize(f: File): Pair<Int, Int>? = runCatching {
        ImageIO.createImageInputStream(f).use { input ->
            val readers = ImageIO.getImageReaders(input)
            if (!readers.hasNext()) return@use null
            val r = readers.next()
            try { r.input = input; r.getWidth(0) to r.getHeight(0) } finally { r.dispose() }
        }
    }.getOrNull() ?: skiaSize(f)

    private fun skiaSize(f: File): Pair<Int, Int>? = runCatching {
        val img = org.jetbrains.skia.Image.makeFromEncoded(f.readBytes())
        (img.width to img.height).also { img.close() }
    }.getOrNull()

    fun video(f: File): Video {
        if (!Platform.has("ffprobe")) return Video(0, 0, 0, null)
        val info = Ffmpeg.run(
            "ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height:format=duration",
            "-of", "default=noprint_wrappers=1", f.absolutePath,
        ).orEmpty()
        fun value(k: String) = Regex("^$k=(.+)$", RegexOption.MULTILINE).find(info)?.groupValues?.get(1)
        val w = value("width")?.toIntOrNull() ?: 0
        val h = value("height")?.toIntOrNull() ?: 0
        val dur = ((value("duration")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        val thumb = File(f.parentFile, f.name + ".thumb.jpg")
        val ok = Ffmpeg.available && Ffmpeg.run("ffmpeg", "-v", "error", "-y", "-i", f.absolutePath, "-frames:v", "1", "-q:v", "4", thumb.absolutePath) != null
        return Video(w, h, dur, thumb.takeIf { ok && it.length() > 0 })
    }

    fun audioDurationMs(f: File): Long {
        if (!Platform.has("ffprobe")) return 0
        val out = Ffmpeg.run("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", f.absolutePath)
        return ((out?.trim()?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
    }
}
