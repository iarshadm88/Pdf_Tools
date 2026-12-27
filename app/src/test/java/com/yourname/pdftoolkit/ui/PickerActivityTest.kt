package com.yourname.pdftoolkit.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.ui.picker.PickFiles
import com.yourname.pdftoolkit.ui.picker.PickerActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Folix's own picker answers the way Android's does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp")
class PickerActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val pdf = arrayOf("application/pdf")
    private val word = "application/msword"

    @Suppress("DEPRECATION")
    private val folder = File(android.os.Environment.getExternalStorageDirectory(), "Papers")

    @Before
    fun setUp() {
        TestFiles.resetFileProvider()
        runBlocking { SafUriManager.clearAllRecentFiles(context) }
        folder.mkdirs()
        for (name in listOf("Lease.pdf", "Gas bill.pdf", "Letter.doc")) File(folder, name).writeText("%PDF-1.4 $name")
    }

    @After
    fun tearDown() {
        folder.deleteRecursively()
        TestFiles.Gallery.files = emptyList()
    }

    private fun open(types: Array<String>, several: Boolean = false): ActivityScenario<PickerActivity> =
        ActivityScenario.launchActivityForResult<PickerActivity>(PickerActivity.intent(context, types, several)).also { waitFor("Papers") }

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun text(uri: Uri) = context.contentResolver.openInputStream(uri)!!.bufferedReader().readText()

    @Test
    fun `a tapped PDF comes back readable and under its own name`() {
        open(pdf).use {
            compose.onNodeWithText("Letter.doc").assertDoesNotExist()
            compose.onNodeWithText("Gas bill").performClick()
            assertEquals(Activity.RESULT_OK, it.result.resultCode)
            val uri = PickFile().parseResult(it.result.resultCode, it.result.resultData)!!
            assertEquals("Gas bill.pdf", OpenDocumentStore.queryName(context, uri))
            assertEquals("%PDF-1.4 Gas bill.pdf", text(uri))
        }
    }

    @Test
    fun `several files come back in the order they were tapped`() {
        open(pdf + "image/*", several = true).use {
            compose.onNodeWithText("Lease").performClick()
            compose.onNodeWithText("Gas bill").performClick()
            compose.onNodeWithText("Lease").performClick()
            compose.onNodeWithText("Lease").performClick()
            compose.onNodeWithText(context.resources.getQuantityString(R.plurals.picker_add, 2, 2)).performClick()
            val names = PickFiles().parseResult(it.result.resultCode, it.result.resultData).map { uri -> OpenDocumentStore.queryName(context, uri) }
            assertEquals(listOf("Gas bill.pdf", "Lease.pdf"), names)
        }
    }

    @Test
    fun `Word files are listed only where they are of use, and searching narrows the list`() {
        open(pdf + word).use {
            compose.onNodeWithText("Letter.doc").assertExists()
            compose.onNode(hasSetTextAction()).performClick().performTextInput("lea")
            compose.waitForIdle()
            compose.onNode(hasSetTextAction()).assertTextContains("lea")
            compose.waitUntil(20_000) {
                compose.waitForIdle()
                // Compose keeps rows for reuse, and this version still lists them: what counts is what is on the screen.
                compose.onAllNodesWithText("Letter.doc").fetchSemanticsNodes().none { row -> row.layoutInfo.isPlaced }
            }
            compose.onNodeWithText("Lease").assertIsDisplayed()
        }
    }

    private fun waitForPicture(name: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithContentDescription(name, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun gallery() = TestFiles.gallery(
        listOf("Camera/Beach.jpg", "Camera/Boat.jpg", "Screenshots/Ticket.jpg").map { TestFiles.picture(File(folder, it), android.graphics.Color.RED) }
    )

    @Test
    fun `one picture is a tap, and an album narrows the grid`() {
        gallery()
        ActivityScenario.launchActivityForResult<PickerActivity>(PickerActivity.intent(context, arrayOf("image/*"), several = false)).use {
            waitForPicture("Beach.jpg")
            compose.onNodeWithText(context.getString(R.string.files_recent)).assertDoesNotExist()
            compose.onNodeWithText("Screenshots").performClick()
            compose.waitUntil(20_000) {
                compose.waitForIdle()
                compose.onAllNodesWithContentDescription("Beach.jpg", substring = true).fetchSemanticsNodes().none { cell -> cell.layoutInfo.isPlaced }
            }
            compose.onNodeWithContentDescription("Ticket.jpg", substring = true).performClick()
            val uri = PickFile().parseResult(it.result.resultCode, it.result.resultData)!!
            assertEquals("Ticket.jpg", OpenDocumentStore.queryName(context, uri))
            assertTrue(context.contentResolver.openInputStream(uri)!!.use { picture -> picture.readBytes() }.isNotEmpty())
        }
    }

    @Test
    fun `PDFs and pictures can be chosen together, in the order they were tapped`() {
        gallery()
        open(pdf + "image/*", several = true).use {
            compose.onNodeWithText("Lease").performClick()
            compose.onNodeWithText(context.getString(R.string.picker_tab_pictures)).performClick()
            waitForPicture("Boat.jpg")
            compose.onNodeWithContentDescription("Boat.jpg", substring = true).performClick()
            compose.onNodeWithText(context.getString(R.string.files_phone)).performClick()
            waitFor("Gas bill")
            compose.onNodeWithText("Gas bill").performClick()
            compose.onNodeWithText(context.resources.getQuantityString(R.plurals.picker_add, 3, 3)).performClick()
            val names = PickFiles().parseResult(it.result.resultCode, it.result.resultData).map { uri -> OpenDocumentStore.queryName(context, uri) }
            assertEquals(listOf("Lease.pdf", "Boat.jpg", "Gas bill.pdf"), names)
        }
    }

    @Test
    fun `other places hands over to Android, which answers the tool directly`() {
        open(pdf).use {
            lateinit var activity: Activity
            it.onActivity { shown -> activity = shown }
            compose.onNodeWithText(context.getString(R.string.picker_other)).performClick()
            compose.waitForIdle()
            val next = shadowOf(activity).nextStartedActivity
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, next.action)
            assertTrue(next.flags and Intent.FLAG_ACTIVITY_FORWARD_RESULT != 0)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun `without access to files Android's own picker opens`() {
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, PickFile().createIntent(context, pdf).action)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, PickFiles().createIntent(context, pdf).action)
    }
}
