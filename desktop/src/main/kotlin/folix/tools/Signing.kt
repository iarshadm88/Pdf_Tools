package folix.tools

import folix.edit.PageGeometry
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.util.Matrix
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Where a signature goes. [across] and [down] are shares of the room that is left beside it, so that it is on the paper
 * whatever size a page has. [width] and [height] are in points.
 */
data class SignPlace(val across: Float, val down: Float, val width: Float, val height: Float)

/** Puts a picture of a signature on pages. It is a part of the page then, not a digital signature. */
object Signing {
    private const val LETTERS = 9f

    /** @param below lines of text under it, such as a name and a date */
    fun sign(input: Input, target: File, signature: ByteArray, place: SignPlace, pages: Set<Int>, below: List<String> = emptyList(), going: Going = Going()) = input.changed(target, going) { document ->
        val image = PDImageXObject.createFromByteArray(document, signature, "signature")
        pages.filter { it in 0 until document.numberOfPages }.sorted().forEachIndexed { done, index ->
            going.at(0.9f * done / pages.size)
            val page = document.getPage(index)
            val shown = PageGeometry.of(page)
            page.ownResources()
            PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.transform(shown.shownToPage())
                val scale = minOf(1f, shown.width / place.width, shown.height / place.height)
                val width = place.width * scale
                val height = place.height * scale
                val left = (shown.width - width) * place.across
                val bottom = (shown.height - height) * (1 - place.down)
                cs.drawImage(image, left, bottom, width, height)
                cs.setNonStrokingColor(0, 0, 0)
                below.filter { it.isNotBlank() }.forEachIndexed { row, line -> Letters.of(line.trim(), false).draw(cs, Matrix.getTranslateInstance(left, bottom - LETTERS * (1.3f + 1.3f * row)), LETTERS) }
            }
        }
    }

    /** The ink of a photographed or scanned signature, without its paper and without the empty edges. A PNG. */
    fun withoutPaper(bytes: ByteArray, name: String): ByteArray = Images.read(bytes, name).use { image ->
        val scale = minOf(1f, 1600f / maxOf(image.width, image.height))
        val width = (image.width * scale).roundToInt().coerceAtLeast(1)
        val height = (image.height * scale).roundToInt().coerceAtLeast(1)
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
        val dots = Bitmap().use { bitmap ->
            bitmap.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB))
            bitmap.erase(0)
            Canvas(bitmap).use { it.drawImageRect(image, org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat())) }
            bitmap.readPixels(info, width * 4)!!
        }
        fun value(i: Int) = dots[i].toInt() and 0xFF
        // Some have no paper already.
        val isCut = (0 until width * height).count { value(it * 4 + 3) < 40 } > width * height / 10
        if (!isCut) {
            fun light(i: Int) = (value(i * 4) * 11 + value(i * 4 + 1) * 59 + value(i * 4 + 2) * 30) / 100
            // The paper is not equally bright everywhere: each part is measured by itself.
            val part = maxOf(24, maxOf(width, height) / 12)
            val columns = width / part + 1
            val paper = IntArray(columns * (height / part + 1))
            for (row in 0..height / part) for (column in 0 until columns) {
                val found = IntArray(256)
                var all = 0
                for (y in row * part until minOf((row + 1) * part, height) step 2) for (x in column * part until minOf((column + 1) * part, width) step 2) { found[light(y * width + x)]++; all++ }
                var above = all / 4
                var at = 255
                while (at > 0 && above >= found[at]) { above -= found[at]; at-- }
                paper[row * columns + column] = at.coerceAtLeast(60)
            }
            fun paperAt(x: Int, y: Int): Float {
                val fx = (x.toFloat() / part - 0.5f).coerceIn(0f, columns - 1f)
                val fy = (y.toFloat() / part - 0.5f).coerceIn(0f, (height / part).toFloat())
                val c = fx.toInt().coerceAtMost(maxOf(columns - 2, 0)); val r = fy.toInt().coerceAtMost(maxOf(height / part - 1, 0))
                fun of(row: Int, column: Int) = paper[row.coerceAtMost(height / part) * columns + column.coerceAtMost(columns - 1)].toFloat()
                val top = of(r, c) + (of(r, c + 1) - of(r, c)) * (fx - c)
                val low = of(r + 1, c) + (of(r + 1, c + 1) - of(r + 1, c)) * (fx - c)
                return top + (low - top) * (fy - r)
            }
            for (y in 0 until height) for (x in 0 until width) {
                val i = y * width + x
                val share = light(i) / paperAt(x, y)
                dots[i * 4 + 3] = (((0.86f - share) / 0.34f).coerceIn(0f, 1f) * 255).toInt().toByte()
            }
        }
        var left = width; var right = -1; var top = height; var bottom = -1
        for (y in 0 until height) for (x in 0 until width) if (value((y * width + x) * 4 + 3) > 60) { left = minOf(left, x); right = maxOf(right, x); top = minOf(top, y); bottom = maxOf(bottom, y) }
        if (right < left) throw IOException("No signature was found in $name")
        left = maxOf(0, left - 4); top = maxOf(0, top - 4); right = minOf(width - 1, right + 4); bottom = minOf(height - 1, bottom + 4)
        val wide = right - left + 1
        val high = bottom - top + 1
        val cut = ByteArray(wide * high * 4)
        for (y in 0 until high) dots.copyInto(cut, y * wide * 4, ((y + top) * width + left) * 4, ((y + top) * width + left + wide) * 4)
        Image.makeRaster(ImageInfo(wide, high, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB), cut, wide * 4).use { it.encodeToData(EncodedImageFormat.PNG)!!.bytes }
    }
}
