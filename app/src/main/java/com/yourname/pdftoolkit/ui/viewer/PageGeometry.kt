package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import kotlin.math.hypot

/** A box on the page as it is shown: 0..1 from the left and from the top. */
data class PageBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun intersects(other: PageBox) =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/**
 * One character (or ligature) and where it sits on the shown page.
 *
 * @property turn which way the text runs on the shown page: 0 to the right, 90 downwards, and so on.
 */
data class TextChar(val text: String, val box: PageBox, val turn: Int = 0)

data class PageText(val chars: List<TextChar>)

/** Quarter turns clockwise, for things already placed on the shown page. */
object QuarterTurn {
    fun normalize(degrees: Int): Int = ((degrees % 360) + 360) % 360

    fun point(p: Offset, degrees: Int): Offset = when (normalize(degrees)) {
        90 -> Offset(1f - p.y, p.x)
        180 -> Offset(1f - p.x, 1f - p.y)
        270 -> Offset(p.y, 1f - p.x)
        else -> p
    }

    fun box(b: PageBox, degrees: Int): PageBox {
        val a = point(Offset(b.left, b.top), degrees)
        val c = point(Offset(b.right, b.bottom), degrees)
        return PageBox(minOf(a.x, c.x), minOf(a.y, c.y), maxOf(a.x, c.x), maxOf(a.y, c.y))
    }
}

/**
 * Translates between a page as it is shown (cropped and rotated) and the page's own
 * coordinates, which start at the bottom left and ignore rotation.
 */
class PageGeometry(
    private val llx: Float,
    private val lly: Float,
    private val boxWidth: Float,
    private val boxHeight: Float,
    rotation: Int
) {
    private val rotation = QuarterTurn.normalize(rotation)
    private val sideways = this.rotation == 90 || this.rotation == 270

    /** Size of the shown page in PDF points. */
    val width: Float = if (sideways) boxHeight else boxWidth
    val height: Float = if (sideways) boxWidth else boxHeight

    /** Lets drawing code work on the shown page, with y pointing up, whatever the rotation. */
    fun shownToPage(): Matrix = when (rotation) {
        90 -> Matrix(0f, 1f, -1f, 0f, llx + boxWidth, lly)
        180 -> Matrix(-1f, 0f, 0f, -1f, llx + boxWidth, lly + boxHeight)
        270 -> Matrix(0f, -1f, 1f, 0f, llx, lly + boxHeight)
        else -> Matrix(1f, 0f, 0f, 1f, llx, lly)
    }

    /** A point in page coordinates, as 0..1 on the shown page. */
    fun pageToShown(px: Float, py: Float): Offset {
        val u = px - llx
        val v = py - lly
        val (x, y) = when (rotation) {
            90 -> v to boxWidth - u
            180 -> boxWidth - u to boxHeight - v
            270 -> boxHeight - v to u
            else -> u to v
        }
        return Offset(x / width, 1f - y / height)
    }

    /** A point on the shown page (0..1) in page coordinates. */
    fun shownToPagePoint(p: Offset): Pair<Float, Float> {
        val x = p.x * width
        val y = (1f - p.y) * height
        return when (rotation) {
            90 -> llx + boxWidth - y to lly + x
            180 -> llx + boxWidth - x to lly + boxHeight - y
            270 -> llx + y to lly + boxHeight - x
            else -> llx + x to lly + y
        }
    }

    fun boxFromPage(x1: Float, y1: Float, x2: Float, y2: Float): PageBox =
        bounds(listOf(pageToShown(x1, y1), pageToShown(x2, y2)))

    /** Where a character sits. PDFBox reports it relative to the crop box, without rotation. */
    fun charBox(position: TextPosition): PageBox {
        val sx = position.textMatrix.translateX
        val sy = position.textMatrix.translateY
        val dx = position.endX - sx
        val dy = position.endY - sy
        val length = hypot(dx, dy)
        val ux = if (length > 0f) dx / length else 1f
        val uy = if (length > 0f) dy / length else 0f
        val up = position.heightDir
        val down = up * 0.25f
        fun at(x: Float, y: Float, lift: Float) =
            pageToShown(llx + x - uy * lift, lly + y + ux * lift)
        return bounds(
            listOf(
                at(sx, sy, up), at(sx + dx, sy + dy, up),
                at(sx, sy, -down), at(sx + dx, sy + dy, -down)
            )
        )
    }

    /** Which way a character reads on the shown page, in quarter turns clockwise. */
    fun charTurn(position: TextPosition): Int {
        val sx = position.textMatrix.translateX
        val sy = position.textMatrix.translateY
        val from = pageToShown(sx, sy)
        val to = pageToShown(position.endX, position.endY)
        val dx = (to.x - from.x) * width
        val dy = (to.y - from.y) * height
        if (dx == 0f && dy == 0f) return 0
        val degrees = Math.toDegrees(kotlin.math.atan2(dy, dx).toDouble())
        return QuarterTurn.normalize(Math.round(degrees / 90.0).toInt() * 90)
    }

    private fun bounds(points: List<Offset>) = PageBox(
        points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y }
    )

    companion object {
        fun of(page: PDPage): PageGeometry {
            val box = page.cropBox ?: page.mediaBox
            return PageGeometry(box.lowerLeftX, box.lowerLeftY, box.width, box.height, page.rotation)
        }
    }
}
