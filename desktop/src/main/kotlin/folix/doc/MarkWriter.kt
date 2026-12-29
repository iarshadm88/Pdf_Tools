package folix.doc

import folix.Pdfium
import folix.edit.PageGeometry
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSFloat
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSString
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDAppearanceContentStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode
import org.apache.pdfbox.pdmodel.graphics.color.PDColor
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationUnknown
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import org.apache.pdfbox.util.Matrix
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import javax.imageio.ImageIO

/**
 * Writes marks as annotations, the way every PDF app knows them, each with its own drawing so that it looks the
 * same everywhere. What Folix needs to go on changing it is written beside it.
 */
class MarkWriter(private val document: PDDocument) {
    private val fonts = HashMap<Boolean, PDType0Font>()
    private val pictures = HashMap<String, PDImageXObject>()

    /** Takes [removed] and everything by Folix off the page, and puts [marks] on it. They know the page as it was before it was turned [turn] quarters. */
    fun write(page: PDPage, marks: List<Mark>, removed: Set<Int>, turn: Int = 0) {
        val array = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        val old = array?.let { list -> (0 until list.size()).map { list.getObject(it) as? org.apache.pdfbox.cos.COSDictionary } }.orEmpty()
        val gone = old.filterIndexed { i, item -> item != null && (i in removed || item.containsKey(OWN)) }.toSet()
        val kept = COSArray()
        old.forEachIndexed { i, item ->
            // The little window that belongs to a note goes with it.
            val leaves = item == null || item in gone || item.getDictionaryObject(COSName.PARENT) in gone && item.getNameAsString(COSName.SUBTYPE) == "Popup"
            if (!leaves) kept.add(array!!.get(i))
        }
        val now = page.rotation
        page.rotation = ((now - turn * 90) % 360 + 360) % 360
        val geometry = PageGeometry.of(page)
        val frame = page.rotation / 90
        page.rotation = now
        marks.forEach { kept.add(annotation(page, it.copy(frame = frame), geometry).cosObject) }
        if (kept.size() == 0) page.cosObject.removeItem(COSName.ANNOTS) else page.cosObject.setItem(COSName.ANNOTS, kept)
    }

    /** Call when everything is written, and before saving. */
    fun finish() = fonts.values.forEach { if (it.willBeSubset()) it.subset() }

    private fun annotation(page: PDPage, mark: Mark, geometry: PageGeometry): PDAnnotation {
        fun point(at: Spot) = geometry.shownToPagePoint(androidx.compose.ui.geometry.Offset(at.x / geometry.width, at.y / geometry.height))
        val place = mark.outside().run { listOf(point(Spot(left, top)), point(Spot(right, bottom))) }
        val rectangle = PDRectangle(minOf(place[0].first, place[1].first), minOf(place[0].second, place[1].second), kotlin.math.abs(place[1].first - place[0].first), kotlin.math.abs(place[1].second - place[0].second))
        val annotation = if (mark.kind == MarkKind.NOTE) PDAnnotationText().apply { setName(PDAnnotationText.NAME_COMMENT) } else PDAnnotationUnknown(org.apache.pdfbox.cos.COSDictionary())
        val dictionary = annotation.cosObject
        dictionary.setItem(COSName.TYPE, COSName.ANNOT)
        dictionary.setName(COSName.SUBTYPE, SUBTYPES.getValue(mark.kind))
        annotation.rectangle = rectangle
        annotation.page = page
        annotation.color = colour(mark.color)
        annotation.isPrinted = mark.kind != MarkKind.NOTE
        annotation.annotationName = mark.id
        dictionary.setDate(COSName.M, Calendar.getInstance())
        dictionary.setItem(OWN, COSString(Mark.write(mark)))
        if (mark.text.isNotEmpty()) annotation.contents = mark.text
        fun numbers(spots: List<Spot>) = COSArray().apply { spots.forEach { spot -> point(spot).let { add(COSFloat(it.first)); add(COSFloat(it.second)) } } }
        when {
            mark.kind.isOnText -> dictionary.setItem(COSName.getPDFName("QuadPoints"), numbers(mark.boxes.flatMap { listOf(Spot(it.left, it.top), Spot(it.right, it.top), Spot(it.left, it.bottom), Spot(it.right, it.bottom)) }))
            mark.kind.isDrawn -> dictionary.setItem(COSName.getPDFName("InkList"), COSArray().apply { add(numbers(mark.points)) })
            mark.kind == MarkKind.LINE || mark.kind == MarkKind.ARROW -> {
                dictionary.setItem(COSName.L, numbers(listOf(mark.points.first(), mark.points.last())))
                if (mark.kind == MarkKind.ARROW) dictionary.setItem(COSName.getPDFName("LE"), COSArray().apply { add(COSName.getPDFName("None")); add(COSName.getPDFName("OpenArrow")) })
            }
            mark.kind == MarkKind.TEXT -> dictionary.setString(COSName.DA, "/Helv ${mark.size} Tf " + rgb(mark.color).joinToString(" ") + " rg")
        }
        if (mark.kind.isDrawn || mark.kind.isShape) dictionary.setItem(COSName.BS, org.apache.pdfbox.cos.COSDictionary().apply { setFloat(COSName.W, mark.width) })
        if (mark.kind == MarkKind.HIGHLIGHTER) dictionary.setFloat(COSName.CA, HIGHLIGHTER_INK)
        if (mark.kind != MarkKind.NOTE) {
            val look = PDAppearanceStream(document).apply { bBox = rectangle; resources = PDResources() }
            PDAppearanceContentStream(look).use { draw(it, mark, geometry) }
            annotation.appearance = PDAppearanceDictionary().apply { setNormalAppearance(look) }
        }
        return annotation
    }

    private fun draw(to: PDAppearanceContentStream, mark: Mark, geometry: PageGeometry) {
        // From here on in points from the bottom left of the shown page.
        to.transform(geometry.shownToPage())
        fun y(at: Float) = geometry.height - at
        val multiply = mark.kind == MarkKind.HIGHLIGHT || mark.kind == MarkKind.HIGHLIGHTER
        to.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
            val ink = if (mark.kind == MarkKind.HIGHLIGHTER) HIGHLIGHTER_INK else 1f
            strokingAlphaConstant = ink
            nonStrokingAlphaConstant = ink
            blendMode = if (multiply) BlendMode.MULTIPLY else BlendMode.NORMAL
        })
        val (red, green, blue) = rgb(mark.color)
        to.setStrokingColor(red, green, blue)
        to.setNonStrokingColor(red, green, blue)
        when {
            mark.kind == MarkKind.HIGHLIGHT -> {
                mark.boxes.forEach { to.addRect(it.left, y(it.bottom), it.width, it.height) }
                to.fill()
            }
            mark.kind.isItem -> {
                val box = mark.box ?: return
                to.saveGraphicsState()
                if (mark.turn != 0f) {
                    to.transform(Matrix.getTranslateInstance(box.middle.x, y(box.middle.y)))
                    to.transform(Matrix.getRotateInstance(-Math.toRadians(mark.turn.toDouble()), 0f, 0f))
                    to.transform(Matrix.getTranslateInstance(-box.middle.x, -y(box.middle.y)))
                }
                when (mark.kind) {
                    MarkKind.PICTURE -> picture(mark.picture)?.let { to.drawImage(it, box.left, y(box.bottom), box.width, box.height) }
                    MarkKind.STAMP -> {
                        val line = StampFrame.LINE * mark.size
                        to.setLineWidth(line)
                        to.setLineJoinStyle(1)
                        to.addRect(box.left + line / 2, y(box.bottom) + line / 2, box.width - line, box.height - line)
                        to.stroke()
                        write(to, mark.text, box.left + StampFrame.SIDE * mark.size, y(box.top + StampFrame.BASELINE * mark.size), mark.size, true, mark.color)
                    }
                    else -> mark.text.split("\n").forEachIndexed { row, line -> write(to, line, box.left, y(box.top + mark.size * (0.98f + row * Mark.LINE_HEIGHT)), mark.size, false, mark.color) }
                }
                to.restoreGraphicsState()
            }
            else -> {
                to.setLineWidth(if (mark.kind.isOnText) (mark.letterHeight * 0.07f).coerceAtLeast(0.6f) else mark.width)
                to.setLineCapStyle(if (mark.kind.isOnText) 0 else 1)
                to.setLineJoinStyle(1)
                mark.paths().forEach { path ->
                    to.moveTo(path.first().x, y(path.first().y))
                    if (path.size == 1) to.lineTo(path.first().x, y(path.first().y))
                    path.drop(1).forEach { to.lineTo(it.x, y(it.y)) }
                }
                to.stroke()
            }
        }
    }

    private fun write(to: PDAppearanceContentStream, line: String, x: Float, baseline: Float, size: Float, bold: Boolean, color: Int) {
        if (line.isBlank()) return
        val font = fonts.getOrPut(bold) { PDType0Font.load(document, ByteArrayInputStream(Lettering.font(bold)), true) }
        if (has(font, line)) {
            val codes = line.codePoints().toArray()
            to.beginText()
            to.setFont(font, size)
            to.newLineAtOffset(x, baseline)
            to.showText(line)
            to.endText()
            codes.forEach(font::addToSubset)
        } else {
            // Urdu, Hindi, Japanese and others need fonts of the computer, and letters that join.
            val drawn = Lettering.draw(line, size, bold, color)
            to.drawImage(PDImageXObject.createFromByteArray(document, drawn.png, "text"), x, baseline - (drawn.height - drawn.baseline), drawn.width, drawn.height)
        }
    }

    private fun has(font: PDFont, line: String) = line.all { it.code < 0x590 } && try { font.encode(line); true } catch (e: Exception) { false }

    private fun picture(name: String?): PDImageXObject? {
        val picture = Pictures[name] ?: return null
        return pictures.getOrPut(name!!) {
            try { PDImageXObject.createFromByteArray(document, picture.bytes, name) } catch (e: Exception) {
                // A kind that PDFs do not know, such as WebP.
                val png = picture.image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
                PDImageXObject.createFromByteArray(document, png, name)
            }
        }
    }

    companion object {
        const val HIGHLIGHTER_INK = 0.35f
        private val OWN = COSName.getPDFName(Pdfium.OWN_KEY)
        private val SUBTYPES = mapOf(
            MarkKind.PEN to "Ink", MarkKind.HIGHLIGHTER to "Ink", MarkKind.HIGHLIGHT to "Highlight", MarkKind.UNDERLINE to "Underline", MarkKind.STRIKE to "StrikeOut",
            MarkKind.RECTANGLE to "Square", MarkKind.ELLIPSE to "Circle", MarkKind.ARROW to "Line", MarkKind.LINE to "Line", MarkKind.TEXT to "FreeText",
            MarkKind.STAMP to "Stamp", MarkKind.PICTURE to "Stamp", MarkKind.NOTE to "Text"
        )

        private fun rgb(color: Int) = listOf(16, 8, 0).map { (color shr it and 255) / 255f }
        private fun colour(color: Int) = PDColor(rgb(color).toFloatArray(), PDDeviceRGB.INSTANCE)

        /** Takes the pictures of marks out of the file, so that they can be moved and written again. */
        fun readPictures(file: File, password: String?, page: Int) = PDDocument.load(file, password.orEmpty(), MemoryUsageSetting.setupMixed(100_000_000)).use { document ->
            document.getPage(page).annotations.forEach { annotation ->
                val mark = annotation.cosObject.getString(OWN)?.let(Mark::read) ?: return@forEach
                val name = mark.picture ?: return@forEach
                if (Pictures[name] != null) return@forEach
                val resources = annotation.normalAppearanceStream?.resources ?: return@forEach
                val image = resources.xObjectNames.firstNotNullOfOrNull { resources.getXObject(it) as? PDImageXObject } ?: return@forEach
                val bytes = if (image.suffix == "jpg" && image.softMask == null) image.stream.createInputStream(listOf("DCTDecode")).use { it.readBytes() } else {
                    val drawn: BufferedImage = image.image
                    ByteArrayOutputStream().also { ImageIO.write(drawn, "png", it) }.toByteArray()
                }
                Pictures.add(bytes, name)
            }
        }
    }
}
