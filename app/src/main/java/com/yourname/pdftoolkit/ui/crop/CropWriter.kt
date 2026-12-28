package com.yourname.pdftoolkit.ui.crop

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import com.yourname.pdftoolkit.ui.viewer.PageTextReader
import com.yourname.pdftoolkit.ui.viewer.PdfEditWriter
import com.yourname.pdftoolkit.ui.viewer.PdfEdits
import com.yourname.pdftoolkit.ui.viewer.QuarterTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * Crops pages into a new file.
 *
 * Cropping a PDF only hides what is outside the frame, and it can be brought back. If it has to go for
 * good, a page whose edges are empty simply gets smaller. Any other is rebuilt from a picture of what is
 * left, like a page with redactions, and its remaining words stay searchable.
 *
 * @param renderPage draws a page of a file at a scale. Tests replace it.
 */
class CropWriter(context: Context, renderPage: ((File, Int, Float) -> Bitmap)? = null) {
    private val writer = PdfEditWriter(context, renderPage)

    /**
     * @param frames what to cut off which pages, as they are shown
     * @param turned further turns of pages that the file does not have yet. They are not made here either.
     */
    suspend fun crop(
        source: File, target: File, frames: Map<Int, CropMargins>, forGood: Boolean, turned: Map<Int, Int> = emptyMap(), onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val whole = File(target.parentFile, "${target.name}.whole")
        val cropped = File(target.parentFile, "${target.name}.cropped")
        try {
            val rebuilt = mutableSetOf<Int>()
            PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                document.isAllSecurityToBeRemoved = true
                val boxes = frames.filterKeys { it in 0 until document.numberOfPages }.mapValues { (index, frame) ->
                    boxOf(document.getPage(index), frame, turned[index] ?: 0)
                }
                if (forGood) {
                    // Also what an earlier crop has hidden.
                    boxes.keys.forEach { index -> document.getPage(index).let { it.cropBox = it.mediaBox } }
                    document.save(whole)
                    boxes.entries.forEachIndexed { done, (index, box) ->
                        ensureActive()
                        if (!isEmptyAround(document, whole, index, box)) rebuilt += index
                        onProgress(0.4f * (done + 1) / boxes.size)
                    }
                }
                boxes.forEach { (index, box) ->
                    val page = document.getPage(index)
                    page.cropBox = box
                    if (forGood) page.mediaBox = box
                    listOf("Thumb", "BleedBox", "TrimBox", "ArtBox").forEach { page.cosObject.removeItem(COSName.getPDFName(it)) }
                }
                document.save(if (rebuilt.isEmpty()) target else cropped)
            }
            if (rebuilt.isNotEmpty()) writer.write(cropped, PdfEdits(), target, rebuild = rebuilt) { onProgress(0.4f + 0.6f * it) }
            onProgress(1f)
        } finally {
            whole.delete()
            cropped.delete()
        }
    }

    /** Whether nothing but paper lies outside [box]: nothing to be seen, no hidden words, no link or field. */
    private fun isEmptyAround(document: PDDocument, whole: File, index: Int, box: PDRectangle): Boolean {
        val page = document.getPage(index)
        val geometry = PageGeometry.of(page)
        val keep = geometry.boxFromPage(box.lowerLeftX, box.lowerLeftY, box.upperRightX, box.upperRightY)
        fun PageBox.isInside() = left >= keep.left - 0.002f && right <= keep.right + 0.002f && top >= keep.top - 0.002f && bottom <= keep.bottom + 0.002f
        val annotations = try { page.annotations } catch (e: Exception) { return false }
        if (annotations.any { it.rectangle?.let { r -> geometry.boxFromPage(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY).isInside() } != true }) return false
        val chars = try { PageTextReader.read(document, index, geometry).chars } catch (e: Exception) { return false }
        if (chars.any { it.text.isNotBlank() && !it.box.isInside() }) return false
        val picture = try { writer.render(whole, index, 900f / maxOf(geometry.width, geometry.height)) } catch (e: Exception) { return false }
        try {
            val width = picture.width
            val height = picture.height
            val pixels = IntArray(width * height).also { picture.getPixels(it, 0, width, 0, 0, width, height) }
            // A pixel on the edge belongs to both sides.
            val left = (keep.left * width).toInt() + 1
            val top = (keep.top * height).toInt() + 1
            val right = (keep.right * width).toInt() - 1
            val bottom = (keep.bottom * height).toInt() - 1
            var paper = 0
            var known = false
            for (y in 0 until height) for (x in 0 until width) {
                if (x in left..right && y in top..bottom) continue
                val near = x >= left - 2 && x <= right + 2 && y >= top - 2 && y <= bottom + 2
                if (near) continue
                val color = pixels[y * width + x]
                if (!known) {
                    paper = color
                    known = true
                }
                if (listOf(16, 8, 0).any { abs((color shr it and 0xFF) - (paper shr it and 0xFF)) > 6 }) return false
            }
            return true
        } finally {
            picture.recycle()
        }
    }

    companion object {
        private const val SMALLEST = 3f

        /** The part of [page] that stays, in the page's own coordinates. */
        internal fun boxOf(page: PDPage, frame: CropMargins, turned: Int): PDRectangle {
            val own = page.rotation
            // As it is seen, also if it was only turned on the screen so far.
            val geometry = try {
                page.rotation = QuarterTurn.normalize(own + turned)
                PageGeometry.of(page)
            } finally {
                page.rotation = own
            }
            val (x1, y1) = geometry.shownToPagePoint(Offset(frame.left, frame.top))
            val (x2, y2) = geometry.shownToPagePoint(Offset(1f - frame.right, 1f - frame.bottom))
            return PDRectangle(minOf(x1, x2), minOf(y1, y2), maxOf(abs(x2 - x1), SMALLEST), maxOf(abs(y2 - y1), SMALLEST))
        }

        /** The pages of which part is hidden. */
        internal fun hidden(document: PDDocument): Set<Int> = document.pages.withIndex().filter { (_, page) ->
            val crop = page.cropBox
            val media = page.mediaBox
            crop.width < media.width - 1f || crop.height < media.height - 1f
        }.map { it.index }.toSet()

        /** Shows everything again that cropping has hidden. */
        suspend fun uncover(source: File, target: File) = withContext(Dispatchers.IO) {
            PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                document.isAllSecurityToBeRemoved = true
                hidden(document).forEach { index -> document.getPage(index).let { it.cropBox = it.mediaBox } }
                document.save(target)
            }
        }
    }
}
