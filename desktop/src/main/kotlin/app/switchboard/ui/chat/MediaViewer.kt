package app.switchboard.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.switchboard.core.MediaFiles
import app.switchboard.core.Mxc
import app.switchboard.platform.Platform
import app.switchboard.platform.PlatformBackHandler
import app.switchboard.ui.AppState
import app.switchboard.ui.theme.Inter
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-window picture viewer (Linux). Pictures zoom with the mouse wheel and pan by
 * dragging; videos and reels play in your default video player. Arrow keys move
 * between items, Escape closes.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaViewer(
    items: List<ViewerItem>,
    startKey: String,
    /** Double-clicking reacts to the message. */
    onDoubleTap: ((ViewerItem) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val start = items.indexOfFirst { it.key == startKey }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start) { items.size }
    val focus = remember { FocusRequester() }
    PlatformBackHandler(onBack = onClose)
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f))
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { scope.launch { pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0)) }; true }
                    Key.DirectionRight -> { scope.launch { pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(items.size - 1)) }; true }
                    Key.Escape -> { onClose(); true }
                    else -> false
                }
            },
    ) {
        HorizontalPager(state = pager, beyondViewportPageCount = 1, key = { items[it].key }, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            if (item.isVideo) VideoPage(item, onDoubleTap?.let { f -> { f(item) } })
            else ImagePage(item, onDoubleTap?.let { f -> { f(item) } })
        }
        val item = items.getOrNull(pager.currentPage)
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIcon(Icons.Filled.Close, "Close (Esc)", onClose)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                if (item != null) {
                    Text(item.sender, color = Color.White, fontFamily = Inter, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(formatTime(item.ts), color = Color.White.copy(alpha = 0.7f), fontFamily = Inter, maxLines = 1)
                }
            }
            if (item?.externalUrl != null) RoundIcon(Icons.AutoMirrored.Outlined.OpenInNew, "Open on Instagram") { openUri(item.externalUrl) }
            if (item != null) {
                RoundIcon(Icons.Outlined.FolderOpen, "Open with another app") {
                    scope.launch { app.switchboard.platform.Platform.openAttachment(item.source, item.filename.ifBlank { "media" }, item.mime ?: "application/octet-stream") }
                }
                RoundIcon(Icons.Outlined.Download, "Save to Downloads") { scope.launch { saveMedia(item) } }
            }
        }
        if (items.size > 1) {
            if (pager.currentPage > 0) Box(Modifier.align(Alignment.CenterStart).padding(12.dp)) {
                RoundIcon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous") { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
            }
            if (pager.currentPage < items.size - 1) Box(Modifier.align(Alignment.CenterEnd).padding(12.dp)) {
                RoundIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next") { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
            }
        }
    }
}

@Composable
private fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = Color.White)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ImagePage(item: ViewerItem, onDoubleTap: (() -> Unit)?) {
    val context = LocalPlatformContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize()
            .onPointerEvent(PointerEventType.Scroll) { e ->
                val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                scale = (scale * if (dy < 0) 1.15f else 1 / 1.15f).coerceIn(1f, 8f)
                if (scale == 1f) { ox = 0f; oy = 0f }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (onDoubleTap != null && scale == 1f) onDoubleTap()
                    else { scale = 1f; ox = 0f; oy = 0f }
                })
            }
            .pointerInput(Unit) {
                detectDragGestures { change, amount ->
                    if (scale > 1f) { change.consume(); ox += amount.x; oy += amount.y }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = remember(item.key) { ImageRequest.Builder(context).data(Mxc.of(item.source)).placeholderMemoryCacheKey(item.thumb?.let { Mxc.of(it, 640, 640).key }).build() },
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(top = 56.dp).graphicsLayer { scaleX = scale; scaleY = scale; translationX = ox; translationY = oy },
        )
    }
}

/** Videos play in the default video player (mpv, VLC, …). */
@Composable
private fun VideoPage(item: ViewerItem, onDoubleTap: (() -> Unit)?) {
    val context = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    fun play() {
        if (loading) return
        loading = true
        scope.launch {
            try {
                Platform.openAttachment(item.source, item.filename.ifBlank { "video.mp4" }, item.mime ?: "video/mp4")
            } finally { loading = false }
        }
    }
    Box(
        Modifier.fillMaxSize().padding(top = 56.dp).pointerInput(item.key) {
            detectTapGestures(onDoubleTap = { onDoubleTap?.invoke() }, onTap = { play() })
        },
        contentAlignment = Alignment.Center,
    ) {
        if (item.thumb != null) AsyncImage(
            model = remember(item.key) { ImageRequest.Builder(context).data(Mxc.of(item.thumb, 640, 640)).build() },
            contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(84.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(36.dp))
                else Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(48.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Plays in your video player", color = Color.White, fontFamily = Inter,
                modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** Saves a picture or video to your Downloads folder. */
suspend fun saveMedia(item: ViewerItem) {
    try {
        val f = MediaFiles.file(item.source, item.filename, item.mime ?: "application/octet-stream")
        val name = item.filename.ifBlank { "switchboard_${item.ts}" }.replace('/', '_')
        var out = File(Platform.downloadsDir, name)
        var n = 1
        while (out.exists()) out = File(Platform.downloadsDir, "${name.substringBeforeLast('.')} ($n)" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }).also { n++ }
        withContext(Dispatchers.IO) { f.copyTo(out) }
        AppState.nav.toast("Saved to ${out.absolutePath}")
    } catch (e: Exception) { AppState.nav.toast("Couldn't save: ${e.message}") }
}
