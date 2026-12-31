package folix.tools

import folix.Pdfium
import folix.edit.PageGeometry
import androidx.compose.ui.geometry.Offset
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSNumber
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDRectangle
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a page is cut: [at] from 0 to 1, from its left, or from its top if it is cut [across]. */
data class Halving(val at: Float = 0.5f, val across: Boolean = false)

/** Cuts pages in two, such as scans of an open book. */
object Halver {
    /** Whether a page of this size looks like two next to each other. */
    fun isWide(width: Float, height: Float) = width > height * 1.12f

    /**
     * Where the two pages of a book meet: the shadow of the fold, or the empty stripe between the texts.
     * @param light one byte for each dot, dark to light
     */
    fun fold(light: ByteArray, width: Int, height: Int): Float {
        val from = (width * 0.38f).toInt(); val to = (width * 0.62f).toInt()
        if (to - from < 20) return 0.5f
        val top = height / 12; val bottom = height - height / 12
        val mean = FloatArray(width)
        val ink = FloatArray(width)
        for (x in from - 3 until to + 3) {
            var sum = 0; var dark = 0; var count = 0
            for (y in top until bottom step 2) { val v = light[y * width + x].toInt() and 255; sum += v; if (v < 110) dark++; count++ }
            mean[x] = sum.toFloat() / count; ink[x] = dark.toFloat() / count
        }
        fun soft(x: Int) = (-3..3).map { mean[x + it] }.average().toFloat()
        val reach = width / 40
        // A fold is darker than the paper on both sides of it, all the way down.
        var best = -1; var most = 0f
        for (x in from + reach until to - reach) {
            val depth = minOf(soft(x - reach), soft(x + reach)) - soft(x)
            val rows = if (depth > most && depth > 9f) (top until bottom step 6).count { y -> (light[y * width + x].toInt() and 255) + 5 < minOf(light[y * width + x - reach].toInt() and 255, light[y * width + x + reach].toInt() and 255) } * 6f / (bottom - top) else 0f
            if (rows > 0.7f) { most = depth; best = x }
        }
        if (best >= 0) return best.toFloat() / width
        // Else the middle of the widest stripe with nothing on it, if it is near the middle.
        var start = -1; var wide = 0; var middle = -1f
        for (x in from until to) {
            if (ink[x] < 0.004f) { if (start < 0) start = x } else start = -1
            if (start >= 0 && x - start > wide) { wide = x - start; middle = (x + start) / 2f }
        }
        return if (wide > width / 50 && abs(middle / width - 0.5f) < 0.07f) middle / width else 0.5f
    }

    fun fold(drawn: Pdfium.Document, index: Int): Float {
        val size = drawn.size(index)
        val width = 900
        val height = (900 * size.height / size.width).roundToInt().coerceIn(1, 2000)
        return fold(Straightener.light(drawn.image(index, width, height, printing = true)), width, height)
    }

    /**
     * @param second whether the right or lower half comes first, as in books that are read from the right
     * @return how many pages there are now
     */
    fun write(input: Input, target: File, cuts: Map<Int, Halving>, second: Boolean = false, going: Going = Going()): Int = input.changed(target, going) { document ->
        val count = document.numberOfPages
        for (index in count - 1 downTo 0) {
            going.at(0.9f * (count - index) / count)
            val cut = cuts[index] ?: continue
            val page = document.getPage(index)
            val other = PDPage(COSDictionary(page.cosObject))
            // The pages of a tree inherit some things. The new one hangs elsewhere, maybe.
            other.resources = page.resources; other.rotation = page.rotation; other.mediaBox = page.mediaBox
            listOf("StructParents", "Thumb", "B", "AA", "Tabs").forEach { other.cosObject.removeItem(COSName.getPDFName(it)) }
            val geometry = PageGeometry.of(page)
            val one = part(geometry, if (cut.across) Offset(0f, 0f) to Offset(1f, cut.at) else Offset(0f, 0f) to Offset(cut.at, 1f))
            val two = part(geometry, if (cut.across) Offset(0f, cut.at) to Offset(1f, 1f) else Offset(cut.at, 0f) to Offset(1f, 1f))
            val notes = (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.let { all -> (0 until all.size()).map { all.get(it) to all.getObject(it) as? COSDictionary } }.orEmpty()
            document.pages.insertAfter(other, page)
            // The page that comes first stays the one that bookmarks lead to.
            val (first, last) = if (second) two to one else one to two
            for ((half, box) in listOf(page to first, other to last)) {
                half.mediaBox = box; half.cropBox = box
                listOf("TrimBox", "BleedBox", "ArtBox").forEach { half.cosObject.removeItem(COSName.getPDFName(it)) }
                if (notes.isNotEmpty()) half.cosObject.setItem(COSName.ANNOTS, COSArray().apply {
                    notes.filter { (_, note) -> isIn(note, first, half === page) }.forEach { (item, note) -> add(item); note?.setItem(COSName.P, half) }
                })
            }
        }
        document.numberOfPages
    }

    private fun part(geometry: PageGeometry, corners: Pair<Offset, Offset>): PDRectangle {
        val (ax, ay) = geometry.shownToPagePoint(corners.first)
        val (bx, by) = geometry.shownToPagePoint(corners.second)
        return PDRectangle(minOf(ax, bx), minOf(ay, by), abs(ax - bx), abs(ay - by))
    }

    /** A note belongs to the half that its middle is on. */
    private fun isIn(note: COSDictionary?, first: PDRectangle, isFirst: Boolean): Boolean {
        val rect = (note?.getDictionaryObject(COSName.RECT) as? COSArray)?.let { list -> (0 until list.size()).mapNotNull { (list.getObject(it) as? COSNumber)?.floatValue() } }?.takeIf { it.size == 4 } ?: return isFirst
        val x = (rect[0] + rect[2]) / 2; val y = (rect[1] + rect[3]) / 2
        val inFirst = x in first.lowerLeftX..first.upperRightX && y in first.lowerLeftY..first.upperRightY
        return if (isFirst) inFirst else !inFirst
    }
}
