package com.yourname.pdftoolkit.ui.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Muted ink for something printed on white paper, in light and dark alike. */
internal val PaperMuted = Color(0xFF6B7176)

/** A sheet of white paper lying on the table. */
@Composable
fun Paper(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(modifier.shadow(8.dp, shape, clip = false).clip(shape).background(Lightbox.colors.paper), content = content)
}

/** One page of a document, small, and how many pages there are. */
class PagePreview(val bitmap: Bitmap?, val pageCount: Int, val isLocked: Boolean = false)

object PagePreviews {
    private const val WIDTH_PX = 720
    private val cache = object : LruCache<String, PagePreview>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: PagePreview) = (value.bitmap?.byteCount ?: 0) + 1024
    }
    private val lock = Mutex()

    /** [page] counts from 0. Returns null if the file cannot be read. */
    suspend fun load(context: Context, uri: Uri, page: Int = 0, version: Long = 0): PagePreview? {
        val key = "$uri#$page#$version"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            // One at a time: a row of large PDFs must not fill the memory.
            lock.withLock {
                cache.get(key) ?: try {
                    draw(context, uri, page)?.also { cache.put(key, it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w("PagePreviews", "No preview: ${e.javaClass.simpleName}")
                    null
                }
            }
        }
    }

    private fun draw(context: Context, uri: Uri, page: Int): PagePreview? {
        val file = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        try {
            return PdfRenderer(file).use { renderer ->
                val count = renderer.pageCount
                renderer.openPage(page.coerceIn(0, count - 1)).use {
                    val height = (WIDTH_PX.toFloat() * it.height / it.width).toInt().coerceIn(1, WIDTH_PX * 3)
                    val bitmap = Bitmap.createBitmap(WIDTH_PX, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    PagePreview(bitmap, count)
                }
            }
        } catch (e: SecurityException) {
            file.close()
            return PagePreview(null, 0, isLocked = true)
        } catch (e: Throwable) {
            // Some files, and the test environment, need the slower renderer.
            file.close()
        }
        return context.contentResolver.openInputStream(uri)?.use { input ->
            PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val index = page.coerceIn(0, document.numberOfPages - 1)
                val width = document.getPage(index).cropBox.width.coerceAtLeast(1f)
                PagePreview(PDFRenderer(document).renderImage(index, WIDTH_PX / width), document.numberOfPages)
            }
        }
    }
}

/** A page of [uri] on paper. Until it is drawn, and if it cannot be, the paper stays blank. */
@Composable
fun PagePaper(
    uri: Uri,
    modifier: Modifier = Modifier,
    page: Int = 0,
    version: Long = 0,
    onLoaded: (PagePreview?) -> Unit = {}
) {
    val context = LocalContext.current
    var preview by remember(uri, page, version) { mutableStateOf<PagePreview?>(null) }
    LaunchedEffect(uri, page, version) {
        preview = PagePreviews.load(context, uri, page, version)
        onLoaded(preview)
    }
    Paper(modifier) {
        val shown = preview
        if (shown?.bitmap != null) Image(
            shown.bitmap.asImageBitmap(), null, Modifier.fillMaxSize(),
            alignment = Alignment.TopCenter, contentScale = ContentScale.Crop
        ) else if (shown?.isLocked == true) Icon(
            LightboxIcons.Lock, null, Modifier.align(Alignment.Center).size(36.dp), tint = PaperMuted
        )
    }
}
