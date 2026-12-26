package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.yourname.pdftoolkit.ui.screens.AnnotationStroke
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.PdfRedactionBox
import com.yourname.pdftoolkit.ui.screens.TextNote
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PdfEditWriterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val writer = PdfEditWriter(context) { _, _, scale ->
        Bitmap.createBitmap((612 * scale).toInt(), (792 * scale).toInt(), Bitmap.Config.ARGB_8888)
    }

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    /** Two pages, each with "Account SECRET1234 closed" near the top and "Total due" lower down. */
    private fun source(rotation: Int = 0): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            repeat(2) {
                val page = PDPage(PDRectangle(612f, 792f)).apply { this.rotation = rotation }
                document.addPage(page)
                PDPageContentStream(document, page).use { cs ->
                    listOf(100f to 700f to "Account SECRET1234 closed", 100f to 300f to "Total due").forEach { (at, text) ->
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA, 14f)
                        cs.newLineAtOffset(at.first, at.second)
                        cs.showText(text)
                        cs.endText()
                    }
                }
            }
            document.save(file)
        }
    }

    private fun boxOver(document: PDDocument, page: Int, word: String): PageBox {
        val chars = PageTextReader.read(document, page, PageGeometry.of(document.getPage(page))).chars
        val at = chars.joinToString("") { it.text }.indexOf(word)
        assertTrue("'$word' not found", at >= 0)
        val boxes = chars.subList(at, at + word.length).map { it.box }
        return PageBox(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    }

    private fun text(document: PDDocument, page: Int) =
        PageTextReader.read(document, page, PageGeometry.of(document.getPage(page))).chars.joinToString("") { it.text }

    private fun write(source: File, edits: PdfEdits) = File(folder.root, "out-${System.nanoTime()}.pdf").also {
        runBlocking { writer.write(source, edits, it) }
    }

    @Test
    fun `redacted words are gone from the file, and the rest can still be found`() {
        val source = source()
        val box = PDDocument.load(source).use { boxOver(it, 0, "SECRET1234") }
        val out = write(source, PdfEdits(redactions = listOf(
            PdfRedactionBox(pageIndex = 0, left = box.left, top = box.top, right = box.right, bottom = box.bottom)
        )))
        PDDocument.load(out).use { document ->
            val first = text(document, 0)
            assertFalse(first, first.contains("SECRET") || first.contains("1234"))
            assertTrue(first, first.contains("Account"))
            assertTrue(first, first.contains("closed"))
            assertTrue(first, first.contains("Total"))
            assertTrue(first, first.contains(PdfEditWriter.REDACTED_TEXT))
            // The other page is untouched.
            assertTrue(text(document, 1).contains("SECRET1234"))

            // Not in any stream or string that belongs to the redacted page either.
            val pageOne = document.getPage(0)
            pageOne.contentStreams.forEach {
                val content = it.cosObject.createInputStream().use { s -> String(s.readBytes(), Charsets.ISO_8859_1) }
                assertFalse(content.contains("SECRET"))
            }
            val both = document.document.objects.count { item ->
                val stream = item.`object` as? COSStream ?: return@count false
                stream.createInputStream().use { s -> String(s.readBytes(), Charsets.ISO_8859_1) }.contains("SECRET1234")
            }
            assertEquals("Only page 2 may still hold the words", 1, both)
        }
    }

    @Test
    fun `redaction covers the right words on a rotated page`() {
        val source = source(rotation = 90)
        val edits = PDDocument.load(source).use { boxOver(it, 0, "SECRET1234") }.let {
            PdfEdits(redactions = listOf(
                PdfRedactionBox(pageIndex = 0, left = it.left, top = it.top, right = it.right, bottom = it.bottom)
            ))
        }
        PDDocument.load(write(source, edits)).use {
            val first = text(it, 0)
            assertFalse(first, first.contains("SECRET"))
            assertTrue(first.contains("Total"))
        }
    }

    @Test
    fun `rotation changes only the chosen page and keeps its text`() {
        PDDocument.load(write(source(), PdfEdits(rotations = mapOf(1 to 90)))).use {
            assertEquals(0, it.getPage(0).rotation)
            assertEquals(90, it.getPage(1).rotation)
            assertTrue(text(it, 1).contains("Total due"))
        }
    }

    @Test
    fun `drawing on a rotated page keeps its text`() {
        val stroke = AnnotationStroke(0, AnnotationTool.MARKER, Color.Red, listOf(Offset(0.1f, 0.1f), Offset(0.5f, 0.1f)), 0.01f)
        PDDocument.load(write(source(), PdfEdits(strokes = listOf(stroke), rotations = mapOf(0 to 270)))).use {
            assertEquals(270, it.getPage(0).rotation)
            assertTrue(text(it, 0).contains("SECRET1234"))
        }
    }

    @Test
    fun `notes come back in the same place after saving, on a rotated page too`() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val out = write(source(rotation), PdfEdits(notes = mapOf(0 to listOf(TextNote("Check this", 0.3f, 0.4f)))))
            PDDocument.load(out).use { document ->
                val page = document.getPage(0)
                val rect = page.annotations.single().rectangle
                val box = PageGeometry.of(page).boxFromPage(rect.lowerLeftX, rect.lowerLeftY, rect.upperRightX, rect.upperRightY)
                assertEquals(0.3f, box.left, 1e-3f)
                assertEquals(0.4f, box.top, 1e-3f)
            }
        }
    }

    @Test
    fun `turning a page four times leaves nothing to save`() {
        val start = PdfEdits(strokes = listOf(
            AnnotationStroke(0, AnnotationTool.MARKER, Color.Red, listOf(Offset(0.1f, 0.2f)), 0.01f)
        ))
        var edits = start
        var aspect = 612f / 792f
        repeat(4) {
            edits = edits.rotated(0, 90, aspect)
            aspect = 1f / aspect
        }
        assertTrue(edits.rotations.isEmpty())
        assertEquals(0.1f, edits.strokes[0].points[0].x, 1e-5f)
        assertEquals(0.01f, edits.strokes[0].strokeWidth, 1e-6f)
    }

    @Test
    fun `a stamp and an underline are saved on the page, which keeps its text`() = runBlocking {
        val target = folder.newFile()
        writer.write(source(), PdfEdits(
            strokes = listOf(AnnotationStroke(0, AnnotationTool.UNDERLINE, Color.Red, listOf(Offset(0.1f, 0.2f), Offset(0.4f, 0.2f)), 0.003f)),
            texts = listOf(com.yourname.pdftoolkit.ui.screens.PdfTextOverlay(
                pageIndex = 0, x = 0.5f, y = 0.5f, text = "APPROVED", fontSizePt = 28f, color = Color.Green, isStamp = true
            ))
        ), target)
        PDDocument.load(target).use {
            assertTrue(text(it, 0).contains("APPROVED"))
            assertTrue(text(it, 0).contains("SECRET1234"))
            assertFalse(text(it, 1).contains("APPROVED"))
        }
    }

    @Test
    fun `a stamp keeps its angle and its place in the saved file, also on a turned page`() = runBlocking {
        listOf(0, 90).forEach { rotation ->
            val item = com.yourname.pdftoolkit.ui.screens.PdfTextOverlay(
                pageIndex = 0, x = 0.3f, y = 0.4f, text = "VOID", fontSizePt = 40f, color = Color.Red, isStamp = true, turn = 30f
            )
            val target = folder.newFile()
            writer.write(source(rotation), PdfEdits(texts = listOf(item)), target)
            PDDocument.load(target).use { document ->
                val letters = mutableListOf<com.tom_roush.pdfbox.text.TextPosition>()
                object : com.tom_roush.pdfbox.text.PDFTextStripper() {
                    override fun writeString(text: String, positions: MutableList<com.tom_roush.pdfbox.text.TextPosition>) {
                        letters += positions.filter { it.fontSizeInPt > 30f || it.fontSize > 30f }
                    }
                }.apply { startPage = 1; endPage = 1 }.getText(document)
                val matrix = letters.first { it.unicode == "V" }.textMatrix
                val degrees = Math.toDegrees(kotlin.math.atan2(matrix.shearY.toDouble(), matrix.scaleX.toDouble()))
                // Clockwise as seen: the page's own quarter turn is taken off again when it is shown.
                assertEquals(rotation - 30.0, degrees, 0.5)
                if (rotation == 0) {
                    val size = androidx.compose.ui.geometry.Size(612f, 792f)
                    val box = item.box(size)
                    val start = box.onPage(Offset(box.left + StampFrame.SIDE * 40f, box.top + StampFrame.BASELINE * 40f))
                    assertEquals(start.x, matrix.translateX, 0.5f)
                    assertEquals(792f - start.y, matrix.translateY, 0.5f)
                }
            }
        }
    }
}
