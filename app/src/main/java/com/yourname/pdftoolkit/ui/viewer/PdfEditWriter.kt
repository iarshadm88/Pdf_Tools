package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import com.yourname.pdftoolkit.ui.screens.AnnotationStroke
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.PdfImageOverlay
import com.yourname.pdftoolkit.ui.screens.PdfRedactionBox
import com.yourname.pdftoolkit.ui.screens.PdfTextOverlay
import com.yourname.pdftoolkit.ui.screens.TextNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Writes the viewer's changes into a copy of the PDF.
 *
 * Pages keep their text, links and forms. The exception is a page with redactions: it is
 * rebuilt from a picture of itself, so nothing under a black box survives in the file. Its
 * other words go back in as invisible text, so the page can still be searched, and each box
 * reads as "XXXX" when copied.
 *
 * @param renderPage draws page [Int] of the source file at [Float] pixels per point. Tests replace it.
 */
class PdfEditWriter(
    private val context: Context,
    private val renderPage: ((File, Int, Float) -> Bitmap)? = null
) {
    suspend fun write(source: File, edits: PdfEdits, target: File, onProgress: (Float) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            val partial = File(target.parentFile, "${target.name}.part")
            try {
                PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    document.isAllSecurityToBeRemoved = true
                    edits.rotations.forEach { (index, degrees) ->
                        document.getPage(index).let { it.rotation = QuarterTurn.normalize(it.rotation + degrees) }
                    }
                    val redacted = edits.redactions.map { it.pageIndex }.toSortedSet()
                    if (redacted.isNotEmpty()) forgetHiddenCopies(document, redacted)
                    val count = document.numberOfPages
                    for (index in 0 until count) {
                        ensureActive()
                        if (index in redacted) {
                            rebuildRedactedPage(document, source, index, edits)
                        } else if (edits.isTouched(index)) {
                            drawOnPage(document, index, edits)
                        }
                        if (index in edits.notes || index in redacted) {
                            writeNotes(document.getPage(index), edits.notes[index].orEmpty())
                        }
                        onProgress((index + 1f) / (count + 1f))
                    }
                    document.save(partial)
                }
                if (target.exists()) target.delete()
                check(partial.renameTo(target)) { "Could not finish the file" }
                onProgress(1f)
            } finally {
                partial.delete()
            }
        }

    // region Ordinary pages: draw on top, keep everything below

    private fun drawOnPage(document: PDDocument, index: Int, edits: PdfEdits) {
        val page = document.getPage(index)
        val geometry = PageGeometry.of(page)
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.transform(geometry.shownToPage())
            edits.strokes.filter { it.pageIndex == index }.forEach { drawStroke(cs, it, geometry) }
            edits.images.filter { it.pageIndex == index }.forEach { drawPicture(document, cs, it, geometry) }
            edits.texts.filter { it.pageIndex == index }.forEach { drawText(document, cs, it, geometry) }
        }
    }

    private fun drawStroke(cs: PDPageContentStream, stroke: AnnotationStroke, geometry: PageGeometry) {
        val first = stroke.points.firstOrNull() ?: return
        val highlight = stroke.tool == AnnotationTool.HIGHLIGHTER
        cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
            strokingAlphaConstant = if (highlight) 0.35f else stroke.color.alpha
            blendMode = if (highlight) BlendMode.MULTIPLY else BlendMode.NORMAL
        })
        cs.setStrokingColor(stroke.color.red, stroke.color.green, stroke.color.blue)
        cs.setLineWidth(stroke.strokeWidth * geometry.width)
        cs.setLineCapStyle(1)
        cs.setLineJoinStyle(1)
        fun x(p: Offset) = p.x * geometry.width
        fun y(p: Offset) = (1f - p.y) * geometry.height
        cs.moveTo(x(first), y(first))
        if (stroke.points.size == 1) cs.lineTo(x(first), y(first))
        stroke.points.drop(1).forEach { cs.lineTo(x(it), y(it)) }
        cs.stroke()
    }

    private fun opaque(cs: PDPageContentStream) = cs.setGraphicsStateParameters(
        PDExtendedGraphicsState().apply {
            nonStrokingAlphaConstant = 1f
            blendMode = BlendMode.NORMAL
        }
    )

    private fun drawPicture(document: PDDocument, cs: PDPageContentStream, item: PdfImageOverlay, geometry: PageGeometry) {
        val bitmap = loadPicture(item.uri) ?: return
        try {
            opaque(cs)
            val fit = fitted(item, bitmap, geometry.width, geometry.height)
            cs.drawImage(
                LosslessFactory.createFromImage(document, bitmap),
                fit.left, geometry.height - fit.bottom, fit.width(), fit.height()
            )
        } finally {
            bitmap.recycle()
        }
    }

    /** Pictures keep their proportions inside their frame, as they do on screen. */
    private fun fitted(item: PdfImageOverlay, bitmap: Bitmap, pageWidth: Float, pageHeight: Float): RectF {
        val w = item.widthNorm * pageWidth
        val h = item.heightNorm * pageHeight
        val scale = minOf(w / bitmap.width, h / bitmap.height)
        val left = item.x * pageWidth + (w - bitmap.width * scale) / 2f
        val top = item.y * pageHeight + (h - bitmap.height * scale) / 2f
        return RectF(left, top, left + bitmap.width * scale, top + bitmap.height * scale)
    }

    private fun drawText(document: PDDocument, cs: PDPageContentStream, item: PdfTextOverlay, geometry: PageGeometry) {
        opaque(cs)
        val left = item.x * geometry.width
        val top = geometry.height - item.y * geometry.height
        if (item.isStamp) {
            val letter = item.fontSizePt
            val width = STAMP_FONT.getStringWidth(item.text) / 1000f * letter + 2 * StampFrame.SIDE * letter
            val line = StampFrame.LINE * letter
            cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                strokingAlphaConstant = 1f
                blendMode = BlendMode.NORMAL
            })
            cs.setStrokingColor(item.color.red, item.color.green, item.color.blue)
            cs.setLineWidth(line)
            cs.setLineJoinStyle(1)
            cs.addRect(left + line / 2, top - StampFrame.HEIGHT * letter + line / 2, width - line, StampFrame.HEIGHT * letter - line)
            cs.stroke()
            cs.setNonStrokingColor(item.color.red, item.color.green, item.color.blue)
            cs.beginText()
            cs.setFont(STAMP_FONT, letter)
            // Capitals are about 0.72 of the letter size, so this centres them in the frame.
            cs.newLineAtOffset(left + StampFrame.SIDE * letter, top - letter * (StampFrame.HEIGHT + 0.72f) / 2)
            cs.showText(item.text)
            cs.endText()
            return
        }
        item.text.split("\n").forEachIndexed { row, line ->
            if (line.isBlank()) return@forEachIndexed
            val baseline = top - item.fontSizePt - row * item.fontSizePt * LINE_SPACING
            if (canEncode(line)) {
                cs.setNonStrokingColor(item.color.red, item.color.green, item.color.blue)
                cs.beginText()
                cs.setFont(FONT, item.fontSizePt)
                cs.newLineAtOffset(left, baseline)
                cs.showText(line)
                cs.endText()
            } else {
                // Hindi, Arabic, Japanese and others: the phone's own fonts draw it properly.
                val picture = pictureOf(line, item.fontSizePt, item.color)
                val scale = 1f / TEXT_PICTURE_SCALE
                cs.drawImage(
                    LosslessFactory.createFromImage(document, picture),
                    left, baseline - item.fontSizePt * 0.35f, picture.width * scale, picture.height * scale
                )
                picture.recycle()
            }
        }
    }

    private fun pictureOf(line: String, sizePt: Float, color: Color): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePt * TEXT_PICTURE_SCALE
            this.color = color.toArgb()
        }
        val width = paint.measureText(line).roundToInt().coerceIn(1, 4000)
        val height = (sizePt * 1.5f * TEXT_PICTURE_SCALE).roundToInt().coerceAtLeast(1)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawText(line, 0f, height - sizePt * 0.35f * TEXT_PICTURE_SCALE, paint)
        }
    }

    // endregion

    // region Redacted pages: rebuild from a picture

    private fun rebuildRedactedPage(document: PDDocument, source: File, index: Int, edits: PdfEdits) {
        val page = document.getPage(index)
        val geometry = PageGeometry.of(page)
        val boxes = edits.redactions.filter { it.pageIndex == index }
        val words = readableChars(document, index, geometry).filter { char ->
            boxes.none { it.grown().intersects(char.box) }
        }

        val scale = minOf(REDACTED_SCALE, MAX_PICTURE_PX / maxOf(geometry.width, geometry.height))
        val shown = turned(render(source, index, scale), edits.rotations[index] ?: 0)
        val picture = if (shown.isMutable) shown else shown.copy(Bitmap.Config.ARGB_8888, true).also { shown.recycle() }
        try {
            paintEdits(picture, index, edits, geometry)
            val encoded = LosslessFactory.createFromImage(document, picture)

            // Drop everything the old page referred to: text, fonts, pictures, form fields.
            val dictionary = page.cosObject
            PRIVATE_PAGE_KEYS.forEach { dictionary.removeItem(it) }
            page.resources = PDResources()
            page.rotation = 0
            page.mediaBox = PDRectangle(geometry.width, geometry.height)
            page.cropBox = PDRectangle(geometry.width, geometry.height)

            PDPageContentStream(document, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                cs.drawImage(encoded, 0f, 0f, geometry.width, geometry.height)
                cs.beginText()
                cs.setRenderingMode(RenderingMode.NEITHER)
                // Sideways text is grouped and written the way it runs, or its words fall apart.
                words.groupBy { it.turn }.forEach { (turn, chars) ->
                    val upright = chars.map { it.copy(box = QuarterTurn.box(it.box, -turn)) }
                    groupIntoWords(upright).forEach { hiddenText(cs, it.text, it.box, turn, geometry) }
                }
                boxes.forEach { hiddenText(cs, REDACTED_TEXT, it.pageBox(), 0, geometry) }
                cs.endText()
            }
        } finally {
            picture.recycle()
        }
    }

    private fun paintEdits(picture: Bitmap, index: Int, edits: PdfEdits, geometry: PageGeometry) {
        val canvas = Canvas(picture)
        val w = picture.width.toFloat()
        val h = picture.height.toFloat()
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        edits.strokes.filter { it.pageIndex == index && it.points.isNotEmpty() }.forEach { stroke ->
            val highlight = stroke.tool == AnnotationTool.HIGHLIGHTER
            pen.color = stroke.color.copy(alpha = if (highlight) 0.35f else stroke.color.alpha).toArgb()
            pen.xfermode = if (highlight) PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) else null
            pen.strokeWidth = stroke.strokeWidth * w
            val path = android.graphics.Path().apply {
                moveTo(stroke.points[0].x * w, stroke.points[0].y * h)
                stroke.points.drop(1).forEach { lineTo(it.x * w, it.y * h) }
            }
            canvas.drawPath(path, pen)
        }
        edits.images.filter { it.pageIndex == index }.forEach { item ->
            loadPicture(item.uri)?.let {
                canvas.drawBitmap(it, null, fitted(item, it, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                it.recycle()
            }
        }
        val type = Paint(Paint.ANTI_ALIAS_FLAG)
        edits.texts.filter { it.pageIndex == index }.forEach { item ->
            type.color = item.color.toArgb()
            type.textSize = item.fontSizePt * w / geometry.width
            type.isFakeBoldText = item.isStamp
            if (item.isStamp) {
                val letter = type.textSize
                val left = item.x * w
                val top = item.y * h
                val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = type.color
                    strokeWidth = StampFrame.LINE * letter
                }
                canvas.drawRect(left, top, left + type.measureText(item.text) + 2 * StampFrame.SIDE * letter, top + StampFrame.HEIGHT * letter, frame)
                canvas.drawText(item.text, left + StampFrame.SIDE * letter, top + letter * (StampFrame.HEIGHT + 0.72f) / 2, type)
                return@forEach
            }
            item.text.split("\n").forEachIndexed { row, line ->
                canvas.drawText(line, item.x * w, item.y * h + type.textSize * (1f + row * LINE_SPACING), type)
            }
        }
        val black = Paint().apply { color = android.graphics.Color.BLACK }
        edits.redactions.filter { it.pageIndex == index }.forEach {
            canvas.drawRect(it.left * w, it.top * h, it.right * w, it.bottom * h, black)
        }
    }

    private fun readableChars(document: PDDocument, index: Int, geometry: PageGeometry): List<TextChar> = try {
        PageTextReader.read(document, index, geometry).chars
    } catch (e: Exception) {
        // The page still comes out right, it just cannot be searched.
        Log.w(TAG, "No text layer for page $index: ${e.javaClass.simpleName}")
        emptyList()
    }

    /** [box] is on the page turned so that the text is upright; [turn] is how far it was turned. */
    private fun hiddenText(cs: PDPageContentStream, text: String, box: PageBox, turn: Int, geometry: PageGeometry) {
        if (text.isBlank() || !canEncode(text)) return
        val upright = PageGeometry(0f, 0f, geometry.width, geometry.height, -turn)
        val boxHeight = (box.bottom - box.top) * upright.height
        val boxWidth = (box.right - box.left) * upright.width
        val size = (boxHeight * 0.8f).coerceIn(1f, 200f)
        val natural = FONT.getStringWidth(text) / 1000f * size
        if (natural <= 0f || boxWidth <= 0f) return
        cs.setFont(FONT, size)
        cs.setTextMatrix(
            Matrix(
                boxWidth / natural, 0f, 0f, 1f,
                box.left * upright.width, (1f - box.bottom) * upright.height + boxHeight * 0.2f
            ).multiply(upright.shownToPage())
        )
        cs.showText(text)
    }

    private fun groupIntoWords(chars: List<TextChar>): List<TextChar> {
        val words = mutableListOf<TextChar>()
        for (char in chars) {
            if (char.text.isBlank()) {
                words += TextChar("", char.box)
                continue
            }
            val last = words.lastOrNull()?.takeIf { it.text.isNotEmpty() }
            val height = char.box.bottom - char.box.top
            val joins = last != null &&
                kotlin.math.abs(last.box.bottom - char.box.bottom) < height * 0.3f &&
                char.box.left - last.box.right in -height..height * 0.2f
            if (joins && last != null) {
                words[words.lastIndex] = TextChar(
                    last.text + char.text,
                    PageBox(
                        minOf(last.box.left, char.box.left), minOf(last.box.top, char.box.top),
                        maxOf(last.box.right, char.box.right), maxOf(last.box.bottom, char.box.bottom)
                    )
                )
            } else {
                words += char
            }
        }
        return words.filter { it.text.isNotEmpty() }
    }

    /** Copies of page text can also live outside the page: in form values and in the reading structure. */
    private fun forgetHiddenCopies(document: PDDocument, redacted: Set<Int>) {
        val catalog = document.documentCatalog
        listOf("StructTreeRoot", "MarkInfo", "PieceInfo").forEach {
            catalog.cosObject.removeItem(COSName.getPDFName(it))
        }
        val form = catalog.acroForm ?: return
        form.cosObject.removeItem(COSName.getPDFName("XFA"))
        val widgets: Set<COSBase> = redacted.flatMap { index ->
            document.getPage(index).annotations.map { it.cosObject }
        }.toSet()
        fun touches(field: com.tom_roush.pdfbox.pdmodel.interactive.form.PDField): Boolean =
            if (field is PDNonTerminalField) field.children.any { touches(it) }
            else field.widgets.any { it.cosObject in widgets } || field.cosObject in widgets
        form.fields = form.fields.filterNot { touches(it) }
    }

    private fun render(source: File, index: Int, scale: Float): Bitmap {
        renderPage?.let { return it(source, index, scale) }
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                renderer.openPage(index).use { page ->
                    val bitmap = Bitmap.createBitmap(
                        (page.width * scale).roundToInt().coerceAtLeast(1),
                        (page.height * scale).roundToInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    return bitmap
                }
            }
        }
    }

    // endregion

    private fun writeNotes(page: PDPage, notes: List<TextNote>) {
        val geometry = PageGeometry.of(page)
        val others = page.annotations.filter { it !is PDAnnotationText }
        val written = notes.filter { it.text.isNotBlank() }.map { note ->
            val nw = NOTE_SIZE / geometry.width
            val nh = NOTE_SIZE / geometry.height
            val (x1, y1) = geometry.shownToPagePoint(Offset(note.x, note.y))
            val (x2, y2) = geometry.shownToPagePoint(Offset(note.x + nw, note.y + nh))
            PDAnnotationText().apply {
                contents = note.text
                setName(PDAnnotationText.NAME_COMMENT)
                color = PDColor(floatArrayOf(1f, 1f, 0f), PDDeviceRGB.INSTANCE)
                rectangle = PDRectangle(
                    minOf(x1, x2), minOf(y1, y2), kotlin.math.abs(x2 - x1), kotlin.math.abs(y2 - y1)
                )
            }
        }
        page.annotations = others + written
    }

    private fun loadPicture(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > MAX_PICTURE_PX) inSampleSize *= 2
        }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    } catch (e: Exception) {
        Log.w(TAG, "Could not read an inserted picture: ${e.javaClass.simpleName}")
        null
    }

    companion object {
        private const val TAG = "PdfEditWriter"
        const val REDACTED_TEXT = "XXXX"
        private const val REDACTED_SCALE = 2.5f
        private const val MAX_PICTURE_PX = 3000f
        private const val TEXT_PICTURE_SCALE = 4f
        private const val LINE_SPACING = 1.2f
        private const val NOTE_SIZE = 20f
        private val FONT = PDType1Font.HELVETICA
        private val STAMP_FONT = PDType1Font.HELVETICA_BOLD
        private val PRIVATE_PAGE_KEYS = listOf(
            "Contents", "Resources", "Annots", "Thumb", "PieceInfo", "Metadata", "B", "AA",
            "StructParents", "Tabs", "Group", "BleedBox", "TrimBox", "ArtBox", "LastModified"
        ).map { COSName.getPDFName(it) }

        private fun canEncode(text: String) = try {
            FONT.encode(text)
            true
        } catch (e: Exception) {
            false
        }

        private fun PdfRedactionBox.pageBox() = PageBox(left, top, right, bottom)

        /** A hair larger than drawn, so half-covered letters go too. */
        private fun PdfRedactionBox.grown() = PageBox(left - 0.002f, top - 0.002f, right + 0.002f, bottom + 0.002f)

        fun turned(bitmap: Bitmap, degrees: Int): Bitmap {
            val turn = QuarterTurn.normalize(degrees)
            if (turn == 0) return bitmap
            val matrix = AndroidMatrix().apply { postRotate(turn.toFloat()) }
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }
    }
}

/** Reads the characters of one page with their place on the shown page. */
object PageTextReader {
    fun read(document: PDDocument, index: Int, geometry: PageGeometry): PageText {
        val chars = mutableListOf<TextChar>()
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
                textPositions?.forEach { position ->
                    chars += TextChar(position.unicode.orEmpty(), geometry.charBox(position), geometry.charTurn(position))
                }
                super.writeString(text, textPositions)
            }

            override fun writeWordSeparator() {
                chars.lastOrNull()?.let { chars += TextChar(" ", it.box.copy(left = it.box.right)) }
                super.writeWordSeparator()
            }

            override fun writeLineSeparator() {
                chars.lastOrNull()?.let { chars += TextChar(" ", it.box.copy(left = it.box.right)) }
                super.writeLineSeparator()
            }
        }
        stripper.sortByPosition = true
        stripper.startPage = index + 1
        stripper.endPage = index + 1
        // PDFBox breaks lines apart on rotated pages. Reading the page upright avoids that, and
        // the geometry already accounts for the rotation.
        val page = document.getPage(index)
        val rotation = page.rotation
        try {
            page.rotation = 0
            stripper.getText(document)
        } finally {
            page.rotation = rotation
        }
        return PageText(chars)
    }
}
