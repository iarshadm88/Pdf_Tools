package com.yourname.pdftoolkit.ui.viewer

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.util.Matrix
import java.io.IOException
import kotlin.math.ceil

/** A line of large text to draw on pages, in any script. [width] is for a letter size of one. */
internal sealed class Lettering(val width: Float) {
    /** Draws it with its start on the line at the origin of [matrix]. */
    abstract fun draw(cs: PDPageContentStream, matrix: Matrix, size: Float)

    private class Plain(private val text: String, private val font: PDFont) : Lettering(font.getStringWidth(text) / 1000f) {
        override fun draw(cs: PDPageContentStream, matrix: Matrix, size: Float) {
            cs.beginText()
            cs.setFont(font, size)
            cs.setTextMatrix(matrix)
            cs.showText(text)
            cs.endText()
        }
    }

    /** The outlines of the letters, for a letter size of one, with y pointing up. */
    private class Outlines(width: Float, private val lines: List<FloatArray>) : Lettering(width) {
        override fun draw(cs: PDPageContentStream, matrix: Matrix, size: Float) {
            cs.saveGraphicsState()
            cs.transform(matrix)
            for (line in lines) {
                cs.moveTo(line[0] * size, line[1] * size)
                for (i in 2 until line.size step 2) cs.lineTo(line[i] * size, line[i + 1] * size)
                cs.closePath()
            }
            cs.fill()
            cs.restoreGraphicsState()
        }
    }

    companion object {
        private const val DRAWN = 200f

        /** As text if the font every PDF viewer has can write it. Otherwise the phone's own letters are traced, joined the way their script wants it. */
        fun of(text: String, bold: Boolean = true, own: FontInPdf? = null): Lettering {
            if (own == null || text.none { LineEditor.needsShaping(it) }) try {
                return Plain(text, own?.font ?: if (bold) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA)
            } catch (e: IllegalArgumentException) {
                // Not in this font.
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = own?.typeface ?: if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                textSize = DRAWN
            }
            val path = Path()
            paint.getTextPath(text, 0, text.length, 0f, 0f, path)
            val lines = mutableListOf<FloatArray>()
            val measure = PathMeasure(path, true)
            val at = FloatArray(2)
            do {
                val length = measure.length
                if (length <= 0f) continue
                val steps = ceil(length / 2f).toInt().coerceAtLeast(3)
                val points = FloatArray(steps * 2)
                for (i in 0 until steps) {
                    measure.getPosTan(length * i / steps, at, null)
                    points[i * 2] = at[0] / DRAWN
                    points[i * 2 + 1] = -at[1] / DRAWN
                }
                lines += thinned(points)
            } while (measure.nextContour())
            if (lines.isEmpty()) throw IOException("These letters cannot be drawn")
            return Outlines(paint.measureText(text) / DRAWN, lines)
        }

        /** Without the points in the middle of straight lines. */
        private fun thinned(points: FloatArray): FloatArray {
            val kept = ArrayList<Float>(points.size)
            val count = points.size / 2
            for (i in 0 until count) {
                val x = points[i * 2]
                val y = points[i * 2 + 1]
                if (i > 0 && i < count - 1) {
                    val dx = points[i * 2 + 2] - kept[kept.size - 2]
                    val dy = points[i * 2 + 3] - kept[kept.size - 1]
                    val off = kotlin.math.abs(dx * (y - kept[kept.size - 1]) - dy * (x - kept[kept.size - 2]))
                    if (off < 0.0004f * kotlin.math.hypot(dx, dy)) continue
                }
                kept += x
                kept += y
            }
            return kept.toFloatArray()
        }
    }
}
