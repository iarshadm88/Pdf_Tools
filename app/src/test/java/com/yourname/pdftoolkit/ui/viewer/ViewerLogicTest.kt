package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.yourname.pdftoolkit.ui.screens.getAllTools
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerLogicTest {
    // Back closes one thing at a time, in the agreed order

    @Test
    fun `back closes sheet, then search, then annotating, then leaves`() {
        val all = ViewerLayers(isPanelOpen = true, isSearching = true, isAnnotating = true)
        assertEquals(ViewerBackStep.CLOSE_PANEL, nextBackStep(all))
        assertEquals(ViewerBackStep.CLOSE_SEARCH, nextBackStep(all.copy(isPanelOpen = false)))
        assertEquals(ViewerBackStep.STOP_ANNOTATING, nextBackStep(all.copy(isPanelOpen = false, isSearching = false)))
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

    // One shared tool list

    @Test
    fun `the viewer offers every tool that works on a PDF, and only those`() {
        val offered = ViewerTools.groups.flatMap { it.second }
        val homeOnly = setOf(
            "view_pdf", "image_to_pdf", "html_to_pdf", "scan_to_pdf", "doc_to_pdf",
            "image_compress", "image_resize", "image_convert", "image_metadata"
        )
        assertEquals(22, offered.size)
        assertEquals(getAllTools().map { it.id }.toSet() - homeOnly, offered.toSet())
        assertEquals(offered.size, offered.toSet().size)
    }
}
