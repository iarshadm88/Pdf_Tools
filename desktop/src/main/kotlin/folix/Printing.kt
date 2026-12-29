package folix

import java.awt.Graphics2D
import java.awt.print.PageFormat
import java.awt.print.Pageable
import java.awt.print.Paper
import java.awt.print.Printable
import java.awt.print.PrinterJob
import javax.print.attribute.HashPrintRequestAttributeSet
import javax.print.attribute.PrintRequestAttributeSet
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

object Printing {
    /** Shows the print window. False if it was closed. */
    fun ask(document: Pdfium.Document, name: String): Boolean {
        val job = PrinterJob.getPrinterJob()
        job.jobName = name
        job.setPageable(pages(document))
        val wishes = HashPrintRequestAttributeSet()
        if (!job.printDialog(wishes)) return false
        job.print(wishes)
        return true
    }

    fun print(document: Pdfium.Document, job: PrinterJob, wishes: PrintRequestAttributeSet = HashPrintRequestAttributeSet()) {
        job.setPageable(pages(document))
        job.print(wishes)
    }

    private fun pages(document: Pdfium.Document) = object : Pageable {
        override fun getNumberOfPages() = document.pageCount
        override fun getPageFormat(index: Int): PageFormat {
            val size = document.size(index)
            val wide = size.width > size.height
            return PageFormat().apply {
                paper = Paper().apply {
                    setSize(A4_WIDTH, A4_HEIGHT)
                    setImageableArea(EDGE, EDGE, A4_WIDTH - 2 * EDGE, A4_HEIGHT - 2 * EDGE)
                }
                orientation = if (wide) PageFormat.LANDSCAPE else PageFormat.PORTRAIT
            }
        }
        override fun getPrintable(index: Int) = Printable { graphics, format, page -> draw(document, page, graphics as Graphics2D, format) }
    }

    /** Fits the page to the paper, in as many dots as the printer has, up to 600 an inch. */
    private fun draw(document: Pdfium.Document, index: Int, graphics: Graphics2D, format: PageFormat): Int {
        if (index >= document.pageCount) return Printable.NO_SUCH_PAGE
        val size = document.size(index)
        val scale = min(format.imageableWidth / size.width, format.imageableHeight / size.height)
        val dots = min(graphics.transform.let { maxOf(kotlin.math.hypot(it.scaleX, it.shearY), 1.0) }, 600 / 72.0).coerceAtLeast(300 / 72.0)
        val width = (size.width * scale * dots).roundToInt()
        val height = (size.height * scale * dots).roundToInt()
        graphics.translate(format.imageableX + (format.imageableWidth - size.width * scale) / 2, format.imageableY + (format.imageableHeight - size.height * scale) / 2)
        graphics.scale(1 / dots, 1 / dots)
        // In strips, so that a fine printer does not need hundreds of megabytes for a page.
        repeat(ceil(height / STRIP.toDouble()).toInt()) { strip ->
            val top = strip * STRIP
            graphics.drawImage(document.image(index, width, height, top, min(STRIP, height - top), printing = true), 0, top, null)
        }
        return Printable.PAGE_EXISTS
    }

    private const val STRIP = 1000
    private const val A4_WIDTH = 595.28
    private const val A4_HEIGHT = 841.89
    private const val EDGE = 12.0
}
