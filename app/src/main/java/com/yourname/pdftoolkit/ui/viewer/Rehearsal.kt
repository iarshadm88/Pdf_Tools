package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Rect
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import kotlin.math.ceil

/**
 * One page of a PDF, to see what a change of its words makes of it before it is done. So what is typed can be shown
 * in the PDF's own letters, exactly as it will be.
 */
internal class Rehearsal private constructor(private val context: Context, private val bytes: ByteArray, private val index: Int) : Closeable {
    private val file = File.createTempFile("typing", ".pdf", context.cacheDir)

    /** The lines of the page with these changes. [draw] shows any part of it. */
    fun tried(changes: List<LineChange>, more: List<String>, hold: Hold?): List<LineOnPage> {
        PDDocument.load(bytes).use { document ->
            LineEditor(document, BundledFaces.of(context), OwnFonts.of(context)).replace(0, changes, more, hold)
            document.save(file)
        }
        // Read from what was written, as the page will be once it is done.
        return PDDocument.load(file).use { done ->
            val geometry = PageGeometry.of(done.getPage(0))
            LineReader.read(done, 0).lines.mapIndexedNotNull { i, line -> if (line.first.invisible) null else LineOnPage.of(index, i, line, geometry) }
        }
    }

    /** [part] of the page, in shares of it, as it is after the last [tried]. The whole page would be [width] by [height] dots. */
    fun draw(part: Rect, width: Float, height: Float): Bitmap {
        val wide = ceil(part.width * width).toInt().coerceIn(1, 8192)
        val high = ceil(part.height * height).toInt().coerceIn(1, 4096)
        val picture = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { opened ->
                PdfRenderer(opened).use { renderer ->
                    renderer.openPage(0).use { page ->
                        val matrix = Matrix().apply {
                            setScale(width / page.width, height / page.height)
                            postTranslate(-part.left * width, -part.top * height)
                        }
                        page.render(picture, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        } catch (e: Exception) {
            // Where Android cannot draw it, the slower way does.
            PDDocument.load(file).use { document ->
                val page = PDFRenderer(document).renderImage(0, width / PageGeometry.of(document.getPage(0)).width)
                android.graphics.Canvas(picture).drawBitmap(page, -part.left * width, -part.top * height, null)
            }
        }
        return picture
    }

    override fun close() { file.delete() }

    companion object {
        /** A copy of page [index] of [document] alone. */
        fun of(context: Context, document: PDDocument, index: Int): Rehearsal = PDDocument().use { one ->
            val page = document.getPage(index)
            val copy = one.importPage(page)
            // What a page takes from further up has to be its own here.
            copy.resources = page.resources
            copy.mediaBox = page.mediaBox
            copy.cropBox = page.cropBox
            copy.rotation = page.rotation
            keepLooks(page, copy)
            Rehearsal(context.applicationContext, ByteArrayOutputStream().also(one::save).toByteArray(), index)
        }

        /** Notes and fields lead back to the whole PDF. Only what is seen of them comes along. */
        private fun keepLooks(page: PDPage, copy: PDPage) {
            listOf("StructParents", "B", "PieceInfo", "Metadata", "AA", "Tabs").forEach { copy.cosObject.removeItem(COSName.getPDFName(it)) }
            val all = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return
            copy.cosObject.setItem(COSName.ANNOTS, COSArray().apply {
                for (i in 0 until all.size()) (all.getObject(i) as? com.tom_roush.pdfbox.cos.COSDictionary)?.let { note ->
                    if (note.getNameAsString(COSName.SUBTYPE) in listOf("Popup", "Link")) return@let
                    add(com.tom_roush.pdfbox.cos.COSDictionary(note).apply { listOf("P", "Parent", "Popup", "StructParent", "A", "AA", "Dest").forEach { removeItem(COSName.getPDFName(it)) } })
                }
            })
        }
    }
}
