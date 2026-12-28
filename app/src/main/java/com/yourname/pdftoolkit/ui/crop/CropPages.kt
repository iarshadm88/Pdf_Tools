package com.yourname.pdftoolkit.ui.crop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Size
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import com.yourname.pdftoolkit.ui.viewer.PdfEditWriter
import com.yourname.pdftoolkit.ui.viewer.QuarterTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/** The pages of a PDF that a tool works on: how large they are, how they look, and where their content is. */
class CropPages private constructor(
    val file: File, private val isCopy: Boolean, private val turned: Map<Int, Int>,
    /** The pages as they are shown, in points. */
    val sizes: List<Size>,
    /** The pages that were cropped before. What lies outside is still in the PDF. */
    val hidden: Set<Int>
) {
    private val lock = Mutex()
    private var descriptor: ParcelFileDescriptor? = null
    private var quick: PdfRenderer? = null
    private var slow: PDDocument? = null
    private var closed = false

    /** [page] as it is shown, its longer side [longest] pixels. */
    suspend fun picture(page: Int, longest: Int): Bitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (closed) return@withLock null
            val drawn = drawQuick(page, longest) ?: drawSlow(page, longest)
            drawn?.let { PdfEditWriter.turned(it, turned[page] ?: 0) }
        }
    }

    private fun drawQuick(page: Int, longest: Int): Bitmap? = try {
        val renderer = quick ?: if (slow != null) null else ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let {
            descriptor = it
            PdfRenderer(it).also { made -> quick = made }
        }
        renderer?.openPage(page)?.use {
            val scale = longest.toFloat() / maxOf(it.width, it.height)
            Bitmap.createBitmap((it.width * scale).roundToInt().coerceAtLeast(1), (it.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                .also { bitmap ->
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
        }
    } catch (e: Throwable) {
        // Some files, and the test environment, need the slower renderer.
        null
    }

    private fun drawSlow(page: Int, longest: Int): Bitmap? = try {
        val document = slow ?: PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).also { slow = it }
        PageGeometry.of(document.getPage(page)).let { PDFRenderer(document).renderImage(page, longest / maxOf(it.width, it.height)) }
    } catch (e: Exception) {
        null
    }

    private val small = object : android.util.LruCache<Int, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    /** [page] as a small picture, which is kept for a while. */
    suspend fun thumbnail(page: Int): Bitmap? = small.get(page) ?: picture(page, 360)?.also { small.put(page, it) }

    /** What could be cut off [page] without touching anything on it. Null for an empty page. */
    suspend fun content(page: Int): CropMargins? {
        val bitmap = picture(page, 640) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                contentOf(pixels, bitmap.width, bitmap.height)
            } finally {
                bitmap.recycle()
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        lock.withLock {
            closed = true
            try { quick?.close() } catch (e: Exception) { /* It never opened properly. */ }
            try { descriptor?.close() } catch (e: Exception) { /* The renderer has closed it. */ }
            try { slow?.close() } catch (e: IOException) { /* Nothing was written. */ }
            if (isCopy) file.delete()
            Unit
        }
    }

    companion object {
        /** A PDF from anywhere. Fails with InvalidPasswordException if it is locked. */
        suspend fun open(context: Context, uri: Uri): CropPages = withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "crop").apply { mkdirs() }
            folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60_000 }?.forEach { it.delete() }
            val file = File.createTempFile("source_", ".pdf", folder)
            try {
                (context.contentResolver.openInputStream(uri) ?: throw IOException("Nothing to read")).use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                look(file, true, emptyMap())
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }

        /** A file of the app's own, of which some pages are shown [turned]. */
        suspend fun open(file: File, turned: Map<Int, Int>): CropPages = withContext(Dispatchers.IO) { look(file, false, turned) }

        private fun look(file: File, isCopy: Boolean, turned: Map<Int, Int>): CropPages =
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val sizes = document.pages.mapIndexed { index, page ->
                    PageGeometry.of(page).let { if (QuarterTurn.normalize(turned[index] ?: 0) % 180 == 0) Size(it.width, it.height) else Size(it.height, it.width) }
                }
                if (sizes.isEmpty()) throw IOException("No pages")
                CropPages(file, isCopy, turned, sizes, CropWriter.hidden(document))
            }

        /** Where anything is that is not the paper. Single specks do not count, and a little air is left around the rest. */
        internal fun contentOf(pixels: IntArray, width: Int, height: Int): CropMargins? {
            fun rough(color: Int) = color and 0xF8F8F8
            val edge = HashMap<Int, Int>()
            for (x in 0 until width) for (y in intArrayOf(0, height - 1)) edge.merge(rough(pixels[y * width + x]), 1, Int::plus)
            for (y in 0 until height) for (x in intArrayOf(0, width - 1)) edge.merge(rough(pixels[y * width + x]), 1, Int::plus)
            val paper = edge.maxByOrNull { it.value }?.key ?: return null
            val columns = IntArray(width)
            val rows = IntArray(height)
            for (y in 0 until height) for (x in 0 until width) {
                val color = pixels[y * width + x]
                val off = abs((color shr 16 and 0xFF) - (paper shr 16 and 0xFF)) + abs((color shr 8 and 0xFF) - (paper shr 8 and 0xFF)) +
                    abs((color and 0xFF) - (paper and 0xFF))
                if (off > 72) {
                    columns[x]++
                    rows[y]++
                }
            }
            val left = columns.indexOfFirst { it > 1 }
            val top = rows.indexOfFirst { it > 1 }
            if (left < 0 || top < 0) return null
            val air = maxOf(width, height) * 0.015f
            return CropMargins(
                (left - air) / width, (top - air) / height,
                (width - 1 - columns.indexOfLast { it > 1 } - air) / width, (height - 1 - rows.indexOfLast { it > 1 } - air) / height
            ).limited()
        }
    }
}
