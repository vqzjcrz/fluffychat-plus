package app.switchboard.ui.chat

import org.matrix.rustcomponents.sdk.MediaSource

/** One picture or video the viewer can show. */
data class ViewerItem(
    val key: String,
    val source: MediaSource,
    val thumb: MediaSource?,
    val isVideo: Boolean,
    val mime: String?,
    val filename: String,
    val sender: String,
    val ts: Long,
    val roomId: String?,
    val eventId: String?,
    val externalUrl: String? = null,
)

fun TEvent.toViewerItem(roomId: String?): ViewerItem? = when (val b = body) {
    is Body.Image -> ViewerItem(key, b.source, b.thumb, false, b.mime, b.filename, senderName, ts, roomId, eventId)
    is Body.Video -> ViewerItem(key, b.source, b.thumb, true, b.mime, b.filename, senderName, ts, roomId, eventId)
    is Body.Reel -> ViewerItem(key, b.source, b.thumb, true, b.mime, b.filename, b.author, ts, roomId, eventId, b.url)
    is Body.Sticker -> ViewerItem(key, b.source, null, false, "image/png", b.body, senderName, ts, roomId, eventId)
    else -> null
}

