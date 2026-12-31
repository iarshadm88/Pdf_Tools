package com.yourname.pdftoolkit.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.ui.viewer.PageTint
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.app.Activity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.yourname.pdftoolkit.ui.navigation.Screen
import com.yourname.pdftoolkit.ui.navigation.pdfToolScreens
import com.yourname.pdftoolkit.ui.navigation.toolRoute
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme
import org.robolectric.shadows.ShadowDialog
import com.yourname.pdftoolkit.data.OpenDocumentStore
import kotlinx.coroutines.runBlocking
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.util.OutputFolderManager
import java.io.File

/** Pictures of the real screens, for looking at. Runs only when SCREENSHOTS names a folder. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w392dp-h850dp-xhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val folder = System.getenv("SCREENSHOTS")

    @Before
    fun setUp() {
        assumeTrue(folder != null)
        TestFiles.resetFileProvider()
        PDFBoxResourceLoader.init(context)
        // These screens are drawn without a graphics chip, where pictures kept on that chip come out black.
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(context).allowHardware(false).build())
    }

    @org.junit.After
    fun tearDown() = coil.Coil.reset()

    private fun pdf(): Uri = File(context.filesDir, "Riverside survey.pdf").let { file ->
        PDDocument().use { document ->
            val outline = com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline()
            document.documentCatalog.documentOutline = outline
            for (n in 1..12) {
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                outline.addLast(com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem().apply {
                    title = "$n. Flood plain and access"
                    setDestination(page)
                })
                PDPageContentStream(document, page).use { cs ->
                    fun line(text: String, y: Float, size: Float, bold: Boolean = false) {
                        cs.beginText()
                        cs.setFont(if (bold) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA, size)
                        cs.newLineAtOffset(60f, y)
                        cs.showText(text)
                        cs.endText()
                    }
                    line("$n. Flood plain and access", 760f, 24f, bold = true)
                    repeat(9) { line("The lower field sits below the flood level for most of its length.", 720f - it * 20, 13f) }
                    cs.setNonStrokingColor(0.8f, 0.83f, 0.85f)
                    cs.addRect(60f, 300f, 475f, 200f)
                    cs.fill()
                    cs.setNonStrokingColor(0f, 0f, 0f)
                    repeat(8) { line("Water reaches the track first at the southern end of the site.", 270f - it * 20, 13f) }
                }
            }
            document.save(file)
        }
        Uri.fromFile(file)
    }

    private fun <A : Activity> ActivityScenario<A>.shoot(name: String, dialog: Boolean = false) {
        compose.waitForIdle()
        Thread.sleep(400)
        compose.waitForIdle()
        onActivity { activity ->
            val view = if (dialog) ShadowDialog.getLatestDialog().window!!.decorView else activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(folder!!).mkdirs()
            File(folder, "$name.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            val small = Bitmap.createScaledBitmap(bitmap, view.width / 2, view.height / 2, true)
            File(folder, "$name.small").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }
        }
    }

    /** The launcher icon, uncropped: phones show the middle two thirds. */
    @Test
    fun icon() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as android.graphics.drawable.AdaptiveIconDrawable
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        listOf(icon.background, icon.foreground).forEach {
            it.setBounds(0, 0, 432, 432)
            it.draw(Canvas(bitmap))
        }
        File(folder!!).mkdirs()
        File(folder, "icon.small").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    private fun tap(text: Int) = compose.onAllNodesWithText(context.getString(text)).onLast().performClick()

    private fun waitFor(text: Int) = try {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(context.getString(text)).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        // What it was busy with instead.
        val memory = Runtime.getRuntime().run { "${(totalMemory() - freeMemory()) shr 20} of ${maxMemory() shr 20} MB" }
        val threads = Thread.getAllStackTraces().filter { (thread, _) -> "Dispatcher" in thread.name || "main" in thread.name.lowercase() }
            .filterValues { stack -> stack.none { "CoroutineScheduler" in it.className && "park" in it.methodName } }
        throw AssertionError("Waited for \"${context.getString(text)}\", $memory\n" + threads.entries.joinToString("\n") { (thread, stack) ->
            "${thread.name} ${thread.state}\n" + stack.take(14).joinToString("\n") { "    $it" }
        }, e)
    }

    private fun walk(theme: String) {
        val intent = Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java)
            .setDataAndType(pdf(), "application/pdf")
        ActivityScenario.launch<ViewerActivity>(intent).use { app ->
            fun back() {
                app.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitForIdle()
            }
            waitFor(R.string.viewer_annotate)
            compose.waitUntil(20_000) {
                compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 1), useUnmergedTree = true)
                    .fetchSemanticsNodes().any { it.size.width > 250 }
            }
            app.shoot("$theme-1-viewer")
            tap(R.string.viewer_annotate)
            tap(R.string.viewer_highlight)
            app.shoot("$theme-2-annotate")
            compose.onNodeWithText(context.getString(R.string.viewer_tool_shape)).performScrollTo().performClick()
            compose.onNodeWithTag("PdfViewer").performTouchInput {
                down(Offset(width * .3f, height * .35f)); moveBy(Offset(200f, 60f)); moveBy(Offset(200f, 60f)); up()
            }
            compose.onNodeWithText(context.getString(R.string.pdf_underline)).performScrollTo().performClick()
            compose.onNodeWithTag("PdfViewer").performTouchInput {
                down(Offset(width * .2f, height * .154f)); moveBy(Offset(100f, 2f)); moveBy(Offset(300f, 0f)); up()
            }
            Thread.sleep(500)
            compose.onNodeWithText(context.getString(R.string.viewer_tool_stamp)).performScrollTo().performClick()
            compose.onNodeWithTag("PdfViewer").performTouchInput { click(Offset(width * .4f, height * .5f)) }
            waitFor(R.string.viewer_tool_stamp)
            compose.waitForIdle()
            app.shoot("$theme-2b-stamps", dialog = true)
            tap(R.string.action_done)
            repeat(2) { compose.onNodeWithText(context.getString(R.string.viewer_item_turn_left)).performScrollTo().performClick() }
            compose.onNodeWithText(context.getString(R.string.viewer_item_bigger)).performScrollTo().performClick()
            app.shoot("$theme-2c-marked")
            repeat(6) { compose.onNodeWithContentDescription(context.getString(R.string.pdf_undo)).performClick() }
            back()
            tap(R.string.nav_tab_tools)
            waitFor(R.string.tool_edit_text)
            compose.onAllNodesWithText(context.getString(R.string.tool_edit_text)).onFirst().performClick()
            compose.waitUntil(20_000) {
                compose.onAllNodesWithContentDescription("1. Flood plain and access", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodesWithContentDescription("1. Flood plain and access", useUnmergedTree = true).onFirst().performTouchInput { click(center) }
            compose.waitForIdle()
            app.shoot("$theme-2c2-edit-line")
            fun typeHere() {
                tap(R.string.viewer_pick_edit)
                compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(900)
                compose.waitForIdle()
            }
            typeHere()
            app.shoot("$theme-2c2a-typing")
            tap(R.string.action_cancel)
            // The page zooms out again, and a touch would only stop it.
            Thread.sleep(600)
            compose.waitForIdle()
            compose.onNodeWithContentDescription(context.getString(R.string.action_cancel)).performClick()
            compose.waitForIdle()
            compose.onAllNodes(hasContentDescription("Water reaches", substring = true), useUnmergedTree = true).onFirst().performTouchInput { click(center) }
            typeHere()
            compose.onNode(hasSetTextAction()).performTextReplacement("Water reaches the track first at the northern and the western end of the site, where it is lower.")
            Thread.sleep(500)
            app.shoot("$theme-2c2b-edit-more")
            tap(R.string.action_cancel)
            // The page zooms out again, and a touch would only stop it.
            Thread.sleep(600)
            compose.waitForIdle()
            compose.onNodeWithContentDescription(context.getString(R.string.action_cancel)).performClick()
            compose.waitForIdle()
            compose.onAllNodesWithContentDescription("1. Flood plain and access", useUnmergedTree = true).onFirst()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            typeHere()
            compose.onNode(hasSetTextAction()).performTextReplacement("1. Flood risk and road access")
            Thread.sleep(300)
            app.shoot("$theme-2c2c-typed")
            tap(R.string.action_done)
            compose.waitUntil(20_000) {
                compose.onAllNodesWithContentDescription("1. Flood risk and road access", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            Thread.sleep(1500)
            app.shoot("$theme-2c3-edited")
            compose.onNodeWithContentDescription(context.getString(R.string.pdf_undo)).performClick()
            compose.waitUntil(20_000) {
                compose.onAllNodesWithContentDescription("1. Flood plain and access", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            back()
            compose.onNodeWithContentDescription(context.getString(R.string.viewer_scroller)).run {
                performTouchInput { down(center); moveBy(Offset(0f, 200f)); moveBy(Offset(0f, 200f)) }
                app.shoot("$theme-2d-scroller")
                performTouchInput { up() }
            }
            compose.waitUntil(20_000) {
                compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 4), useUnmergedTree = true)
                    .fetchSemanticsNodes().any { it.size.width > 250 }
            }
            app.shoot("$theme-2e-back-to")
            compose.onNodeWithText(context.getString(R.string.viewer_back_to_page, 1)).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(context.getString(R.string.viewer_page_of, 1, 12)).performClick()
            compose.waitForIdle()
            app.shoot("$theme-2f-contents")
            back()
            tap(R.string.viewer_pages)
            compose.waitForIdle()
            tap(R.string.viewer_right)
            app.shoot("$theme-3-pages")
            tap(R.string.action_select)
            compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 2)).onLast().performClick()
            app.shoot("$theme-4-select")
            tap(R.string.action_share)
            app.shoot("$theme-5-share")
            back()
            back()
            back()
            tap(R.string.nav_tab_tools)
            app.shoot("$theme-6-tools")
            tap(R.string.tool_compress_pdf)
            // The turned page is written into a file first.
            waitFor(R.string.apply)
            tap(R.string.apply_new_file)
            waitFor(R.string.save_choose_place)
            app.shoot("$theme-7-compress")
            try {
                compose.onAllNodes(hasText(context.getString(R.string.tool_compress_pdf)) and hasClickAction()).onLast().performClick()
                compose.waitUntil(20_000) { ShadowDialog.getLatestDialog()?.isShowing == true }
                Thread.sleep(1500)
                app.shoot("$theme-8-result", dialog = true)
            } catch (e: Throwable) {
                File(folder!!, "notes.txt").appendText("$e\n")
                app.shoot("$theme-8-stuck")
            }
        }
        kotlinx.coroutines.runBlocking {
            com.yourname.pdftoolkit.data.SafUriManager.loadRecentFiles(context).lastOrNull { it.name.endsWith(".pdf") }
                ?.let { com.yourname.pdftoolkit.data.KeepReading.pin(context, it) }
        }
        ActivityScenario.launch(MainActivity::class.java).use { app ->
            fun back() {
                app.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitForIdle()
            }
            waitFor(R.string.home_keep_reading)
            Thread.sleep(1500)
            app.shoot("$theme-a-home")
            tap(R.string.nav_tab_files)
            app.shoot("$theme-b-files")
            tap(R.string.files_phone)
            app.shoot("$theme-b2-phone")
            tap(R.string.history_title)
            app.shoot("$theme-c-history")
            tap(R.string.nav_tab_tools)
            app.shoot("$theme-d-tools")
            compose.onAllNodesWithContentDescription(context.getString(R.string.settings_title)).onLast().performClick()
            app.shoot("$theme-e-settings")
            compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(context.getString(R.string.settings_about_title)))
            tap(R.string.settings_about_title)
            waitFor(R.string.about_what)
            app.shoot("$theme-e2-about")
            back()
            back()
            tap(R.string.tool_merge_pdf)
            app.shoot("$theme-f-merge")
        }
        scan(theme)
        for (tint in listOf(PageTint.WARM, PageTint.DARK)) {
            context.getSharedPreferences("pdf_viewer_prefs", android.content.Context.MODE_PRIVATE).edit().putString("page_tint", tint.name).commit()
            ActivityScenario.launch<ViewerActivity>(
                Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(pdf(), "application/pdf")
            ).use { app ->
                waitFor(R.string.viewer_annotate)
                Thread.sleep(2500)
                compose.waitForIdle()
                app.shoot("$theme-j-${tint.name.lowercase()}")
            }
        }
        context.getSharedPreferences("pdf_viewer_prefs", android.content.Context.MODE_PRIVATE).edit().remove("page_tint").commit()
        ActivityScenario.launch<ViewerActivity>(
            Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(pdf(), "application/pdf")
        ).use { app ->
            waitFor(R.string.viewer_annotate)
            tap(R.string.nav_tab_tools)
            waitFor(R.string.tool_crop_pdf)
            compose.onAllNodesWithText(context.getString(R.string.tool_crop_pdf)).onFirst().performScrollTo().performClick()
            waitFor(R.string.crop_fit)
            Thread.sleep(2500)
            tap(R.string.crop_fit)
            waitFor(R.string.crop_fit)
            Thread.sleep(1500)
            compose.waitForIdle()
            app.shoot("$theme-o0-crop")
            compose.onNodeWithText(context.getString(R.string.crop_share_sides)).performScrollTo().performClick()
            app.shoot("$theme-o1-crop-pages")
            compose.onNodeWithText(context.getString(R.string.crop_for_good)).performScrollTo()
            app.shoot("$theme-o2-crop-more")
            tap(R.string.crop_here)
            compose.waitUntil(30_000) { compose.waitForIdle(); compose.onAllNodesWithText(context.getString(R.string.crop_result, 12)).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(2500)
            app.shoot("$theme-o3-cropped")
        }
        // A table made with spaces: changing one amount must leave every column where it is.
        val slip = File(context.filesDir, "Pay slip.pdf").also { file ->
            PDDocument().use { document ->
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                PDPageContentStream(document, page).use { cs ->
                    listOf(
                        "Earnings              |     Amount| Deductions            |    Amount", "Basic Pay             |   41025.00| Pension Fund          |   4127.00",
                        "Special Allowance     |    1900.00| Income Tax            |   2300.00", "SR A/C Debit          |       0.48| Prof Tax              |    200.00",
                        "                      |           | Festival Adv (1/10)   |   7300.00", "Gross                 |   42925.48| Total                 |  13927.00"
                    ).forEachIndexed { row, text ->
                        cs.beginText()
                        cs.setFont(PDType1Font.COURIER_BOLD, 10f)
                        cs.newLineAtOffset(60f, 700f - 18 * row)
                        cs.showText(text)
                        cs.endText()
                    }
                }
                document.save(file)
            }
        }
        ActivityScenario.launch<ViewerActivity>(
            Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(Uri.fromFile(slip), "application/pdf")
        ).use { app ->
            fun cell(text: String) = compose.onAllNodesWithContentDescription(text, useUnmergedTree = true)
            fun waitForCell(text: String) = compose.waitUntil(20_000) { compose.waitForIdle(); cell(text).fetchSemanticsNodes().isNotEmpty() }
            waitFor(R.string.viewer_annotate)
            tap(R.string.nav_tab_tools)
            waitFor(R.string.tool_edit_text)
            compose.onAllNodesWithText(context.getString(R.string.tool_edit_text)).onFirst().performClick()
            for ((from, to) in listOf("41025.00" to "141025.00", "Pension Fund" to "Pension Fund (New)")) {
                waitForCell(from)
                Thread.sleep(600)
                cell(from).onFirst().performTouchInput { click(center) }
                compose.waitForIdle()
                if (from[0] == '4') app.shoot("$theme-n0-cell")
                tap(R.string.viewer_pick_edit)
                compose.waitUntil(20_000) { compose.waitForIdle(); compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(900)
                if (from[0] == 'P') {
                    waitFor(R.string.viewer_font_change)
                    tap(R.string.viewer_font_change)
                    waitFor(R.string.viewer_font_use)
                    compose.waitForIdle()
                    app.shoot("$theme-n3-font", dialog = true)
                    tap(R.string.viewer_font_use)
                    compose.waitForIdle()
                    Thread.sleep(500)
                }
                compose.onNode(hasSetTextAction()).performTextReplacement(to)
                compose.waitForIdle()
                if (from[0] == '4') {
                    compose.onNodeWithText(context.getString(R.string.viewer_font_add)).assertExists()
                    app.shoot("$theme-n1-cell-typing")
                }
                tap(R.string.action_done)
                waitForCell(to)
                if (from[0] == '4') {
                    // As if a font file had been chosen.
                    val file = File(context.cacheDir, "chosen.ttf")
                    context.assets.open("text_faces/FolixMono-Bold.ttf").use { input -> file.outputStream().use { input.copyTo(it) } }
                    kotlinx.coroutines.runBlocking {
                        com.yourname.pdftoolkit.ui.viewer.OwnFonts.keep(context, "Courier-Bold", com.yourname.pdftoolkit.ui.viewer.FontFile.read(file), true)
                    }
                }
            }
            Thread.sleep(1500)
            app.shoot("$theme-n2-cell-done")
            com.yourname.pdftoolkit.ui.viewer.OwnFonts.remove(context, "Courier-Bold")
        }
        @Suppress("DEPRECATION")
        val papers = File(android.os.Environment.getExternalStorageDirectory(), "Papers").apply { mkdirs() }
        listOf("Lease 2026.pdf", "Gas bill.pdf", "Riverside survey.pdf").forEach { File(papers, it).writeText("%PDF-1.4 $it") }
        for (several in listOf(false, true)) ActivityScenario.launch<com.yourname.pdftoolkit.ui.picker.PickerActivity>(
            com.yourname.pdftoolkit.ui.picker.PickerActivity.intent(context, arrayOf("application/pdf"), several)
        ).use { app ->
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Gas bill").fetchSemanticsNodes().isNotEmpty() }
            if (several) listOf("Gas bill", "Lease 2026").forEach { compose.onNodeWithText(it).performClick() }
            app.shoot("$theme-l${if (several) 1 else 0}-picker")
            if (!several) {
                compose.onNode(hasSetTextAction()).performTextInput("lea")
                compose.waitForIdle()
                app.shoot("$theme-l2-picker-search")
            }
        }
        TestFiles.gallery((0 until 14).map { n ->
            TestFiles.picture(File(papers, listOf("Camera", "WhatsApp Images", "Screenshots")[n % 3] + "/Photo $n.jpg"), android.graphics.Color.HSVToColor(floatArrayOf(n * 25f, 0.5f, 0.8f)))
        })
        TestFiles.Gallery.files[3].let { file ->
            fun Bitmap?.about() = this?.run { "$config " + Integer.toHexString(if (config == Bitmap.Config.HARDWARE) 0 else getPixel(width / 2, height / 2)) }
            val uri = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 3)
            println("PIXELS file ${android.graphics.BitmapFactory.decodeFile(file.path).about()}, small " +
                runCatching { context.contentResolver.loadThumbnail(uri, android.util.Size(320, 320), null).about() })
        }
        for (types in listOf(arrayOf("image/*"), arrayOf("application/pdf", "image/*"))) ActivityScenario.launch<com.yourname.pdftoolkit.ui.picker.PickerActivity>(
            com.yourname.pdftoolkit.ui.picker.PickerActivity.intent(context, types, true)
        ).use { app ->
            if (types.size > 1) tap(R.string.picker_tab_pictures)
            compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("Photo 0.jpg", substring = true).fetchSemanticsNodes().isNotEmpty() }
            listOf(4, 1).forEach { compose.onNodeWithContentDescription("Photo $it.jpg", substring = true).performClick() }
            Thread.sleep(1500)
            compose.waitForIdle()
            app.shoot("$theme-m${types.size}-pictures")
        }
        TestFiles.Gallery.files = emptyList()
        papers.deleteRecursively()
        val shared = (1..3).map { n ->
            File(context.filesDir, "Photo $n.jpg").also { file ->
                val bitmap = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.rgb(60 * n, 140, 220 - 40 * n))
                file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
            }.let(Uri::fromFile)
        }
        for ((n, files) in listOf(shared, listOf(pdf(), shared[0])).withIndex()) ActivityScenario.launch<ViewerActivity>(
            Intent(Intent.ACTION_SEND_MULTIPLE).setClass(context, ViewerActivity::class.java).setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files))
        ).use { app ->
            waitFor(if (n == 0) R.string.shared_make_pdf else R.string.shared_join)
            app.shoot("$theme-k$n-shared")
            compose.onNodeWithText(context.getString(if (n == 0) R.string.shared_make_pdf else R.string.shared_join)).performClick()
            compose.waitForIdle()
            Thread.sleep(1500)
            app.shoot("$theme-k$n-shared-tool")
        }
        listOf("content://some.explorer.files/storage/emulated/0/Download/Lease.pdf", "content://some.explorer.files/12").forEachIndexed { n, address ->
            val refused = Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java)
                .setDataAndType(Uri.parse(address), "application/pdf")
            org.robolectric.Shadows.shadowOf(context.contentResolver)
                .registerInputStreamSupplier(Uri.parse(address)) { throw SecurityException("no grant") }
            ActivityScenario.launch<ViewerActivity>(refused).use { app ->
                waitFor(R.string.viewer_open_failed_title)
                compose.onNodeWithText(context.getString(if (n == 0) R.string.files_phone_allow else R.string.viewer_open_choose)).assertExists()
                app.shoot("$theme-i$n-refused")
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { app ->
            val made = OutputFolderManager.createOutputStream(context, "Riverside survey.pdf")!!
            made.outputStream.use { out -> context.contentResolver.openInputStream(pdf())!!.use { it.copyTo(out) } }
            app.onActivity {
                it.setContent {
                    PDFToolkitTheme {
                        ResultDialog(true, "Compression Complete", "Before: 3.8 MB\nAfter: 1.9 MB\n\nSaved to: x", {}, made.outputFile.contentUri)
                    }
                }
            }
            waitFor(R.string.result_save_to)
            Thread.sleep(1500)
            app.shoot("$theme-g-result", dialog = true)
        }
    }

    /** A form with all kinds of fields. */
    private fun form(): Uri = File(context.filesDir, "Membership form.pdf").let { file ->
        com.yourname.pdftoolkit.TestFiles.form(file)
        Uri.fromFile(file)
    }

    @Test
    fun tools() {
        val stored = runBlocking { OpenDocumentStore.import(context, pdf(), "Riverside survey.pdf")!!.uri }
        val form = runBlocking { OpenDocumentStore.import(context, form(), "Membership form.pdf")!!.uri }
        val themes = listOf(false, true)
        for (dark in themes) for ((id, screen) in listOf(
            "split" to Screen.Split, "sign" to Screen.SignPdf, "watermark" to Screen.Watermark, "organize" to Screen.Organize,
            "reorder" to Screen.Reorder, "ocr" to Screen.Ocr, "lock" to Screen.Security, "crop" to Screen.CropPdf,
            "rotate" to Screen.Rotate, "extract" to Screen.Extract, "images" to Screen.PdfToImage, "numbers" to Screen.PageNumber,
            "compress" to Screen.Compress, "unlock" to Screen.Unlock, "flatten" to Screen.Flatten, "invert" to Screen.InvertPdf, "repair" to Screen.Repair,
            "details" to Screen.Metadata, "text" to Screen.ExtractText, "merge" to Screen.Merge, "form" to Screen.FillForms
        )) {
            if (dark && id !in setOf("form", "merge", "reorder", "compress", "flatten")) continue
            ActivityScenario.launch(MainActivity::class.java).use { app ->
                app.onActivity { activity ->
                    activity.setContent {
                        val navController = rememberNavController()
                        PDFToolkitTheme(darkTheme = dark) {
                            NavHost(navController, toolRoute(screen) + "?uri={uri}") { pdfToolScreens(navController) }
                        }
                        LaunchedEffect(Unit) { navController.navigate(toolRoute(screen, if (id == "form") form else stored)) }
                    }
                }
                // The previews run the tool first
                Thread.sleep(2500)
                compose.waitForIdle()
                Thread.sleep(700)
                app.shoot("tool-$id" + if (dark) "-dark" else "")
                if (id == "form") {
                    compose.onNodeWithContentDescription("Full name").performClick()
                    Thread.sleep(900)
                    compose.waitForIdle()
                    compose.onNodeWithContentDescription("Full name").performTextInput("Mohammed Arshadullah")
                    Thread.sleep(1500)
                    app.shoot("tool-form-typing" + if (dark) "-dark" else "")
                }
            }
        }
        // What a trial version leaves, before and after a tick.
        val trial = File(context.filesDir, "Trial copy.pdf").let { file ->
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(context.contentResolver.openInputStream(pdf())).use { document ->
                document.pages.forEach { page ->
                    com.tom_roush.pdfbox.pdmodel.PDPageContentStream(document, page, com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.setNonStrokingColor(200, 60, 60)
                        for (x in 0..1) for (y in 0..3) {
                            cs.beginText()
                            cs.setFont(com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA, 22f)
                            cs.setTextMatrix(com.tom_roush.pdfbox.util.Matrix.getRotateInstance(Math.toRadians(35.0), 60f + x * 260, 90f + y * 190))
                            cs.showText("Made with PaperMill Trial")
                            cs.endText()
                        }
                    }
                }
                document.save(file)
            }
            runBlocking { OpenDocumentStore.import(context, Uri.fromFile(file), "Trial copy.pdf")!!.uri }
        }
        for (dark in themes) ActivityScenario.launch(MainActivity::class.java).use { app ->
            app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = dark) { com.yourname.pdftoolkit.ui.screens.UnwatermarkScreen({}, trial) } } }
            val suffix = if (dark) "-dark" else ""
            compose.waitUntil(30_000) { compose.waitForIdle(); compose.onAllNodesWithText("PaperMill", substring = true).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1500)
            app.shoot("tool-unwatermark$suffix")
            compose.onAllNodesWithText("PaperMill", substring = true).onFirst().performScrollTo().performClick()
            Thread.sleep(2500)
            app.shoot("tool-unwatermark-ticked$suffix")
        }
        for (dark in themes) ActivityScenario.launch(MainActivity::class.java).use { app ->
            runBlocking {
                com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "font", "app:FolixText")
                com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "color", "#7A2E8F")
            }
            app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = dark) { com.yourname.pdftoolkit.ui.screens.WatermarkScreen({}, stored) } } }
            val suffix = if (dark) "-dark" else ""
            Thread.sleep(3500)
            compose.onNodeWithText(context.getString(R.string.edge_bold)).performScrollTo()
            app.shoot("tool-watermark-own$suffix")
            // What stands in the two dialogs.
            val fonts = com.yourname.pdftoolkit.ui.viewer.LetterFonts.own(context)
            app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = dark) { com.yourname.pdftoolkit.ui.components.ToolPage("Font", {}, bottom = {}) { com.yourname.pdftoolkit.ui.components.ToolCard { com.yourname.pdftoolkit.ui.components.FontList(fonts[5], emptyList<com.yourname.pdftoolkit.ui.viewer.LetterFont>() to fonts, {}, {}) }; com.yourname.pdftoolkit.ui.components.ToolCard { com.yourname.pdftoolkit.ui.components.ColourPicker(0x7A2E8F) {} } } } } }
            Thread.sleep(2500)
            app.shoot("tool-choosers$suffix")
        }
        // A header with a logo, a line and the chapter, and what it finds in its way.
        runBlocking {
            File(context.filesDir, "header_footer").mkdirs()
            File(picture(0).path!!).copyTo(File(context.filesDir, "header_footer/logo_1"), overwrite = true)
            com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(
                context, "header_footer", "all",
                """{"texts":{"TOP_RIGHT":"[file], [date]","BOTTOM_LEFT":"[chapter]","BOTTOM_RIGHT":"Page [page] of [pages]"},"logoSpot":"TOP_LEFT","logoHeight":30,"size":11,"color":1785824,"bold":true,"distance":24,"line":true,"style":"DIGITS","mirror":false}"""
            )
        }
        for (dark in themes) ActivityScenario.launch(MainActivity::class.java).use { app ->
            app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = dark) { com.yourname.pdftoolkit.ui.screens.HeaderFooterScreen({}, stored) } } }
            Thread.sleep(3500)
            compose.waitForIdle()
            Thread.sleep(1500)
            val suffix = if (dark) "-dark" else ""
            app.shoot("tool-edge$suffix")
            compose.onNodeWithContentDescription(context.getString(R.string.edge_top_left)).performClick()
            app.shoot("tool-edge-logo$suffix")
            compose.onNodeWithText(context.getString(R.string.edge_mirror)).performScrollTo()
            app.shoot("tool-edge-pages$suffix")
            compose.onNodeWithText(context.getString(R.string.edge_line)).performScrollTo()
            app.shoot("tool-edge-look$suffix")
        }
        for ((id, screen) in listOf<Pair<String, @androidx.compose.runtime.Composable () -> Unit>>(
            "html" to { com.yourname.pdftoolkit.ui.screens.HtmlToPdfScreen({}) },
            "word" to { com.yourname.pdftoolkit.ui.screens.DocToPdfScreen({}) },
            "pictures" to { com.yourname.pdftoolkit.ui.screens.ImageToolsScreen("resize", {}, listOf(picture(0), picture(1))) },
            "saved" to { com.yourname.pdftoolkit.ui.screens.MultiOutputResultScreen("PDF to Images", listOf(picture(0), picture(1), picture(2)), true) {} },
            "empty" to { com.yourname.pdftoolkit.ui.screens.MergeScreen({}) }
        )) ActivityScenario.launch(MainActivity::class.java).use { app ->
            app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = false) { screen() } } }
            Thread.sleep(1200)
            app.shoot("tool-$id")
        }
    }

    private fun picture(number: Int): Uri = File(context.filesDir, "photo $number.jpg").let { file ->
        val bitmap = Bitmap.createBitmap(400, 300 + number * 120, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(listOf(0xFF8FB3A5, 0xFFC9A27E, 0xFF7E8FC9)[number].toInt())
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        Uri.fromFile(file)
    }

    /** Pages that were scanned before, as Google's scanner cannot run here. */
    private fun scan(theme: String) {
        val draft = com.yourname.pdftoolkit.ui.scan.ScanDraft(context)
        fun open() = ActivityScenario.launch(MainActivity::class.java).also {
            waitFor(R.string.nav_tab_tools)
            compose.onNodeWithContentDescription(context.getString(R.string.add_title)).performClick()
            compose.waitForIdle()
            it.shoot("$theme-h0-add")
            tap(R.string.add_scan)
            compose.waitForIdle()
        }
        // Reading the text needs a real phone, so the walk switches it off.
        kotlinx.coroutines.runBlocking { com.yourname.pdftoolkit.util.ToolSettingsStore.saveBoolean(context, "scan2", "searchable", true) }
        draft.clear()
        open().use { app ->
            waitFor(R.string.scan_start)
            app.shoot("$theme-h-scan")
        }
        val page = context.contentResolver.openInputStream(pdf())!!.use { com.tom_roush.pdfbox.pdmodel.PDDocument.load(it) }.use {
            com.tom_roush.pdfbox.rendering.PDFRenderer(it).renderImage(0, 2f)
        }
        val picture = File(context.filesDir, "scan.jpg").apply { outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        draft.add(List(4) { android.net.Uri.fromFile(picture) }, cleaned = true)
        open().use { app ->
            waitFor(R.string.scan_save)
            Thread.sleep(1500)
            app.shoot("$theme-h2-pages")
            compose.onNodeWithContentDescription(context.getString(R.string.cd_page_number, 2)).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(context.getString(R.string.viewer_rotate)).performClick()
            Thread.sleep(1500)
            app.shoot("$theme-h3-page")
            tap(R.string.action_done)
            compose.onNodeWithContentDescription(context.getString(R.string.scan_options)).performClick()
            app.shoot("$theme-h4-options")
            app.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            tap(R.string.scan_searchable)
            tap(R.string.scan_save)
            try {
                // The work comes back to the main thread between its steps, which only moves on when asked here.
                compose.waitUntil(60_000) { compose.waitForIdle(); ShadowDialog.getLatestDialog()?.isShowing == true }
            } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
                app.shoot("$theme-h5-stuck")
                val said = org.robolectric.shadows.ShadowLog.getLogs().filter { it.type >= android.util.Log.WARN }.takeLast(12)
                throw AssertionError("The scan was not saved. " + said.joinToString(" | ") { "${it.tag}: ${it.msg} ${it.throwable?.stackTraceToString()?.take(1500).orEmpty()}" }, e)
            }
            Thread.sleep(1500)
            app.shoot("$theme-h5-saved", dialog = true)
            // Some phones start the window below the status bar, so it is shorter than the screen.
            var room = 0
            app.onActivity {
                val decor = ShadowDialog.getLatestDialog().window!!.decorView
                room = decor.height - 130
                decor.measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(decor.width, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(room, android.view.View.MeasureSpec.EXACTLY)
                )
                decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
            }
            val open = compose.onAllNodesWithText(context.getString(R.string.action_open)).onLast().fetchSemanticsNode()
            val bottom = open.positionInRoot.y + open.size.height
            check(bottom <= room) { "The main button ends at $bottom of $room" }
        }
        draft.clear()
    }

    /** Links, contents, marks and attached files in the viewer, and changing files in Files. */
    @Test
    fun places() {
        val file = File(context.filesDir, "Riverside survey.pdf")
        pdf()
        PDDocument.load(file).use { document ->
            fun attached(name: String, bytes: ByteArray) = com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification().apply {
                this.file = name; fileUnicode = name
                embeddedFile = com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile(document, bytes.inputStream()).apply { size = bytes.size }
            }
            document.documentCatalog.names = com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary(document.documentCatalog).apply {
                embeddedFiles = com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode().apply {
                    names = mapOf("a" to attached("Water levels.xlsx", ByteArray(48_000)), "b" to attached("Site photo.jpg", ByteArray(812_000)))
                }
            }
            document.getPage(0).annotations = listOf(com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink().apply {
                rectangle = PDRectangle(60f, 300f, 475f, 200f)
                action = com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI().apply { uri = "https://www.example.com/rivers/flood-map?place=riverside" }
            })
            fun line(tool: com.yourname.pdftoolkit.ui.screens.AnnotationTool, page: Int, y: Float, color: Long, width: Float) = com.yourname.pdftoolkit.ui.screens.AnnotationStroke(
                page, tool, androidx.compose.ui.graphics.Color(color), listOf(Offset(60f / 595, y), Offset(330f / 595, y)), width
            )
            val marked = File(context.filesDir, "marked.pdf")
            document.save(marked)
            runBlocking {
                com.yourname.pdftoolkit.ui.viewer.PdfEditWriter(context).write(marked, com.yourname.pdftoolkit.ui.viewer.PdfEdits(
                    strokes = listOf(
                        line(com.yourname.pdftoolkit.ui.screens.AnnotationTool.HIGHLIGHTER, 0, 1 - 724f / 842, 0xFFFFEE00, 0.024f),
                        line(com.yourname.pdftoolkit.ui.screens.AnnotationTool.UNDERLINE, 2, 1 - 678f / 842, 0xFFD32F2F, 0.002f),
                        line(com.yourname.pdftoolkit.ui.screens.AnnotationTool.HIGHLIGHTER, 4, 1 - 644f / 842, 0xFF7CFFB2, 0.024f)
                    ), notes = mapOf(1 to listOf(com.yourname.pdftoolkit.ui.screens.TextNote("Ask Priya for the 2024 readings", 0.7f, 0.2f)))
                ), file)
            }
        }
        val intent = Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(Uri.fromFile(file), "application/pdf")
        ActivityScenario.launch<ViewerActivity>(intent).use { app ->
            fun back() { app.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }
            fun menu() { compose.onNodeWithContentDescription(context.getString(R.string.cd_more_options)).performClick(); compose.waitForIdle() }
            waitFor(R.string.viewer_annotate)
            Thread.sleep(2500)
            app.shoot("p1-marked")
            menu(); tap(R.string.viewer_places)
            app.shoot("p2-contents")
            back(); menu(); tap(R.string.viewer_marks_all)
            Thread.sleep(1500)
            app.shoot("p3-marks")
            back(); menu(); tap(R.string.viewer_files)
            app.shoot("p4-files")
            back()
            compose.onAllNodesWithContentDescription(context.getString(R.string.cd_page_number, 1), useUnmergedTree = true).onFirst().performTouchInput { click(percentOffset(0.5f, 0.52f)) }
            waitFor(R.string.viewer_link_title)
            app.shoot("p5-link", dialog = true)
        }
    }

    /** A sheet on a dark lid, turned or seen from the side, and an open book. */
    private fun scans(): Uri = File(context.filesDir, "Old letters.pdf").let { file ->
        fun sheet(canvas: Canvas, seed: Long, left: Float = 90f, right: Float = 810f) {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.color = 0xFFF6F5F0.toInt(); canvas.drawRect(left, 111f, right, 1129f, paint)
            paint.color = 0xFF28282D.toInt()
            val random = java.util.Random(seed)
            for (line in 0 until 27) if (line % 8 != 7) { var x = left + 70; while (x < right - 100) { val wide = 14f + random.nextInt(50); canvas.drawRect(x, 190f + line * 33, minOf(x + wide, right - 70), 201f + line * 33, paint); x += wide + 9 } }
            paint.color = 0xFF9C4A3A.toInt(); canvas.drawCircle(right - 130, 1040f, 38f, paint)
        }
        fun image(wide: Int, draw: Canvas.() -> Unit) = Bitmap.createBitmap(wide, 1240, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(0xFF3A3028.toInt()); draw() } }
        PDDocument().use { document ->
            fun add(picture: Bitmap) {
                val page = PDPage(PDRectangle(picture.width * 0.6f, 744f)).also(document::addPage)
                PDPageContentStream(document, page).use { it.drawImage(com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromImage(document, picture, 0.9f), 0f, 0f, picture.width * 0.6f, 744f) }
            }
            add(image(900) { rotate(4.3f, 450f, 620f); sheet(this, 3) })
            add(image(900) { concat(android.graphics.Matrix().apply { setPolyToPoly(floatArrayOf(90f, 111f, 810f, 111f, 810f, 1129f, 90f, 1129f), 0, floatArrayOf(150f, 130f, 760f, 160f, 830f, 1120f, 60f, 1080f), 0, 4) }); sheet(this, 4) })
            add(image(1700) { drawColor(0xFFF6F5F0.toInt()); sheet(this, 5, 60f, 850f); sheet(this, 6, 870f, 1650f); drawRect(850f, 0f, 870f, 1240f, android.graphics.Paint().apply { color = 0xFFB8B4A8.toInt() }) })
            document.save(file)
        }
        Uri.fromFile(file)
    }

    /** What 1.6.3 brought. */
    @Test
    fun news() {
        val letters = scans()
        val survey = pdf()
        fun show(app: ActivityScenario<MainActivity>, dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) = app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = dark) { content() } } }
        fun waitForText(text: Int) = compose.waitUntil(60_000) { compose.waitForIdle(); compose.onAllNodesWithText(context.getString(text)).fetchSemanticsNodes().isNotEmpty() }
        for (dark in listOf(false, true)) ActivityScenario.launch(MainActivity::class.java).use { app ->
            val suffix = if (dark) "-dark" else ""
            show(app, dark) { com.yourname.pdftoolkit.ui.screens.GreyScreen({}, survey) }
            Thread.sleep(3000); compose.waitForIdle(); Thread.sleep(1500)
            app.shoot("n-grey$suffix")
            show(app, dark) { com.yourname.pdftoolkit.ui.screens.StraightenScreen({}, letters) }
            waitForText(R.string.straighten_action)
            Thread.sleep(1200)
            app.shoot("n-straight$suffix")
            tap(R.string.straighten_after)
            Thread.sleep(3000)
            app.shoot("n-straight-after$suffix")
            compose.onNodeWithContentDescription(context.getString(R.string.tool_more)).performClick()
            Thread.sleep(3000)
            app.shoot("n-straight-side$suffix")
            tap(R.string.straighten_now)
            Thread.sleep(800); compose.waitForIdle()
            compose.onNodeWithContentDescription(context.getString(R.string.straighten_corners, 2)).performTouchInput { swipe(percentOffset(0.2f, 0.12f), percentOffset(0.3f, 0.25f)) }
            compose.waitForIdle()
            compose.onNodeWithText(context.getString(R.string.straighten_leave)).performScrollTo()
            app.shoot("n-straight-hand$suffix")
            show(app, dark) { com.yourname.pdftoolkit.ui.screens.HalveScreen({}, letters) }
            waitForText(R.string.halve_action)
            Thread.sleep(1500)
            app.shoot("n-halve$suffix")
            compose.onNodeWithText(context.getString(R.string.halve_right_note)).performScrollTo()
            app.shoot("n-halve-more$suffix")
            show(app, dark) { com.yourname.pdftoolkit.ui.components.ToolPage("Files", {}, bottom = {}) { com.yourname.pdftoolkit.ui.components.ToolCard { listOf("grey", "straighten", "halve").forEach { androidx.compose.material3.Icon(com.yourname.pdftoolkit.ui.viewer.ViewerTools.icon(it), null, androidx.compose.ui.Modifier.padding(8.dp).size(64.dp)) } } } }
            app.shoot("n-icons$suffix")
        }
        // A scan with an open book in it.
        val draft = com.yourname.pdftoolkit.ui.scan.ScanDraft(context)
        draft.clear()
        val book = PDDocument.load(File(letters.path!!)).use { com.tom_roush.pdfbox.rendering.PDFRenderer(it).renderImage(2, 1f) }
        val picture = File(context.filesDir, "book.jpg").apply { outputStream().use { book.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        draft.add(listOf(Uri.fromFile(picture)), cleaned = true)
        ActivityScenario.launch(MainActivity::class.java).use { app ->
            show(app, false) { com.yourname.pdftoolkit.ui.screens.ScanToPdfScreen({}) }
            compose.waitUntil(30_000) { compose.waitForIdle(); compose.onAllNodesWithText(context.getString(R.string.scan_halve)).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1000)
            app.shoot("n-scan-book")
            tap(R.string.scan_halve)
            Thread.sleep(3000)
            app.shoot("n-scan-halved")
            org.junit.Assert.assertEquals(2, draft.pages().size)
        }
        draft.clear()
        // The strip of pages: held, and hidden.
        val intent = Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(survey, "application/pdf")
        ActivityScenario.launch<ViewerActivity>(intent).use { app ->
            waitFor(R.string.viewer_annotate)
            Thread.sleep(2500)
            fun menu() { compose.onNodeWithContentDescription(context.getString(R.string.cd_more_options)).performClick(); compose.waitForIdle() }
            menu()
            app.shoot("n-menu")
            app.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            app.shoot("n-strip")
        }
        val gone = Intent(Intent.ACTION_VIEW, Uri.parse("folix://shortcut/none")).setClass(context, ViewerActivity::class.java)
        ActivityScenario.launch<ViewerActivity>(gone).use { app -> waitFor(R.string.shortcut_gone_title); app.shoot("n-gone") }
    }

    /** What 1.7 brought: tools that change the open PDF. */
    @Test
    fun apply() {
        for (theme in listOf("light", "dark")) {
            AppCompatDelegate.setDefaultNightMode(if (theme == "dark") AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            val intent = Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java).setDataAndType(pdf(), "application/pdf")
            ActivityScenario.launch<ViewerActivity>(intent).use { app ->
                fun back() { app.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }
                fun menu() { compose.onNodeWithContentDescription(context.getString(R.string.cd_more_options)).performClick(); compose.waitForIdle() }
                fun ready(text: Int) = try {
                    compose.waitUntil(30_000) { compose.waitForIdle(); compose.onAllNodes(hasText(context.getString(text)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
                    app.shoot("a-stuck")
                    throw AssertionError(Thread.getAllStackTraces().filterKeys { "Dispatcher" in it.name || "main" in it.name.lowercase() }.entries.joinToString("\n") { (thread, stack) -> thread.name + stack.take(12).joinToString("") { "\n   $it" } }, e)
                }
                fun tool(name: Int) {
                    ready(R.string.viewer_annotate)
                    tap(R.string.nav_tab_tools)
                    waitFor(R.string.viewer_find_tool)
                    compose.onNodeWithTag("ToolGrid", useUnmergedTree = true).performScrollToNode(hasText(context.getString(name)))
                    tap(name)
                    compose.waitForIdle()
                }
                tool(R.string.tool_grey); ready(R.string.apply); Thread.sleep(2500)
                app.shoot("a-$theme-1-grey")
                tap(R.string.apply)
                ready(R.string.viewer_annotate); Thread.sleep(2500)
                app.shoot("a-$theme-2-done")
                tool(R.string.tool_add_watermark); ready(R.string.apply); Thread.sleep(1500)
                app.shoot("a-$theme-3-watermark")
                tap(R.string.apply)
                ready(R.string.viewer_annotate); Thread.sleep(2500)
                tool(R.string.tool_compress_pdf); waitFor(R.string.apply); Thread.sleep(1000)
                app.shoot("a-$theme-4-compress")
                tap(R.string.apply_new_file)
                compose.waitForIdle()
                app.shoot("a-$theme-5-apart")
                back(); ready(R.string.viewer_annotate)
                tool(R.string.tool_sign_pdf); waitFor(R.string.apply); Thread.sleep(1500)
                app.shoot("a-$theme-6-sign")
                back(); ready(R.string.viewer_annotate); Thread.sleep(1500)
                menu(); app.shoot("a-$theme-7-menu")
                tap(R.string.applied_title); compose.waitForIdle()
                app.shoot("a-$theme-8-list", dialog = true)
                tap(R.string.action_close)
                // As it is once the message has gone.
                compose.mainClock.advanceTimeBy(15_000)
                app.shoot("a-$theme-9-pill")
            }
            ActivityScenario.launch(MainActivity::class.java).use { app ->
                app.onActivity { it.setContent { PDFToolkitTheme(darkTheme = theme == "dark") { com.yourname.pdftoolkit.ui.screens.AboutScreen({}) } } }
                app.shoot("a-$theme-about")
                compose.onNodeWithText(context.getString(R.string.about_copyright)).performScrollTo()
                app.shoot("a-$theme-about-end")
                compose.onNodeWithText(context.getString(R.string.about_news)).performScrollTo().performClick(); compose.waitForIdle()
                app.shoot("a-$theme-news", dialog = true)
            }
        }
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
    }

    @Test
    fun light() = walk("light")

    @Test
    fun dark() {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        try {
            walk("dark")
        } finally {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
    }
}
