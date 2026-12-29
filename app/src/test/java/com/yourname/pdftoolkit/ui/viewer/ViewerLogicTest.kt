package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.PdfTextOverlay
import com.yourname.pdftoolkit.ui.screens.getAllTools
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerLogicTest {
    @org.junit.Before
    fun setUp() = com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>())

    // Back closes one thing at a time, in the agreed order

    @Test
    fun `back closes sheet, then search, then annotating, then leaves`() {
        val all = ViewerLayers(isPanelOpen = true, isSearching = true, isAnnotating = true)
        assertEquals(ViewerBackStep.CLOSE_PANEL, nextBackStep(all))
        assertEquals(ViewerBackStep.CLOSE_SEARCH, nextBackStep(all.copy(isPanelOpen = false)))
        assertEquals(ViewerBackStep.STOP_ANNOTATING, nextBackStep(all.copy(isPanelOpen = false, isSearching = false)))
        assertEquals(ViewerBackStep.LET_GO, nextBackStep(ViewerLayers(isAnnotating = true, isItemSelected = true)))
        assertEquals(ViewerBackStep.LEAVE, nextBackStep(ViewerLayers()))
    }

    @Test
    fun `back leaves page selection before the page grid`() {
        val layers = ViewerLayers(isPanelOpen = true, isSelectingPages = true)
        assertEquals(ViewerBackStep.STOP_SELECTING, nextBackStep(layers))
        assertEquals(ViewerBackStep.CLOSE_PANEL, nextBackStep(layers.copy(isSelectingPages = false)))
    }

    @Test
    fun `back asks about unsaved changes last, and waits while saving`() {
        assertEquals(ViewerBackStep.ASK_TO_SAVE, nextBackStep(ViewerLayers(hasUnsavedChanges = true)))
        assertEquals(
            ViewerBackStep.STOP_ANNOTATING,
            nextBackStep(ViewerLayers(hasUnsavedChanges = true, isAnnotating = true))
        )
        assertEquals(ViewerBackStep.WAIT, nextBackStep(ViewerLayers(isSaving = true, isPanelOpen = true)))
    }

    // Zoom

    @Test
    fun `whatever is under the fingers stays under them`() {
        val zoom = ViewerZoom().apply { viewport = IntSize(1000, 2000) }
        // The point of the page list at (700, 1500), seen through zoom and scrolling
        var scrolled = 0f
        fun onScreen() = Offset(
            500f + (700f - 500f) * zoom.scale + zoom.offset.x, (1500f - scrolled) * zoom.scale + zoom.offset.y
        )
        var finger = onScreen()
        for ((scale, move) in listOf(1.4f to Offset(5f, -30f), 2.6f to Offset(-20f, 40f), 4f to Offset(0f, 300f), 3f to Offset(10f, -900f))) {
            val to = finger + move
            zoom.zoomTo(scale, finger, to) {
                // The list cannot move by part of a pixel, which would show as jitter.
                assertEquals(it.roundToInt().toFloat(), it, 0f)
                scrolled += it
                it
            }
            finger = to
            assertEquals(finger.x, onScreen().x, 0.5f)
            assertEquals(finger.y, onScreen().y, 0.5f)
        }
    }

    @Test
    fun `zoom stops at its limits and never shows past the sides`() {
        val zoom = ViewerZoom().apply { viewport = IntSize(1000, 2000) }
        zoom.zoomTo(50f, Offset(0f, 0f))
        assertEquals(ViewerZoom.MAX, zoom.scale, 0f)
        zoom.pan(Offset(99999f, 99999f), null)
        assertEquals(Offset(2000f, 0f), zoom.offset)
        zoom.zoomTo(0.2f, Offset(900f, 1900f))
        assertEquals(1f, zoom.scale, 0f)
        assertEquals(0f, zoom.offset.getDistance(), 0.01f)
    }

    // Page ranges

    private fun pages(input: String, count: Int = 24) = (PageRanges.parse(input, count) as PageRanges.Result.Pages).pages

    @Test
    fun `ranges are read as people write them`() {
        assertEquals(listOf(1, 2, 3, 7, 10, 11, 12), pages("1-3, 7, 10-12"))
        assertEquals(listOf(1, 2, 3), pages("3-1"))
        assertEquals(listOf(2, 5), pages(" 5 ,2,, 5 "))
        assertEquals(listOf(4, 5), pages("4 – 5"))
        assertEquals(listOf(1, 2), pages("१-२"))
        assertEquals(listOf(3, 4), pages("٣،٤"))
    }

    @Test
    fun `bad ranges say what is wrong`() {
        assertEquals(PageRanges.Result.Empty, PageRanges.parse(" , ", 5))
        assertEquals(PageRanges.Result.NotANumber("a"), PageRanges.parse("1, a", 5))
        assertEquals(PageRanges.Result.NotANumber("3-"), PageRanges.parse("3-", 5))
        assertEquals(PageRanges.Result.OutOfRange(6, 5), PageRanges.parse("4-6", 5))
        assertEquals(PageRanges.Result.OutOfRange(0, 5), PageRanges.parse("0", 5))
        assertTrue(PageRanges.parse("99999999999999999999", 5) is PageRanges.Result.OutOfRange)
    }

    @Test
    fun `ranges are written short, and name the shared file`() {
        assertEquals("1-3, 7", PageRanges.format(listOf(7, 1, 3, 2)))
        assertEquals("Invoice (pages 1-3, 7).pdf", sharedPagesName("Invoice", listOf(1, 2, 3, 7), "page %1\$s", "pages %1\$s"))
        assertEquals("Invoice (page 7).pdf", sharedPagesName("Invoice", listOf(7), "page %1\$s", "pages %1\$s"))
    }

    // Rotation keeps things where they were on the page

    @Test
    fun `four quarter turns bring a point back`() {
        var p = Offset(0.2f, 0.7f)
        repeat(4) { p = QuarterTurn.point(p, 90) }
        assertEquals(0.2f, p.x, 1e-5f)
        assertEquals(0.7f, p.y, 1e-5f)
        // Top left goes to top right when turned clockwise.
        assertEquals(Offset(1f, 0f), QuarterTurn.point(Offset(0f, 0f), 90))
        assertEquals(QuarterTurn.point(p, 270), QuarterTurn.point(p, -90))
    }

    @Test
    fun `page coordinates survive the way there and back, at every rotation and crop`() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val geometry = PageGeometry(10f, 20f, 200f, 400f, rotation)
            val (x, y) = geometry.shownToPagePoint(Offset(0.25f, 0.1f))
            val back = geometry.pageToShown(x, y)
            assertEquals(0.25f, back.x, 1e-4f)
            assertEquals(0.1f, back.y, 1e-4f)
            // The drawing matrix agrees with the point conversion.
            val m = geometry.shownToPage()
            val drawn = m.transformPoint(0.25f * geometry.width, 0.9f * geometry.height)
            assertEquals(x, drawn.x, 1e-3f)
            assertEquals(y, drawn.y, 1e-3f)
        }
        // Bottom left of the paper is top left once turned clockwise.
        assertEquals(Offset(0f, 0f), PageGeometry(0f, 0f, 200f, 400f, 90).pageToShown(0f, 0f))
    }

    @Test
    fun `turning the page and turning the drawing agree`() {
        val before = PageGeometry(0f, 0f, 200f, 400f, 0)
        val after = PageGeometry(0f, 0f, 200f, 400f, 90)
        val turned = QuarterTurn.point(before.pageToShown(30f, 50f), 90)
        val direct = after.pageToShown(30f, 50f)
        assertEquals(direct.x, turned.x, 1e-5f)
        assertEquals(direct.y, turned.y, 1e-5f)
    }

    // Lines and shapes

    private val words = "pay now".mapIndexed { i, c -> TextChar("$c", PageBox(0.1f + i * 0.02f, 0.30f, 0.12f + i * 0.02f, 0.32f)) }

    @Test
    fun `a line drawn along words snaps under or through them`() {
        val under = lineAlongText(AnnotationTool.UNDERLINE, words, 0.11f, 0.15f, 0.325f, 1.4f)!!
        assertEquals(0.32f, under.from.y, 0.001f)
        assertEquals(0.10f, under.from.x, 0.001f)
        assertEquals(0.16f, under.to.x, 0.001f)
        val through = lineAlongText(AnnotationTool.STRIKETHROUGH, words, 0.11f, 0.15f, 0.325f, 1.4f)!!
        assertTrue(through.from.y > 0.30f && through.from.y < 0.32f)
        assertNull("far from any text", lineAlongText(AnnotationTool.UNDERLINE, words, 0.11f, 0.15f, 0.6f, 1.4f))
    }

    @Test
    fun `shapes fill the dragged area`() {
        val from = Offset(10f, 20f)
        val to = Offset(110f, 80f)
        listOf(AnnotationTool.RECTANGLE, AnnotationTool.CIRCLE).forEach { tool ->
            val points = shapePoints(tool, from, to, 3f)
            assertEquals(10f, points.minOf { it.x }, 0.01f)
            assertEquals(110f, points.maxOf { it.x }, 0.01f)
            assertEquals(20f, points.minOf { it.y }, 0.01f)
            assertEquals(80f, points.maxOf { it.y }, 0.01f)
            assertEquals(0f, (points.first() - points.last()).getDistance(), 0.01f)
        }
        assertEquals(to, shapePoints(AnnotationTool.ARROW, from, to, 3f)[1])
    }

    @Test
    fun `the eraser finds the middle of a line, not only its ends`() {
        val line = listOf(Offset(0.1f, 0.5f), Offset(0.9f, 0.5f))
        assertEquals(0.01f, distanceToLine(Offset(0.5f, 0.51f), line), 0.0001f)
        assertEquals(0.1f, distanceToLine(Offset(1f, 0.5f), line), 0.0001f)
    }

    @Test
    fun `the handle moves evenly from the very top to the very bottom`() {
        // 12 pages of 300 on a screen of 700, a few pixels at a time
        val places = (0..(12 * 300 - 700) step 10).map { scrolled ->
            val pages = (0 until 12).map { PageSpan(it, it * 300 - scrolled, 300) }.filter { it.offset < 900 && it.offset + it.size > -200 }
            readingPlace(pages, 0f, 700f, 12)
        }
        assertEquals(0f, places.first().fraction, 0f)
        assertEquals(1f, places.last().fraction, 0f)
        val steps = places.zipWithNext { a, b -> b.fraction - a.fraction }
        assertEquals(1f / 290, steps.min(), 0.0002f)
        assertEquals(1f / 290, steps.max(), 0.0002f)
    }

    @Test
    fun `letting go of the handle leaves it where it is`() {
        val place = ReadingPlace(above = 3f, below = 6f)
        assertEquals(3f, place.at(place.fraction, 12), 0.001f)
        assertEquals(0f, place.at(-1f, 12), 0f)
        assertEquals(12f, place.at(2f, 12), 0f)
        assertEquals(0f, ReadingPlace(0f, 0f).fraction, 0f)
    }

    @Test
    fun `the chapter of a page is the last one that started`() {
        val chapters = listOf(Chapter("One", 2, 0), Chapter("One, part two", 5, 1), Chapter("Two", 9, 0))
        assertNull(Chapters.at(chapters, 0))
        assertEquals("One, part two", Chapters.at(chapters, 8)?.title)
        assertEquals("Two", Chapters.at(chapters, 50)?.title)
    }

    // Stamps, texts and pictures

    private val sheet = Size(600f, 800f)
    private val stamp = PdfTextOverlay(
        pageIndex = 0, x = 0.4f, y = 0.5f, text = "APPROVED", fontSizePt = 28f, color = Color.Green, isStamp = true
    )

    @Test
    fun `sizing and turning keep the middle where it is`() {
        val middle = stamp.box(sheet).middle
        val changed = stamp.placed(sheet, middle, scale = 2f, turn = 30f)
        val box = changed.box(sheet)
        assertEquals(56f, (changed as PdfTextOverlay).fontSizePt, 0.01f)
        assertEquals(30f, box.turn, 0f)
        assertEquals(stamp.box(sheet).width * 2, box.width, 0.1f)
        assertEquals(middle.x, box.middle.x, 0.01f)
        assertEquals(middle.y, box.middle.y, 0.01f)
    }

    @Test
    fun `nothing can be dragged off the page`() {
        val box = stamp.placed(sheet, Offset(-500f, 5000f)).box(sheet)
        assertEquals(0f, box.middle.x, 0.01f)
        assertEquals(800f, box.middle.y, 0.01f)
        val whole = stamp.copy(x = 0.95f, y = 0.99f).inside(sheet).box(sheet)
        assertEquals(600f, whole.left + whole.width, 0.01f)
        assertEquals(800f, whole.top + whole.height, 0.01f)
    }

    @Test
    fun `nearly straight snaps to straight`() {
        assertEquals(0f, snappedTurn(3f), 0f)
        assertEquals(90f, snappedTurn(87f), 0f)
        assertEquals(-90f, snappedTurn(271f), 0f)
        assertEquals(20f, snappedTurn(380f), 0.01f)
    }

    @Test
    fun `a turned item is found where it is drawn`() {
        val box = ItemBox(100f, 100f, 200f, 20f, 90f)
        assertTrue(box.contains(Offset(200f, 30f)))
        assertFalse(box.contains(Offset(120f, 110f)))
    }

    @Test
    fun `the round handles are always on the page, and the middle of a small item still moves it`() {
        val corner = stamp.placed(sheet, Offset(600f, 0f)).box(sheet)
        val handles = knobs(corner, sheet, arm = 40f, edge = 12f)
        listOf(handles.size, handles.turn).forEach {
            assertTrue("$it", it.x in 12f..588f && it.y in 12f..788f)
        }
        val small = ItemBox(300f, 300f, 12f, 12f, 0f)
        val near = knobs(small, sheet, arm = 40f, edge = 12f)
        assertEquals(Grip.BODY, gripAt(small.middle, small, near, 24f))
        assertEquals(Grip.SIZE, gripAt(near.size, small, near, 24f))
        assertEquals(Grip.TURN, gripAt(near.turn, small, near, 24f))
        assertNull(gripAt(Offset(400f, 400f), small, near, 24f))
    }

    @Test
    fun `long text is broken between words`() {
        val text = PdfTextOverlay(pageIndex = 0, x = 0f, y = 0f, text = "one two three four five six", wrapAt = 6f)
        assertTrue(text.lines().size > 1)
        assertEquals(text.text, text.lines().joinToString(" "))
        assertTrue(text.lines().all { lineWidth(it, 1f, false) <= 6f })
    }

    // One shared tool list

    @Test
    fun `the viewer offers every tool that works on a PDF, and only those`() {
        val offered = ViewerTools.groups.flatMap { it.second }
        val homeOnly = setOf(
            "view_pdf", "image_to_pdf", "html_to_pdf", "scan_to_pdf", "doc_to_pdf",
            "image_compress", "image_resize", "image_convert", "image_metadata"
        )
        assertEquals(24, offered.size)
        assertEquals(getAllTools().map { it.id }.toSet() - homeOnly, offered.toSet())
        assertEquals(offered.size, offered.toSet().size)
    }
}
