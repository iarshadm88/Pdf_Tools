package com.yourname.pdftoolkit.domain.operations

import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PointF
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.yourname.pdftoolkit.ui.crop.CropPages
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Turns crooked scans level and cuts off what is around the paper. Works on scanned pages only. */
object Straightener {
    /** What a page is made of. [dots] to an inch is how fine its picture is. */
    class Kind(val isScan: Boolean, val dots: Float)

    fun kindOf(document: PDDocument, index: Int): Kind {
        val page = document.getPage(index)
        val look = Look(page)
        try { look.processPage(page) } catch (e: Exception) { return Kind(false, 0f) }
        val size = page.cropBox.width * page.cropBox.height
        return Kind(look.letters < 12 && look.area > size * 0.55f, look.dots)
    }

    /** Looks at one page. Null if it is not a scan. */
    suspend fun find(document: PDDocument, pages: CropPages, index: Int): FoundSheet? {
        if (!kindOf(document, index).isScan) return null
        val picture = pages.picture(index, Straight.LONGEST) ?: return null
        val (width, height) = picture.width to picture.height
        val light = light(picture)
        picture.recycle()
        return Straight.find(light, width, height)
    }

    fun light(image: Bitmap): ByteArray {
        val dots = IntArray(image.width * image.height)
        image.getPixels(dots, 0, image.width, 0, 0, image.width, image.height)
        return ByteArray(dots.size) { i -> val d = dots[i]; (((d shr 16 and 255) * 299 + (d shr 8 and 255) * 587 + (d and 255) * 114) / 1000).toByte() }
    }

    /**
     * Makes each page in [corners] what lies between them. All others stay as they are.
     * Returns how many were seen from the side and had to be drawn anew. [onProgress] ends the work by throwing.
     */
    suspend fun write(pages: CropPages, target: File, corners: Map<Int, Corners>, onProgress: (Float) -> Unit = {}): Int = PDDocument.load(pages.file, MemoryUsageSetting.setupMixed(60_000_000L)).use { document ->
        var anew = 0
        val all = corners.entries.filter { !it.value.isWhole }
        all.forEachIndexed { i, (index, these) ->
            onProgress(0.9f * i / all.size)
            val size = pages.sizes[index]
            // A sheet that was only turned keeps its picture dot for dot: the page around it turns instead.
            if (Straight.isFlat(these.on(size.width, size.height))) turn(document, document.getPage(index), these) else { flatten(document, index, pages, these) { onProgress(0.9f * (i + it) / all.size) }; anew++ }
        }
        document.isAllSecurityToBeRemoved = document.isEncrypted
        document.save(target)
        anew
    }

    private fun turn(document: PDDocument, page: PDPage, corners: Corners) {
        burn(document, page)
        val geometry = PageGeometry.of(page)
        val on = corners.on(geometry.width, geometry.height)
        val (width, height) = Slant.size(on)
        // Points from below here, as in PDFs.
        val a = At(on.bottomLeft.x, geometry.height - on.bottomLeft.y)
        val b = At(on.bottomRight.x, geometry.height - on.bottomRight.y)
        val length = hypot(b.x - a.x, b.y - a.y)
        val cos = (b.x - a.x) / length
        val sin = (b.y - a.y) / length
        // From the page as it lies to the page as it is shown, and from there to the new one.
        val shown = Matrix(geometry.shownToPage().createAffineTransform().createInverse())
        val back = Matrix(cos, -sin, sin, cos, -a.x * cos - a.y * sin, a.x * sin - a.y * cos)
        val clip = page.cropBox
        page.ownResources()
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.PREPEND, true, false).use { cs ->
            cs.setNonStrokingColor(1f); cs.addRect(0f, 0f, width, height); cs.fill()
            cs.saveGraphicsState()
            cs.transform(back); cs.transform(shown)
            cs.addRect(clip.lowerLeftX, clip.lowerLeftY, clip.width, clip.height); cs.clip()
            cs.setNonStrokingColor(0f)
        }
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, false).use { it.restoreGraphicsState() }
        resize(page, width, height)
    }

    private fun resize(page: PDPage, width: Float, height: Float) {
        page.rotation = 0
        page.mediaBox = PDRectangle(width, height)
        page.cropBox = PDRectangle(width, height)
        for (name in listOf("TrimBox", "BleedBox", "ArtBox", "Annots", "Thumb")) page.cosObject.removeItem(COSName.getPDFName(name))
    }

    /** Marks move with the page, so they become a part of it. */
    private fun burn(document: PDDocument, page: PDPage) {
        val notes = (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.dictionaries().orEmpty()
        Burn.into(document, page, notes.filter { it.getNameAsString(COSName.SUBTYPE) !in setOf("Text", "Popup", "Link", "FileAttachment") })
    }

    private suspend fun flatten(document: PDDocument, index: Int, pages: CropPages, corners: Corners, onProgress: (Float) -> Unit) {
        val page = document.getPage(index)
        val size = pages.sizes[index]
        val fine = kindOf(document, index).dots.takeIf { it > 0 } ?: 200f
        // A phone has less room for pictures than a computer.
        val scale = minOf(fine.coerceIn(100f, 300f) / 72f, 3300f / maxOf(size.width, size.height))
        val picture = pages.picture(index, (maxOf(size.width, size.height) * scale).roundToInt()) ?: throw java.io.IOException("Page ${index + 1} cannot be drawn")
        val (wide, high) = picture.width to picture.height
        val dots = IntArray(wide * high)
        picture.getPixels(dots, 0, wide, 0, 0, wide, high)
        picture.recycle()
        onProgress(0.3f)
        val (width, height) = Slant.size(corners.on(size.width, size.height))
        val to = (width * scale).roundToInt().coerceIn(1, 3600) to (height * scale).roundToInt().coerceIn(1, 3600)
        val flat = Slant.flat(dots, wide, high, corners.on(wide.toFloat(), high.toFloat()), to.first, to.second) { onProgress(0.3f + 0.6f * it) }
        for (i in flat.indices) flat[i] = flat[i] or -0x1000000
        val image = Bitmap.createBitmap(flat, to.first, to.second, Bitmap.Config.ARGB_8888)
        for (name in page.cosObject.keySet().toList()) if (name.name !in KEPT) page.cosObject.removeItem(name)
        page.resources = PDResources()
        resize(page, width, height)
        val made = JPEGFactory.createFromImage(document, image, 0.88f)
        image.recycle()
        PDPageContentStream(document, page).use { it.drawImage(made, 0f, 0f, width, height) }
    }

    private val KEPT = setOf("Type", "Parent", "MediaBox", "CropBox", "Rotate", "UserUnit")

    /** Counts what is seen on a page: letters, and how much of it pictures cover. */
    private class Look(page: PDPage) : PDFGraphicsStreamEngine(page) {
        var letters = 0
        var area = 0f
        var dots = 0f

        override fun drawImage(image: PDImage) {
            val m = graphicsState.currentTransformationMatrix
            val wide = hypot(m.getValue(0, 0), m.getValue(0, 1)); val high = hypot(m.getValue(1, 0), m.getValue(1, 1))
            // Some scanners cut a page into strips.
            area += wide * high
            if (wide > 0) dots = maxOf(dots, image.width / wide * 72)
        }

        override fun showGlyph(matrix: Matrix?, font: com.tom_roush.pdfbox.pdmodel.font.PDFont?, code: Int, unicode: String?, displacement: com.tom_roush.pdfbox.util.Vector?) {
            if (graphicsState.textState.renderingMode != RenderingMode.NEITHER && unicode?.isNotBlank() != false) letters++
        }

        override fun operatorException(operator: Operator?, operands: MutableList<COSBase>?, e: java.io.IOException?) = Unit
        override fun appendRectangle(p0: PointF?, p1: PointF?, p2: PointF?, p3: PointF?) = Unit
        override fun clip(windingRule: Path.FillType?) = Unit
        override fun moveTo(x: Float, y: Float) = Unit
        override fun lineTo(x: Float, y: Float) = Unit
        override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Unit
        override fun getCurrentPoint() = PointF(0f, 0f)
        override fun closePath() = Unit
        override fun endPath() = Unit
        override fun strokePath() = Unit
        override fun fillPath(windingRule: Path.FillType?) = Unit
        override fun fillAndStrokePath(windingRule: Path.FillType?) = Unit
        override fun shadingFill(name: COSName?) = Unit
    }
}
