package com.yourname.pdftoolkit.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.PagePreviews
import com.yourname.pdftoolkit.ui.design.Paper
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** One page of a PDF in a file of its own, for trying a tool on it. */
internal object PreviewPages {
    private val lock = Mutex()

    private fun folder(context: Context) = File(context.cacheDir, "tool_previews").apply { mkdirs() }

    suspend fun single(context: Context, source: Uri, page: Int): File? = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = File(folder(context), "page_${"$source#$page".hashCode()}.pdf")
            // Left over from an earlier visit, the PDF at that address may have changed since.
            if (file.length() > 0 && System.currentTimeMillis() - file.lastModified() < 10 * 60_000) return@withLock file
            folder(context).listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60_000 }?.forEach { it.delete() }
            val input = context.contentResolver.openInputStream(source) ?: return@withLock null
            input.use { stream ->
                PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    if (document.numberOfPages == 0) return@withLock null
                    val original = document.getPage(page.coerceIn(0, document.numberOfPages - 1))
                    PDDocument().use { alone ->
                        val copy = alone.importPage(original)
                        // These can come from further up in the PDF, where the copy does not look.
                        copy.resources = original.resources
                        copy.mediaBox = original.mediaBox
                        copy.cropBox = original.cropBox
                        copy.rotation = original.rotation
                        alone.save(file)
                    }
                }
            }
            file
        }
    }

    fun output(context: Context): File = File.createTempFile("tried_", ".pdf", folder(context))
}

/**
 * What a tool will do, shown on a real page before anything is saved. The tool itself runs on a
 * copy of that one page, so what is seen here is what comes out.
 *
 * @param settings everything the result depends on. A change tries again.
 * @param work runs the tool from the first address into the file. False when it cannot.
 */
@Composable
fun ToolPreview(
    source: Uri,
    settings: Any?,
    modifier: Modifier = Modifier,
    page: Int = 0,
    work: suspend (input: Uri, output: File) -> Boolean
) {
    val context = LocalContext.current
    var shown by remember(source) { mutableStateOf<Bitmap?>(null) }
    var busy by remember(source) { mutableStateOf(true) }
    LaunchedEffect(source, page, settings) {
        // A moving slider does not need a picture of each step.
        if (shown != null) delay(250)
        busy = true
        try {
            val tried = withContext(Dispatchers.IO) {
                val single = PreviewPages.single(context, source, page) ?: return@withContext null
                val output = PreviewPages.output(context)
                try {
                    if (work(Uri.fromFile(single), output)) PagePreviews.load(context, Uri.fromFile(output))?.bitmap else null
                } finally {
                    output.delete()
                }
            }
            shown = tried ?: PagePreviews.load(context, source, page)?.bitmap ?: shown
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Without a preview the tool still works, and says itself what is wrong.
            Log.w("ToolPreview", "No preview: ${e.javaClass.simpleName}")
        } finally {
            busy = false
        }
    }
    Box(modifier, Alignment.Center) {
        val bitmap = shown
        if (bitmap != null) PageSheet(bitmap, stringResource(R.string.tool_preview, page + 1))
        if (busy) CircularProgressIndicator(Modifier.size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
    }
}

/** A page on paper, as large as it fits. */
@Composable
private fun PageSheet(bitmap: Bitmap, description: String, over: @Composable BoxScope.() -> Unit = {}) = BoxWithConstraints(
    Modifier.fillMaxSize(), Alignment.Center
) {
    val shape = (bitmap.width.toFloat() / bitmap.height).takeIf { it.isFinite() && it > 0f } ?: 1f
    val width = minOf(maxWidth, maxHeight * shape)
    Paper(Modifier.size(width, width / shape)) {
        Image(bitmap.asImageBitmap(), description, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        over()
    }
}

/** How much is cut off each side, as a part of the page the way it is shown. */
data class CropMargins(val left: Float = 0.05f, val top: Float = 0.05f, val right: Float = 0.05f, val bottom: Float = 0.05f) {
    fun limited() = CropMargins(
        left.coerceIn(0f, MOST), top.coerceIn(0f, MOST), right.coerceIn(0f, MOST), bottom.coerceIn(0f, MOST)
    )

    /** Drags the sides that are held by a part of the page. Both sides of a direction held means moving the frame. */
    fun dragged(held: Set<Side>, x: Float, y: Float): CropMargins {
        val dx = if (Side.LEFT in held && Side.RIGHT in held) x.coerceIn(maxOf(-left, right - MOST), minOf(right, MOST - left)) else x
        val dy = if (Side.TOP in held && Side.BOTTOM in held) y.coerceIn(maxOf(-top, bottom - MOST), minOf(bottom, MOST - top)) else y
        return CropMargins(
            if (Side.LEFT in held) left + dx else left, if (Side.TOP in held) top + dy else top,
            if (Side.RIGHT in held) right - dx else right, if (Side.BOTTOM in held) bottom - dy else bottom
        ).limited()
    }

    enum class Side { LEFT, TOP, RIGHT, BOTTOM }

    companion object {
        const val MOST = 0.4f
    }
}

/** The page with a frame around what stays. The frame, its sides and its corners can be dragged. */
@Composable
fun CropPreview(source: Uri, margins: CropMargins, onMargins: (CropMargins) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, source) { value = PagePreviews.load(context, source)?.bitmap }
    val current by rememberUpdatedState(margins)
    val change by rememberUpdatedState(onMargins)
    Box(modifier, Alignment.Center) {
        val page = bitmap
        if (page == null) CircularProgressIndicator(Modifier.size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
        else PageSheet(page, stringResource(R.string.tool_preview, 1)) {
            val line = Lightbox.colors.accent
            Canvas(
                Modifier.matchParentSize().pointerInput(Unit) {
                    var held = emptySet<CropMargins.Side>()
                    detectDragGestures(
                        onDragStart = { at ->
                            val reach = 32.dp.toPx()
                            val left = current.left * size.width
                            val right = (1f - current.right) * size.width
                            val top = current.top * size.height
                            val bottom = (1f - current.bottom) * size.height
                            val near = buildSet {
                                val toLeft = kotlin.math.abs(at.x - left)
                                val toRight = kotlin.math.abs(at.x - right)
                                val toTop = kotlin.math.abs(at.y - top)
                                val toBottom = kotlin.math.abs(at.y - bottom)
                                if (minOf(toLeft, toRight) < reach) add(if (toLeft < toRight) CropMargins.Side.LEFT else CropMargins.Side.RIGHT)
                                if (minOf(toTop, toBottom) < reach) add(if (toTop < toBottom) CropMargins.Side.TOP else CropMargins.Side.BOTTOM)
                            }
                            held = near.ifEmpty { CropMargins.Side.entries.toSet() }
                        },
                        onDrag = { event, by ->
                            event.consume()
                            change(current.dragged(held, by.x / size.width, by.y / size.height))
                        }
                    )
                }
            ) {
                val from = Offset(margins.left * size.width, margins.top * size.height)
                val to = Offset((1f - margins.right) * size.width, (1f - margins.bottom) * size.height)
                val shade = Color.Black.copy(alpha = 0.5f)
                drawRect(shade, Offset.Zero, Size(size.width, from.y))
                drawRect(shade, Offset(0f, to.y), Size(size.width, size.height - to.y))
                drawRect(shade, Offset(0f, from.y), Size(from.x, to.y - from.y))
                drawRect(shade, Offset(to.x, from.y), Size(size.width - to.x, to.y - from.y))
                drawRect(line, from, Size(to.x - from.x, to.y - from.y), style = Stroke(2.dp.toPx()))
                for (x in listOf(from.x, to.x)) for (y in listOf(from.y, to.y)) drawCircle(line, 7.dp.toPx(), Offset(x, y))
            }
        }
    }
}
