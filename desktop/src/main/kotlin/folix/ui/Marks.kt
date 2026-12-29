package folix.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import folix.doc.Box
import folix.doc.Mark
import folix.doc.MarkKind
import folix.doc.MarkWriter
import folix.doc.PageRef
import folix.doc.Pictures
import folix.doc.Spot
import folix.doc.StampFrame
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Draws in the points of the page as its file has it, whatever turn was made here. [scale] is dots to a point. */
fun DrawScope.onFlatPage(page: PageRef, scale: Float, draw: DrawScope.() -> Unit) = withTransform({
    when (page.turn) {
        1 -> translate(page.flat.height * scale, 0f)
        2 -> translate(page.flat.width * scale, page.flat.height * scale)
        3 -> translate(0f, page.flat.width * scale)
    }
    if (page.turn != 0) rotate(90f * page.turn, Offset.Zero)
}, draw)

private val images = WeakHashMap<Pictures.Picture, ImageBitmap>()

/** The same as [MarkWriter] puts into the file. */
fun DrawScope.drawMark(mark: Mark, scale: Float, measurer: TextMeasurer) {
    val color = Color(mark.color)
    fun at(spot: Spot) = Offset(spot.x * scale, spot.y * scale)
    when {
        mark.kind == MarkKind.HIGHLIGHT -> mark.boxes.forEach { drawRect(color, Offset(it.left * scale, it.top * scale), Size(it.width * scale, it.height * scale), blendMode = BlendMode.Multiply) }
        mark.kind == MarkKind.NOTE -> mark.box?.let { box ->
            val s = box.width * scale
            withTransform({ translate(box.left * scale, box.top * scale) }) {
                val shape = Path().apply { moveTo(0f, 0f); lineTo(s, 0f); lineTo(s, s * 0.66f); lineTo(s * 0.66f, s); lineTo(0f, s); close() }
                drawPath(shape, color)
                drawPath(shape, Color(0xFF0A0B0C), style = Stroke(s * 0.07f, join = StrokeJoin.Miter))
                listOf(0.3f, 0.5f).forEach { drawLine(Color(0xFF0A0B0C), Offset(s * 0.2f, s * it), Offset(s * 0.8f, s * it), s * 0.07f) }
            }
        }
        mark.kind.isItem -> {
            val box = mark.box ?: return
            rotate(mark.turn, at(box.middle)) {
                when (mark.kind) {
                    MarkKind.PICTURE -> Pictures[mark.picture]?.let { picture ->
                        val image = synchronized(images) { images.getOrPut(picture) { picture.image.toComposeImageBitmap() } }
                        drawImage(image, dstOffset = IntOffset((box.left * scale).roundToInt(), (box.top * scale).roundToInt()), dstSize = IntSize((box.width * scale).roundToInt().coerceAtLeast(1), (box.height * scale).roundToInt().coerceAtLeast(1)), filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                    }
                    MarkKind.STAMP -> {
                        val line = StampFrame.LINE * mark.size * scale
                        drawRect(color, Offset(box.left * scale + line / 2, box.top * scale + line / 2), Size(box.width * scale - line, box.height * scale - line), style = Stroke(line, join = StrokeJoin.Round))
                        drawLetters(measurer, mark.text, Offset((box.left + StampFrame.SIDE * mark.size) * scale, (box.top + StampFrame.BASELINE * mark.size) * scale), mark.size * scale, FontWeight.Bold, color)
                    }
                    else -> mark.text.split("\n").forEachIndexed { row, line ->
                        drawLetters(measurer, line, Offset(box.left * scale, (box.top + mark.size * (0.98f + row * Mark.LINE_HEIGHT)) * scale), mark.size * scale, FontWeight.Normal, color)
                    }
                }
            }
        }
        else -> {
            val highlighter = mark.kind == MarkKind.HIGHLIGHTER
            val width = if (mark.kind.isOnText) (mark.letterHeight * 0.07f).coerceAtLeast(0.6f) else mark.width
            mark.paths().forEach { points ->
                val path = Path().apply {
                    points.first().let { moveTo(it.x * scale, it.y * scale) }
                    if (points.size == 1) points.first().let { lineTo(it.x * scale + 0.01f, it.y * scale) }
                    points.drop(1).forEach { lineTo(it.x * scale, it.y * scale) }
                }
                drawPath(
                    path, color, if (highlighter) MarkWriter.HIGHLIGHTER_INK else 1f, Stroke(width * scale, cap = if (mark.kind.isOnText) StrokeCap.Butt else StrokeCap.Round, join = StrokeJoin.Round),
                    blendMode = if (highlighter) BlendMode.Multiply else BlendMode.SrcOver
                )
            }
        }
    }
}

/** [size] in dots. */
private fun DrawScope.drawLetters(measurer: TextMeasurer, text: String, baseline: Offset, size: Float, weight: FontWeight, color: Color) {
    if (text.isBlank() || size < 1f) return
    val layout = measurer.measure(text, TextStyle(color, size.sp, weight, fontFamily = Onest), softWrap = false, density = Density(1f))
    drawText(layout, topLeft = Offset(baseline.x, baseline.y - layout.firstBaseline))
}

/** The frame of a picked mark, with something to size and turn it by. */
object Grips {
    /** Corners from the top left clockwise, and then the one to turn. In points of the flat page. */
    fun of(mark: Mark, scale: Float): List<Spot> {
        val corners = if (mark.kind.isItem || mark.kind.isShape || mark.kind.isDrawn) mark.corners() else return emptyList()
        if (!mark.kind.isItem) return corners
        val box = mark.extent
        return corners + Spot(box.middle.x, box.top - 26f / scale).turned(mark.turn, box.middle)
    }

    fun DrawScope.draw(mark: Mark, scale: Float, density: Float, line: Color) {
        val corners = mark.corners().map { Offset(it.x * scale, it.y * scale) }
        val path = Path().apply { moveTo(corners[0].x, corners[0].y); corners.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        drawPath(path, line, style = Stroke(1.5f * density))
        val grips = of(mark, scale / density)
        grips.forEachIndexed { i, grip ->
            val at = Offset(grip.x * scale, grip.y * scale)
            if (i == 4) drawLine(line, (corners[0] + corners[1]) / 2f, at, 1.5f * density)
            drawCircle(Color.White, 5.5f * density, at)
            drawCircle(line, 5.5f * density, at, style = Stroke(2f * density))
        }
    }

    /** [mark] with the corner [grip] pulled to [at]. Items keep their proportions; text gets larger letters. */
    fun pull(mark: Mark, grip: Int, at: Spot, free: Boolean): Mark {
        val box = mark.extent
        val fixed = listOf(Spot(box.right, box.bottom), Spot(box.left, box.bottom), Spot(box.left, box.top), Spot(box.right, box.top))[grip].turned(mark.turn, box.middle)
        val inside = at.turned(-mark.turn, fixed)
        var width = kotlin.math.abs(inside.x - fixed.x).coerceAtLeast(6f)
        var height = kotlin.math.abs(inside.y - fixed.y).coerceAtLeast(6f)
        if (mark.kind.isItem || !free) {
            if (box.width > 0.5f && box.height > 0.5f && (mark.kind.isItem || !free)) {
                val times = maxOf(width / box.width, height / box.height)
                width = box.width * times
                height = box.height * times
            }
        }
        val right = grip == 1 || grip == 2
        val below = grip == 2 || grip == 3
        val left = if (right) fixed.x else fixed.x - width
        val top = if (below) fixed.y else fixed.y - height
        // The frame turns around its own middle, so the middle has to move for the fixed corner to stay.
        val middle = Spot(left + width / 2, top + height / 2).turned(mark.turn, fixed)
        val to = Box(middle.x - width / 2, middle.y - height / 2, middle.x + width / 2, middle.y + height / 2)
        if (mark.kind == MarkKind.TEXT) return mark.copy(box = to, size = mark.size * height / box.height)
        return mark.fitted(to)
    }
}
