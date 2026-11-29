package app.switchboard.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import app.switchboard.core.FileSource
import app.switchboard.core.LocalFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** A file picked from another app or shared to Switchboard (a content:// URI). */
class UriSource(val uri: Uri) : FileSource {
    override val name: String get() = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    override suspend fun toLocal(): LocalFile = copyToCache(Platform.app, uri)
}

/** Copies a picked file into the cache so it can be uploaded. */
suspend fun copyToCache(context: Context, uri: Uri): LocalFile = withContext(Dispatchers.IO) {
    val cr = context.contentResolver
    var name = "file"
    var size = -1L
    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.let { name = it }
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    val mime = cr.getType(uri)
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
    val dir = File(context.cacheDir, "upload").apply { mkdirs() }
    val out = File(dir, UUID.randomUUID().toString().take(8) + "_" + name.replace('/', '_'))
    cr.openInputStream(uri)?.use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        ?: throw IllegalStateException("Couldn't read the file")
    LocalFile(out, name, mime, if (size > 0) size else out.length())
}

/** Reads sizes and lengths of media files before they're sent. */
object MediaProbe {
    data class Video(val width: Int, val height: Int, val durationMs: Long, val thumbnail: File?)

    fun imageSize(f: File): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    fun video(f: File): Video {
        val r = MediaMetadataRetriever()
        var w = 0; var h = 0; var dur = 0L
        var thumb: File? = null
        try {
            r.setDataSource(f.absolutePath)
            w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            r.getFrameAtTime(0)?.let { bmp ->
                val tf = File(f.parentFile, f.name + ".thumb.jpg")
                FileOutputStream(tf).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                thumb = tf
            }
        } catch (_: Exception) {
        } finally { runCatching { r.release() } }
        return Video(w, h, dur, thumb)
    }

    fun audioDurationMs(f: File): Long = runCatching {
        MediaMetadataRetriever().run {
            setDataSource(f.absolutePath)
            val d = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            release(); d
        }
    }.getOrDefault(0L)
}
