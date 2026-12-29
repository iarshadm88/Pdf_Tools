package folix.doc

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider
import kotlin.math.ceil

/** Typed text and stamps: how large they are, and pictures of letters that the app's own font does not have. */
object Lettering {
    fun font(bold: Boolean): ByteArray = Lettering::class.java.getResourceAsStream(if (bold) "/font/onest_bold.ttf" else "/font/onest_regular.ttf")!!.use { it.readBytes() }

    private val fonts by lazy {
        val own = TypefaceFontProvider().apply { listOf(false, true).forEach { registerTypeface(FontMgr.default.makeFromData(Data.makeFromBytes(font(it))), "Onest") } }
        FontCollection().setAssetFontManager(own).setDefaultFontManager(FontMgr.default)
    }

    private fun paragraph(line: String, size: Float, bold: Boolean, color: Int): Paragraph {
        val style = TextStyle().setFontFamilies(arrayOf("Onest", "Segoe UI")).setFontSize(size).setColor(color).setFontStyle(if (bold) FontStyle.BOLD else FontStyle.NORMAL)
        return ParagraphBuilder(ParagraphStyle().apply { maxLinesCount = 1 }, fonts).pushStyle(style).addText(line.ifEmpty { " " }).popStyle().build().layout(100_000f)
    }

    fun width(line: String, size: Float, bold: Boolean): Float = paragraph(line, size * 10, bold, 0).use { it.maxIntrinsicWidth / 10 }

    /** The frame that typed text needs. */
    fun textBox(text: String, size: Float, at: Spot): Box {
        val lines = text.split("\n")
        return Box(at.x, at.y, at.x + maxOf(lines.maxOf { width(it, size, false) }, size * 0.6f), at.y + lines.size * size * Mark.LINE_HEIGHT)
    }

    fun stampBox(text: String, size: Float, middle: Spot): Box {
        val width = width(text, size, true) + 2 * StampFrame.SIDE * size
        val height = StampFrame.HEIGHT * size
        return Box(middle.x - width / 2, middle.y - height / 2, middle.x + width / 2, middle.y + height / 2)
    }

    /** A line drawn with whatever fonts the computer has. The PNG is [TIMES] times as fine as a point, and [baseline] is from its top. */
    class Drawn(val png: ByteArray, val width: Float, val height: Float, val baseline: Float)

    fun draw(line: String, size: Float, bold: Boolean, color: Int): Drawn = paragraph(line, size * TIMES, bold, color).use { text ->
        val width = ceil(text.maxIntrinsicWidth).toInt().coerceIn(1, 8000)
        val height = ceil(text.height).toInt().coerceIn(1, 8000)
        Bitmap().use { bitmap ->
            bitmap.allocN32Pixels(width, height)
            bitmap.erase(0)
            Canvas(bitmap).use { text.paint(it, 0f, 0f) }
            val png = Image.makeFromBitmap(bitmap).use { it.encodeToData(EncodedImageFormat.PNG)!!.bytes }
            Drawn(png, width / TIMES, height / TIMES, text.alphabeticBaseline / TIMES)
        }
    }

    private const val TIMES = 5f
}
