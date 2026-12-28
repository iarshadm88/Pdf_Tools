package com.yourname.pdftoolkit.ui.crop

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.components.CropMargins.Side
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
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
class CropTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val all = Side.entries.toSet()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun CropMargins.wide() = 1f - left - right
    private fun CropMargins.high() = 1f - top - bottom

    // The frame

    @Test
    fun `the frame moves whole, stops at the edge, and can be as small as a corner`() {
        val start = CropMargins(0.1f, 0.1f, 0.2f, 0.1f)
        val moved = start.dragged(all, 0.5f, 0f)
        assertEquals(0.3f, moved.left, 0.001f)
        assertEquals(0f, moved.right, 0.001f)
        // Past the middle, up to a rest in front of the other side.
        assertEquals(0.75f, start.dragged(setOf(Side.LEFT), 0.9f, 0f).left, 0.001f)
        assertEquals(0.2f, start.dragged(setOf(Side.LEFT), 0.9f, 0f).right, 0.001f)
        assertEquals(0.15f, start.dragged(setOf(Side.BOTTOM), 0f, -0.05f).bottom, 0.001f)
    }

    @Test
    fun `a shape is kept while dragging, and the other corner stays`() {
        val state = CropState(listOf(Size(600f, 800f)))
        state.shape = CropShape.SQUARE
        fun shape() = state.frame(0).let { it.wide() * 600f / (it.high() * 800f) }
        assertEquals(1f, shape(), 0.001f)
        val before = state.frame(0)
        state.drag(setOf(Side.RIGHT, Side.BOTTOM), -0.2f, -0.05f)
        assertEquals(1f, shape(), 0.001f)
        assertEquals(before.left, state.frame(0).left, 0.001f)
        assertEquals(before.top, state.frame(0).top, 0.001f)
        // However far it is dragged, it stays on the page.
        repeat(5) { state.drag(setOf(Side.RIGHT, Side.BOTTOM), 0.5f, 0.5f) }
        state.frame(0).let { assertTrue(it.right >= 0f && it.bottom >= 0f && it.left >= 0f && it.top >= 0f) }
        assertEquals(1f, shape(), 0.001f)
    }

    @Test
    fun `an exact size is exact on pages of any size, and wrong numbers are noticed`() {
        val state = CropState(listOf(Size(600f, 800f), Size(1200f, 800f)))
        state.shape = CropShape.OWN
        state.ownWidth = "50,8"
        state.ownHeight = "101.6"
        for ((page, width) in listOf(0 to 600f, 1 to 1200f)) {
            assertEquals(144f, state.frame(page).wide() * width, 0.1f)
            assertEquals(288f, state.frame(page).high() * 800f, 0.1f)
        }
        state.ownHeight = "tall"
        assertNull(state.result())
    }

    @Test
    fun `pages share a frame, or do not`() {
        val state = CropState(List(5) { Size(600f, 800f) })
        fun lefts() = (0 until 5).map { Math.round(state.frame(it).left * 100) }
        state.change(CropMargins(0.1f, 0f, 0f, 0f))
        assertEquals(listOf(10, 10, 10, 10, 10), lefts())
        state.share = CropShare.SIDES
        state.page = 1
        state.change(CropMargins(0.3f, 0f, 0f, 0f))
        assertEquals(listOf(10, 30, 10, 30, 10), lefts())
        state.share = CropShare.EACH
        state.page = 4
        state.change(CropMargins(0.2f, 0f, 0f, 0f))
        assertEquals(listOf(10, 10, 10, 10, 20), lefts())
        state.which = CropWhich.SOME
        state.some = "2-3, 5"
        assertEquals(setOf(1, 2, 4), state.result()?.keys)
        state.some = "2-9"
        assertNull(state.result())
        state.which = CropWhich.THIS
        assertEquals(setOf(4), state.result()?.keys)
    }

    @Test
    fun `fitting takes the widest of the pages that share a frame`() = runBlocking {
        val state = CropState(List(4) { Size(600f, 800f) })
        val content = listOf(CropMargins(0.2f, 0.1f, 0.1f, 0.3f), CropMargins(0.1f, 0.2f, 0.2f, 0.2f), null, CropMargins(0.1f, 0.3f, 0.3f, 0.3f))
        state.fit { content[it] }
        assertEquals(CropMargins(0.1f, 0.1f, 0.1f, 0.2f), state.frame(2))
        state.share = CropShare.SIDES
        state.fit { content[it] }
        assertEquals(content[0], state.frame(0))
        assertEquals(CropMargins(0.1f, 0.2f, 0.2f, 0.2f), state.frame(3))
        // With a shape, the frame grows around the content and never cuts into it.
        state.share = CropShare.SAME
        state.shape = CropShape.PAGE
        state.fit { content[it] }
        state.frame(0).let { assertTrue(it.left <= 0.1001f && it.top <= 0.1001f && it.right <= 0.1001f && it.bottom <= 0.2001f) }
    }

    @Test
    fun `content is found on paper of any colour, and a speck is not content`() {
        for ((paper, ink) in listOf(0xFFFFFFFF to 0xFF000000, 0xFF202020 to 0xFFE0E0E0)) {
            val pixels = IntArray(200 * 300) { paper.toInt() }
            for (y in 60 until 90) for (x in 50 until 150) pixels[y * 200 + x] = ink.toInt()
            pixels[290 * 200 + 5] = ink.toInt()
            val found = CropPages.contentOf(pixels, 200, 300)!!
            assertEquals(0.25f, found.left, 0.03f)
            assertEquals(0.2f, found.top, 0.03f)
            assertEquals(0.25f, found.right, 0.03f)
            assertEquals(0.7f, found.bottom, 0.03f)
        }
        assertNull(CropPages.contentOf(IntArray(100 * 100) { -1 }, 100, 100))
    }

    // The file

    /** "Private note" at the top left, "The main text" in the middle. */
    private fun source(rotation: Int = 0, note: Boolean = true): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            repeat(2) {
                val page = PDPage(PDRectangle(600f, 800f)).apply { this.rotation = rotation }
                document.addPage(page)
                PDPageContentStream(document, page).use { cs ->
                    fun put(text: String, x: Float, y: Float) {
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA, 14f)
                        cs.newLineAtOffset(x, y)
                        cs.showText(text)
                        cs.endText()
                    }
                    if (note) put("Private note", 20f, 770f)
                    put("The main text", 250f, 400f)
                }
            }
            document.save(file)
        }
    }

    private val writer = CropWriter(context) { file, index, scale -> PDDocument.load(file).use { PDFRenderer(it).renderImage(index, scale) } }
    private val frame = CropMargins(0.1f, 0.2f, 0.3f, 0.1f)

    private fun crop(source: File, frames: Map<Int, CropMargins>, forGood: Boolean = false, turned: Map<Int, Int> = emptyMap()): File =
        folder.newFile().also { runBlocking { writer.crop(source, it, frames, forGood, turned) } }

    private fun text(file: File) = PDDocument.load(file).use { PDFTextStripper().getText(it) }

    @Test
    fun `only the chosen page is cropped, and what is hidden can be brought back`() {
        val cropped = crop(source(), mapOf(1 to frame))
        PDDocument.load(cropped).use { document ->
            assertEquals(600f, document.getPage(0).cropBox.width, 0.1f)
            document.getPage(1).cropBox.let {
                assertEquals(60f, it.lowerLeftX, 0.1f)
                assertEquals(80f, it.lowerLeftY, 0.1f)
                assertEquals(360f, it.width, 0.1f)
                assertEquals(560f, it.height, 0.1f)
            }
            assertEquals(setOf(1), CropWriter.hidden(document))
        }
        val back = folder.newFile()
        runBlocking { CropWriter.uncover(cropped, back) }
        PDDocument.load(back).use { assertEquals(800f, it.getPage(1).cropBox.height, 0.1f) }
    }

    @Test
    fun `a turned page is cropped on the sides that are seen`() {
        // Turned by the file, or so far only on the screen: it is the same page to look at.
        for ((file, turned) in listOf(source(90) to emptyMap(), source(0) to mapOf(0 to 90))) {
            PDDocument.load(crop(file, mapOf(0 to frame), turned = turned)).use { document ->
                val box = document.getPage(0).cropBox
                // Clockwise, the left of the page is on top: 20% of it go, and from the bottom, which is left now, 10%.
                assertEquals(120f, box.lowerLeftX, 0.1f)
                assertEquals(80f, box.lowerLeftY, 0.1f)
                assertEquals(600f * 0.7f, box.width, 0.1f)
                assertEquals(800f * 0.6f, box.height, 0.1f)
            }
        }
    }

    @Test
    fun `deleted edges are gone from the file, and the rest can be searched`() {
        val file = source()
        assertTrue("Private note" in text(crop(file, mapOf(0 to frame, 1 to frame))) || PDDocument.load(crop(file, mapOf(0 to frame))).use { String(it.getPage(0).contents.readBytes(), Charsets.ISO_8859_1).contains("Private") })
        val gone = crop(file, mapOf(0 to frame, 1 to frame), forGood = true)
        PDDocument.load(gone).use { document ->
            assertTrue(CropWriter.hidden(document).isEmpty())
            document.pages.forEach { page ->
                assertFalse(String(page.contents.readBytes(), Charsets.ISO_8859_1).contains("Private"))
                PageGeometry.of(page).let { assertEquals(360f / 560f, it.width / it.height, 0.01f) }
            }
        }
        assertFalse("Private" in text(gone))
        assertTrue("main" in text(gone))
    }

    @Test
    fun `a page with empty edges stays sharp when they are deleted`() {
        PDDocument.load(crop(source(note = false), mapOf(0 to frame), forGood = true)).use { document ->
            val page = document.getPage(0)
            assertEquals(360f, page.mediaBox.width, 0.1f)
            assertTrue(String(page.contents.readBytes(), Charsets.ISO_8859_1).contains("The main text"))
            assertFalse(page.resources.xObjectNames.any())
        }
    }

    @Test
    fun `the pages of a PDF are measured, drawn and closed`() = runBlocking {
        val pages = CropPages.open(crop(source(), mapOf(1 to frame)), mapOf(0 to 90))
        assertEquals(listOf(Size(800f, 600f), Size(360f, 560f)), pages.sizes.map { Size(Math.round(it.width).toFloat(), Math.round(it.height).toFloat()) })
        assertEquals(setOf(1), pages.hidden)
        val picture: Bitmap = pages.picture(0, 400)!!
        assertEquals(400, picture.width)
        assertNotNull(pages.content(0))
        pages.close()
        assertNull(pages.picture(0, 400))
    }
}
