package com.yourname.pdftoolkit.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.yourname.pdftoolkit.R
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A PDF opened from another app must give Back to that app, by gesture and by arrow. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp")
class ViewerActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        com.yourname.pdftoolkit.TestFiles.resetFileProvider()
        PDFBoxResourceLoader.init(context)
    }

    private fun pdf(name: String, pages: Int = 3): Uri = File(context.filesDir, name).let { file ->
        PDDocument().use { document ->
            repeat(pages) { document.addPage(PDPage()) }
            document.save(file)
        }
        Uri.fromFile(file)
    }

    private fun open(uri: Uri): ActivityScenario<ViewerActivity> = ActivityScenario.launch<ViewerActivity>(
        Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(uri, "application/pdf")
    ).also { waitFor(context.getString(R.string.nav_tab_tools)) }

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ActivityScenario<ViewerActivity>.back() {
        onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun ActivityScenario<ViewerActivity>.isLeaving(): Boolean {
        if (state == Lifecycle.State.DESTROYED) return true
        var finishing = false
        onActivity { finishing = it.isFinishing }
        return finishing
    }

    @Test
    fun `the back gesture closes the viewer`() {
        open(pdf("Invoice.pdf")).use {
            it.back()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `the arrow in the top bar closes the viewer`() {
        open(pdf("Invoice.pdf")).use {
            compose.onNodeWithContentDescription(context.getString(R.string.action_back)).performClick()
            compose.waitForIdle()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `back closes an open sheet first and stays in the viewer`() {
        open(pdf("Invoice.pdf")).use {
            compose.onNodeWithText(context.getString(R.string.nav_tab_tools)).performClick()
            waitFor(context.getString(R.string.viewer_find_tool))
            it.back()
            assertFalse(it.isLeaving())
            it.back()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `a tool opens with this PDF, and back returns to the viewer and then leaves`() {
        open(pdf("Rental agreement.pdf")).use {
            compose.onNodeWithText(context.getString(R.string.nav_tab_tools)).performClick()
            waitFor(context.getString(R.string.tool_compress_pdf))
            compose.onAllNodesWithText(context.getString(R.string.tool_compress_pdf)).onFirst().performClick()
            waitFor("Rental agreement.pdf")
            it.back()
            waitFor(context.getString(R.string.viewer_annotate))
            assertFalse(it.isLeaving())
            it.back()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `a second PDF opens in its own viewer`() {
        open(pdf("First.pdf")).use { first ->
            open(pdf("Second.pdf", pages = 1)).use { second ->
                waitFor("Second")
                second.back()
                assertTrue(second.isLeaving())
                assertFalse(first.isLeaving())
            }
        }
    }

    // Zoom

    /** Where page 1 is drawn; the thumbnails carry the same name but are smaller. */
    private fun firstPageCorner() = compose
        .onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 1), useUnmergedTree = true)
        .fetchSemanticsNodes().maxByOrNull { it.size.width }!!.positionInRoot

    private fun openRendered() = open(pdf("Zoom.pdf")).also {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 1), useUnmergedTree = true)
                .fetchSemanticsNodes().any { node -> node.size.width > 250 }
        }
    }

    private fun assertZoomedAround(focus: Offset, before: Offset, after: Offset) {
        val zoom = (focus.x - after.x) / (focus.x - before.x)
        assertTrue("zoomed in $zoom times", zoom > 1.5f)
        assertEquals("the spot under the fingers moved", focus.y + (before.y - focus.y) * zoom, after.y, 3f)
    }

    @Test
    fun `pinching zooms in on the spot between the fingers`() {
        openRendered().use {
            val before = firstPageCorner()
            var focus = Offset.Zero
            compose.onNodeWithTag("PdfViewer").performTouchInput {
                focus = Offset(width * 0.5f, height * 0.6f)
                val near = Offset(0f, 40f)
                pinch(focus - near, focus - near * 2.5f, focus + near, focus + near * 2.5f, 400)
            }
            compose.waitForIdle()
            assertZoomedAround(focus, before, firstPageCorner())
        }
    }

    @Test
    fun `double tap zooms in on the spot that was tapped, and back out`() {
        openRendered().use {
            val before = firstPageCorner()
            var focus = Offset.Zero
            fun doubleTap() = compose.onNodeWithTag("PdfViewer").performTouchInput {
                focus = Offset(width * 0.5f, height * 0.5f)
                doubleClick(focus)
            }
            doubleTap()
            compose.waitForIdle()
            assertZoomedAround(focus, before, firstPageCorner())
            doubleTap()
            compose.waitForIdle()
            assertEquals(before.x, firstPageCorner().x, 1f)
            assertEquals(before.y, firstPageCorner().y, 3f)
        }
    }

    @Test
    fun `sharing shows the file's own name and lets it be changed`() {
        open(pdf("Invoice.pdf")).use {
            compose.onNodeWithText(context.getString(R.string.action_share)).performClick()
            waitFor(context.getString(R.string.file_name))
            compose.onAllNodes(hasSetTextAction() and hasText("Invoice")).onFirst().performTextReplacement("March rent")
            compose.onNodeWithText(context.getString(R.string.viewer_share_file_button)).performClick()
            val shared = File(context.cacheDir, "shared_pages")
            compose.waitUntil(20_000) { shared.walkTopDown().any { file -> file.name == "March rent.pdf" } }
        }
    }

    // The launch settings that put the sending app, not our home, underneath

    @Test
    fun `other apps reach the viewer and never the home activity`() {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://chat/1"), "application/pdf")
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
        for (intent in listOf(view, send)) {
            val names = context.packageManager
                .queryIntentActivities(intent.setPackage(context.packageName), PackageManager.MATCH_DEFAULT_ONLY)
                .map { it.activityInfo.name }.distinct()
            assertEquals(listOf(ViewerActivity::class.java.name), names)
        }
    }

    @Test
    fun `each document gets its own task, apart from the home activity`() {
        fun info(type: Class<*>) = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, type), PackageManager.GET_META_DATA
        )
        val viewer = info(ViewerActivity::class.java)
        assertEquals(ActivityInfo.DOCUMENT_LAUNCH_ALWAYS, viewer.documentLaunchMode)
        assertEquals(ActivityInfo.LAUNCH_MULTIPLE, viewer.launchMode)
        assertNotEquals(info(MainActivity::class.java).taskAffinity, viewer.taskAffinity)
    }
}
