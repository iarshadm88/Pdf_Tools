package folix.tools

import folix.Pdfium
import folix.edit.PageBox
import folix.edit.PageGeometry
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine
import org.apache.pdfbox.contentstream.operator.Operator
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.PDImage
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.util.Matrix
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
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
    fun find(document: PDDocument, drawn: Pdfium.Document, index: Int): Found? {
        if (!kindOf(document, index).isScan) return null
        val size = drawn.size(index)
        val scale = Straight.LONGEST / maxOf(size.width, size.height)
        val width = (size.width * scale).roundToInt().coerceAtLeast(1)
        val height = (size.height * scale).roundToInt().coerceAtLeast(1)
        return Straight.find(light(drawn.image(index, width, height, printing = true)), width, height)
    }

    fun light(image: BufferedImage): ByteArray {
        val dots = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        return ByteArray(dots.size) { i -> val d = dots[i]; (((d shr 16 and 255) * 299 + (d shr 8 and 255) * 587 + (d and 255) * 114) / 1000).toByte() }
    }

    /**
     * Makes each page in [corners] what lies between them. All others stay as they are.
     * Returns how many were seen from the side and had to be drawn anew.
     */
    fun write(input: Input, target: File, corners: Map<Int, Corners>, going: Going = Going()): Int = input.changed(target, going) { document ->
        var anew = 0
        Pdfium.open(input.file, input.password).use { drawn ->
            corners.entries.filter { !it.value.isWhole }.let { all -> all.forEachIndexed { i, (index, these) ->
                val part = going.part(0.9f * i / all.size, 0.9f * (i + 1) / all.size)
                part.at(0f)
                val size = drawn.size(index)
                // A sheet that was only turned keeps its picture dot for dot: the page around it turns instead.
                if (Straight.isFlat(these.on(size.width, size.height))) turn(document, document.getPage(index), these) else { flatten(document, index, drawn, these, part); anew++ }
            } }
        }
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

    private fun flatten(document: PDDocument, index: Int, drawn: Pdfium.Document, corners: Corners, going: Going) {
        val page = document.getPage(index)
        val size = drawn.size(index)
        val fine = kindOf(document, index).dots.takeIf { it > 0 } ?: 200f
        val scale = minOf(fine.coerceIn(100f, 400f) / 72f, 6000f / maxOf(size.width, size.height))
        val wide = (size.width * scale).roundToInt().coerceAtLeast(1)
        val high = (size.height * scale).roundToInt().coerceAtLeast(1)
        val picture = drawn.image(index, wide, high, printing = true)
        going.at(0.3f)
        val (width, height) = Slant.size(corners.on(size.width, size.height))
        val to = (width * scale).roundToInt().coerceIn(1, 7000) to (height * scale).roundToInt().coerceIn(1, 7000)
        val flat = Slant.flat(picture.getRGB(0, 0, wide, high, null, 0, wide), wide, high, corners.on(wide.toFloat(), high.toFloat()), to.first, to.second) { going.at(0.3f + 0.6f * it) }
        val image = BufferedImage(to.first, to.second, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, to.first, to.second, flat, 0, to.first) }
        // Words that were read before move along.
        val slant = Slant(corners, Corners.WHOLE)
        val words = PageRebuild.words(drawn, index).mapNotNull { word ->
            val at = listOf(At(word.box.left, word.box.top), At(word.box.right, word.box.top), At(word.box.right, word.box.bottom), At(word.box.left, word.box.bottom)).map { slant.at(it.x, it.y) }
            val box = PageBox(at.minOf { it.x }, at.minOf { it.y }, at.maxOf { it.x }, at.maxOf { it.y })
            word.takeIf { box.left >= -0.01f && box.top >= -0.01f && box.right <= 1.01f && box.bottom <= 1.01f }?.let { PageRebuild.Word(it.text, box, it.turn) }
        }
        for (name in page.cosObject.keySet().toList()) if (name.name !in PageRebuild.KEPT) page.cosObject.removeItem(name)
        page.resources = PDResources()
        resize(page, width, height)
        val isGrey = flat.indices.step(97).all { i -> val d = flat[i]; val r = d shr 16 and 255; val g = d shr 8 and 255; val b = d and 255; abs(r - g) < 10 && abs(g - b) < 10 }
        val made = PDImageXObject.createFromByteArray(document, Shrinker.jpeg(if (isGrey) Shrinker.scaled(image, image.width, image.height, true) else image, 0.88f), "page")
        PDPageContentStream(document, page).use { cs ->
            cs.drawImage(made, 0f, 0f, width, height)
            if (words.isNotEmpty()) { cs.beginText(); cs.setRenderingMode(RenderingMode.NEITHER); words.forEach { PageRebuild.hidden(cs, it.text, it.box, PageGeometry.of(page), it.turn) }; cs.endText() }
        }
    }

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

        override fun showGlyph(matrix: Matrix?, font: org.apache.pdfbox.pdmodel.font.PDFont?, code: Int, unicode: String?, displacement: org.apache.pdfbox.util.Vector?) {
            if (graphicsState.textState.renderingMode != RenderingMode.NEITHER && unicode?.isNotBlank() != false) letters++
        }

        override fun operatorException(operator: Operator?, operands: MutableList<COSBase>?, e: java.io.IOException?) = Unit
        override fun appendRectangle(p0: Point2D?, p1: Point2D?, p2: Point2D?, p3: Point2D?) = Unit
        override fun clip(windingRule: Int) = Unit
        override fun moveTo(x: Float, y: Float) = Unit
        override fun lineTo(x: Float, y: Float) = Unit
        override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Unit
        override fun getCurrentPoint() = Point2D.Float(0f, 0f)
        override fun closePath() = Unit
        override fun endPath() = Unit
        override fun strokePath() = Unit
        override fun fillPath(windingRule: Int) = Unit
        override fun fillAndStrokePath(windingRule: Int) = Unit
        override fun shadingFill(name: COSName?) = Unit
    }
}
