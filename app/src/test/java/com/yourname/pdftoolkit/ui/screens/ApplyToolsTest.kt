package com.yourname.pdftoolkit.ui.screens

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.StoredDocument
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** Tools change the PDF in the viewer, one after the other, and any of it can be taken back. */
@RunWith(RobolectricTestRunner::class)
class ApplyToolsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()
    private lateinit var viewer: PdfViewerViewModel
    private lateinit var stored: StoredDocument
    private var made = 0

    @Before
    fun setUp() {
        TestFiles.resetFileProvider()
        PDFBoxResourceLoader.init(context)
        OpenDocumentStore.root(context).deleteRecursively()
        stored = bring(pdf("Original", 3))
        viewer = open()
    }

    private fun pdf(word: String, pages: Int, password: String? = null) = File(context.filesDir, "made ${made++}.pdf").also { file ->
        PDDocument().use { doc ->
            repeat(pages) { index ->
                val page = PDPage().also(doc::addPage)
                PDPageContentStream(doc, page).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 20f); it.newLineAtOffset(80f, 600f); it.showText("$word ${index + 1}"); it.endText() }
            }
            password?.let { doc.protect(StandardProtectionPolicy(it, it, AccessPermission()).apply { encryptionKeyLength = 128 }) }
            doc.save(file)
        }
    }

    private fun bring(file: File) = runBlocking { OpenDocumentStore.import(context, Uri.fromFile(file), "Lease.pdf")!! }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            if (System.currentTimeMillis() > end) fail("Waited for: $what")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun pages(of: PdfViewerViewModel = viewer) = (of.uiState.value as? PdfViewerUiState.Loaded)?.totalPages

    private fun open(): PdfViewerViewModel = ViewModelProvider(store, ViewModelProvider.NewInstanceFactory())["${made++}", PdfViewerViewModel::class.java].also {
        it.open(context, stored)
        until("the PDF") { pages(it) != null }
        settle()
    }

    /** Lets what still runs in the background end. */
    private fun settle() = repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }

    private fun apply(word: String, pages: Int, said: String = word) = runBlocking { viewer.applyMade(context, pdf(word, pages), said) }
    private fun words(file: File? = viewer.currentFile()) = PDDocument.load(file!!).use { PDFTextStripper().getText(it) }
    private fun stroke() = AnnotationStroke(0, AnnotationTool.MARKER, Color.Red, listOf(Offset(0.1f, 0.1f), Offset(0.4f, 0.4f)), 4f)
    private fun lines() = File(stored.file.parentFile, "lines").walkTopDown().filter { it.name == "Lease.pdf" }.toList()

    @Test
    fun `one tool after the other, one undo each, and the file itself stays as it was`() {
        val before = stored.file.readBytes()
        viewer.addAnnotation(stroke())
        apply("Grey", 3)
        // What was drawn is in the new version now.
        assertTrue(viewer.annotations.value.isEmpty())
        apply("Halved", 6)
        assertEquals(6, pages())
        assertEquals(listOf("Grey", "Halved"), viewer.applied.value)
        assertTrue(words().startsWith("Halved 1"))
        until("unsaved") { viewer.hasUnsavedChanges.value }

        viewer.undoAnnotation(); settle()
        assertEquals(3, pages())
        assertTrue(words().startsWith("Grey 1"))
        viewer.undoAnnotation(); settle()
        assertEquals(1, viewer.annotations.value.size)
        assertTrue(words().startsWith("Original 1"))
        assertEquals(emptyList<String>(), viewer.applied.value)
        viewer.redoAnnotation(); viewer.redoAnnotation(); settle()
        assertEquals(6, pages())
        assertTrue(words().startsWith("Halved 1"))
        assertTrue(viewer.annotations.value.isEmpty())
        assertArrayEquals(before, stored.file.readBytes())
    }

    @Test
    fun `undo from the list takes back what came after it too, and one redo brings all of it back`() {
        listOf("One", "Two", "Three").forEach { apply(it, 3) }
        viewer.addAnnotation(stroke())
        viewer.undoApplied(1); settle()
        assertEquals(listOf("One"), viewer.applied.value)
        assertTrue(words().startsWith("One 1"))
        assertTrue(viewer.annotations.value.isEmpty())
        viewer.redoAnnotation(); settle()
        assertEquals(listOf("One", "Two", "Three"), viewer.applied.value)
        assertTrue(words().startsWith("Three 1"))
        assertEquals(1, viewer.annotations.value.size)
        viewer.undoApplied(0); settle()
        assertTrue(words().startsWith("Original 1"))
        until("nothing to save") { !viewer.hasUnsavedChanges.value }
    }

    @Test
    fun `turned pages are not turned again`() {
        runBlocking { viewer.rotatePages(listOf(0), 90) }
        assertTrue(viewer.turns.isNotEmpty())
        apply("Turned already", 3)
        assertTrue(viewer.turns.isEmpty())
        viewer.undoAnnotation(); settle()
        assertTrue(viewer.turns.isNotEmpty())
    }

    @Test
    fun `what does not open changes nothing`() {
        val broken = File(context.filesDir, "broken.pdf").apply { writeText("Not a PDF") }
        assertTrue(runCatching { runBlocking { viewer.applyMade(context, broken, "Broken") } }.isFailure)
        assertEquals(emptyList<String>(), viewer.applied.value)
        assertTrue(words().startsWith("Original 1"))
        assertTrue(lines().isEmpty())
        assertFalse(viewer.canUndo.value)
    }

    @Test
    fun `old versions do not pile up`() {
        repeat(14) { apply("Version $it", 3) }
        assertEquals(10, viewer.applied.value.size)
        assertEquals("Version 13", viewer.applied.value.last())
        assertTrue("${lines().size} versions", lines().size <= 11)
        repeat(10) { viewer.undoAnnotation(); settle() }
        assertTrue(words().startsWith("Version 3 1"))
        assertFalse(viewer.canUndo.value)
    }

    /** As after Android has stopped the app: nothing was cleared, and nobody has it open. */
    private fun stopped() {
        OpenDocumentStore.release(stored.key)
        viewer = open()
        until("the changes") { viewer.applied.value.isNotEmpty() || viewer.news.value != null }
    }

    @Test
    fun `changes come back after the app was stopped, and can be taken back`() {
        apply("One", 3); apply("Two", 2)
        stopped()
        assertEquals(2, pages())
        assertEquals(listOf("One", "Two"), viewer.applied.value)
        assertTrue(words().startsWith("Two 1"))
        until("unsaved") { viewer.hasUnsavedChanges.value }
        apply("Three", 2)
        viewer.undoAnnotation(); settle()
        assertTrue(words().startsWith("Two 1"))
        viewer.undoAnnotation(); settle()
        assertEquals(3, pages())
        assertTrue(words().startsWith("Original 1"))
    }

    @Test
    fun `nothing comes back once it was left or saved`() {
        apply("One", 3)
        val target = File(context.filesDir, "saved.pdf")
        viewer.saveCopy(context, Uri.fromFile(target))
        until("saved") { viewer.saveState.value is SaveState.Success }
        assertTrue(words(target).startsWith("One 1"))
        assertTrue(File(stored.file.parentFile, "lines").walkTopDown().none { it.name == OpenDocumentStore.CHANGES })
        viewer.addAnnotation(stroke())
        assertTrue(File(stored.file.parentFile, "lines").walkTopDown().none { it.name == OpenDocumentStore.CHANGES })
        store.clear()
        until("cleared") { lines().isEmpty() && !OpenDocumentStore.isInUse(stored.key) }
        viewer = open()
        assertEquals(emptyList<String>(), viewer.applied.value)
    }

    @Test
    fun `what was covered is in no version that is saved`() {
        assertFalse(viewer.hasCoveredPages())
        viewer.addRedaction(PdfRedactionBox(pageIndex = 0, left = 0.05f, top = 0.1f, right = 0.95f, bottom = 0.35f))
        assertTrue(viewer.hasCoveredPages())
        // What a tool gets. Pages cannot be drawn in a test, so this is done here instead of in the viewer.
        val tool = File(context.filesDir, "tool.pdf")
        val writer = com.yourname.pdftoolkit.ui.viewer.PdfEditWriter(context) { _, _, scale ->
            android.graphics.Bitmap.createBitmap((612 * scale).toInt(), (792 * scale).toInt(), android.graphics.Bitmap.Config.ARGB_8888)
        }
        runBlocking { writer.write(stored.file, com.yourname.pdftoolkit.ui.viewer.PdfEdits(redactions = viewer.redactions.value), tool) }
        runBlocking { viewer.applyMade(context, tool, "Grey") }
        assertTrue(viewer.hasCoveredPages())
        assertTrue(viewer.redactions.value.isEmpty())
        val target = File(context.filesDir, "saved.pdf")
        viewer.saveCopy(context, Uri.fromFile(target))
        until("saved") { viewer.saveState.value is SaveState.Success }
        assertFalse("Original 1" in words(target))
        assertTrue("Original 2" in words(target))
    }

    @Test
    fun `a PDF with a password leaves no note, and what is left of it goes at the next start`() {
        stored = bring(pdf("Secret", 2, "open sesame"))
        val locked = ViewModelProvider(store, ViewModelProvider.NewInstanceFactory())["locked", PdfViewerViewModel::class.java]
        locked.open(context, stored)
        until("the question") { locked.uiState.value is PdfViewerUiState.PasswordRequired }
        locked.unlock(context, "open sesame")
        until("the PDF") { pages(locked) != null }
        viewer = locked
        apply("Changed", 2)
        assertEquals(1, lines().size)
        assertTrue(File(stored.file.parentFile, "lines").walkTopDown().none { it.name == OpenDocumentStore.CHANGES })
        OpenDocumentStore.release(stored.key)
        OpenDocumentStore.cleanUp(context, listOf("x/${stored.key}/x"), System.currentTimeMillis())
        assertTrue(lines().isEmpty())
        assertFalse(File(stored.file.parentFile, "unlocked").exists())
        assertTrue(stored.file.exists())
    }
}
