package folix

import java.awt.Color
import java.awt.Graphics2D
import java.awt.print.PageFormat
import java.awt.print.Pageable
import java.awt.print.Paper
import java.awt.print.Printable
import java.awt.print.PrinterJob
import java.awt.color.ColorSpace
import java.awt.image.ColorConvertOp
import javax.print.DocFlavor
import javax.print.PrintService
import javax.print.PrintServiceLookup
import javax.print.attribute.HashPrintRequestAttributeSet
import javax.print.attribute.PrintRequestAttributeSet
import javax.print.attribute.standard.Chromaticity
import javax.print.attribute.standard.Copies
import javax.print.attribute.standard.Media
import javax.print.attribute.standard.MediaPrintableArea
import javax.print.attribute.standard.MediaSize
import javax.print.attribute.standard.MediaSizeName
import javax.print.attribute.standard.OrientationRequested
import javax.print.attribute.standard.SheetCollate
import javax.print.attribute.standard.Sides
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

enum class Fit(val title: String) { FIT("Fit the paper"), ACTUAL("Actual size"), OWN("Own size") }
enum class Both(val title: String) { ONE("One side"), LONG("Both, turn on the long edge"), SHORT("Both, turn on the short edge") }
enum class Way(val title: String) { AUTO("Each page as it is"), PORTRAIT("Upright"), LANDSCAPE("Sideways") }

/** Lengths in points. The [edge] is what the printer cannot reach: left, top, right, bottom of upright paper. */
data class Sheet(val name: String, val width: Double, val height: Double, val media: MediaSizeName?, val edge: List<Double> = listOf(12.0, 12.0, 12.0, 12.0))

data class PrintPlan(
    val pages: List<Int>, val copies: Int = 1, val collate: Boolean = true, val both: Both = Both.ONE, val fit: Fit = Fit.FIT, val percent: Int = 100,
    val way: Way = Way.AUTO, val grey: Boolean = false, val sheet: Sheet = Printing.A4
) {
    fun isSideways(page: PageSize) = when (way) { Way.AUTO -> page.width > page.height; Way.PORTRAIT -> false; Way.LANDSCAPE -> true }

    /** The paper as it is held, and on it left, top, width and height of the page. */
    fun place(page: PageSize): Pair<PageSize, List<Double>> {
        val sideways = isSideways(page)
        val wide = if (sideways) sheet.height else sheet.width
        val high = if (sideways) sheet.width else sheet.height
        val (left, top, right, bottom) = sheet.edge.let { (l, t, r, b) -> if (sideways) listOf(b, l, t, r) else listOf(l, t, r, b) }
        val scale = when (fit) {
            Fit.FIT -> min((wide - left - right) / page.width, (high - top - bottom) / page.height)
            Fit.ACTUAL -> 1.0
            Fit.OWN -> percent / 100.0
        }
        val width = page.width * scale
        val height = page.height * scale
        val x = if (fit == Fit.FIT) left + (wide - left - right - width) / 2 else (wide - width) / 2
        val y = if (fit == Fit.FIT) top + (high - top - bottom - height) / 2 else (high - height) / 2
        return PageSize(wide.toFloat(), high.toFloat()) to listOf(x, y, width, height)
    }
}

object Printing {
    val A4 = Sheet("A4", 595.28, 841.89, MediaSizeName.ISO_A4)

    fun printers(): List<PrintService> = PrintServiceLookup.lookupPrintServices(DocFlavor.SERVICE_FORMATTED.PRINTABLE, null).toList()
    fun usual(): PrintService? = PrintServiceLookup.lookupDefaultPrintService()

    /** The papers a printer knows, its usual one first. */
    fun sheets(printer: PrintService?): List<Sheet> {
        if (printer == null) return listOf(A4)
        val names = (printer.getSupportedAttributeValues(Media::class.java, null, null) as? Array<*>).orEmpty().filterIsInstance<MediaSizeName>()
        val usual = printer.getDefaultAttributeValue(Media::class.java) as? MediaSizeName
        return (listOfNotNull(usual) + listOf(MediaSizeName.ISO_A4, MediaSizeName.NA_LETTER, MediaSizeName.NA_LEGAL, MediaSizeName.ISO_A3, MediaSizeName.ISO_A5).filter { it in names } + names).distinct().mapNotNull { name ->
            val size = MediaSize.getMediaSizeForName(name) ?: return@mapNotNull null
            val width = size.getX(MediaSize.INCH) * 72.0
            val height = size.getY(MediaSize.INCH) * 72.0
            val area = (printer.getSupportedAttributeValues(MediaPrintableArea::class.java, null, HashPrintRequestAttributeSet(name)) as? Array<*>)?.firstOrNull() as? MediaPrintableArea
            val edge = area?.let { a ->
                val (x, y, w, h) = a.getPrintableArea(MediaPrintableArea.INCH).map { it * 72.0 }
                listOf(x, y, width - x - w, height - y - h).map { it.coerceIn(0.0, 72.0) }
            } ?: A4.edge
            Sheet(titleOf(name), width, height, name, edge)
        }.ifEmpty { listOf(A4) }
    }

    private fun titleOf(name: MediaSizeName) = when (name) {
        MediaSizeName.ISO_A4 -> "A4"; MediaSizeName.ISO_A3 -> "A3"; MediaSizeName.ISO_A5 -> "A5"; MediaSizeName.NA_LETTER -> "Letter"; MediaSizeName.NA_LEGAL -> "Legal"
        else -> name.toString().removePrefix("iso-").removePrefix("na-").removePrefix("jis-").replace('-', ' ').replaceFirstChar(Char::uppercase)
    }

    fun canBoth(printer: PrintService?) = printer?.isAttributeCategorySupported(Sides::class.java) == true && (printer.getSupportedAttributeValues(Sides::class.java, null, null) as? Array<*>).orEmpty().size > 1

    /** Everything as pages of the printer. [wishes] may already say where the result goes. */
    fun print(document: Pdfium.Document, printer: PrintService?, plan: PrintPlan, name: String, wishes: PrintRequestAttributeSet = HashPrintRequestAttributeSet()) {
        val job = PrinterJob.getPrinterJob()
        if (printer != null) job.printService = printer
        job.jobName = name
        job.setPageable(pages(document, plan))
        if (plan.copies > 1) { wishes.add(Copies(plan.copies)); wishes.add(if (plan.collate) SheetCollate.COLLATED else SheetCollate.UNCOLLATED) }
        if (plan.both != Both.ONE) wishes.add(if (plan.both == Both.LONG) Sides.TWO_SIDED_LONG_EDGE else Sides.TWO_SIDED_SHORT_EDGE)
        if (plan.grey) wishes.add(Chromaticity.MONOCHROME)
        plan.sheet.media?.let(wishes::add)
        if (plan.pages.size == 1 && plan.isSideways(document.size(plan.pages[0]))) wishes.add(OrientationRequested.LANDSCAPE)
        job.print(wishes)
    }

    private fun pages(document: Pdfium.Document, plan: PrintPlan) = object : Pageable, Printable {
        override fun getNumberOfPages() = plan.pages.size
        override fun getPageFormat(index: Int) = PageFormat().apply {
            // All of the paper. What the printer cannot reach was thought of already.
            paper = Paper().apply { setSize(plan.sheet.width, plan.sheet.height); setImageableArea(0.0, 0.0, plan.sheet.width, plan.sheet.height) }
            orientation = if (plan.isSideways(document.size(plan.pages[index]))) PageFormat.LANDSCAPE else PageFormat.PORTRAIT
        }
        override fun getPrintable(index: Int) = this
        override fun print(graphics: java.awt.Graphics, format: PageFormat, index: Int): Int {
            val page = plan.pages.getOrNull(index) ?: return Printable.NO_SUCH_PAGE
            draw(document, page, graphics as Graphics2D, plan)
            return Printable.PAGE_EXISTS
        }
    }

    /** In as many dots as the printer has, up to 600 an inch. */
    private fun draw(document: Pdfium.Document, page: Int, graphics: Graphics2D, plan: PrintPlan) {
        val (x, y, wide, high) = plan.place(document.size(page)).second
        val dots = min(graphics.transform.let { maxOf(hypot(it.scaleX, it.shearY), 1.0) }, 600 / 72.0).coerceAtLeast(300 / 72.0)
        val width = (wide * dots).roundToInt()
        val height = (high * dots).roundToInt()
        graphics.translate(x, y)
        graphics.scale(1 / dots, 1 / dots)
        // In strips, so that a fine printer does not need hundreds of megabytes for a page.
        repeat(ceil(height / STRIP.toDouble()).toInt()) { strip ->
            val top = strip * STRIP
            val image = document.image(page, width, height, top, min(STRIP, height - top), printing = true)
            if (isEmpty(image)) return@repeat
            graphics.drawImage(if (plan.grey) ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_GRAY), null).filter(image, null) else image, 0, top, null)
        }
    }

    private fun isEmpty(image: java.awt.image.BufferedImage) = (image.raster.dataBuffer as java.awt.image.DataBufferInt).data.all { it and 0xFFFFFF == Color.WHITE.rgb and 0xFFFFFF }

    private const val STRIP = 1000
}
