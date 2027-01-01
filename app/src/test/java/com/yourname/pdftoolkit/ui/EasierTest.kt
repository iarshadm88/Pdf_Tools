package com.yourname.pdftoolkit.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.ui.viewer.Folders
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Suggestions, looking back at the original, what comes after saving, and tools that open the PDF first. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w392dp-h850dp-xhdpi")
class EasierTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int) = context.getString(id)

    @Before
    fun setUp() {
        TestFiles.resetFileProvider()
        PDFBoxResourceLoader.init(context)
        OpenDocumentStore.root(context).deleteRecursively()
        listOf("suggestions", "pdf_viewer_prefs", "recent_tools").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    private enum class Kind { TEXT, WIDE, FORM, SCAN }

    private fun pdf(name: String, kind: Kind, pages: Int = 3): Uri = File(context.filesDir, name).also { file ->
        PDDocument().use { doc ->
            repeat(pages) { index ->
                val page = PDPage(if (kind == Kind.WIDE) PDRectangle(1190f, 842f) else PDRectangle.A4).also(doc::addPage)
                PDPageContentStream(doc, page).use {
                    if (kind == Kind.SCAN) {
                        val picture = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFF2EFE6.toInt()) }
                        Canvas(picture).drawText("Scanned page ${index + 1}", 60f, 120f, android.graphics.Paint().apply { textSize = 30f })
                        it.drawImage(LosslessFactory.createFromImage(doc, picture), 0f, 0f, 595f, 842f)
                    } else {
                        it.setNonStrokingColor(200, 30, 30)
                        it.addRect(60f, 400f, 300f, 200f); it.fill()
                        it.beginText(); it.setFont(PDType1Font.HELVETICA, 24f); it.newLineAtOffset(60f, 740f); it.showText("Lease, page ${index + 1}"); it.endText()
                    }
                }
            }
            if (kind == Kind.FORM) {
                val form = PDAcroForm(doc).also { doc.documentCatalog.acroForm = it }
                form.defaultResources = PDResources().apply { put(com.tom_roush.pdfbox.cos.COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
                val field = PDTextField(form).apply { partialName = "Name"; defaultAppearance = "/Helv 12 Tf 0 g" }
                form.fields.add(field)
                field.widgets[0].apply { rectangle = PDRectangle(60f, 650f, 200f, 20f); page = doc.getPage(0); doc.getPage(0).annotations.add(this) }
            }
            doc.save(file)
        }
    }.let(Uri::fromFile)

    private fun open(uri: Uri): ActivityScenario<ViewerActivity> = ActivityScenario.launch<ViewerActivity>(
        Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(uri, "application/pdf")
    ).also { ready(R.string.viewer_annotate) }

    private fun until(done: () -> Boolean) = compose.waitUntil(30_000) { compose.waitForIdle(); done() }
    private fun ready(id: Int) = until { compose.onAllNodes(hasText(text(id)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(id: Int) = until { compose.onAllNodesWithText(text(id)).fetchSemanticsNodes().isEmpty() }
    private fun tap(id: Int) { compose.onAllNodesWithText(text(id)).onLast().performClick(); compose.waitForIdle() }
    private fun tool(id: Int) {
        tap(R.string.nav_tab_tools); ready(R.string.viewer_find_tool)
        compose.onNodeWithTag("ToolGrid", useUnmergedTree = true).performScrollToNode(hasText(text(id)))
        tap(id)
    }

    private fun <A : ComponentActivity> ActivityScenario<A>.shoot(name: String) {
        val folder = System.getenv("SCREENSHOTS") ?: return
        compose.waitForIdle(); Thread.sleep(1200); compose.waitForIdle()
        onActivity { a ->
            val view = a.window.decorView
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            File(folder).mkdirs()
            File(folder, "$name.jpg").outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
    }

    /** Answers what the screen last asked the system for. */
    private fun <A : Activity> ActivityScenario<A>.answer(uri: Uri): Intent {
        var asked: Intent? = null
        onActivity { a ->
            asked = shadowOf(a).nextStartedActivityForResult.intent
            shadowOf(a).receiveResult(asked, Activity.RESULT_OK, Intent().setData(uri))
        }
        compose.waitForIdle()
        return asked!!
    }

    @Test
    fun `a form is offered to be filled in, and no means no for that PDF`() {
        val form = pdf("Form.pdf", Kind.FORM)
        open(form).use {
            ready(R.string.suggest_form_action)
            it.shoot("e-1-form")
            compose.onNodeWithContentDescription(text(R.string.suggest_dismiss)).performClick()
            gone(R.string.suggest_form)
        }
        open(form).use {
            Thread.sleep(1500); compose.waitForIdle()
            compose.onNodeWithText(text(R.string.suggest_form)).assertDoesNotExist()
        }
        open(pdf("Form two.pdf", Kind.FORM, 4)).use {
            ready(R.string.suggest_form_action)
            tap(R.string.suggest_form_action)
            ready(R.string.tool_fill_forms)
            ready(R.string.apply_new_file)
        }
    }

    @Test
    fun `a scan is recognised, ordinary text is left alone`() {
        open(pdf("Scan.pdf", Kind.SCAN)).use { ready(R.string.suggest_scan_action); it.shoot("e-2-scan") }
        open(pdf("Text.pdf", Kind.TEXT)).use {
            Thread.sleep(2000); compose.waitForIdle()
            listOf(R.string.suggest_scan, R.string.suggest_form).forEach { compose.onNodeWithText(text(it)).assertDoesNotExist() }
        }
    }

    @Test
    fun `holding shows the original, and after saving there is something to do with the copy`() {
        val source = pdf("Lease.pdf", Kind.WIDE)
        open(source).use {
            tool(R.string.tool_halve); ready(R.string.apply)
            tap(R.string.apply)
            ready(R.string.viewer_annotate); ready(R.string.peek_hold)
            it.shoot("e-3-changed")
            val button = compose.onNodeWithText(text(R.string.peek_hold))
            button.performTouchInput { down(center) }
            until { compose.onAllNodesWithTag("Original").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription(context.getString(R.string.peek_page, 1)).assertCountEquals(2)
            it.shoot("e-4-original")
            compose.onNodeWithText(text(R.string.peek_now)).performTouchInput { up() }
            until { compose.onAllNodesWithTag("Original").fetchSemanticsNodes().isEmpty() }
            // For those who cannot hold it.
            compose.onNodeWithText(text(R.string.peek_hold)).performSemanticsAction(SemanticsActions.OnClick)
            until { compose.onAllNodesWithTag("Original").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text(R.string.peek_now)).performSemanticsAction(SemanticsActions.OnClick)

            tap(R.string.viewer_save_copy)
            val target = File(context.filesDir, "Lease halved.pdf").apply { createNewFile() }
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, it.answer(Uri.fromFile(target)).action)
            val said = context.getString(R.string.saved_as, "Lease halved.pdf")
            until { compose.onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(6, PDDocument.load(target).use { copy -> copy.numberOfPages })
            it.shoot("e-5-saved")
            tap(R.string.action_open)
            it.onActivity { a -> assertEquals(Uri.fromFile(target), shadowOf(a).nextStartedActivity.data) }
            compose.onNodeWithContentDescription(text(R.string.action_close)).performClick()
            until { compose.onAllNodesWithText(said).fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun `a tool from the tools tab opens the PDF first, and is applied there`() {
        val source = pdf("Lease.pdf", Kind.TEXT)
        ActivityScenario.launch(MainActivity::class.java).use {
            ready(R.string.nav_tab_tools)
            tap(R.string.nav_tab_tools); ready(R.string.viewer_find_tool)
            compose.onNode(hasSetTextAction()).performTextInput("remove colours")
            ready(R.string.tool_grey)
            it.shoot("e-6-search")
            tap(R.string.tool_grey)
            it.answer(source)
            ready(R.string.apply)
            it.shoot("e-7-tool")
            tap(R.string.apply)
            ready(R.string.viewer_annotate)
            ready(R.string.peek_hold)
            compose.onAllNodesWithText(text(R.string.done_grey)).assertCountEquals(1)
        }
    }

    @Test
    fun `redact is found among the tools although it lives in the viewer`() {
        open(pdf("Lease.pdf", Kind.TEXT)).use {
            tap(R.string.nav_tab_tools); ready(R.string.viewer_find_tool)
            compose.onNode(hasSetTextAction()).performTextInput("black out")
            ready(R.string.viewer_tool_redact)
            tap(R.string.viewer_tool_redact)
            ready(R.string.action_done)
        }
    }

    @Test
    fun `the folder of a saved file is found where that is possible`() {
        fun folder(address: String) = Folders.intent(context, Uri.parse(address))?.dataString
        val files = "content://com.android.externalstorage.documents/document/"
        assertEquals(files + "primary%3ADocuments%2FRent", folder(files + "primary%3ADocuments%2FRent%2FLease.pdf"))
        assertEquals(files + "primary%3A", folder(files + "primary%3ALease.pdf"))
        assertEquals("android.intent.action.VIEW_DOWNLOADS", Folders.intent(context, Uri.parse("content://com.android.providers.downloads.documents/document/msf%3A12"))?.action)
        assertNull(folder("content://com.google.android.apps.docs.storage/document/acc%3D1"))
    }
}
