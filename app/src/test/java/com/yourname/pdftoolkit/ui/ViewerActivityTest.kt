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
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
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
    fun `a web link asks before it leaves the PDF, and opens in another app`() {
        val file = File(context.filesDir, "Links.pdf")
        PDDocument().use { document ->
            val page = PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle(600f, 800f))
            document.addPage(page)
            page.annotations = listOf(com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink().apply {
                rectangle = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(100f, 300f, 400f, 200f)
                action = com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI().apply { uri = "www.example.com/rent" }
            })
            document.save(file)
        }
        open(Uri.fromFile(file)).use {
            val label = context.getString(R.string.cd_page_number, 1)
            compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription(label, useUnmergedTree = true).onFirst().performTouchInput { click(percentOffset(0.5f, 0.5f)) }
            waitFor("https://www.example.com/rent")
            assertNull(org.robolectric.shadows.ShadowApplication.getInstance().nextStartedActivity)
            compose.onNodeWithText(context.getString(R.string.action_open)).performClick()
            compose.waitForIdle()
            it.onActivity { activity ->
                val started = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
                assertEquals(Intent.ACTION_VIEW, started.action)
                assertEquals("https://www.example.com/rent", started.dataString)
            }
        }
    }

    @Test
    fun `a chapter goes from the contents, and Undo brings it back`() {
        val file = File(context.filesDir, "Chapters.pdf")
        PDDocument().use { document ->
            repeat(3) { document.addPage(PDPage()) }
            document.documentCatalog.documentOutline = PDDocumentOutline().apply {
                listOf("Alpha", "Beta").forEachIndexed { at, name -> addLast(PDOutlineItem().apply { title = name; setDestination(document.getPage(at)) }) }
            }
            document.save(file)
        }
        open(Uri.fromFile(file)).use {
            compose.onNodeWithContentDescription(context.getString(R.string.cd_more_options)).performClick()
            compose.onNodeWithText(context.getString(R.string.viewer_places)).performClick()
            waitFor("Beta")
            compose.onNodeWithContentDescription(context.getString(R.string.viewer_chapter_more, "Beta")).performClick()
            compose.onNodeWithText(context.getString(R.string.viewer_chapter_remove)).performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Beta").fetchSemanticsNodes().none { node -> node.layoutInfo.isPlaced } }
            compose.onNodeWithText("Alpha").assertIsDisplayed()
            it.back()
            waitFor(context.getString(R.string.viewer_chapter_removed))
            compose.onAllNodes(hasText(context.getString(R.string.pdf_undo)) or hasContentDescription(context.getString(R.string.pdf_undo))).onFirst().performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription(context.getString(R.string.cd_more_options)).performClick()
            compose.onNodeWithText(context.getString(R.string.viewer_places)).performClick()
            waitFor("Beta")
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
    fun `tools change the open PDF, one after the other, and the list takes them back`() {
        fun text(id: Int) = context.getString(id)
        fun tool(name: Int) {
            compose.onNodeWithText(text(R.string.nav_tab_tools)).performClick()
            waitFor(text(R.string.viewer_find_tool))
            compose.onNodeWithTag("ToolGrid", useUnmergedTree = true).performScrollToNode(hasText(text(name)))
            compose.onAllNodesWithText(text(name)).onFirst().performClick()
            compose.waitForIdle()
        }
        fun ready(name: Int) = compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodes(hasText(text(name)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        val uri = pdf("Lease.pdf")
        val before = File(uri.path!!).readBytes()
        open(uri).use {
            tool(R.string.tool_grey)
            ready(R.string.apply)
            compose.onNodeWithText(text(R.string.apply_note)).assertExists()
            // The way to a file of its own is still there, and back again.
            compose.onNodeWithText(text(R.string.apply_new_file)).performClick()
            compose.onNodeWithText(text(R.string.apply)).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.apply_instead)).performClick()
            compose.onNodeWithText(text(R.string.apply)).performClick()
            waitFor(text(R.string.done_grey))
            waitFor(text(R.string.viewer_annotate))
            tool(R.string.tool_flatten_pdf)
            ready(R.string.apply)
            compose.onNodeWithText(text(R.string.apply)).performClick()
            waitFor(text(R.string.done_flatten))
            compose.onNodeWithContentDescription(text(R.string.cd_more_options)).performClick()
            compose.onNodeWithText(text(R.string.applied_title)).performClick()
            waitFor(text(R.string.applied_note))
            compose.onNodeWithContentDescription(context.getString(R.string.applied_undo, text(R.string.done_flatten))).assertExists()
            compose.onNodeWithContentDescription(context.getString(R.string.applied_undo, text(R.string.done_grey))).performClick()
            compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodesWithText(text(R.string.applied_note)).fetchSemanticsNodes().isEmpty() }
            assertArrayEquals(before, File(uri.path!!).readBytes())
            // Nothing is left to save, so leaving does not ask.
            it.back()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `compressing and signing change the open PDF too`() {
        fun text(id: Int) = context.getString(id)
        fun ready(name: Int) = compose.waitUntil(30_000) { compose.waitForIdle(); compose.onAllNodes(hasText(text(name)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        fun tool(name: Int) {
            ready(R.string.viewer_annotate)
            compose.onNodeWithText(text(R.string.nav_tab_tools)).performClick()
            waitFor(text(R.string.viewer_find_tool))
            compose.onNodeWithTag("ToolGrid", useUnmergedTree = true).performScrollToNode(hasText(text(name)))
            compose.onAllNodesWithText(text(name)).onFirst().performClick()
            compose.waitForIdle()
        }
        // A picture that is far larger than it has to be.
        val file = File(context.filesDir, "Large.pdf")
        PDDocument().use { document ->
            val page = PDPage().also(document::addPage)
            val noise = android.graphics.Bitmap.createBitmap(1400, 1400, android.graphics.Bitmap.Config.ARGB_8888)
            val random = java.util.Random(4)
            noise.setPixels(IntArray(1400 * 1400) { random.nextInt() or (0xFF shl 24) }, 0, 1400, 0, 0, 1400, 1400)
            com.tom_roush.pdfbox.pdmodel.PDPageContentStream(document, page).use { it.drawImage(com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, noise), 50f, 50f, 300f, 300f) }
            document.save(file)
        }
        open(Uri.fromFile(file)).use {
            tool(R.string.tool_compress_pdf)
            ready(R.string.apply)
            compose.onNodeWithText(text(R.string.apply)).performClick()
            waitFor(text(R.string.viewer_annotate))
            val said = text(R.string.done_compress_sizes).substringBefore("%")
            compose.waitUntil(20_000) { compose.onAllNodesWithText(said, substring = true).fetchSemanticsNodes().isNotEmpty() }
            tool(R.string.tool_sign_pdf)
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.apply)).assertIsNotEnabled()
            compose.onNodeWithText(text(R.string.sign_here)).performTouchInput { swipe(percentOffset(0f, 0.2f), percentOffset(1f, 0.8f)) }
            ready(R.string.apply)
            compose.onNodeWithText(text(R.string.apply)).performClick()
            waitFor(text(R.string.done_sign))
            ready(R.string.viewer_annotate)
            // Anything after that asks first.
            tool(R.string.tool_grey)
            waitFor(text(R.string.signed_here_title))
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

    // Long documents

    /** 1000 pages, with a chapter every 100. */
    private fun book(): Uri = File(context.filesDir, "Book.pdf").let { file ->
        PDDocument().use { document ->
            val outline = PDDocumentOutline()
            document.documentCatalog.documentOutline = outline
            repeat(1000) { index ->
                val page = PDPage()
                document.addPage(page)
                if (index % 100 == 0) outline.addLast(PDOutlineItem().apply { title = "Chapter ${index / 100 + 1}"; setDestination(page) })
            }
            document.save(file)
        }
        Uri.fromFile(file)
    }

    private fun waitForPage(page: Int, of: Int) = waitFor(context.getString(R.string.viewer_page_of, page, of))

    /** The page itself, not only its number. */
    private fun waitForPicture(page: Int) = compose.waitUntil(20_000) {
        compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, page), useUnmergedTree = true)
            .fetchSemanticsNodes().any { it.size.width > 250 }
    }

    @Test
    fun `page 700 of 1000 is a drag, a number or a chapter away, and so is the way back`() {
        open(book()).use {
            waitForPage(1, 1000)
            val back = context.getString(R.string.viewer_back_to_page, 1)

            // The handle, as a screen reader moves it, then as a finger does
            val handle = compose.onNodeWithContentDescription(context.getString(R.string.viewer_scroller))
            handle.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(700f) }
            waitForPage(700, 1000)
            waitForPicture(700)
            waitFor(back)
            compose.onNodeWithText(back).performClick()
            waitForPage(1, 1000)
            handle.performTouchInput { down(center); moveBy(Offset(0f, 4000f)); up() }
            waitForPage(1000, 1000)
            waitForPicture(1000)
            compose.onNodeWithText(back).performClick()
            waitForPage(1, 1000)

            compose.onNodeWithText(context.getString(R.string.viewer_page_of, 1, 1000)).performClick()
            waitFor("Chapter 4")
            compose.onNodeWithText("Chapter 4").performClick()
            waitForPage(301, 1000)
            waitForPicture(301)

            compose.onNodeWithText(context.getString(R.string.viewer_page_of, 301, 1000)).performClick()
            waitFor(context.getString(R.string.viewer_chapters))
            compose.onNode(hasSetTextAction()).performTextInput("700")
            compose.onNodeWithText(context.getString(R.string.action_go)).performClick()
            waitForPage(700, 1000)
            // Where the search for a place began, not the last stop
            waitFor(back)
        }
    }

    @Test
    fun `the handle glides with the pages and does not hop from one to the next`() {
        open(book()).use {
            waitForPage(1, 1000)
            val handle = compose.onNodeWithContentDescription(context.getString(R.string.viewer_scroller))
            fun top() = handle.fetchSemanticsNode().boundsInRoot.top
            val first = top()
            handle.performTouchInput { down(center); moveBy(Offset(0f, 4000f)); up() }
            waitForPage(1000, 1000)
            // Let go at the end, it stays at the end
            val way = top() - first
            handle.performTouchInput { down(center); moveBy(Offset(0f, -way / 2)); up() }
            compose.waitForIdle()
            assertEquals(first + way / 2, top(), 3f)
        }
    }

    @Test
    fun `a page can be bookmarked and found again`() {
        open(book()).use {
            waitForPage(1, 1000)
            fun menu(item: Int) {
                compose.onNodeWithContentDescription(context.getString(R.string.cd_more_options)).performClick()
                compose.onNodeWithText(context.getString(item)).performClick()
                compose.waitForIdle()
            }
            menu(R.string.viewer_bookmark_add)
            compose.onNodeWithContentDescription(context.getString(R.string.viewer_bookmarked)).assertExists()
            menu(R.string.viewer_places)
            compose.onNodeWithContentDescription(context.getString(R.string.viewer_bookmark_remove_page, 1)).performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription(context.getString(R.string.viewer_bookmarked)).assertDoesNotExist()
        }
    }

    @Test
    fun `holding a page in the strip shows what can be done with it, and the strip can be hidden`() {
        fun text(id: Int) = context.getString(id)
        fun small(number: Int, signs: String = "") = compose.onAllNodes(hasContentDescription(context.getString(R.string.cd_page_number, number) + signs) and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick))
        fun hold(number: Int, act: Int, signs: String = "") {
            compose.waitUntil(20_000) { compose.waitForIdle(); small(number, signs).fetchSemanticsNodes().isNotEmpty() }
            small(number, signs).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
            compose.waitForIdle()
            compose.onNodeWithText(text(act)).performClick()
            compose.waitForIdle()
        }
        context.getSharedPreferences("pdf_viewer_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        open(pdf("Held.pdf", 5)).use {
            waitForPage(1, 5)
            // A bookmark shows on the small picture, also to those who listen.
            hold(3, R.string.viewer_bookmark_add)
            hold(3, R.string.viewer_bookmark_remove, ", " + text(R.string.sign_bookmark))
            hold(2, R.string.page_turn_right)
            waitFor(context.getString(R.string.viewer_page_rotated, "2"))
            compose.onNodeWithText(text(R.string.pdf_undo)).performClick()
            compose.waitForIdle()
            hold(5, R.string.page_delete)
            waitForPage(1, 4)
            compose.onNodeWithText(text(R.string.pdf_undo)).performClick()
            waitForPage(1, 5)
            fun menu() { compose.onNodeWithContentDescription(text(R.string.cd_more_options)).performClick(); compose.waitForIdle() }
            menu(); compose.onNodeWithText(text(R.string.viewer_strip)).performClick(); compose.waitForIdle()
            small(2).assertCountEquals(0)
        }
        // It stays hidden for the next PDF.
        open(pdf("Next.pdf", 5)).use {
            waitForPage(1, 5)
            small(2).assertCountEquals(0)
            compose.onNodeWithContentDescription(text(R.string.cd_more_options)).performClick(); compose.waitForIdle()
            compose.onNodeWithText(text(R.string.viewer_strip)).performClick(); compose.waitForIdle()
            assertTrue(small(2).fetchSemanticsNodes().isNotEmpty())
            hold(2, R.string.page_share)
            waitFor(text(R.string.action_share))
        }
    }

    @Test
    fun `a short PDF has no handle`() {
        open(pdf("Invoice.pdf")).use {
            compose.onNodeWithContentDescription(context.getString(R.string.viewer_scroller)).assertDoesNotExist()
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

    // What other apps share

    private fun picture(name: String): Uri = File(context.filesDir, name).let { file ->
        val bitmap = android.graphics.Bitmap.createBitmap(300, 200, android.graphics.Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
        Uri.fromFile(file)
    }

    private fun share(type: String, vararg files: Uri): ActivityScenario<ViewerActivity> = ActivityScenario.launch(
        (if (files.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, files[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.toList())))
            .setClass(context, ViewerActivity::class.java).setType(type)
    )

    @Test
    fun `shared pictures become a PDF, and back returns to the choice and then leaves`() {
        share("image/jpeg", picture("Beach.jpg"), picture("Boat.jpg")).use {
            waitFor(context.getString(R.string.shared_make_pdf))
            compose.onNodeWithText(context.resources.getQuantityString(R.plurals.convert_pictures, 2, 2)).assertExists()
            compose.onNodeWithText(context.getString(R.string.shared_read_text)).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.shared_make_pdf)).performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Beach.jpg", substring = true).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("Beach.jpg", substring = true).fetchSemanticsNodes().isNotEmpty() }
            it.back()
            waitFor(context.getString(R.string.shared_make_pdf))
            assertFalse(it.isLeaving())
            it.back()
            assertTrue(it.isLeaving())
        }
    }

    @Test
    fun `one shared picture opens every tool that takes pictures`() {
        share("image/*", picture("Beach.jpg")).use {
            for (use in listOf(R.string.shared_read_text, R.string.shared_compress, R.string.shared_resize, R.string.shared_convert, R.string.shared_clean)) {
                waitFor(context.getString(use))
                compose.onNodeWithText(context.getString(use)).performScrollTo().performClick()
                compose.waitForIdle()
                compose.onNodeWithText(context.getString(R.string.shared_make_pdf)).assertDoesNotExist()
                it.back()
            }
        }
    }

    @Test
    fun `several shared PDFs can be joined, or opened one by one`() {
        share("application/pdf", pdf("First.pdf"), pdf("Second.pdf", pages = 2)).use {
            waitFor(context.getString(R.string.shared_join))
            compose.onNodeWithText("Second.pdf").performClick()
            waitFor(context.getString(R.string.viewer_annotate))
            it.back()
            waitFor(context.getString(R.string.shared_join))
            compose.onNodeWithText(context.getString(R.string.shared_join)).performClick()
            waitFor("First.pdf")
            waitFor("Second.pdf")
            compose.onNodeWithText(context.getString(R.string.shared_title)).assertDoesNotExist()
        }
    }

    // The launch settings that put the sending app, not our home, underneath

    @Test
    fun `other apps reach the viewer and never the home activity`() {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://chat/1"), "application/pdf")
        val shares = listOf("application/pdf", "image/jpeg", "image/*", "application/msword").flatMap {
            listOf(Intent(Intent.ACTION_SEND).setType(it), Intent(Intent.ACTION_SEND_MULTIPLE).setType(it))
        } + Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
        for (intent in shares + view) {
            val names = context.packageManager
                .queryIntentActivities(intent.setPackage(context.packageName), PackageManager.MATCH_DEFAULT_ONLY)
                .map { it.activityInfo.name }.distinct()
            assertEquals(listOf(ViewerActivity::class.java.name), names)
        }
    }

    @Test
    fun `a line of the PDF can be retyped and brought back`() {
        val file = File(context.filesDir, "Letter.pdf")
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            com.tom_roush.pdfbox.pdmodel.PDPageContentStream(document, page).use {
                it.beginText()
                it.setFont(com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA, 24f)
                it.newLineAtOffset(72f, 600f)
                it.showText("Meeting on Monday")
                it.endText()
            }
            document.save(file)
        }
        val original = file.readBytes()
        open(Uri.fromFile(file)).use {
            waitForPicture(1)
            fun line(text: String) = compose.onAllNodesWithContentDescription(text, useUnmergedTree = true)
            fun waitForLine(text: String) = compose.waitUntil(20_000) { line(text).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(context.getString(R.string.nav_tab_tools)).performClick()
            waitFor(context.getString(R.string.tool_edit_text))
            compose.onAllNodesWithText(context.getString(R.string.tool_edit_text)).onFirst().performClick()
            waitForLine("Meeting on Monday")
            line("Meeting on Monday").onFirst().performTouchInput { click(center) }
            compose.waitForIdle()
            // First it is chosen, and nothing can be typed yet.
            compose.onNode(hasSetTextAction()).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.viewer_pick_edit)).performClick()
            compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            // Back lets go of the typing, and then of the line.
            it.back()
            compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
            // A second tap in the chosen line begins typing as well, right there on the page.
            line("Meeting on Monday").onFirst().performTouchInput { click(center) }
            compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction()).performTextReplacement("Meeting on Friday")
            compose.onAllNodesWithText(context.getString(R.string.action_done)).onLast().performClick()
            waitForLine("Meeting on Friday")
            assertTrue(line("Meeting on Monday").fetchSemanticsNodes().isEmpty())
            waitFor(context.getString(R.string.viewer_save_copy))
            compose.onNodeWithContentDescription(context.getString(R.string.pdf_undo)).performClick()
            waitForLine("Meeting on Monday")
            assertArrayEquals(original, file.readBytes())
            // Back leaves editing, and then the viewer: it is not a part of annotating.
            it.back()
            waitFor(context.getString(R.string.viewer_annotate))
            assertTrue(line("Meeting on Monday").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `cropping happens in the viewer, on the page that is open, and can be undone`() {
        val file = pdf("Report.pdf", pages = 3)
        val original = file.path?.let { File(it).readBytes() }
        open(file).use {
            waitForPicture(1)
            fun shape() = compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 1), useUnmergedTree = true)
                .fetchSemanticsNodes().first().size.let { size -> size.width.toFloat() / size.height }
            val before = shape()
            compose.onNodeWithText(context.getString(R.string.nav_tab_tools)).performClick()
            waitFor(context.getString(R.string.tool_crop_pdf))
            compose.onAllNodesWithText(context.getString(R.string.tool_crop_pdf)).onFirst().performScrollTo().performClick()
            waitFor(context.getString(R.string.crop_here))
            // Back only closes the frame.
            it.back()
            waitFor(context.getString(R.string.viewer_annotate))
            compose.onNodeWithText(context.getString(R.string.nav_tab_tools)).performClick()
            waitFor(context.getString(R.string.tool_crop_pdf))
            compose.onAllNodesWithText(context.getString(R.string.tool_crop_pdf)).onFirst().performScrollTo().performClick()
            waitFor(context.getString(R.string.crop_here))
            compose.onNodeWithText(context.getString(R.string.crop_shape_square)).performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.crop_here)).performClick()
            waitFor(context.getString(R.string.crop_result, 3))
            compose.waitUntil(20_000) { compose.waitForIdle(); kotlin.math.abs(shape() - 1f) < 0.03f }
            compose.onNodeWithText(context.getString(R.string.pdf_undo)).performClick()
            compose.waitUntil(20_000) { compose.waitForIdle(); kotlin.math.abs(shape() - before) < 0.03f }
            assertArrayEquals(original, file.path?.let { path -> File(path).readBytes() })
        }
    }

    /** Pages of growing height, so that each can be told by its shape. */
    private fun numbered(name: String, pages: Int): Uri = File(context.filesDir, name).let { file ->
        PDDocument().use { document ->
            repeat(pages) { document.addPage(PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle(600f, 700f + it * 50))) }
            document.save(file)
        }
        Uri.fromFile(file)
    }

    @Test
    fun `pages are dragged to another place, deleted and brought back`() {
        val file = numbered("Order.pdf", 6)
        open(file).use {
            fun cell(number: Int) = compose.onAllNodes(hasContentDescription(context.getString(R.string.cd_page_number, number)) and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)).onLast()
            fun moved(pages: String) = context.resources.getQuantityString(R.plurals.viewer_pages_moved, 1, pages)
            /** The newest version that was written, by the heights of its pages. */
            fun order(): List<Int> = context.cacheDir.parentFile!!.walk().filter { f -> "/lines/" in f.path && f.extension == "pdf" }
                .maxByOrNull { f -> f.parentFile!!.name.toIntOrNull() ?: -1 }
                ?.let { f -> runCatching { PDDocument.load(f).use { d -> d.pages.map { page -> ((page.mediaBox.height - 700f) / 50).toInt() } } }.getOrNull() }.orEmpty()
            compose.onNodeWithText(context.getString(R.string.viewer_pages)).performClick()
            compose.waitForIdle()
            waitFor(context.getString(R.string.action_select))
            // The strip below has the same pages. The panel lies over it.
            // Hold page 1 and take it to where page 3 is.
            val from = cell(1).fetchSemanticsNode().boundsInRoot.center
            val to = cell(3).fetchSemanticsNode().boundsInRoot.center
            compose.onAllNodes(isRoot()).onFirst().performTouchInput {
                down(from)
                advanceEventTime(900)
                move()
                repeat(10) { step -> moveTo(androidx.compose.ui.geometry.lerp(from, to, (step + 1) / 10f)); advanceEventTime(16) }
            }
            compose.waitForIdle()
            compose.onAllNodes(isRoot()).onFirst().performTouchInput { up() }
            waitFor(moved("1"))
            compose.waitUntil(20_000) { compose.waitForIdle(); order() == listOf(1, 2, 0, 3, 4, 5) }
            // It is still selected, in its new place. Remove it.
            compose.waitForIdle()
            cell(3).assertIsSelected()
            compose.onNodeWithText(context.getString(R.string.action_delete)).performClick()
            waitFor(context.resources.getQuantityString(R.plurals.viewer_pages_removed, 1, "3"))
            assertEquals(listOf(1, 2, 3, 4, 5), order())
            compose.onNodeWithText(context.getString(R.string.pdf_undo)).performClick()
            compose.waitUntil(20_000) { compose.waitForIdle(); runCatching { cell(6).assertExists() }.isSuccess }
        }
    }

    /** Where the stamp is, how wide it is on screen, and whether it is selected. */
    private fun stamp() = compose.onNodeWithContentDescription("APPROVED", useUnmergedTree = true)

    private fun middleOfStamp() = stamp().fetchSemanticsNode().boundsInRoot.center

    @Test
    fun `a stamp can be moved, sized and turned, and each step undone`() {
        openRendered().use { viewer ->
            fun button(text: Int) = compose.onNodeWithContentDescription(context.getString(text))
            compose.onNodeWithText(context.getString(R.string.viewer_annotate)).performClick()
            compose.onNodeWithText(context.getString(R.string.viewer_tool_stamp)).performScrollTo().performClick()
            val pages = compose.onNodeWithTag("PdfViewer")
            var tapped = Offset.Zero
            pages.performTouchInput { tapped = Offset(width * 0.5f, height * 0.35f); click(tapped) }
            compose.waitForIdle()
            compose.onAllNodesWithText(context.getString(R.string.action_done)).onLast().performClick()
            compose.waitForIdle()
            stamp().assertIsSelected()
            val placed = middleOfStamp()
            assertEquals(tapped.x, placed.x, 3f)
            assertEquals(tapped.y, placed.y, 3f)

            // Move
            fun drag(from: Offset, by: Offset) {
                pages.performTouchInput {
                    down(from)
                    repeat(10) { moveBy(by / 10f) }
                    up()
                }
                compose.waitForIdle()
            }
            drag(placed, Offset(40f, 120f))
            val moved = middleOfStamp()
            assertEquals(placed.x + 40f, moved.x, 30f)
            assertEquals(placed.y + 120f, moved.y, 30f)
            stamp().assertIsSelected()

            // Size, by the corner
            val before = stamp().fetchSemanticsNode().boundsInRoot
            drag(before.bottomRight, Offset(before.width / 4f, before.height / 4f))
            val larger = stamp().fetchSemanticsNode().boundsInRoot
            assertTrue("${before.width} to ${larger.width}", larger.width > before.width * 1.2f)
            assertEquals(moved.x, larger.center.x, 3f)

            // Turn, by the handle above: a quarter to the right
            val arm = larger.height / 2f + 34f * context.resources.displayMetrics.density
            drag(larger.center - Offset(0f, arm), Offset(arm, arm))
            val upright = stamp().fetchSemanticsNode().boundsInRoot
            assertTrue("$upright", upright.height > upright.width)

            // Two fingers on it size it, and leave the page as it is.
            val page = firstPageCorner()
            pages.performTouchInput {
                val middle = upright.center
                pinch(middle - Offset(0f, 10f), middle - Offset(0f, 30f), middle + Offset(0f, 10f), middle + Offset(0f, 30f), 300)
            }
            compose.waitForIdle()
            assertTrue(stamp().fetchSemanticsNode().boundsInRoot.height > upright.height * 1.3f)
            assertEquals(page, firstPageCorner())

            repeat(4) { button(R.string.pdf_undo).performClick(); compose.waitForIdle() }
            assertEquals(placed.y, middleOfStamp().y, 1f)

            // Back lets go of the stamp first, then leaves annotating.
            viewer.back()
            stamp().assertIsNotSelected()
            pages.performTouchInput { click(placed) }
            compose.waitForIdle()
            stamp().assertIsSelected()
            button(R.string.action_delete).performClick()
            compose.waitForIdle()
            stamp().assertDoesNotExist()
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
