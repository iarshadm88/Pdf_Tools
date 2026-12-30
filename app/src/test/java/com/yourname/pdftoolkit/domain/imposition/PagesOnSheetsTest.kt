package com.yourname.pdftoolkit.domain.imposition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Pages keep their shape on a sheet, whether they are turned or not, and stay in their place. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagesOnSheetsTest {
    /** A grey page with a red circle in the middle and a blue mark at its top left. */
    private fun page(width: Int, height: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { page ->
        page.eraseColor(Color.LTGRAY)
        Canvas(page).apply {
            drawCircle(width / 2f, height / 2f, minOf(width, height) * 0.3f, Paint().apply { color = Color.RED })
            drawRect(0f, 0f, width * 0.1f, height * 0.1f, Paint().apply { color = Color.BLUE })
        }
    }

    private class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left + 1
        val height get() = bottom - top + 1
        override fun toString() = "$left..$right, $top..$bottom"
    }

    private fun Bitmap.where(what: (Int) -> Boolean): Box {
        val found = (0 until height).flatMap { y -> (0 until width).filter { x -> what(getPixel(x, y)) }.map { it to y } }
        assertTrue("Nothing of it is there", found.isNotEmpty())
        return Box(found.minOf { it.first }, found.minOf { it.second }, found.maxOf { it.first }, found.maxOf { it.second })
    }

    private fun drawn(sheet: SheetLayout, place: PagePlacement, page: Bitmap) = Bitmap.createBitmap(sheet.widthPt.toInt(), sheet.heightPt.toInt(), Bitmap.Config.ARGB_8888).also {
        it.eraseColor(Color.WHITE)
        ImpositionPdfExporter.drawPage(Canvas(it), page, place, 1f)
    }

    /** @return the page and its circle on the sheet */
    private fun check(sheet: SheetLayout, place: PagePlacement, page: Bitmap): Pair<Box, Box> {
        val made = drawn(sheet, place, page)
        val all = made.where { it != Color.WHITE }
        val circle = made.where { it == Color.RED }
        assertTrue("$all reaches out of its place, ${place.xPt} ${place.yPt} ${place.widthPt} ${place.heightPt}",
            all.left >= place.xPt - 2 && all.top >= place.yPt - 2 && all.right <= place.xPt + place.widthPt + 2 && all.bottom <= place.yPt + place.heightPt + 2)
        assertEquals("The circle is stretched: $circle", circle.width.toFloat(), circle.height.toFloat(), 3f)
        return all to circle
    }

    private fun sheet(width: Int, height: Int, config: ImpositionConfig) = ImpositionEngine.calculateLayout(4, width.toFloat(), height.toFloat(), config).first()
    private val two = ImpositionConfig(mode = ImpositionToolMode.N_UP, gridRows = 2, gridCols = 1)

    @Test
    fun aTurnedPageKeepsItsShapeAndItsPlace() {
        // Upright pages, two on an upright sheet: they lie on their side.
        val sheet = sheet(595, 842, two)
        for (place in sheet.placements) {
            assertEquals(90f, place.rotationDegrees, 0f)
            val (all, _) = check(sheet, place, page(595, 842))
            assertEquals("It fills its place", place.widthPt, all.width.toFloat(), 3f)
            // Turned to the right: its top left is at the top right now.
            val mark = drawn(sheet, place, page(595, 842)).where { it == Color.BLUE }
            assertTrue("$mark", mark.right >= all.right - 2 && mark.top <= all.top + 2)
        }
        // Wide pages side by side.
        val wide = sheet(842, 595, two.copy(gridRows = 1, gridCols = 2))
        assertEquals(90f, wide.placements[0].rotationDegrees, 0f)
        wide.placements.forEach { check(wide, it, page(842, 595)) }
    }

    @Test
    fun aPageThatIsNotTurnedFillsItsPlace() {
        val sheet = sheet(595, 842, two.copy(autoRotateToFit = false))
        val (all, _) = check(sheet, sheet.placements[0], page(595, 842))
        assertEquals(sheet.placements[0].heightPt, all.height.toFloat(), 3f)
    }

    @Test
    fun pagesOfAnotherSizeThanTheFirstAreNotStretched() {
        for (config in listOf(two, two.copy(autoRotateToFit = false), two.copy(mode = ImpositionToolMode.BOOKLET))) {
            val sheet = sheet(595, 842, config)
            check(sheet, sheet.placements[1], page(842, 595))
            check(sheet, sheet.placements[1], page(400, 400))
        }
    }

    @Test
    fun zinePagesAreUpsideDownAndWhole() {
        val sheet = ImpositionEngine.calculateLayout(8, 595f, 842f, ImpositionConfig(mode = ImpositionToolMode.ZINE)).first()
        sheet.placements.forEach { check(sheet, it, page(595, 842)) }
    }

    @Test
    fun stretchingStillStretches() {
        val sheet = sheet(595, 842, two.copy(fitMode = FitMode.STRETCH))
        val place = sheet.placements[0]
        val all = drawn(sheet, place, page(595, 842)).where { it != Color.WHITE }
        assertEquals(place.widthPt, all.width.toFloat(), 3f)
        assertEquals(place.heightPt, all.height.toFloat(), 3f)
    }

    @Test
    fun aCroppedPageKeepsItsShape() {
        val crop = NormalizedCropBox(0.1f, 0.05f, 0.1f, 0.2f)
        val sheet = sheet(595, 842, ImpositionConfig(mode = ImpositionToolMode.CROP_RESIZE, cropBox = crop))
        check(sheet, sheet.placements[0], page(595, 842))
    }

    @Test
    fun fillingCoversItsRoomAndNeverTheNext() {
        val wholePage = ImpositionConfig(fitMode = FitMode.FILL, marginTopMm = 10f, marginBottomMm = 10f, marginLeftMm = 10f, marginRightMm = 10f, gutterXMm = 5f, gutterYMm = 5f)
        val configs = listOf(
            wholePage.copy(mode = ImpositionToolMode.N_UP, gridRows = 2, gridCols = 1),
            wholePage.copy(mode = ImpositionToolMode.N_UP, gridRows = 1, gridCols = 2),
            wholePage.copy(mode = ImpositionToolMode.BOOKLET),
            wholePage.copy(mode = ImpositionToolMode.CROP_RESIZE, isLandscape = true)
        ) + CardMode.entries.map { wholePage.copy(mode = ImpositionToolMode.CARDS, cardMode = it, gridRows = 2, gridCols = 2) }
        for (config in configs) for (sheet in ImpositionEngine.calculateLayout(8, 595f, 842f, config).take(2)) {
            val places = sheet.placements
            for ((n, a) in places.withIndex()) {
                assertTrue("${config.mode}: $a leaves the margins", a.xPt >= sheet.marginLeftPt - 0.5f && a.yPt >= sheet.marginTopPt - 0.5f &&
                    a.xPt + a.widthPt <= sheet.widthPt - sheet.marginRightPt + 0.5f && a.yPt + a.heightPt <= sheet.heightPt - sheet.marginBottomPt + 0.5f)
                for (b in places.drop(n + 1)) assertTrue("${config.mode}: $a is over $b",
                    a.xPt + a.widthPt <= b.xPt + 0.5f || b.xPt + b.widthPt <= a.xPt + 0.5f || a.yPt + a.heightPt <= b.yPt + 0.5f || b.yPt + b.heightPt <= a.yPt + 0.5f)
                if (a.sourcePageIndex < 0) continue
                // Also for pages of another shape than the first.
                for (page in listOf(page(595, 842), page(842, 595), page(400, 400))) {
                    val made = drawn(sheet, a, page)
                    val all = made.where { it != Color.WHITE }
                    val circle = made.where { it == Color.RED }
                    // What reaches beyond the room is cut off, and the circle with it.
                    if (circle.width < a.widthPt - 3 && circle.height < a.heightPt - 3) assertEquals("${config.mode}: the circle is stretched", circle.width.toFloat(), circle.height.toFloat(), 3f)
                    assertEquals("${config.mode}: it covers its room", a.widthPt, all.width.toFloat(), 3f)
                    assertEquals("${config.mode}: it covers its room", a.heightPt, all.height.toFloat(), 3f)
                }
            }
        }
    }
}
