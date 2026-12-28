package com.yourname.pdftoolkit.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.design.LightboxIconButton
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private class Compared(val before: Bitmap, val after: Bitmap, val sizeBefore: Long, val sizeAfter: Long)

/**
 * A page before and after a tool, one over the other. Dragging moves the line between them, and two fingers
 * bring the page closer, because that is where a difference shows.
 *
 * @param work runs the tool from the first address into the file. False when it cannot.
 */
@Composable
internal fun ComparePreview(
    source: Uri, settings: Any?, page: Int, onPage: (Int) -> Unit, modifier: Modifier = Modifier, work: suspend (input: Uri, output: File) -> Boolean
) {
    val context = LocalContext.current
    var shown by remember(source, page) { mutableStateOf<Compared?>(null) }
    var busy by remember(source, page) { mutableStateOf(true) }
    var count by remember(source) { mutableIntStateOf(0) }
    LaunchedEffect(source) { count = com.yourname.pdftoolkit.ui.design.PagePreviews.load(context, source)?.pageCount ?: 0 }
    LaunchedEffect(source, page, settings) {
        // A moving slider does not need a picture of each step.
        if (shown != null) delay(350)
        busy = true
        try {
            withContext(Dispatchers.IO) {
                val single = PreviewPages.single(context, source, page) ?: return@withContext null
                val output = PreviewPages.output(context)
                try {
                    val before = shown?.before ?: picture(context, single) ?: return@withContext null
                    val after = if (work(Uri.fromFile(single), output) && output.length() > 0) picture(context, output) else null
                    if (after == null) null else Compared(before, after, single.length(), output.length())
                } finally {
                    output.delete()
                }
            }?.let { shown = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w("ComparePreview", "No preview: ${e.javaClass.simpleName}")
        } finally {
            busy = false
        }
    }
    val said = stringResource(R.string.compare_page, page + 1)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth().semantics { contentDescription = said }, Alignment.Center) {
            shown?.let { TwoSheets(it) }
            if (busy) CircularProgressIndicator(Modifier.size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (count > 1) LightboxIconButton(LightboxIcons.Previous, stringResource(R.string.compare_previous), { onPage(page - 1) }, enabled = page > 0)
            val now = shown
            Text(
                if (now == null) said else stringResource(R.string.compare_sizes, page + 1, FileManager.formatFileSize(now.sizeBefore), FileManager.formatFileSize(now.sizeAfter)),
                Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            if (count > 1) LightboxIconButton(LightboxIcons.Next, stringResource(R.string.compare_next), { onPage(page + 1) }, enabled = page < count - 1)
        }
    }
}

private suspend fun picture(context: android.content.Context, file: File): Bitmap? {
    val pages = CropPages.open(context, Uri.fromFile(file))
    return try { pages.picture(0, 2200) } finally { pages.close() }
}

@Composable
private fun TwoSheets(pair: Compared) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
    val shape = (pair.before.width.toFloat() / pair.before.height).takeIf { it.isFinite() && it > 0f } ?: 1f
    val wide = minOf(maxWidth, maxHeight * shape)
    val viewWidth = constraints.maxWidth.toFloat()
    val viewHeight = constraints.maxHeight.toFloat()
    val width = with(LocalDensity.current) { wide.toPx() }
    val height = width / shape
    var zoom by remember { mutableFloatStateOf(1f) }
    var middle by remember { mutableStateOf(Offset.Zero) }
    // Where the line is, across what is seen.
    var line by remember { mutableFloatStateOf(0.5f) }
    fun within(at: Offset, zoom: Float): Offset {
        val x = ((width * zoom - viewWidth) / 2f).coerceAtLeast(0f)
        val y = ((height * zoom - viewHeight) / 2f).coerceAtLeast(0f)
        return Offset(at.x.coerceIn(-x, x), at.y.coerceIn(-y, y))
    }
    val left = ((viewWidth - width * zoom) / 2f).coerceAtLeast(0f)
    val edge = left + (viewWidth - 2 * left) * line
    val moved = Modifier.size(wide, wide / shape).graphicsLayer {
        transformOrigin = TransformOrigin.Center
        scaleX = zoom
        scaleY = zoom
        translationX = middle.x
        translationY = middle.y
    }
    Box(
        Modifier.fillMaxSize().pointerInput(viewWidth, viewHeight, width) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) {
                        val next = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                        val at = event.calculateCentroid(useCurrent = false) - Offset(viewWidth / 2f, viewHeight / 2f)
                        middle = within(at - (at - middle) * (next / zoom) + event.calculatePan(), next)
                        zoom = next
                        event.changes.forEach { it.consume() }
                    } else event.changes.firstOrNull { it.pressed && it.positionChanged() }?.let {
                        // One finger moves the line, and a closer page up and down.
                        line = ((it.position.x - left) / (viewWidth - 2 * left)).coerceIn(0f, 1f)
                        if (zoom > 1f) middle = within(middle + Offset(0f, it.position.y - it.previousPosition.y), zoom)
                        it.consume()
                    }
                } while (event.changes.any { it.pressed })
            }
        }, Alignment.Center
    ) {
        Box(Modifier.fillMaxSize().drawWithContent { clipRect(right = edge) { this@drawWithContent.drawContent() } }, Alignment.Center) {
            Image(pair.before.asImageBitmap(), null, moved, contentScale = ContentScale.FillBounds)
        }
        Box(Modifier.fillMaxSize().drawWithContent { clipRect(left = edge) { this@drawWithContent.drawContent() } }, Alignment.Center) {
            Image(pair.after.asImageBitmap(), null, moved, contentScale = ContentScale.FillBounds)
        }
        val ink = Lightbox.colors.accentLine
        Canvas(Modifier.fillMaxSize()) {
            drawLine(ink, Offset(edge, 0f), Offset(edge, size.height), 2.dp.toPx())
            drawCircle(ink, 11.dp.toPx(), Offset(edge, size.height / 2f))
            drawCircle(Color.White, 4.dp.toPx(), Offset(edge, size.height / 2f))
        }
        if (line > 0.2f) Tag(stringResource(R.string.compare_before), Modifier.align(Alignment.TopStart))
        if (line < 0.8f) Tag(stringResource(R.string.compare_after), Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) = Text(
    text, modifier.padding(8.dp).background(Color.Black.copy(alpha = 0.72f), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
    color = Color.White, style = MaterialTheme.typography.labelMedium
)
