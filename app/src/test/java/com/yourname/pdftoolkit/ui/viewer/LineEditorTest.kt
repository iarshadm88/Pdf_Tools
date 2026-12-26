package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Changing words inside a PDF: the old ones are gone, the new ones sit in their place, the rest stays put. */
@RunWith(RobolectricTestRunner::class)
class LineEditorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun PDPageContentStream.put(text: String, x: Float, y: Float, font: PDFont = PDType1Font.HELVETICA, size: Float = 12f) {
        beginText()
        setFont(font, size)
        newLineAtOffset(x, y)
        showText(text)
        endText()
    }

    private fun source(rotation: Int = 0): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            val page = PDPage().apply { this.rotation = rotation }
            document.addPage(page)
            PDPageContentStream(document, page).use { cs ->
                cs.put("Agreement with Mr Sharma of 14 March", 72f, 700f, PDType1Font.TIMES_ROMAN, 14f)
                listOf("12,500.00", "950.00", "13,450.00").forEachIndexed { row, amount ->
                    cs.put("Item $row", 72f, 600f - 20 * row)
                    cs.put(amount, 500f - PDType1Font.HELVETICA.getStringWidth(amount) / 1000f * 12f, 600f - 20 * row)
                }
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 20f)
                cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(30.0), 200f, 300f))
                cs.showText("Slanted 55")
                cs.endText()
            }
            document.save(file)
        }
    }

    private fun lines(file: File) = PDDocument.load(file).use { LineReader.read(it, 0).lines }

    private fun change(file: File, from: String, to: String): File = folder.newFile().also { target ->
        PDDocument.load(file).use { document ->
            val lines = LineReader.read(document, 0).lines
            val number = lines.indexOfFirst { from in it.text }
            LineEditor(document, SpareFonts.of(context)).replace(0, number, lines[number].text, lines[number].text.replace(from, to))
            document.save(target)
        }
    }

    @Test
    fun `only the changed line changes, and the old words are gone from the file`() {
        val before = source()
        val after = change(before, "Mr Sharma", "Ms Quigley-Rao")
        val old = lines(before)
        val new = lines(after)
        assertTrue(new.any { it.text == "Agreement with Ms Quigley-Rao of 14 March" })
        assertEquals(old.size, new.size)
        old.zip(new).filter { (a, _) -> "Sharma" !in a.text }.forEach { (a, b) ->
            assertEquals(a.text, b.text)
            assertEquals(a.start, b.start, 0.05f)
            assertEquals(a.across, b.across, 0.05f)
        }
        PDDocument.load(after).use {
            assertFalse(PDFTextStripper().getText(it).contains("Sharma"))
            assertFalse(String(it.getPage(0).contents.readBytes(), Charsets.ISO_8859_1).contains("Sharma"))
        }
    }

    @Test
    fun `amounts stay lined up on the right`() {
        val before = source()
        val after = lines(change(before, "950.00", "1,00,950.00"))
        val right = lines(before).first { it.text == "12,500.00" }.end
        assertEquals(right, after.first { it.text == "1,00,950.00" }.end, 0.3f)
    }

    @Test
    fun `text at an angle and on a turned page keeps its angle and its start`() {
        listOf(0, 90, 270).forEach { rotation ->
            val before = source(rotation)
            val after = lines(change(before, "55", "7"))
            val old = lines(before).first { "Slanted" in it.text }
            val new = after.first { it.text == "Slanted 7" }
            assertEquals(old.start, new.start, 0.05f)
            assertEquals(old.first.alongY, new.first.alongY, 0.01f)
            assertTrue(new.end < old.end)
        }
    }

    @Test
    fun `a line can be changed again, and removed`() {
        val twice = change(change(source(), "14 March", "2 May"), "2 May", "3 June")
        assertTrue(lines(twice).any { it.text == "Agreement with Mr Sharma of 3 June" })
        val without = lines(change(twice, "Agreement with Mr Sharma of 3 June", ""))
        assertEquals(lines(twice).size - 1, without.size)
    }

    @Test
    fun `accents work, and what cannot be written is refused`() {
        assertTrue(lines(change(source(), "Sharma", "Zoë Łukasz")).any { "Zoë Łukasz" in it.text })
        fun reason(text: String) = try {
            change(source(), "Sharma", text)
            null
        } catch (e: CannotEditException) {
            e.reason
        }
        assertEquals(CannotEditException.Reason.SCRIPT, reason("शर्मा"))
        assertEquals(CannotEditException.Reason.LETTER, reason("\uE123"))
    }

    @Test
    fun `a tap finds the nearest line within reach`() {
        val page = androidx.compose.ui.geometry.Size(400f, 600f)
        val lines = listOf(LineOnPage(0, 0, "One", PageBox(0.1f, 0.1f, 0.5f, 0.12f)), LineOnPage(0, 1, "Two", PageBox(0.1f, 0.14f, 0.5f, 0.16f)))
        fun at(x: Float, y: Float) = lineAt(androidx.compose.ui.geometry.Offset(x, y), lines, page, 20f)?.text
        assertEquals("One", at(0.2f, 0.11f))
        assertEquals("Two", at(0.2f, 0.135f))
        assertNull(at(0.2f, 0.5f))
    }
}
