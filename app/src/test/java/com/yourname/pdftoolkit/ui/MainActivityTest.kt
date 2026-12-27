package com.yourname.pdftoolkit.ui

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.KeepReading
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.SafUriManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.activity.compose.setContent
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme
import com.yourname.pdftoolkit.util.OutputFolderManager
import java.io.File

/** The app's own side: home, files and tools, and where back goes from each. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp")
class MainActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        TestFiles.resetFileProvider()
        PDFBoxResourceLoader.init(context)
        // The database stays open from one test to the next.
        runBlocking { SafUriManager.clearAllRecentFiles(context) }
    }

    private fun text(id: Int) = context.getString(id)

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun addRecent(name: String, pages: Int = 1) = runBlocking {
        val file = File(context.filesDir, name)
        PDDocument().use { repeat(pages) { _ -> it.addPage(PDPage()) }; it.save(file) }
        val stored = OpenDocumentStore.import(context, Uri.fromFile(file), name)!!
        SafUriManager.addRecentFile(context, stored.uri, customName = name)
        stored
    }

    private fun ActivityScenario<MainActivity>.back() {
        onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun ActivityScenario<MainActivity>.isLeaving(): Boolean {
        if (state == Lifecycle.State.DESTROYED) return true
        var finishing = false
        onActivity { finishing = it.isFinishing }
        return finishing
    }

    @Test
    fun `an empty home invites to open a PDF`() {
        ActivityScenario.launch(MainActivity::class.java).use { waitFor(text(R.string.home_welcome)) }
    }

    @Test
    fun `a PDF opened from home returns to home, and home leaves the app`() {
        addRecent("Lease.pdf")
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Lease")
            compose.onNodeWithText("Lease").performClick()
            waitFor(text(R.string.viewer_annotate))
            it.back()
            waitFor(text(R.string.home_keep_reading))
            assertFalse(it.isLeaving())
            it.back()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `a PDF opens from home at the page it was left at`() {
        val stored = addRecent("Lease.pdf", pages = 5)
        context.getSharedPreferences("pdf_viewer_prefs", Context.MODE_PRIVATE).edit().putInt("last_page_${stored.key}", 3).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(context.getString(R.string.viewer_page_of_long, 4, 5))
            compose.onNodeWithText("Lease").performClick()
            waitFor(context.getString(R.string.viewer_page_of, 4, 5))
        }
    }

    @Test
    fun `a pinned file stays first and a removed one goes, until it is opened again`() {
        fun options(name: String) = context.getString(R.string.home_options_for, name)
        fun shown() = runBlocking { KeepReading.choose(context, SafUriManager.loadRecentFiles(context)).map { it.name } }
        addRecent("Lease.pdf", 2)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Lease")
            compose.onNodeWithContentDescription(options("Lease")).performClick()
            compose.onNodeWithText(text(R.string.home_pin)).performClick()
            compose.waitForIdle()
            Thread.sleep(5)
            addRecent("Menu.pdf", 3)
            assertEquals(listOf("Lease.pdf", "Menu.pdf"), shown())

            compose.onNodeWithContentDescription(options("Lease")).performClick()
            compose.onNodeWithText(text(R.string.home_take_off)).performClick()
            waitFor("Menu")
            assertEquals(listOf("Menu.pdf"), shown())
            assertEquals(2, runBlocking { SafUriManager.loadRecentFiles(context) }.size)
            Thread.sleep(5)
            addRecent("Lease.pdf", 2)
            assertEquals("Menu.pdf" in shown() && "Lease.pdf" in shown(), true)
        }
    }

    @Test
    fun `pinning and removing with a full home changes how many files there are`() {
        repeat(12) { addRecent("File $it.pdf", it + 1); Thread.sleep(3) }
        fun shown() = runBlocking { KeepReading.choose(context, SafUriManager.loadRecentFiles(context)).map { it.name } }
        fun choose(name: String, action: Int) {
            waitFor(name)
            compose.onNodeWithContentDescription(context.getString(R.string.home_options_for, name)).performClick()
            compose.onNodeWithText(text(action)).performClick()
            // The new list is read in the background
            repeat(20) { Thread.sleep(50); compose.waitForIdle() }
        }
        assertEquals(8, shown().size)
        ActivityScenario.launch(MainActivity::class.java).use {
            choose("File 11", R.string.home_pin)
            assertEquals(9, shown().size)
            choose("File 11", R.string.home_unpin)
            assertEquals(8, shown().size)
            choose("File 11", R.string.home_pin)
            choose("File 11", R.string.home_take_off)
            assertEquals("File 10.pdf", shown().first())
            // With few files left, taking one off makes the list shorter
            runBlocking { SafUriManager.loadRecentFiles(context).drop(3).forEach { file -> SafUriManager.removeRecentFile(context, file.uriString) } }
            choose("File 10", R.string.home_take_off)
            assertEquals(listOf("File 9.pdf"), shown())
            choose("File 9", R.string.home_take_off)
            assertEquals(emptyList<String>(), shown())
            waitFor(text(R.string.home_welcome))
        }
    }

    @Test
    fun `a pinned file outlives fifty newer ones`() {
        addRecent("Lease.pdf", 2)
        val lease = runBlocking { SafUriManager.loadRecentFiles(context) }.first { it.name == "Lease.pdf" }
        KeepReading.pin(context, lease)
        val other = File(context.filesDir, "other").apply { mkdirs() }
        runBlocking {
            repeat(55) { n ->
                val file = File(other, "$n.pdf").apply { writeText("x".repeat(n + 1)) }
                SafUriManager.addRecentFile(context, Uri.fromFile(file))
            }
            val shown = KeepReading.choose(context, SafUriManager.loadRecentFiles(context))
            assertEquals("Lease.pdf", shown.first().name)
            assertEquals(9, shown.size)
        }
    }

    @Test
    fun `back from files goes to home first`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(text(R.string.home_welcome))
            compose.onNodeWithText(text(R.string.nav_tab_files)).performClick()
            waitFor(text(R.string.files_empty))
            it.back()
            waitFor(text(R.string.home_welcome))
            assertFalse(it.isLeaving())
        }
    }

    @Test
    fun `history is in files, and a renamed output is still found`() {
        runBlocking {
            HistoryManager.recordSuccess(context, OperationType.COMPRESS, "Lease.pdf", Uri.parse("content://x/Lease.pdf"), outputFileName = "Lease.pdf")
            HistoryManager.outputRenamed(context, "content://x/Lease.pdf", "content://x/Flat.pdf", "Flat.pdf")
            assertEquals("content://x/Flat.pdf", HistoryManager.getHistory(context).single().outputFileUri)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(text(R.string.home_welcome))
            compose.onNodeWithText(text(R.string.nav_tab_files)).performClick()
            compose.onNodeWithText(text(R.string.history_title)).performClick()
            waitFor("Flat")
        }
    }

    @Test
    fun `a tool opened from the tools screen returns there`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(text(R.string.home_welcome))
            compose.onNodeWithText(text(R.string.nav_tab_tools)).performClick()
            waitFor(text(R.string.tool_split_pdf))
            compose.onAllNodesWithText(text(R.string.tool_split_pdf)).onFirst().performClick()
            compose.waitForIdle()
            it.back()
            waitFor(text(R.string.viewer_find_tool).let { _ -> text(R.string.tools_group_make) })
        }
    }

    @Test
    fun `renaming a result renames the saved file and its history`() {
        val made = OutputFolderManager.createOutputStream(context, "Lease.pdf")!!
        made.outputStream.use { out -> PDDocument().use { it.addPage(PDPage()); it.save(out) } }
        val uri = made.outputFile.contentUri
        runBlocking { HistoryManager.recordSuccess(context, OperationType.COMPRESS, "Lease.pdf", uri, outputFileName = "Lease.pdf") }
        var closed = false
        ActivityScenario.launch(MainActivity::class.java).use {
            it.onActivity { activity ->
                activity.setContent { PDFToolkitTheme { ResultDialog(true, "Done", "", { closed = true }, uri) } }
            }
            waitFor("Lease")
            compose.onNode(hasSetTextAction()).performTextReplacement("Flat 4")
            compose.onNodeWithContentDescription(text(R.string.action_close)).performClick()
            compose.waitUntil(20_000) { closed }
        }
        assertFalse(made.outputFile.file.exists())
        assertTrue(File(made.outputFile.file.parentFile, "Flat 4.pdf").length() > 0)
        assertEquals("Flat 4.pdf", runBlocking { HistoryManager.getHistory(context).single().outputFileName })
    }
}
