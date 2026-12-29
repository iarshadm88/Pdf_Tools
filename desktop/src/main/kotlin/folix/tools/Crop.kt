package folix.tools

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import folix.Pdfium
import folix.edit.PageBox
import folix.edit.PageGeometry
import folix.tools.CropMargins.Side
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDRectangle
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import kotlin.math.abs

/** What is cut off each side of a page, as shares of it. */
data class CropMargins(val left: Float = 0.05f, val top: Float = 0.05f, val right: Float = 0.05f, val bottom: Float = 0.05f) {
    private val width get() = 1f - left - right
    private val height get() = 1f - top - bottom
    val isNothing get() = maxOf(left, top, right, bottom) < 0.001f

    /** The same within the page, with something left of it. */
    fun limited(): CropMargins {
        val left = left.coerceIn(0f, 1f - LEAST)
        val top = top.coerceIn(0f, 1f - LEAST)
        return CropMargins(left, top, right.coerceIn(0f, 1f - LEAST - left), bottom.coerceIn(0f, 1f - LEAST - top))
    }

    /** Drags the sides that are held by a part of the page. Both sides of a direction held means moving the frame. */
    fun dragged(held: Set<Side>, x: Float, y: Float): CropMargins {
        val dx = if (Side.LEFT in held && Side.RIGHT in held) x.coerceIn(-left, right) else x
        val dy = if (Side.TOP in held && Side.BOTTOM in held) y.coerceIn(-top, bottom) else y
        return CropMargins(
            if (Side.LEFT in held) (left + dx).coerceIn(0f, 1f - right - LEAST) else left,
            if (Side.TOP in held) (top + dy).coerceIn(0f, 1f - bottom - LEAST) else top,
            if (Side.RIGHT in held) (right - dx).coerceIn(0f, 1f - left - LEAST) else right,
            if (Side.BOTTOM in held) (bottom - dy).coerceIn(0f, 1f - top - LEAST) else bottom
        )
    }

    /** After a drag: as wide as [ratio] times its height again. The sides that were not held stay where they are. */
    fun locked(held: Set<Side>, ratio: Float): CropMargins {
        val sideways = (Side.LEFT in held) != (Side.RIGHT in held)
        val upwards = (Side.TOP in held) != (Side.BOTTOM in held)
        if (!sideways && !upwards) return this
        var wide = if (sideways) width else height * ratio
        val roomX = if (!sideways) 2 * minOf(left + width / 2, right + width / 2) else if (Side.LEFT in held) 1f - right else 1f - left
        val roomY = if (!upwards) 2 * minOf(top + height / 2, bottom + height / 2) else if (Side.TOP in held) 1f - bottom else 1f - top
        wide = minOf(wide, roomX, roomY * ratio)
        val high = wide / ratio
        val x = if (!sideways) left + (width - wide) / 2 else if (Side.LEFT in held) 1f - right - wide else left
        val y = if (!upwards) top + (height - high) / 2 else if (Side.TOP in held) 1f - bottom - high else top
        return CropMargins(x, y, 1f - x - wide, 1f - y - high).tidy()
    }

    /** The largest frame of this [ratio] inside, around the same middle. */
    fun within(ratio: Float): CropMargins =
        if (kotlin.math.abs(width - height * ratio) < 0.001f) this else minOf(width, height * ratio).let { sized(it, it / ratio) }

    /** The smallest frame of this [ratio] that has all of this one inside, if the page is large enough. */
    fun around(ratio: Float): CropMargins = minOf(maxOf(width, height * ratio), 1f, ratio).let { sized(it, it / ratio) }

    /** A frame of a certain size around the same middle, or as near to it as the page allows. */
    fun sized(wide: Float, high: Float): CropMargins {
        val x = (left + (width - wide) / 2).coerceIn(0f, maxOf(0f, 1f - wide))
        val y = (top + (height - high) / 2).coerceIn(0f, maxOf(0f, 1f - high))
        return CropMargins(x, y, 1f - x - wide, 1f - y - high).tidy()
    }

    /** Without the traces of rounding below zero. */
    private fun tidy() = CropMargins(maxOf(0f, left), maxOf(0f, top), maxOf(0f, right), maxOf(0f, bottom))

    enum class Side { LEFT, TOP, RIGHT, BOTTOM }

    companion object {
        /** This much of the page is left at least. */
        const val LEAST = 0.05f
    }
}

/** Which pages share a frame. */
enum class CropShare { SAME, SIDES, EACH }

/** Which pages are cropped. */
enum class CropWhich { ALL, THIS, SOME }

/** What shape the frame keeps. */
enum class CropShape { FREE, PAGE, A4, SQUARE, OWN }

/** What is chosen while cropping. Pages count from 0. */
@Stable
class CropState(private val sizes: List<Size>, start: Int = 0) {
    val pageCount = sizes.size
    var page by mutableIntStateOf(start.coerceIn(0, pageCount - 1))
    var share by mutableStateOf(CropShare.SAME)
    var which by mutableStateOf(CropWhich.ALL)
    /** Page numbers as typed, for [CropWhich.SOME]. */
    var some by mutableStateOf("")
    var shape by mutableStateOf(CropShape.FREE)
    /** In millimetres, for [CropShape.OWN]. */
    var ownWidth by mutableStateOf("100")
    var ownHeight by mutableStateOf("150")
    var forGood by mutableStateOf(false)

    private val frames = mutableStateMapOf<Int, CropMargins>()

    private fun key(page: Int) = when (share) {
        CropShare.SAME -> SAME
        CropShare.SIDES -> if (page % 2 == 0) ODD else EVEN
        CropShare.EACH -> page
    }

    /** What is cut off [page]. */
    fun frame(page: Int): CropMargins = shaped(frames[key(page)] ?: frames[SAME] ?: CropMargins(), page)

    fun change(frame: CropMargins) {
        frames[key(page)] = frame.limited()
    }

    fun drag(held: Set<Side>, x: Float, y: Float) {
        val now = frame(page)
        change(
            when (val ratio = ratio(page)) {
                null -> if (shape == CropShape.OWN) now.dragged(Side.entries.toSet(), x, y) else now.dragged(held, x, y)
                else -> now.dragged(held, x, y).locked(held, ratio)
            }
        )
    }

    /** Width through height of the frame, both as shares of the page. Null if it is free, or of a fixed size. */
    private fun ratio(page: Int): Float? = sizes[page].let { size ->
        val wide = size.width > size.height
        when (shape) {
            CropShape.PAGE -> 1f
            CropShape.A4 -> (if (wide) 297f / 210f else 210f / 297f) * size.height / size.width
            CropShape.SQUARE -> size.height / size.width
            CropShape.FREE, CropShape.OWN -> null
        }
    }

    private fun shaped(frame: CropMargins, page: Int): CropMargins {
        if (shape == CropShape.OWN) {
            val (width, height) = ownSize() ?: return frame
            return frame.sized((width / sizes[page].width).coerceAtMost(1f), (height / sizes[page].height).coerceAtMost(1f))
        }
        return ratio(page)?.let(frame::within) ?: frame
    }

    /** In points. Null if it is not a size. */
    private fun ownSize(): Pair<Float, Float>? {
        fun points(text: String) = text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it >= 5f && it <= 5000f }?.let { it * 72f / 25.4f }
        return points(ownWidth)?.let { width -> points(ownHeight)?.let { width to it } }
    }

    val isOwnSizeWrong get() = shape == CropShape.OWN && ownSize() == null

    /** The pages that are cropped. Null if what was typed is not a list of pages. */
    fun chosen(): Set<Int>? = when (which) {
        CropWhich.ALL -> (0 until pageCount).toSet()
        CropWhich.THIS -> setOf(page)
        CropWhich.SOME -> (folix.doc.PageRanges.parse(some, pageCount) as? folix.doc.PageRanges.Result.Pages)?.pages?.map { it - 1 }?.toSet()
    }

    /** What to cut off which pages. Null if something is not right yet, empty if nothing would change. */
    fun result(): Map<Int, CropMargins>? {
        if (isOwnSizeWrong) return null
        return chosen()?.associateWith(::frame)?.filterValues { !it.isNothing }
    }

    /**
     * Sets the frames around what is on the pages. Pages that share a frame get one that fits all of them.
     * [content] says what is empty around a page, or null if all of it is.
     */
    suspend fun fit(content: suspend (Int) -> CropMargins?) {
        val found = HashMap<Int, CropMargins>()
        chosen().orEmpty().sorted().forEach { index ->
            val own = content(index) ?: return@forEach
            val key = key(index)
            found[key] = found[key]?.let { CropMargins(minOf(it.left, own.left), minOf(it.top, own.top), minOf(it.right, own.right), minOf(it.bottom, own.bottom)) } ?: own
        }
        found.forEach { (key, frame) ->
            val example = when (key) { SAME, ODD -> 0; EVEN -> 1; else -> key }.coerceAtMost(pageCount - 1)
            frames[key] = ratio(example)?.let(frame::around) ?: frame
        }
    }

    private companion object {
        const val SAME = -1
        const val ODD = -2
        const val EVEN = -3
    }
}

/**
 * Crops pages into a new file.
 *
 * Cropping a PDF only hides what is outside the frame, and it can be brought back. If it has to go for good, a page
 * whose edges are empty simply gets smaller. Any other is rebuilt from a picture of what is left, and its remaining
 * words stay searchable.
 */
object Cropper {
    /** [frames] is what to cut off which pages, as they are shown. Returns how many of them became pictures. */
    fun crop(input: Input, target: File, frames: Map<Int, CropMargins>, forGood: Boolean, going: Going = Going()): Int {
        val whole = File(target.absoluteFile.parentFile, ".folix-${System.nanoTime()}.tmp")
        try {
            return input.changed(target, going) { document ->
                val boxes = frames.filterKeys { it in 0 until document.numberOfPages }.mapValues { (index, frame) -> boxOf(document.getPage(index), frame) }
                val keeps = HashMap<Int, PageBox>()
                if (forGood) {
                    // Also what an earlier crop has hidden.
                    boxes.keys.forEach { index -> document.getPage(index).let { it.cropBox = it.mediaBox } }
                    input.opened { copy -> boxes.keys.forEach { index -> copy.getPage(index).let { it.cropBox = it.mediaBox } }; folix.doc.Writer.protect(copy, input.password); copy.save(whole) }
                    boxes.forEach { (index, box) -> keeps[index] = PageGeometry.of(document.getPage(index)).boxFromPage(box.lowerLeftX, box.lowerLeftY, box.upperRightX, box.upperRightY) }
                }
                fun cut(index: Int, box: PDRectangle) = document.getPage(index).let { page ->
                    page.cropBox = box
                    if (forGood) page.mediaBox = box
                    listOf("Thumb", "BleedBox", "TrimBox", "ArtBox").forEach { page.cosObject.removeItem(COSName.getPDFName(it)) }
                }
                if (!forGood) { boxes.forEach(::cut); return@changed 0 }
                Pdfium.open(whole, input.password).use { drawn ->
                    boxes.entries.withIndex().count { (done, entry) ->
                        val (index, box) = entry
                        going.at(0.9f * done / boxes.size)
                        val isEmpty = isEmptyAround(document.getPage(index), drawn, index, keeps.getValue(index))
                        cut(index, box)
                        if (!isEmpty) PageRebuild.toPicture(document, index, drawn, keep = keeps.getValue(index))
                        !isEmpty
                    }
                }
            }
        } finally { whole.delete() }
    }

    /** Whether nothing but paper lies outside [keep]: nothing to be seen, no hidden words, no link or field. */
    private fun isEmptyAround(page: PDPage, drawn: Pdfium.Document, index: Int, keep: PageBox): Boolean {
        val geometry = PageGeometry.of(page)
        fun PageBox.isInside() = left >= keep.left - 0.002f && right <= keep.right + 0.002f && top >= keep.top - 0.002f && bottom <= keep.bottom + 0.002f
        val annotations = try { page.annotations } catch (e: Exception) { return false }
        if (annotations.any { it.rectangle?.let { r -> geometry.boxFromPage(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY).isInside() } != true }) return false
        val size = drawn.size(index)
        val text = drawn.text(index)
        if (text.text.indices.any { i -> text.isDrawn(i) && !text.text[i].isWhitespace() && !text.box(i).let { PageBox(it.left / size.width, it.top / size.height, it.right / size.width, it.bottom / size.height) }.isInside() }) return false
        // Words that lie outside of the paper, or that no reader can see, are not in there. Only its own content tells.
        val scale = 900f / maxOf(size.width, size.height)
        val picture = drawn.image(index, (size.width * scale).toInt().coerceAtLeast(1), (size.height * scale).toInt().coerceAtLeast(1))
        val width = picture.width
        val height = picture.height
        val pixels = (picture.raster.dataBuffer as DataBufferInt).data
        // A pixel on the edge belongs to both sides.
        val left = (keep.left * width).toInt() - 2
        val top = (keep.top * height).toInt() - 2
        val right = (keep.right * width).toInt() + 2
        val bottom = (keep.bottom * height).toInt() + 2
        var paper: Int? = null
        for (y in 0 until height) for (x in 0 until width) {
            if (x in left..right && y in top..bottom) continue
            val color = pixels[y * width + x]
            val first = paper ?: color.also { paper = it }
            if (listOf(16, 8, 0).any { abs((color shr it and 0xFF) - (first shr it and 0xFF)) > 6 }) return false
        }
        return true
    }

    private const val SMALLEST = 3f

    /** The part of [page] that stays, in the page's own coordinates. */
    private fun boxOf(page: PDPage, frame: CropMargins): PDRectangle {
        val geometry = PageGeometry.of(page)
        val (x1, y1) = geometry.shownToPagePoint(Offset(frame.left, frame.top))
        val (x2, y2) = geometry.shownToPagePoint(Offset(1f - frame.right, 1f - frame.bottom))
        return PDRectangle(minOf(x1, x2), minOf(y1, y2), maxOf(abs(x2 - x1), SMALLEST), maxOf(abs(y2 - y1), SMALLEST))
    }

    /** The pages of which part is hidden. */
    fun hidden(document: PDDocument): Set<Int> = document.pages.withIndex().filter { (_, page) ->
        val crop = page.cropBox
        val media = page.mediaBox
        crop.width < media.width - 1f || crop.height < media.height - 1f
    }.map { it.index }.toSet()

    /** Shows everything again that cropping has hidden. */
    fun uncover(input: Input, target: File, going: Going = Going()): Int = input.changed(target, going) { document -> hidden(document).onEach { index -> document.getPage(index).let { it.cropBox = it.mediaBox } }.size }

    /** What could be cut off a page without touching anything on it. Null for an empty page. */
    fun content(drawn: Pdfium.Document, page: Int): CropMargins? {
        val size = drawn.size(page)
        val scale = 640f / maxOf(size.width, size.height)
        val picture: BufferedImage = drawn.image(page, (size.width * scale).toInt().coerceAtLeast(1), (size.height * scale).toInt().coerceAtLeast(1))
        return contentOf((picture.raster.dataBuffer as DataBufferInt).data, picture.width, picture.height)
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
