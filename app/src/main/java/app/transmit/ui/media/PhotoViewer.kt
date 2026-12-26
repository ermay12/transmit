package app.transmit.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import kotlinx.coroutines.launch

/** How far the photo on screen is zoomed in, and where to. */
@Stable
internal class PhotoZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    val zoomed get() = scale > 1f

    /** The fingers moved by [pan] and spread by [zoom], on a photo in [size]. Its edges stay outside the screen's. */
    fun transform(pan: Offset, zoom: Float, size: IntSize) {
        scale = (scale * zoom).coerceIn(1f, MAX)
        if (!zoomed) {
            offset = Offset.Zero
            return
        }
        val x = size.width * (scale - 1f) / 2
        val y = size.height * (scale - 1f) / 2
        offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
    }

    /** A double tap: in, or back out. */
    fun toggle() {
        scale = if (zoomed) 1f else DOUBLE_TAP
        offset = Offset.Zero
    }

    companion object {
        const val MAX = 6f
        const val DOUBLE_TAP = 2.5f
    }
}

/**
 * Full-screen photo viewer with pinch-to-zoom, opened on [opened]. Swiping goes through the chat's [photos] in the
 * order they were sent, older ones to the left; zoomed in, a drag moves around the photo instead.
 */
@Composable
fun PhotoViewer(opened: ChatPhoto, photos: ChatPhotos, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Read in here, not outside the dialog: its content is a composition of its own, which kept the first pager.
        val loaded by produceState<List<ChatPhoto>?>(null, photos) {
            photos.all().collect { list -> if (list.isNotEmpty() && (value != null || list.any { it.id == opened.id })) value = list }
        }
        val all = loaded
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // Until the chat's photos are read, the one opened shows on its own.
            if (all == null) {
                ZoomablePhoto(opened, remember { PhotoZoom() })
                PhotoActions(opened, onDismiss, Modifier.align(Alignment.TopStart))
            } else {
                PhotoPages(opened, all, photos, onDismiss)
            }
        }
    }
}

/** The chat's photos, [all], a page each, starting at [opened]. */
@Composable
private fun BoxScope.PhotoPages(opened: ChatPhoto, all: List<ChatPhoto>, photos: ChatPhotos, onDismiss: () -> Unit) {
    val pager = rememberPagerState(initialPage = all.indexOfFirst { it.id == opened.id }.coerceAtLeast(0)) { all.size }
    val current = all.getOrNull(pager.currentPage) ?: all.last()
    val zoom = remember(current.id) { PhotoZoom() }
    // A little ahead of the oldest, so the next swipe has somewhere to go.
    val nearOldest = pager.currentPage <= 1
    LaunchedEffect(nearOldest, all.first().id) { if (nearOldest) photos.lookFurtherBack() }
    // Keyed by photo, so older ones arriving in front of the one on screen don't move it.
    HorizontalPager(
        state = pager,
        key = { all[it].id },
        beyondViewportPageCount = 1,
        pageSpacing = 16.dp,
        userScrollEnabled = !zoom.zoomed,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        val photo = all[page]
        ZoomablePhoto(photo, zoom.takeIf { photo.id == current.id })
    }
    PhotoActions(current, onDismiss, Modifier.align(Alignment.TopStart))
}

@Composable
private fun PhotoActions(photo: ChatPhoto, onDismiss: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing)) {
        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
        Box(Modifier.weight(1f))
        IconButton(onClick = { scope.launch { MediaActions.save(context, photo.attachment) } }) { Icon(Icons.Default.Download, "Save", tint = Color.White) }
        IconButton(onClick = { scope.launch { MediaActions.share(context, photo.attachment) } }) { Icon(Icons.Default.Share, "Share", tint = Color.White) }
    }
}

/** [photo] on its page, zoomed by [zoom]; null for the pages beside the one on screen. */
@Composable
private fun ZoomablePhoto(photo: ChatPhoto, zoom: PhotoZoom?) {
    // Google Messages' photos download the first time they're shown.
    var state by remember(photo.attachment.uri) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = photo.attachment.uri,
            contentDescription = "Photo",
            contentScale = ContentScale.Fit,
            onState = { state = it },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(zoom) { if (zoom != null) detectZoom(zoom) }
                .pointerInput(zoom) { if (zoom != null) detectTapGestures(onDoubleTap = { zoom.toggle() }) }
                .graphicsLayer {
                    scaleX = zoom?.scale ?: 1f
                    scaleY = zoom?.scale ?: 1f
                    translationX = zoom?.offset?.x ?: 0f
                    translationY = zoom?.offset?.y ?: 0f
                },
        )
        when (state) {
            is AsyncImagePainter.State.Loading -> CircularProgressIndicator(color = Color.White)
            is AsyncImagePainter.State.Error -> Text("Couldn't load this photo", color = Color.White)
            else -> Unit
        }
    }
}

/**
 * Pinching, and dragging around a photo that's zoomed in. One finger on a photo that isn't is left alone: that's the
 * pager's swipe.
 */
private suspend fun PointerInputScope.detectZoom(zoom: PhotoZoom) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    var moved = Offset.Zero
    // One finger has to move a little first, or a double tap's jitter would count as a drag.
    var started = false
    do {
        val event = awaitPointerEvent()
        val pinching = event.changes.count { it.pressed } > 1
        if (pinching || zoom.zoomed) {
            val pan = event.calculatePan()
            moved += pan
            if (pinching || moved.getDistance() > viewConfiguration.touchSlop) started = true
            if (started) {
                zoom.transform(pan, event.calculateZoom(), size)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        }
    } while (event.changes.any { it.pressed })
}
