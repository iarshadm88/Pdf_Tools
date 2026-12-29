package com.yourname.pdftoolkit.domain.operations

import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import com.yourname.pdftoolkit.ui.viewer.FontInPdf
import com.yourname.pdftoolkit.ui.viewer.Lettering
import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs

/** The six places at the edges of a page. */
enum class EdgeSpot(val isTop: Boolean, val column: Int) {
    TOP_LEFT(true, 0), TOP_CENTER(true, 1), TOP_RIGHT(true, 2), BOTTOM_LEFT(false, 0), BOTTOM_CENTER(false, 1), BOTTOM_RIGHT(false, 2);

    val mirrored: EdgeSpot get() = entries.first { it.isTop == isTop && it.column == 2 - column }
}

/** How page numbers are written. */
enum class NumberStyle { DIGITS, ROMAN, LETTERS }

/** What to put at the edges of the pages, and how. Sizes are in points. */
data class HeaderFooter(
    /** May hold any of the [PdfHeaderFooter] parts that differ from page to page. */
    val texts: Map<EdgeSpot, String> = emptyMap(),
    val logo: File? = null,
    val logoSpot: EdgeSpot = EdgeSpot.TOP_LEFT,
    val logoHeight: Float = 28f,
    val fontSize: Float = 10f,
    val color: Int = 0x000000,
    val bold: Boolean = false,
    /** Null is the plain one that every PDF viewer has. */
    val font: com.yourname.pdftoolkit.ui.viewer.LetterFont? = null,
    val marginX: Float = 50f,
    /** From the edge of the page to the nearest side of what is written. */
    val marginY: Float = 28f,
    val line: Boolean = false,
    /** From 0. Null is all of them. The first of them carries [firstNumber]. */
    val pages: Set<Int>? = null,
    val firstNumber: Int = 1,
    val style: NumberStyle = NumberStyle.DIGITS,
    /** Left and right change places on every second page, for paper that is printed on both sides. */
    val mirror: Boolean = false,
    /** Makes the page taller, so that nothing on it is written over. */
    val makeRoom: Boolean = false,
    val date: String = "",
    val fileName: String = ""
) {
    val isEmpty: Boolean get() = logo == null && texts.values.all { it.isBlank() }
}

/** Which page of the whole PDF one is, for the parts that differ. */
data class PageFacts(val index: Int, val count: Int, val chapter: String? = null)

/**
 * Puts text, page numbers and a logo at the edges of pages. What it adds is marked, so that it can be found again
 * and replaced or taken away without a trace.
 */
object PdfHeaderFooter {
    const val PAGE = "[page]"
    const val PAGES = "[pages]"
    const val DATE = "[date]"
    const val FILE = "[file]"
    const val CHAPTER = "[chapter]"
    val PARTS = listOf(PAGE, PAGES, DATE, FILE, CHAPTER)

    private val MARK = COSName.getPDFName("FolixEdge")
    private val ROOM = COSName.getPDFName("FolixRoom")
    private const val GAP = 6f
    private const val LINE_GAP = 5f

    /** Writes [source] with [what] into [target], in place of an earlier one. Returns on how many pages. */
    suspend fun write(
        source: File, target: File, what: HeaderFooter, facts: ((index: Int, count: Int) -> PageFacts) = { index, count -> PageFacts(index, count) },
        onProgress: (Float) -> Unit = {}
    ): Int = withContext(Dispatchers.IO) {
        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            document.isAllSecurityToBeRemoved = true
            remove(document)
            val logo = what.logo?.let { picture(document, it) }
            val font = what.font?.let { FontInPdf(document, it, what.bold) }
            val count = document.numberOfPages
            var done = 0
            document.pages.toList().forEachIndexed { index, page ->
                ensureActive()
                if (put(document, page, what, facts(index, count), logo, font)) done++
                onProgress(0.9f * (index + 1) / count)
            }
            document.save(target)
            onProgress(1f)
            done
        }
    }

    /** Writes [source] without what this has added before. */
    suspend fun clean(source: File, target: File): Int = withContext(Dispatchers.IO) {
        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            document.isAllSecurityToBeRemoved = true
            remove(document).also { document.save(target) }
        }
    }

    private fun picture(document: PDDocument, file: File): PDImageXObject {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / 1200).coerceAtLeast(1) }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: throw IOException("The logo cannot be read")
        return LosslessFactory.createFromImage(document, bitmap)
    }

    // region What is written, and where

    /** The number a page carries, or null if it is left out. */
    fun numberOf(what: HeaderFooter, index: Int): Int? {
        val pages = what.pages ?: return what.firstNumber + index
        return if (index in pages) what.firstNumber + index - pages.min() else null
    }

    fun filled(text: String, what: HeaderFooter, facts: PageFacts): String {
        val number = numberOf(what, facts.index) ?: return ""
        val last = what.firstNumber + facts.count - 1 - (what.pages?.min() ?: 0)
        return text.replace(PAGE, styled(number, what.style)).replace(PAGES, styled(last, what.style)).replace(DATE, what.date)
            .replace(FILE, what.fileName).replace(CHAPTER, facts.chapter.orEmpty()).trim()
    }

    fun styled(number: Int, style: NumberStyle): String = when {
        style == NumberStyle.ROMAN && number in 1..3999 -> buildString {
            var rest = number
            for ((value, letters) in ROMAN) while (rest >= value) { append(letters); rest -= value }
        }
        style == NumberStyle.LETTERS && number >= 1 -> buildString {
            var rest = number
            while (rest > 0) { insert(0, 'A' + (rest - 1) % 26); rest = (rest - 1) / 26 }
        }
        else -> number.toString()
    }

    private val ROMAN = listOf(
        1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l", 40 to "xl", 10 to "x", 9 to "ix", 5 to "v", 4 to "iv", 1 to "i"
    )

    /** Something on the shown page, measured from its bottom left. */
    private class Piece(val x: Float, val y: Float, val width: Float, val height: Float, val draw: PDPageContentStream.() -> Unit)

    private class Block(val spot: EdgeSpot, val text: Lettering?, val logo: Pair<Float, Float>?) {
        fun width(size: Float, scale: Float) = ((text?.width ?: 0f) * size + (if (text != null && logo != null) GAP else 0f) + (logo?.first ?: 0f)) * scale
    }

    private fun shape(image: PDImageXObject) = image.width.toFloat() / image.height.coerceAtLeast(1)

    /** How much of the page one side takes up, from its edge. */
    private fun depth(what: HeaderFooter, blocks: List<Block>): Float =
        if (blocks.isEmpty()) 0f else what.marginY + maxOf(what.fontSize, blocks.maxOf { it.logo?.second ?: 0f }) + if (what.line) LINE_GAP else 0f

    private fun blocks(what: HeaderFooter, facts: PageFacts, logoShape: Float?, font: FontInPdf? = null): List<Block> {
        if (numberOf(what, facts.index) == null) return emptyList()
        val turnsOver = what.mirror && facts.index % 2 == 1
        return EdgeSpot.entries.mapNotNull { spot ->
            val text = what.texts[spot]?.let { filled(it, what, facts) }?.takeIf { it.isNotEmpty() }?.let { Lettering.of(it, what.bold, font) }
            val logo = if (logoShape != null && spot == what.logoSpot) what.logoHeight * logoShape to what.logoHeight else null
            if (text == null && logo == null) null else Block(if (turnsOver) spot.mirrored else spot, text, logo)
        }
    }

    private fun pieces(width: Float, height: Float, what: HeaderFooter, blocks: List<Block>, image: PDImageXObject?): List<Piece> = blocks.groupBy { it.spot.isTop }.flatMap { (isTop, side) ->
        val room = (width - 2 * what.marginX).coerceAtLeast(40f)
        fun wide(column: Int) = side.firstOrNull { it.spot.column == column }?.width(what.fontSize, 1f) ?: 0f
        // Everything on one side has to fit beside each other. What does not is made smaller.
        val needed = if (wide(1) > 0f) wide(1) + 2 * maxOf(wide(0), wide(2)).let { if (it > 0f) it + 2 * GAP else 0f }
        else wide(0) + wide(2) + if (wide(0) > 0f && wide(2) > 0f) 2 * GAP else 0f
        val scale = minOf(1f, room / needed.coerceAtLeast(1f))
        val size = what.fontSize * scale
        val high = maxOf(what.fontSize, side.maxOf { it.logo?.second ?: 0f })
        val bottom = if (isTop) height - what.marginY - high else what.marginY
        val found = side.flatMap { block ->
            val total = block.width(what.fontSize, scale)
            val start = when (block.spot.column) {
                0 -> what.marginX
                1 -> (width - total) / 2f
                else -> width - what.marginX - total
            }
            val logo = block.logo?.let { (w, h) ->
                Piece(start, bottom + (high - h * scale) / 2f, w * scale, h * scale) { drawImage(image!!, start, bottom + (high - h * scale) / 2f, w * scale, h * scale) }
            }
            val text = block.text?.let { letters ->
                val x = start + if (logo != null) logo.width + GAP * scale else 0f
                // Capitals are about 0.7 of the size high.
                val y = bottom + (high - size * 0.7f) / 2f
                Piece(x, y - size * 0.22f, letters.width * size, size) { letters.draw(this, Matrix(1f, 0f, 0f, 1f, x, y), size) }
            }
            listOfNotNull(logo, text)
        }
        val line = if (!what.line) null else (if (isTop) bottom - LINE_GAP else bottom + high + LINE_GAP).let { y ->
            Piece(what.marginX, y, room, 0.6f) { setLineWidth(0.6f); moveTo(what.marginX, y); lineTo(what.marginX + room, y); stroke() }
        }
        found + listOfNotNull(line)
    }

    /** Where it would be on a page of this size, to see whether something is there already. [logoShape] is its width by its height. */
    fun places(width: Float, height: Float, what: HeaderFooter, facts: PageFacts, logoShape: Float?): List<PageBox> {
        val blocks = blocks(what, facts, logoShape)
        return if (blocks.isEmpty()) emptyList() else pieces(width, height, what, blocks, null).map {
            PageBox(it.x / width, 1f - (it.y + it.height) / height, (it.x + it.width) / width, 1f - it.y / height)
        }
    }

    // endregion

    // region Into the PDF, and out again

    private fun put(document: PDDocument, page: PDPage, what: HeaderFooter, facts: PageFacts, image: PDImageXObject?, font: FontInPdf?): Boolean {
        val blocks = blocks(what, facts, image?.let(::shape), font)
        if (blocks.isEmpty()) return false
        if (what.makeRoom) {
            fun more(top: Boolean) = blocks.filter { it.spot.isTop == top }.let { if (it.isEmpty()) 0f else depth(what, it) + GAP }
            grow(page, more(true), more(false))
        }
        val shown = PageGeometry.of(page)
        val form = PDFormXObject(document).apply {
            bBox = page.cropBox
            resources = PDResources()
        }
        PDPageContentStream(document, form, form.stream.createOutputStream(COSName.FLATE_DECODE)).use { cs ->
            cs.transform(shown.shownToPage())
            if (what.makeRoom) blocks.map { it.spot.isTop }.distinct().forEach { top ->
                // Something hidden may lie outside of what was seen until now.
                val high = depth(what, blocks.filter { it.spot.isTop == top }) + GAP
                cs.setNonStrokingColor(255, 255, 255)
                cs.addRect(0f, if (top) shown.height - high else 0f, shown.width, high)
                cs.fill()
            }
            val (r, g, b) = Triple(what.color shr 16 and 0xFF, what.color shr 8 and 0xFF, what.color and 0xFF)
            cs.setNonStrokingColor(r, g, b)
            cs.setStrokingColor(r, g, b)
            pieces(shown.width, shown.height, what, blocks, image).forEach { it.draw(cs) }
        }
        form.cosObject.setItem(MARK, COSName.getPDFName("HeaderFooter"))

        // Pages often share their resources. This page gets its own, or it would be on all of them.
        val own = COSDictionary(page.resources?.cosObject ?: COSDictionary())
        own.setItem(COSName.XOBJECT, COSDictionary(own.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: COSDictionary()))
        val name = PDResources(own).let { resources -> resources.add(form).also { page.resources = resources } }
        val before = when (val item = page.cosObject.getItem(COSName.CONTENTS)) {
            null -> emptyList()
            is COSArray -> item.toList()
            else -> if (bare(item) is COSArray) (bare(item) as COSArray).toList() else listOf(item)
        }
        page.cosObject.setItem(COSName.CONTENTS, COSArray().apply {
            add(marked(document, "q\n"))
            before.forEach { add(it) }
            add(marked(document, "\nQ\n/Artifact <</Type /Pagination>> BDC\nq\n/${name.name} Do\nQ\nEMC\n"))
        })
        return true
    }

    private fun marked(document: PDDocument, text: String): COSStream = document.document.createCOSStream().apply {
        createOutputStream().use { it.write(text.toByteArray(Charsets.ISO_8859_1)) }
        setItem(MARK, COSName.getPDFName("HeaderFooter"))
    }

    private fun bare(item: COSBase?): COSBase? = if (item is COSObject) item.`object` else item
    private fun isMarked(item: COSBase?) = (bare(item) as? COSDictionary)?.containsKey(MARK) == true

    private fun marks(page: PDPage): COSDictionary? = page.resources?.cosObject?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary

    /** Whether this has added something before. */
    fun isIn(document: PDDocument): Boolean = document.pages.any { page -> marks(page)?.let { all -> all.keySet().any { isMarked(all.getItem(it)) } } == true }

    /** Takes away what this has added before, and the room that was made for it. */
    fun remove(document: PDDocument): Int = document.pages.count { page ->
        val all = marks(page) ?: return@count false
        val names = all.keySet().filter { isMarked(all.getItem(it)) }
        if (names.isEmpty()) return@count false
        val contents = bare(page.cosObject.getItem(COSName.CONTENTS))
        val kept = (contents as? COSArray)?.filterNot(::isMarked)
        val isWhole = kept != null && contents is COSArray && contents.size() - kept.size >= 2
        if (isWhole) {
            page.cosObject.setItem(COSName.CONTENTS, COSArray().apply { kept!!.forEach { add(it) } })
            names.forEach { all.removeItem(it) }
        } else names.forEach { name ->
            // Another tool has written the page anew, and it is somewhere in there. Then it stays, but draws nothing.
            (bare(all.getItem(name)) as? COSStream)?.let { stream ->
                stream.createOutputStream().use { it.write(" ".toByteArray()) }
                stream.removeItem(MARK)
            }
        }
        shrink(page)
        true
    }

    /** Adds [top] and [bottom] to the page as it is shown. What is on it does not move, nor do its links and notes. */
    private fun grow(page: PDPage, top: Float, bottom: Float) {
        val media = page.mediaBox
        val crop = page.cropBox
        val shown = PageGeometry.of(page)
        val turn = shown.shownToPage()
        val a = turn.transformPoint(0f, -bottom)
        val b = turn.transformPoint(shown.width, shown.height + top)
        val larger = PDRectangle(minOf(a.x, b.x), minOf(a.y, b.y), abs(a.x - b.x), abs(a.y - b.y))
        val outer = PDRectangle().apply {
            lowerLeftX = minOf(media.lowerLeftX, larger.lowerLeftX)
            lowerLeftY = minOf(media.lowerLeftY, larger.lowerLeftY)
            upperRightX = maxOf(media.upperRightX, larger.upperRightX)
            upperRightY = maxOf(media.upperRightY, larger.upperRightY)
        }
        page.mediaBox = outer
        page.cropBox = larger
        page.cosObject.setItem(ROOM, COSArray().apply { listOf(media, crop, larger).forEach { box -> numbers(box).forEach { add(COSFloat(it)) } } })
    }

    private fun numbers(box: PDRectangle) = listOf(box.lowerLeftX, box.lowerLeftY, box.upperRightX, box.upperRightY)

    private fun shrink(page: PDPage) {
        val room = page.cosObject.getDictionaryObject(ROOM) as? COSArray ?: return
        page.cosObject.removeItem(ROOM)
        val all = (0 until room.size()).mapNotNull { (room.getObject(it) as? COSNumber)?.floatValue() }
        if (all.size != 12) return
        // Cropped since then: that is what counts.
        if (numbers(page.cropBox).zip(all.subList(8, 12)).any { (now, then) -> abs(now - then) > 0.5f }) return
        fun box(from: Int) = PDRectangle(all[from], all[from + 1], all[from + 2] - all[from], all[from + 3] - all[from + 1])
        page.mediaBox = box(0)
        page.cropBox = box(4)
    }

    // endregion
}
