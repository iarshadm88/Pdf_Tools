package com.yourname.pdftoolkit

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.StoredDocument
import com.yourname.pdftoolkit.ui.screens.AnnotationStroke
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.PdfViewerUiState
import com.yourname.pdftoolkit.ui.screens.PdfViewerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * The viewer with real files, made here. The earlier version of this test read sample PDFs
 * that are not in the repository, so it passed without checking anything.
 */
@RunWith(RobolectricTestRunner::class)
class EncryptedPdfViewerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setup() {
        TestFiles.resetFileProvider()
        PDFBoxResourceLoader.init(context)
    }

    private fun document(password: String?): StoredDocument {
        val file = File(context.filesDir, "${System.nanoTime()}.pdf")
        PDDocument().use { pdf ->
            repeat(3) { pdf.addPage(PDPage()) }
            if (password != null) pdf.protect(
                StandardProtectionPolicy("owner", password, AccessPermission()).apply { encryptionKeyLength = 128 }
            )
            pdf.save(file)
        }
        return runBlocking { OpenDocumentStore.import(context, Uri.fromFile(file), "Payslip.pdf")!! }
    }

    private fun PdfViewerViewModel.settled(): PdfViewerUiState {
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idle()
            uiState.value.let { if (it !is PdfViewerUiState.Loading && it !is PdfViewerUiState.Idle) return it }
            Thread.sleep(25)
        }
        return uiState.value
    }

    private fun opened(document: StoredDocument) = PdfViewerViewModel().also {
        it.open(context, document)
        it.settled()
    }

    @Test
    fun `asks for the password, says when it is wrong, and opens with the right one`() {
        val viewModel = opened(document("secret123"))
        assertEquals(PdfViewerUiState.PasswordRequired(isIncorrect = false), viewModel.uiState.value)
        viewModel.unlock(context, "nope")
        assertEquals(PdfViewerUiState.PasswordRequired(isIncorrect = true), viewModel.settled())
        viewModel.unlock(context, "secret123")
        assertEquals(PdfViewerUiState.Loaded(3), viewModel.settled())
        assertTrue(viewModel.isLocked.value)
    }

    @Test
    fun `tools get a version they can read, under the real name`() {
        val viewModel = opened(document("secret123"))
        viewModel.unlock(context, "secret123")
        viewModel.settled()
        val file = runBlocking { viewModel.currentFile(context) }
        assertEquals("Payslip.pdf", file.name)
        PDDocument.load(file).use { assertFalse(it.isEncrypted) }
    }

    @Test
    fun `an unchanged PDF is handed over as it is`() {
        val stored = document(null)
        val viewModel = opened(stored)
        assertTrue(viewModel.isUntouched())
        assertEquals(stored.file, runBlocking { viewModel.currentFile(context) })
    }

    @Test
    fun `rotating shows in the file handed to tools, not in the original, and can be undone`() {
        val stored = document(null)
        val viewModel = opened(stored)
        runBlocking { viewModel.rotatePages(setOf(1), 90) }
        val file = runBlocking { viewModel.currentFile(context) }
        assertEquals("Payslip.pdf", file.name)
        PDDocument.load(file).use { assertEquals(listOf(0, 90, 0), it.pages.map { page -> page.rotation }) }
        PDDocument.load(stored.file).use { assertEquals(listOf(0, 0, 0), it.pages.map { page -> page.rotation }) }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(viewModel.hasUnsavedChanges.value)

        runBlocking { viewModel.rotatePages(setOf(1), -90) }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(viewModel.isUntouched())
        assertFalse(viewModel.hasUnsavedChanges.value)
    }

    @Test
    fun `coming back from a tool keeps the page and the drawings`() {
        val stored = document(null)
        val viewModel = opened(stored)
        viewModel.addAnnotation(AnnotationStroke(0, AnnotationTool.MARKER, Color.Red, listOf(Offset(0.1f, 0.1f)), 0.01f))
        viewModel.open(context, stored)
        viewModel.settled()
        assertEquals(1, viewModel.annotations.value.size)
    }
}
