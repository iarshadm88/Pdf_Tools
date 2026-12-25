package com.yourname.pdftoolkit.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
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
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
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
    }

    private fun pdf(): Uri = File(context.filesDir, "Riverside survey.pdf").let { file ->
        PDDocument().use { document ->
            for (n in 1..12) {
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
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

    private fun ActivityScenario<ViewerActivity>.shoot(name: String) {
        compose.waitForIdle()
        Thread.sleep(400)
        compose.waitForIdle()
        onActivity { activity ->
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(folder!!).mkdirs()
            File(folder, "$name.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            val small = Bitmap.createScaledBitmap(bitmap, view.width / 2, view.height / 2, true)
            File(folder, "$name.small").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }
        }
    }

    private fun tap(text: Int) = compose.onAllNodesWithText(context.getString(text)).onLast().performClick()

    private fun waitFor(text: Int) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(context.getString(text)).fetchSemanticsNodes().isNotEmpty()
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
            app.shoot("$theme-1-viewer")
            tap(R.string.viewer_annotate)
            tap(R.string.viewer_highlight)
            app.shoot("$theme-2-annotate")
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
            app.shoot("$theme-7-compress")
        }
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
