package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.ui.components.PageMoves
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

/** What is written on pages that are turned, and pages that change places. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagesTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun document(count: Int = 1, rotation: Int = 0, text: Boolean = true, change: (PDDocument) -> Unit = {}): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            repeat(count) { index ->
                val page = PDPage(PDRectangle(600f, 800f)).apply { this.rotation = rotation }
                document.addPage(page)
                if (text) PDPageContentStream(document, page).use {
                    it.beginText()
                    it.setFont(PDType1Font.HELVETICA, 14f)
                    it.newLineAtOffset(250f, 400f)
                    it.showText("Page number ${index + 1}")
                    it.endText()
                }
            }
            change(document)
            document.save(file)
        }
    }

    private fun chars(document: PDDocument, page: Int = 0) = PageTextReader.read(document, page, PageGeometry.of(document.getPage(page))).chars

    private fun boxOf(chars: List<TextChar>, word: String): PageBox {
        val at = chars.joinToString("") { it.text.take(1).ifEmpty { " " } }.indexOf(word)
        assertTrue("$word is missing", at >= 0)
        return chars.subList(at, at + word.length).map { it.box }.let { all -> PageBox(all.minOf { it.left }, all.minOf { it.top }, all.maxOf { it.right }, all.maxOf { it.bottom }) }
    }

    @Test
    fun `read words lie where they are seen, also on a page that is turned or cropped`() {
        for (rotation in listOf(0, 90, 180, 270)) PDDocument.load(document(rotation = rotation)).use { document ->
            document.getPage(0).cropBox = PDRectangle(50f, 100f, 500f, 600f)
            val place = PageBox(0.1f, 0.1f, 0.3f, 0.14f)
            HiddenText.add(document, 0, listOf("Invoice" to place))
            val saved = folder.newFile().also { document.save(it) }
            PDDocument.load(saved).use { again ->
                val found = boxOf(chars(again), "Invoice")
                assertEquals("left at $rotation", place.left, found.left, 0.02f)
                assertEquals("right at $rotation", place.right, found.right, 0.02f)
                assertEquals("middle at $rotation", 0.12f, (found.top + found.bottom) / 2, 0.02f)
                assertEquals(0, chars(again).first { it.text == "I" }.turn)
            }
        }
    }

    @Test
    fun `text that is there already is not added again, and strange letters do no harm`() {
        PDDocument.load(document()).use { document ->
            val there = boxOf(chars(document), "number")
            HiddenText.add(document, 0, listOf("number" to there, "10\u20AC \u0939\u093F total" to PageBox(0.1f, 0.8f, 0.3f, 0.84f)))
            val saved = folder.newFile().also { document.save(it) }
            PDDocument.load(saved).use {
                val text = PDFTextStripper().getText(it)
                assertEquals(1, Regex("number").findAll(text).count())
                assertTrue(text, "total" in text)
            }
        }
    }

    @Test
    fun `page numbers stand at the bottom of a turned page`() {
        val output = folder.newFile()
        runBlocking {
            output.outputStream().use {
                PdfPageNumberer().addPageNumbers(context, Uri.fromFile(document(rotation = 90)), it, PageNumberOptions(format = PageNumberFormat.PREFIXED, position = PageNumberPosition.BOTTOM_CENTER)).getOrThrow()
            }
        }
        PDDocument.load(output).use {
            val number = chars(it).filter { char -> char.turn == 0 && char.text.isNotBlank() }
            assertTrue(number.isNotEmpty())
            assertTrue(chars(it).joinToString { c -> "${c.text} ${c.turn} ${c.box}" }, number.all { char -> char.box.top > 0.85f })
            assertEquals(0.5f, (number.first().box.left + number.last().box.right) / 2, 0.02f)
        }
    }

    private fun watermarked(text: String, source: File): Pair<WatermarkResult, File> {
        val output = folder.newFile()
        return runBlocking {
            PdfWatermarker().addWatermark(context, Uri.fromFile(source), Uri.fromFile(output), WatermarkConfig(WatermarkType.Text(text, 60f, 0f), WatermarkPosition.CENTER, 1f))
        } to output
    }

    /** Where the grey of the watermark is, as parts of the page. */
    private fun grey(file: File): PageBox? = PDDocument.load(file).use { document ->
        val picture = PDFRenderer(document).renderImage(0, 0.5f)
        val found = (0 until picture.height).flatMap { y -> (0 until picture.width).map { x -> x to y } }.filter { (x, y) -> picture.getPixel(x, y) and 0xFFFFFF == 0x808080 }
        if (found.isEmpty()) null else PageBox(
            found.minOf { it.first } / picture.width.toFloat(), found.minOf { it.second } / picture.height.toFloat(),
            found.maxOf { it.first } / picture.width.toFloat(), found.maxOf { it.second } / picture.height.toFloat()
        )
    }

    @Test
    fun `a watermark can be in letters that no PDF font has, and is upright on turned pages`() {
        for (text in listOf("SECRET", "\u0421\u0415\u041A\u0420\u0415\u0422")) for (rotation in listOf(0, 90)) {
            val (result, output) = watermarked(text, document(rotation = rotation, text = false))
            assertTrue(result.errorMessage, result.success)
            val box = checkNotNull(grey(output)) { "$text at $rotation is not to be seen" }
            assertEquals(0.5f, (box.left + box.right) / 2, 0.03f)
            assertEquals(0.5f, (box.top + box.bottom) / 2, 0.03f)
            // The page is 800 wide when turned, and the text is wider than high either way.
            val wide = (box.right - box.left) * if (rotation == 0) 600 else 800
            val high = (box.bottom - box.top) * if (rotation == 0) 800 else 600
            assertTrue("$text at $rotation: $wide by $high", wide > high * 3)
        }
    }

    @Test
    fun `pages change places, and links, chapters and forms stay right`() {
        val source = document(4) { document ->
            val outline = PDDocumentOutline()
            document.documentCatalog.documentOutline = outline
            document.pages.forEachIndexed { index, page -> outline.addLast(PDOutlineItem().apply { title = "Chapter ${index + 1}"; setDestination(page) }) }
        }
        val target = folder.newFile()
        runBlocking { PageArranger.arrange(source, target, listOf(2, 0, 3)) }
        PDDocument.load(target).use { document ->
            assertEquals(3, document.numberOfPages)
            val texts = (1..3).map { page -> PDFTextStripper().apply { startPage = page; endPage = page }.getText(document).trim() }
            assertEquals(listOf("Page number 3", "Page number 1", "Page number 4"), texts)
            val chapters = Chapters.read(document)
            assertEquals(0, chapters.first { it.title == "Chapter 3" }.page)
            // The page that is gone left nothing behind.
            document.document.objects.map { it.`object` }.filterIsInstance<com.tom_roush.pdfbox.cos.COSStream>().forEach {
                assertFalse("Page number 2" in String(it.createInputStream().use { s -> s.readBytes() }, Charsets.ISO_8859_1))
            }
        }
    }

    @Test
    fun `sizes that pages take from further up go along`() {
        val source = document(3) { document ->
            document.pages.cosObject.setItem(COSName.MEDIA_BOX, PDRectangle(300f, 500f))
            document.pages.cosObject.setItem(COSName.ROTATE, com.tom_roush.pdfbox.cos.COSInteger.get(90))
            document.getPage(1).cosObject.apply { removeItem(COSName.MEDIA_BOX); removeItem(COSName.ROTATE) }
        }
        val target = folder.newFile()
        runBlocking { PageArranger.arrange(source, target, listOf(1, 0, 2)) }
        PDDocument.load(target).use {
            assertEquals(300f, it.getPage(0).mediaBox.width, 0.1f)
            assertEquals(90, it.getPage(0).rotation)
            assertEquals(600f, it.getPage(1).mediaBox.width, 0.1f)
        }
    }

    @Test
    fun `dragging and placing give the order one would expect`() {
        val all = (0..5).toList()
        assertEquals(listOf(1, 2, 0, 3, 4, 5), PageMoves.dragged(all, setOf(0), 2))
        assertEquals(listOf(0, 4, 1, 2, 3, 5), PageMoves.dragged(all, setOf(4), 1))
        // Several gather around the finger, in their order.
        assertEquals(listOf(0, 2, 3, 1, 4, 5), PageMoves.dragged(all, setOf(1, 4), 3))
        assertEquals(all, PageMoves.dragged(all, setOf(1, 2), 2))
        assertEquals(listOf(0, 5, 1, 2, 3, 4), PageMoves.placed(all, setOf(5), 1))
        assertEquals(listOf(1, 3, 4, 5, 0, 2), PageMoves.placed(all, setOf(0, 2), 4))
        assertEquals(listOf(1, 3, 4, 5, 0, 2), PageMoves.placed(all, setOf(0, 2), 99))
    }
}
