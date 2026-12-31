package folix.tools.studio

import folix.SafeSave
import folix.doc.Writer
import folix.edit.PageGeometry
import folix.tools.Going
import folix.tools.Input
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.multipdf.LayerUtility
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.util.Matrix
import java.io.File

/** Puts pages onto sheets. They stay what they were, letters and lines, and are not photographed. */
object StudioWriter {
    /** The size all sheets are worked out for: that of the first page. */
    fun plan(input: Input, config: ImpositionConfig): List<SheetLayout> = input.opened { document -> PageGeometry.of(document.getPage(0)).let { ImpositionEngine.calculateLayout(document.numberOfPages, it.width, it.height, config) } }

    fun count(input: Input, config: ImpositionConfig): Int = if (config.mode != ImpositionToolMode.POSTER) plan(input, config).size else input.opened { posters(it, config).size }

    /** A sheet of a poster: which part of which page it shows. */
    private class Tile(val page: Int, val row: Int, val column: Int, val rows: Int, val columns: Int, val scale: Float, /** Where the page begins, seen from the part of the paper that is printed. */ val x: Float, val y: Float)

    /** How many sheets a page takes, across and down. */
    fun posterSize(width: Float, height: Float, config: ImpositionConfig): Pair<Int, Int> { val (wide, high) = printed(config); val o = overlap(config); val columns = config.posterColumns.coerceAtLeast(1); val scale = (columns * wide - (columns - 1) * o) / width; return columns to maxOf(1, kotlin.math.ceil((height * scale - o) / (high - o) - 0.01f).toInt()) }

    private fun overlap(config: ImpositionConfig) = PaperSize.mmToPoints(config.posterOverlapMm)
    private fun printed(config: ImpositionConfig) = config.targetPaperSize.width(config.isLandscape) - PaperSize.mmToPoints(config.marginLeftMm + config.marginRightMm) to config.targetPaperSize.height(config.isLandscape) - PaperSize.mmToPoints(config.marginTopMm + config.marginBottomMm)

    private fun posters(source: PDDocument, config: ImpositionConfig): List<Tile> {
        val (wide, high) = printed(config)
        val o = overlap(config)
        return (config.posterPage?.let { listOf(it.coerceIn(0, source.numberOfPages - 1)) } ?: (0 until source.numberOfPages).toList()).flatMap { index ->
            val page = PageGeometry.of(source.getPage(index))
            val (columns, rows) = posterSize(page.width, page.height, config)
            val scale = (columns * wide - (columns - 1) * o) / page.width
            (0 until rows).flatMap { row -> (0 until columns).map { column -> Tile(index, row, column, rows, columns, scale, -column * (wide - o), -row * (high - o)) } }
        }
    }

    private fun poster(input: Input, target: File, config: ImpositionConfig, only: Int?, going: Going): Int {
        var count = 0
        SafeSave.save(target, input.password) { temp ->
            input.opened { source ->
                input.allowed(source)
                val all = posters(source, config)
                count = all.size
                PDDocument(MemoryUsageSetting.setupMixed(200_000_000)).use { made ->
                    val layers = LayerUtility(made)
                    val forms = HashMap<Int, PDFormXObject>()
                    val paper = PDRectangle(config.targetPaperSize.width(config.isLandscape), config.targetPaperSize.height(config.isLandscape))
                    val (wide, high) = printed(config)
                    val left = PaperSize.mmToPoints(config.marginLeftMm); val top = paper.height - PaperSize.mmToPoints(config.marginTopMm)
                    val o = overlap(config)
                    val wanted = if (only != null) listOfNotNull(all.getOrNull(only)) else all
                    wanted.forEachIndexed { i, tile ->
                        going.at(0.9f * i / wanted.size)
                        val page = PDPage(paper).also(made::addPage)
                        val shape = PageGeometry.of(source.getPage(tile.page))
                        PDPageContentStream(made, page).use { cs ->
                            cs.saveGraphicsState()
                            cs.addRect(left, top - high, wide, high); cs.clip()
                            // The page hangs from its upper left corner, and most of it is beyond this sheet.
                            cs.transform(Matrix.getTranslateInstance(left + tile.x, top - tile.y - shape.height * tile.scale))
                            cs.transform(Matrix.getScaleInstance(tile.scale, tile.scale))
                            cs.addRect(0f, 0f, shape.width, shape.height); cs.clip()
                            cs.transform(Matrix(shape.shownToPage().createAffineTransform().createInverse()))
                            cs.drawForm(forms.getOrPut(tile.page) { bare(made, layers, source, tile.page) })
                            cs.restoreGraphicsState()
                            if (config.showCropMarks) glue(cs, tile, left, top, wide, high, o)
                        }
                    }
                    Writer.lock(made, input.password, source.currentAccessPermission)
                    made.save(temp)
                }
            }
        }
        going.at(1f)
        return count
    }

    /** Where to cut, how far the next sheet goes over this one, and which sheet it is. */
    private fun glue(cs: PDPageContentStream, tile: Tile, left: Float, top: Float, wide: Float, high: Float, o: Float) {
        val right = left + wide; val bottom = top - high
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) { cs.moveTo(x1, y1); cs.lineTo(x2, y2); cs.stroke() }
        cs.setStrokingColor(0f); cs.setLineWidth(0.5f)
        val long = minOf(14f, left - 3, bottom - 3).coerceAtLeast(0f)
        if (long > 3) {
            for (x in listOf(left, right)) { line(x, top + 2, x, top + long); line(x, bottom - 2, x, bottom - long) }
            for (y in listOf(top, bottom)) { line(left - 2, y, left - long, y); line(right + 2, y, right + long, y) }
            // The next sheet begins here.
            cs.setLineDashPattern(floatArrayOf(2f, 2f), 0f)
            if (tile.column < tile.columns - 1 && o > 0) { line(right - o, top + 2, right - o, top + long); line(right - o, bottom - 2, right - o, bottom - long) }
            if (tile.row < tile.rows - 1 && o > 0) { line(left - 2, bottom + o, left - long, bottom + o); line(right + 2, bottom + o, right + long, bottom + o) }
        }
        if (bottom > 12) {
            cs.setNonStrokingColor(0.35f); cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 7f); cs.newLineAtOffset(left + 20, bottom - 9)
            cs.showText("Page ${tile.page + 1}, row ${tile.row + 1} of ${tile.rows}, column ${tile.column + 1} of ${tile.columns}"); cs.endText()
        }
    }

    /** Returns how many sheets there are. [only] writes just this one, to look at. */
    fun write(input: Input, target: File, config: ImpositionConfig, only: Int? = null, going: Going = Going()): Int {
        if (config.mode == ImpositionToolMode.POSTER) return poster(input, target, config, only, going)
        var count = 0
        SafeSave.save(target, input.password) { temp ->
            input.opened { source ->
                input.allowed(source)
                val first = PageGeometry.of(source.getPage(0))
                val all = ImpositionEngine.calculateLayout(source.numberOfPages, first.width, first.height, config)
                count = all.size
                PDDocument(MemoryUsageSetting.setupMixed(200_000_000)).use { made ->
                    val layers = LayerUtility(made)
                    val forms = HashMap<Int, PDFormXObject>()
                    val wanted = if (only != null) listOfNotNull(all.getOrNull(only)) else all
                    wanted.forEachIndexed { i, sheet ->
                        going.at(0.9f * i / wanted.size)
                        val page = PDPage(PDRectangle(sheet.widthPt, sheet.heightPt)).also(made::addPage)
                        PDPageContentStream(made, page).use { cs ->
                            sheet.placements.forEach { place ->
                                if (place.sourcePageIndex !in 0 until source.numberOfPages) return@forEach
                                val form = forms.getOrPut(place.sourcePageIndex) { bare(made, layers, source, place.sourcePageIndex) }
                                put(cs, form, PageGeometry.of(source.getPage(place.sourcePageIndex)), place, sheet, config)
                                if (sheet.showPageNumbers) number(cs, place, sheet)
                            }
                            marks(cs, sheet)
                        }
                    }
                    Writer.lock(made, input.password, source.currentAccessPermission)
                    made.save(temp)
                }
            }
        }
        going.at(1f)
        return count
    }

    /** The page as a drawing, with what is filled in and marked on it. */
    private fun bare(made: PDDocument, layers: LayerUtility, source: PDDocument, index: Int): PDFormXObject {
        val page = source.getPage(index)
        val marks = (page.cosObject.getDictionaryObject(org.apache.pdfbox.cos.COSName.ANNOTS) as? org.apache.pdfbox.cos.COSArray)
        if (marks != null && marks.size() > 0) {
            folix.tools.Burn.into(source, page, (0 until marks.size()).mapNotNull { marks.getObject(it) as? org.apache.pdfbox.cos.COSDictionary }.filter { it.getNameAsString(org.apache.pdfbox.cos.COSName.SUBTYPE) !in setOf("Text", "Popup", "Link") })
            page.cosObject.removeItem(org.apache.pdfbox.cos.COSName.ANNOTS)
        }
        // Its own matrix would stretch pages that are turned.
        return layers.importPageAsForm(source, index).apply { setMatrix(java.awt.geom.AffineTransform()) }
    }

    private fun put(cs: PDPageContentStream, form: PDFormXObject, page: PageGeometry, place: PagePlacement, sheet: SheetLayout, config: ImpositionConfig) {
        val crop = place.cropBox ?: NormalizedCropBox()
        val x = place.xPt
        val y = sheet.heightPt - place.yPt - place.heightPt
        cs.saveGraphicsState()
        // Filling a cell may reach beyond it, but never into the next.
        if (config.fitMode == FitMode.FILL && config.mode != ImpositionToolMode.REGISTRATION_MARKS) cell(place, sheet, config).let { (cx, cy, w, h) -> cs.addRect(cx, cy, w, h); cs.clip() }
        else { cs.addRect(x, y, place.widthPt, place.heightPt); cs.clip() }
        cs.transform(Matrix.getTranslateInstance(x + place.widthPt / 2, y + place.heightPt / 2))
        if (place.rotationDegrees != 0f) cs.transform(Matrix.getRotateInstance(-Math.toRadians(place.rotationDegrees.toDouble()), 0f, 0f))
        val sideways = place.rotationDegrees % 180f != 0f
        val wide = if (sideways) place.heightPt else place.widthPt
        val high = if (sideways) place.widthPt else place.heightPt
        val partWide = page.width * (1 - crop.leftPct - crop.rightPct)
        val partHigh = page.height * (1 - crop.topPct - crop.bottomPct)
        // Pages of another size than the first are not stretched to its shape.
        var scaleX = wide / partWide
        var scaleY = high / partHigh
        if (config.fitMode != FitMode.STRETCH) minOf(scaleX, scaleY).let { scaleX = it; scaleY = it }
        cs.transform(Matrix.getScaleInstance(scaleX, scaleY))
        cs.transform(Matrix.getTranslateInstance(-page.width * crop.leftPct - partWide / 2, -page.height * crop.bottomPct - partHigh / 2))
        cs.transform(Matrix(page.shownToPage().createAffineTransform().createInverse()))
        cs.drawForm(form)
        cs.restoreGraphicsState()
    }

    /** The cell around the middle of [place]. */
    private fun cell(place: PagePlacement, sheet: SheetLayout, config: ImpositionConfig): List<Float> {
        val columns = when (config.mode) { ImpositionToolMode.BOOKLET -> if (sheet.gutterYPt > 0 || sheet.widthPt < sheet.heightPt) 1 else 2; ImpositionToolMode.CROP_RESIZE -> 1; else -> config.gridCols.coerceAtLeast(1) }
        val rows = when (config.mode) { ImpositionToolMode.BOOKLET -> if (columns == 1) 2 else 1; ImpositionToolMode.CROP_RESIZE -> 1; else -> config.gridRows.coerceAtLeast(1) }
        val wide = (sheet.widthPt - sheet.marginLeftPt - sheet.marginRightPt - sheet.gutterXPt * (columns - 1)) / columns
        val high = (sheet.heightPt - sheet.marginTopPt - sheet.marginBottomPt - sheet.gutterYPt * (rows - 1)) / rows
        return listOf(place.xPt + place.widthPt / 2 - wide / 2, sheet.heightPt - place.yPt - place.heightPt / 2 - high / 2, wide, high)
    }

    private fun number(cs: PDPageContentStream, place: PagePlacement, sheet: SheetLayout) {
        val text = "${place.sourcePageIndex + 1}"
        val wide = PDType1Font.HELVETICA.getStringWidth(text) / 1000 * 11
        val right = place.xPt + place.widthPt - 5
        val bottom = sheet.heightPt - place.yPt - place.heightPt + 5
        cs.setNonStrokingColor(255, 255, 255)
        cs.addRect(right - wide - 5, bottom - 3, wide + 8, 15f); cs.fill()
        cs.setNonStrokingColor(0, 0, 0)
        cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 11f); cs.newLineAtOffset(right - wide, bottom + 1); cs.showText(text); cs.endText()
    }

    private fun marks(cs: PDPageContentStream, sheet: SheetLayout) {
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) { cs.moveTo(x1, y1); cs.lineTo(x2, y2); cs.stroke() }
        cs.setStrokingColor(0, 0, 0)
        cs.setLineWidth(0.5f)
        if (sheet.showCropMarks) sheet.placements.forEach { p ->
            val left = p.xPt; val right = left + p.widthPt; val top = sheet.heightPt - p.yPt; val bottom = top - p.heightPt
            for (x in listOf(left, right)) { line(x, top + 4, x, top + 16); line(x, bottom - 4, x, bottom - 16) }
            for (y in listOf(top, bottom)) { line(left - 16, y, left - 4, y); line(right + 4, y, right + 16, y) }
        }
        if (sheet.showRegistrationTargets) listOf(sheet.widthPt / 2 to 10f, sheet.widthPt / 2 to sheet.heightPt - 10, 10f to sheet.heightPt / 2, sheet.widthPt - 10 to sheet.heightPt / 2).forEach { (x, y) ->
            val k = 0.5523f * 6
            cs.moveTo(x + 6, y); cs.curveTo(x + 6, y + k, x + k, y + 6, x, y + 6); cs.curveTo(x - k, y + 6, x - 6, y + k, x - 6, y); cs.curveTo(x - 6, y - k, x - k, y - 6, x, y - 6); cs.curveTo(x + k, y - 6, x + 6, y - k, x + 6, y); cs.stroke()
            line(x - 9, y, x + 9, y); line(x, y - 9, x, y + 9)
        }
        if (sheet.showSafeZone) {
            cs.setStrokingColor(0, 0, 255)
            cs.setLineDashPattern(floatArrayOf(5f, 5f), 0f)
            sheet.placements.forEach { p -> cs.addRect(p.xPt + 5, sheet.heightPt - p.yPt - p.heightPt + 5, p.widthPt - 10, p.heightPt - 10); cs.stroke() }
        }
    }
}
