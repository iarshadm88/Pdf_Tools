package com.yourname.pdftoolkit.domain.operations

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.yourname.pdftoolkit.ui.screens.isTaken
import com.yourname.pdftoolkit.ui.screens.withoutTornParts
import com.yourname.pdftoolkit.ui.viewer.PageArranger
import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import com.yourname.pdftoolkit.ui.viewer.PageTextReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeaderFooterTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext<Context>())

    /** Pages that all share the same resources, as many programs write them. */
    private fun source(count: Int = 4, rotation: Int = 0, crop: PDRectangle? = null): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            val shared = PDResources()
            repeat(count) { index ->
                val page = PDPage(PDRectangle(600f, 800f)).apply { this.rotation = rotation; resources = shared; crop?.let { cropBox = it } }
                document.addPage(page)
                PDPageContentStream(document, page).use {
                    it.beginText()
                    it.setFont(PDType1Font.HELVETICA, 14f)
                    it.newLineAtOffset(250f, 400f)
                    it.showText("Body ${index + 1}")
                    it.endText()
                }
            }
            document.save(file)
        }
    }

    private fun write(source: File, what: HeaderFooter, facts: (Int, Int) -> PageFacts = { i, n -> PageFacts(i, n) }): File =
        folder.newFile().also { runBlocking { PdfHeaderFooter.write(source, it, what, facts) } }

    private fun texts(file: File) = PDDocument.load(file).use { document ->
        (1..document.numberOfPages).map { page -> PDFTextStripper().apply { startPage = page; endPage = page; sortByPosition = true }.getText(document).trim().lines().map { it.trim() } }
    }

    /** Where a word is on the shown page. */
    private fun find(file: File, page: Int, word: String): PageBox? = PDDocument.load(file).use { document ->
        val chars = PageTextReader.read(document, page, PageGeometry.of(document.getPage(page))).chars
        val at = chars.joinToString("") { it.text.take(1).ifEmpty { " " } }.indexOf(word)
        if (at < 0) return@use null
        val all = chars.subList(at, at + word.length)
        assertTrue(all.filter { it.text.isNotBlank() }.all { it.turn == 0 })
        PageBox(all.minOf { it.box.left }, all.minOf { it.box.top }, all.maxOf { it.box.right }, all.maxOf { it.box.bottom })
    }

    @Test
    fun `each page says its own number, chapter, name and date`() {
        val what = HeaderFooter(
            mapOf(EdgeSpot.TOP_LEFT to "[file]", EdgeSpot.TOP_RIGHT to "[chapter]", EdgeSpot.BOTTOM_LEFT to "[date]", EdgeSpot.BOTTOM_RIGHT to "Page [page] of [pages]"),
            date = "29 Dec 2026", fileName = "Report"
        )
        val pages = texts(write(source(), what) { i, n -> PageFacts(i, n, if (i < 2) null else "Costs") })
        assertEquals(listOf("Report", "Body 1", "29 Dec 2026 Page 1 of 4"), pages[0])
        assertEquals(listOf("Report Costs", "Body 3", "29 Dec 2026 Page 3 of 4"), pages[2])
    }

    @Test
    fun `numbers start where they are told, on the pages they are told`() {
        val what = HeaderFooter(mapOf(EdgeSpot.BOTTOM_CENTER to "[page]/[pages]"), pages = setOf(1, 2, 3))
        assertEquals(listOf(listOf("Body 1"), listOf("Body 2", "1/3"), listOf("Body 3", "2/3"), listOf("Body 4", "3/3")), texts(write(source(), what)))
        val roman = what.copy(pages = null, firstNumber = 3, style = NumberStyle.ROMAN)
        assertEquals(listOf("iii/vi", "iv/vi", "v/vi", "vi/vi"), texts(write(source(), roman)).map { it.last() })
        assertEquals(listOf("A", "Z", "AA", "AZ", "BA"), listOf(1, 26, 27, 52, 53).map { PdfHeaderFooter.styled(it, NumberStyle.LETTERS) })
        assertEquals("mcmxciv", PdfHeaderFooter.styled(1994, NumberStyle.ROMAN))
        assertEquals("0", PdfHeaderFooter.styled(0, NumberStyle.ROMAN))
    }

    @Test
    fun `it stands at the edges that are seen, whichever way the page is turned`() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val file = write(source(1, rotation, PDRectangle(20f, 40f, 500f, 700f)), HeaderFooter(mapOf(EdgeSpot.TOP_LEFT to "Upper", EdgeSpot.BOTTOM_RIGHT to "Lower")))
            val (width, height) = if (rotation % 180 == 0) 500f to 700f else 700f to 500f
            val upper = checkNotNull(find(file, 0, "Upper")) { "at $rotation" }
            assertEquals(50f / width, upper.left, 0.01f)
            assertTrue(upper.top > 0f && upper.bottom < 50f / height)
            val lower = checkNotNull(find(file, 0, "Lower"))
            assertEquals(1f - 50f / width, lower.right, 0.01f)
            assertTrue(lower.bottom < 1f && lower.top > 1f - 50f / height)
        }
    }

    @Test
    fun `left and right change places on every second page`() {
        val file = write(source(2), HeaderFooter(mapOf(EdgeSpot.BOTTOM_RIGHT to "Outer"), mirror = true))
        assertTrue(find(file, 0, "Outer")!!.left > 0.5f)
        assertTrue(find(file, 1, "Outer")!!.right < 0.5f)
    }

    @Test
    fun `long texts on one side do not run into each other`() {
        val long = "A rather long line that needs a good part of the page"
        val places = PdfHeaderFooter.places(600f, 800f, HeaderFooter(mapOf(EdgeSpot.TOP_LEFT to long, EdgeSpot.TOP_CENTER to long, EdgeSpot.TOP_RIGHT to long)), PageFacts(0, 1), null).sortedBy { it.left }
        assertTrue(places[0].right < places[1].left && places[1].right < places[2].left)
        assertTrue(places[0].left > 0.05f && places[2].right < 0.95f)
    }

    @Test
    fun `a new one takes the place of the old one, and it can be removed without a trace`() {
        val source = source()
        val first = write(source, HeaderFooter(mapOf(EdgeSpot.BOTTOM_LEFT to "Draft")))
        PDDocument.load(first).use { assertTrue(PdfHeaderFooter.isIn(it)) }
        PDDocument.load(source).use { assertFalse(PdfHeaderFooter.isIn(it)) }
        val second = write(first, HeaderFooter(mapOf(EdgeSpot.BOTTOM_LEFT to "Final"), makeRoom = true))
        assertEquals(listOf("Body 1", "Final"), texts(second)[0])
        val clean = folder.newFile()
        assertEquals(4, runBlocking { PdfHeaderFooter.clean(second, clean) })
        assertEquals(texts(source), texts(clean))
        PDDocument.load(clean).use { document ->
            assertFalse(PdfHeaderFooter.isIn(document))
            assertEquals(800f, document.getPage(0).cropBox.height, 0.1f)
            assertFalse(document.getPage(0).resources.xObjectNames.any())
        }
    }

    @Test
    fun `it is found and removed after other tools have worked on the PDF`() {
        val first = write(source(), HeaderFooter(mapOf(EdgeSpot.BOTTOM_LEFT to "Draft [page]"), pages = setOf(0, 1, 2, 3)))
        val moved = folder.newFile()
        runBlocking { PageArranger.arrange(first, moved, listOf(3, 0, 1)) }
        // One tool that writes all contents of a page into a single new stream.
        val merged = folder.newFile()
        PDDocument.load(moved).use { document ->
            document.pages.forEach { page ->
                val all = page.contents.use { it.readBytes() }
                page.setContents(com.tom_roush.pdfbox.pdmodel.common.PDStream(document, all.inputStream()))
            }
            document.save(merged)
        }
        assertTrue("Draft 1" in texts(merged)[1].joinToString())
        val clean = folder.newFile()
        assertEquals(3, runBlocking { PdfHeaderFooter.clean(merged, clean) })
        assertEquals(listOf(listOf("Body 4"), listOf("Body 1"), listOf("Body 2")), texts(clean))
        PDDocument.load(clean).use { assertFalse(PdfHeaderFooter.isIn(it)) }
    }

    @Test
    fun `room is made at the edge that is seen, and what was cropped away stays unseen`() {
        for (rotation in listOf(0, 90)) {
            val source = source(1, rotation, PDRectangle(100f, 100f, 400f, 600f))
            val file = write(source, HeaderFooter(mapOf(EdgeSpot.BOTTOM_CENTER to "Foot"), makeRoom = true))
            PDDocument.load(file).use { document ->
                val shown = PageGeometry.of(document.getPage(0))
                val (width, height) = if (rotation == 0) 400f to 600f else 600f to 400f
                assertEquals(width, shown.width, 0.1f)
                assertEquals(height + 44f, shown.height, 0.6f)
                val foot = find(file, 0, "Foot")!!
                assertTrue(foot.top > height / shown.height)
            }
        }
    }

    @Test
    fun `a logo and any script are drawn`() {
        val logo = folder.newFile("logo.png").also { file ->
            val bitmap = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFF0000.toInt()) }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val file = write(source(1), HeaderFooter(mapOf(EdgeSpot.TOP_LEFT to "\u041E\u0442\u0447\u0451\u0442"), logo = logo, logoSpot = EdgeSpot.TOP_LEFT, logoHeight = 30f, color = 0x0000FF, line = true))
        val picture = PDDocument.load(file).use { PDFRenderer(it).renderImage(0, 1f) }
        fun count(from: Int, to: Int, color: Int) = (0 until 70).sumOf { y -> (from until to).count { x -> picture.getPixel(x, y) and 0xFFFFFF == color } }
        // The test environment's renderer swaps red and blue in pictures. In the file they are right, see below.
        assertEquals(60 * 30, count(0, 110, 0xFF0000) + count(0, 110, 0x0000FF), 130)
        PDDocument.load(file).use { document ->
            val outer = document.getPage(0).resources
            val form = outer.getXObject(outer.xObjectNames.first()) as com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
            val image = form.resources.xObjectNames.map { form.resources.getXObject(it) }.filterIsInstance<com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject>().first()
            assertEquals(listOf(255, 0, 0, 255, 0, 0), image.createInputStream().use { it.readBytes() }.take(6).map { it.toInt() and 0xFF })
        }
        // Small letters are mostly soft edges.
        assertTrue((28 until 58).sumOf { y -> (114 until 200).count { x -> picture.getPixel(x, y) and 0xFFFFFF != 0xFFFFFF } } > 60)
    }

    private fun assertEquals(expected: Int, actual: Int, off: Int) = assertTrue("$actual instead of $expected", actual in expected - off..expected + off)

    @Test
    fun `letters in the way are noticed, plain paper of any colour is not`() {
        val pixels = IntArray(100 * 100) { 0xFF336699.toInt() }
        val foot = PageBox(0.1f, 0.9f, 0.5f, 0.98f)
        assertFalse(isTaken(pixels, 100, 100, foot))
        for (x in 20..40) pixels[94 * 100 + x] = -1
        assertTrue(isTaken(pixels, 100, 100, foot))
        assertFalse(isTaken(pixels, 100, 100, PageBox(0.1f, 0.1f, 0.5f, 0.2f)))
    }

    @Test
    fun `deleting into a part removes all of it`() {
        fun value(text: String, at: Int) = TextFieldValue(text, TextRange(at))
        assertEquals("Page  of 9", withoutTornParts(value("Page [page] of 9", 11), value("Page [page of 9", 10)).text)
        assertEquals("Pag [page]", withoutTornParts(value("Page [page]", 4), value("Pag [page]", 3)).text)
        assertEquals("[page]x", withoutTornParts(value("[page]", 6), value("[page]x", 7)).text)
        assertEquals("", withoutTornParts(value("[pages]", 7), value("[pages", 6)).text)
    }
}
