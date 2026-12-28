package com.yourname.pdftoolkit.ui.forms

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.domain.operations.PdfFlattener
import com.yourname.pdftoolkit.domain.operations.FlattenConfig
import com.yourname.pdftoolkit.domain.operations.PdfColorInverter
import com.yourname.pdftoolkit.domain.operations.PdfFormFiller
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
class FormTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun form(rotation: Int = 0): File = folder.newFile().also { TestFiles.form(it, rotation) }
    private fun open(file: File) = runBlocking { PdfForm.open(context, Uri.fromFile(file)) }

    @Test
    fun `fields are found where they are seen, in reading order, with their names for people`() {
        val form = open(form())
        assertEquals(listOf("Text_14b", "Text_15", "Plan", "News", "Way", "Way", "Remarks"), form.places.map { it.field })
        assertEquals("Full name", form.places[0].label)
        assertNull(form.places[1].label)
        assertEquals(12, form.places[1].longest)
        assertEquals(listOf("Monthly", "Yearly"), form.places[2].options)
        assertEquals(listOf("Post", "Mail"), form.places.filter { it.field == "Way" }.map { it.option })
        assertEquals(170f / 595.3f, form.places[0].box.left, 0.01f)
        assertEquals(1f - 720f / 841.9f, form.places[0].box.top, 0.01f)
        assertTrue(form.places.last().isMultiline)
        // On its side, the first field stands upright near the right edge.
        val turned = open(form(rotation = 90)).places.first { it.field == "Text_14b" }.box
        assertTrue(turned.bottom - turned.top > turned.right - turned.left)
    }

    private fun filled(changed: Map<String, String>, fixed: Boolean = false): Pair<Int, File> {
        val source = form()
        val output = folder.newFile()
        val result = runBlocking { PdfFormFiller().fillForm(context, Uri.fromFile(source), Uri.fromFile(output), open(source).written(changed), fixed) }
        assertTrue(result.errorMessage, result.success)
        return result.fieldsUpdated to output
    }

    @Test
    fun `what is filled in is in the PDF`() {
        val (count, output) = filled(mapOf("Text_14b" to "Arshad", "News" to PdfForm.ON, "Way" to "Mail", "Plan" to "Yearly", "Remarks" to "One\nTwo"))
        assertEquals(5, count)
        PDDocument.load(output).use { document ->
            val form = document.documentCatalog.acroForm
            assertEquals("Arshad", form.getField("Text_14b").valueAsString)
            assertTrue((form.getField("News") as PDCheckBox).isChecked)
            assertEquals("Mail", form.getField("Way").valueAsString)
            assertTrue("Yearly" in form.getField("Plan").valueAsString)
        }
        // Drawn as well, so that every app shows it, and still there when it becomes part of the page.
        val (_, fixed) = filled(mapOf("Text_14b" to "Arshad"), fixed = true)
        PDDocument.load(fixed).use { assertTrue("Arshad" in com.tom_roush.pdfbox.text.PDFTextStripper().getText(it)) }
        // And it is there again when the form is opened once more.
        assertEquals("Arshad", open(output).values["Text_14b"])
        assertEquals("Mail", open(output).values["Way"])
    }

    @Test
    fun `a field that cannot take the letters is counted as missing`() {
        val (count, output) = filled(mapOf("Text_14b" to "\u0627\u0631\u0634\u062F", "Text_15" to "123"))
        assertEquals(1, count)
        assertEquals("", open(output).values["Text_14b"])
    }

    @Test
    fun `only what has changed is written`() {
        val state = FormState(open(form()))
        assertTrue(state.changed.isEmpty())
        state.values["Text_15"] = "12"
        assertEquals(mapOf("Text_15" to "12"), state.changed)
        state.choose(0)
        state.step(1)
        assertEquals(1, state.current)
        state.step(-5)
        assertEquals(1, state.current)
    }

    @Test
    fun `a turned page keeps its shape when it becomes a picture or is inverted`() {
        val flat = folder.newFile()
        val result = runBlocking { PdfFlattener().flattenPdf(context, Uri.fromFile(form(rotation = 90)), Uri.fromFile(flat), FlattenConfig(rasterizeContent = true)) {} }
        assertTrue(result.errorMessage, result.success)
        val inverted = folder.newFile()
        runBlocking { inverted.outputStream().use { PdfColorInverter.invertPdf(context, Uri.fromFile(form(rotation = 90)), it) }.getOrThrow() }
        for (file in listOf(flat, inverted)) PDDocument.load(file).use { document ->
            val page = document.getPage(0)
            val shape = com.yourname.pdftoolkit.ui.viewer.PageGeometry.of(page)
            assertEquals(841.9f, shape.width, 1f)
            assertEquals(595.3f, shape.height, 1f)
        }
    }
}
