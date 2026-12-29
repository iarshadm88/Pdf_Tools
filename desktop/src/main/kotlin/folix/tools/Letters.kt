package folix.tools

import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.util.Matrix
import java.awt.Font
import java.awt.Shape
import java.awt.font.FontRenderContext
import java.awt.geom.PathIterator

/** A line of text to put on pages, in any script. [width] is for a letter size of one. */
internal sealed class Letters(val width: Float) {
    /** Draws it with its start on the line at the origin of [matrix]. */
    abstract fun draw(cs: PDPageContentStream, matrix: Matrix, size: Float)

    private class Plain(private val text: String, private val font: PDFont) : Letters(font.getStringWidth(text) / 1000f) {
        override fun draw(cs: PDPageContentStream, matrix: Matrix, size: Float) {
            cs.beginText()
            cs.setFont(font, size)
            cs.setTextMatrix(matrix)
            cs.showText(text)
            cs.endText()
        }
    }

    /** The outlines of the letters, [DRAWN] large, with y pointing down. */
    private class Outlines(width: Float, private val shape: Shape) : Letters(width) {
        override fun draw(cs: PDPageContentStream, matrix: Matrix, size: Float) {
            cs.saveGraphicsState()
            cs.transform(matrix)
            val by = size / DRAWN
            val path = shape.getPathIterator(null)
            val at = FloatArray(6)
            var x = 0f
            var y = 0f
            while (!path.isDone) {
                val kind = path.currentSegment(at)
                for (i in at.indices) at[i] *= if (i % 2 == 0) by else -by
                when (kind) {
                    PathIterator.SEG_MOVETO -> cs.moveTo(at[0], at[1])
                    PathIterator.SEG_LINETO -> cs.lineTo(at[0], at[1])
                    PathIterator.SEG_CUBICTO -> cs.curveTo(at[0], at[1], at[2], at[3], at[4], at[5])
                    PathIterator.SEG_QUADTO -> cs.curveTo(x + (at[0] - x) * 2 / 3, y + (at[1] - y) * 2 / 3, at[2] + (at[0] - at[2]) * 2 / 3, at[3] + (at[1] - at[3]) * 2 / 3, at[2], at[3])
                    PathIterator.SEG_CLOSE -> cs.closePath()
                }
                when (kind) {
                    PathIterator.SEG_MOVETO, PathIterator.SEG_LINETO -> { x = at[0]; y = at[1] }
                    PathIterator.SEG_QUADTO -> { x = at[2]; y = at[3] }
                    PathIterator.SEG_CUBICTO -> { x = at[4]; y = at[5] }
                }
                path.next()
            }
            cs.fill()
            cs.restoreGraphicsState()
        }
    }

    companion object {
        private const val DRAWN = 200f

        /** As text if the font every PDF app has can write it. Otherwise as outlines of the computer's own letters, joined the way their script wants it. */
        fun of(text: String, bold: Boolean = true, own: FontInPdf? = null): Letters {
            val joins = text.any { folix.edit.LineEditor.needsShaping(it) }
            if (own == null || !joins) try {
                return Plain(text, own?.font ?: if (bold) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA)
            } catch (e: IllegalArgumentException) {
                // Not in this font.
            }
            val font = (own?.let { runCatching { it.drawn }.getOrNull() }?.takeIf { it.canDisplayUpTo(text) < 0 } ?: Font(Font.DIALOG, if (bold) Font.BOLD else Font.PLAIN, 1)).deriveFont(DRAWN)
            val letters = text.toCharArray()
            val way = if (java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).isRightToLeft) Font.LAYOUT_RIGHT_TO_LEFT else Font.LAYOUT_LEFT_TO_RIGHT
            val drawn = font.layoutGlyphVector(FontRenderContext(null, true, true), letters, 0, letters.size, way)
            return Outlines(drawn.logicalBounds.width.toFloat() / DRAWN, drawn.outline)
        }
    }
}
