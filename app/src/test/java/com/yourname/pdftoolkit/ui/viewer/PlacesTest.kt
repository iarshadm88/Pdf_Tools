package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.yourname.pdftoolkit.ui.screens.AnnotationStroke
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.TextNote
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

/** Contents, marks, attached files and links: what leads somewhere in a PDF, or out of it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacesTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun again(document: PDDocument): PDDocument = folder.newFile().let { document.save(it); document.close(); PDDocument.load(it) }

    // region Contents

    private fun lines(document: PDDocument) = Chapters.read(document).map { "${"-".repeat(it.level)}${it.title} ${it.page + 1}" }

    private fun withContents() = PDDocument().apply {
        repeat(10) { addPage(PDPage()) }
        fun item(name: String, page: Int?) = PDOutlineItem().apply { title = name; if (page != null) destination = PDPageFitDestination().apply { this.page = getPage(page - 1) } }
        documentCatalog.documentOutline = PDDocumentOutline().apply {
            addLast(item("House", 1).apply { addLast(item("Garden", 2)); addLast(item("Shed", 3)); openNode() })
            addLast(item("Our website", null).apply { action = PDActionURI().apply { uri = "https://example.com" } })
            addLast(item("Rent", 5).apply { addLast(item("When", 6)); closeNode() })
            addLast(item("End", 9))
            openNode()
        }
    }

    @Test
    fun `chapters are added in their place, renamed and removed, and the rest stays`() {
        var pdf = withContents()
        fun change(change: ChapterChange) { Chapters.change(pdf, change); pdf = again(pdf) }
        assertEquals(listOf("House 1", "-Garden 2", "-Shed 3", "Rent 5", "-When 6", "End 9"), lines(pdf))
        change(ChapterChange.Add("  Neighbours \n", 6))
        assertEquals(listOf("House 1", "-Garden 2", "-Shed 3", "Rent 5", "-When 6", "Neighbours 7", "End 9"), lines(pdf))
        change(ChapterChange.Rename(1, "The garden and पेड़"))
        change(ChapterChange.Remove(3))
        assertEquals(listOf("House 1", "-The garden and पेड़ 2", "-Shed 3", "Neighbours 7", "End 9"), lines(pdf))
        // The line that leads to a website is not in our list, and still in the PDF.
        val all = pdf.documentCatalog.documentOutline.children().map { it.title }
        assertEquals(listOf("House", "Our website", "Neighbours", "End"), all)
        assertEquals("House is open with two lines under it", 6, pdf.documentCatalog.documentOutline.openCount)
        change(ChapterChange.Remove(2))
        assertEquals(listOf("House 1", "-The garden and पेड़ 2", "Neighbours 7", "End 9"), lines(pdf))
        pdf.close()
    }

    @Test
    fun `contents can begin from nothing and go back to nothing`() {
        var pdf = PDDocument().apply { repeat(3) { addPage(PDPage()) } }
        Chapters.change(pdf, ChapterChange.Add("Second", 1))
        Chapters.change(pdf, ChapterChange.Add("First", 0))
        pdf = again(pdf)
        assertEquals(listOf("First 1", "Second 2"), lines(pdf))
        repeat(2) { Chapters.change(pdf, ChapterChange.Remove(0)) }
        pdf = again(pdf)
        assertEquals(emptyList<String>(), lines(pdf))
        assertNull(pdf.documentCatalog.documentOutline)
        assertThrows(IllegalArgumentException::class.java) { Chapters.change(pdf, ChapterChange.Add("  ", 0)) }
        pdf.close()
    }

    // endregion

    // region Attached files

    @Test
    fun `attached files are listed once each and come out whole`() {
        val pdf = PDDocument().apply { repeat(2) { addPage(PDPage()) } }
        fun file(name: String, bytes: ByteArray) = PDComplexFileSpecification().apply {
            file = name; fileUnicode = name
            embeddedFile = PDEmbeddedFile(pdf, bytes.inputStream()).apply { size = bytes.size }
        }
        val data = ByteArray(70_000) { (it * 7).toByte() }
        val both = file("factur-x.xml", "<invoice/>".toByteArray())
        pdf.documentCatalog.names = PDDocumentNameDictionary(pdf.documentCatalog).apply {
            embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { names = mapOf("a" to both, "b" to file("..\\..\\evil/.photo: one.jpg", data)) }
        }
        pdf.getPage(1).annotations = listOf(PDAnnotationFileAttachment().apply { file = both; rectangle = PDRectangle(10f, 10f, 20f, 20f) }, PDAnnotationFileAttachment().apply { file = file("pinned", byteArrayOf(1, 2)); rectangle = PDRectangle(50f, 10f, 20f, 20f) })
        again(pdf).use { saved ->
            val found = Attachments.list(saved)
            assertEquals(listOf("factur-x.xml", "photo one.jpg", "pinned"), found.map { it.name })
            assertEquals(listOf(10L, 70_000L, 2L), found.map { it.size })
            assertEquals(listOf(null, null, 1), found.map { it.page })
            val target = File(folder.root, "out.bin")
            Attachments.copy(saved, 1, target)
            assertArrayEquals(data, target.readBytes())
        }
    }

    // endregion

    // region Links

    @Test
    fun `only addresses that are safe to hand on are links`() {
        assertEquals("https://example.com/a?b=c", WebLinks.address(" https://example.com/a?b=c\n"))
        assertEquals("http://example.com", WebLinks.address("HTTP://example.com".replace("HTTP", "Http")))
        assertEquals("https://www.example.com/rent", WebLinks.address("www.example.com/rent"))
        assertEquals("https://example.com:8080/x", WebLinks.address("example.com:8080/x"))
        assertEquals("mailto:ada@example.com", WebLinks.address("mailto:ada@example.com"))
        for (bad in listOf("javascript:alert(1)", "file:///sdcard/x", "content://media/1", "intent://x#Intent;end", "market://details", "next page", "", null, "//x")) assertNull(bad, WebLinks.address(bad))
    }

    // endregion

    // region Marks

    private fun words(rotation: Int) = folder.newFile().also { file ->
        PDDocument().use { document ->
            repeat(2) {
                val page = PDPage(PDRectangle(612f, 792f)).apply { this.rotation = rotation }
                document.addPage(page)
                PDPageContentStream(document, page).use { cs ->
                    cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 20f); cs.newLineAtOffset(100f, 600f); cs.showText("The rent is due on Friday"); cs.endText()
                }
            }
            document.save(file)
        }
    }

    private fun strokes(document: PDDocument): List<AnnotationStroke> {
        val geometry = PageGeometry.of(document.getPage(1))
        val chars = PageTextReader.read(document, 1, geometry).chars
        fun over(word: String): PageBox {
            val at = chars.joinToString("") { it.text }.indexOf(word)
            return chars.subList(at, at + word.length).map { it.box }.let { b -> PageBox(b.minOf { it.left }, b.minOf { it.top }, b.maxOf { it.right }, b.maxOf { it.bottom }) }
        }
        val rent = over("rent").let { AnnotationStroke(1, AnnotationTool.HIGHLIGHTER, Color(0xFFFFEE00), listOf(Offset(it.left, (it.top + it.bottom) / 2), Offset(it.right, (it.top + it.bottom) / 2)), 0.03f) }
        val aspect = geometry.height / geometry.width
        val due = lineOn(AnnotationTool.UNDERLINE, over("due"), aspect).let { AnnotationStroke(1, AnnotationTool.UNDERLINE, LineRed, listOf(it.from, it.to), it.width) }
        val friday = lineOn(AnnotationTool.STRIKETHROUGH, over("Friday"), aspect).let { AnnotationStroke(1, AnnotationTool.STRIKETHROUGH, LineRed, listOf(it.from, it.to), it.width) }
        return listOf(rent, due, friday)
    }

    @Test
    fun `marks are listed with their words, before and after saving`() {
        val source = words(0)
        val strokes = PDDocument.load(source).use(::strokes)
        val notes = mapOf(0 to listOf(TextNote("Ask about this", 0.5f, 0.2f)))
        val target = File(folder.root, "marked.pdf")
        runBlocking { PdfEditWriter(context).write(source, PdfEdits(strokes = strokes, notes = notes), target) }
        PDDocument.load(target).use { saved ->
            val text = PageTextReader.read(saved, 1, PageGeometry.of(saved.getPage(1)))
            for (marks in listOf(MarksList.drawn(strokes) { 792f / 612f }, MarksList.inPdf(saved))) assertEquals(
                listOf("HIGHLIGHT rent", "UNDERLINE due", "STRIKE Friday"), marks.map { "${it.kind} ${it.words(text)}" }
            )
            assertEquals(3, saved.getPage(1).annotations.size)
            assertTrue(saved.getPage(1).annotations.all { it.isPrinted })
        }
        assertEquals("Ask about this", MarksList.notes(notes).single().note)
    }

    @Test
    fun `a saved highlight looks as it did, also on a turned page`() {
        for (rotation in listOf(0, 90, 270)) {
            val source = words(rotation)
            val strokes = PDDocument.load(source).use(::strokes)
            val target = File(folder.root, "turned$rotation.pdf")
            runBlocking { PdfEditWriter(context).write(source, PdfEdits(strokes = strokes), target) }
            fun picture(file: File): Bitmap = PDDocument.load(file).use { PDFRenderer(it).renderImage(1, 1f) }
            val before = picture(source)
            val after = picture(target)
            for (stroke in strokes) {
                val middle = Offset((stroke.points[0].x + stroke.points[1].x) / 2, (stroke.points[0].y + stroke.points[1].y) / 2)
                val x = (middle.x * after.width).toInt()
                val y = (middle.y * after.height).toInt()
                assertNotEquals("${stroke.tool} at $rotation", before.getPixel(x, y), after.getPixel(x, y))
                // And nothing of it away from the words.
                val far = (y + after.height / 4).coerceAtMost(after.height - 1)
                assertEquals(before.getPixel(x, far), after.getPixel(x, far))
            }
        }
    }

    // endregion
}
