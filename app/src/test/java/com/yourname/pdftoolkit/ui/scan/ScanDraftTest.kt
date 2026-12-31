package com.yourname.pdftoolkit.ui.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.yourname.pdftoolkit.domain.operations.PdfScanner
import com.yourname.pdftoolkit.domain.operations.ScanConfig
import com.yourname.pdftoolkit.domain.operations.ScanPageSize
import com.yourname.pdftoolkit.ui.screens.ScanToPdfViewModel
import com.yourname.pdftoolkit.ui.viewer.Pictures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.GregorianCalendar

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanDraftTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val draft = ScanDraft(context)

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(context)
        draft.clear()
    }

    /** A white page, black at the top. */
    private fun picture(name: String, width: Int = 210, height: Int = 297): Uri = File(context.filesDir, "$name.jpg").let { file ->
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).run {
            drawColor(Color.WHITE)
            clipRect(0, 0, width, height / 4)
            drawColor(Color.BLACK)
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        Uri.fromFile(file)
    }

    private fun shape(page: ScanPage) = Pictures.load(context, page.uri, 4000f)!!.let { it.width.toFloat() / it.height }

    @Test
    fun `pages survive Folix being closed, in their order`() {
        draft.add(listOf(picture("a"), picture("b")), cleaned = true)
        val pages = draft.add(listOf(picture("c")), cleaned = false)
        assertEquals(pages, ScanDraft(context).pages())
        assertEquals(listOf(true, true, false), pages.map { it.cleaned })
    }

    @Test
    fun `pages can be moved, replaced and removed`() {
        val (a, b, c) = draft.add(listOf(picture("a"), picture("b"), picture("c")), cleaned = true)
        assertEquals(listOf(c, a, b), draft.move(c, 0))
        assertEquals(listOf(a, b, c), draft.move(c, 9))
        val replaced = draft.replace(b, listOf(picture("d")), cleaned = false)
        assertEquals(listOf(a, c), listOf(replaced[0], replaced[2]))
        assertFalse(replaced[1].cleaned)
        assertFalse(b.file.exists())
        assertEquals(listOf(a, c), draft.remove(replaced[1]))
    }

    @Test
    fun `turning a page four times brings it back`() {
        var page = draft.add(listOf(picture("a")), cleaned = true).single()
        val upright = shape(page)
        page = draft.turn(page).single()
        assertEquals(1 / upright, shape(page), 0.01f)
        // A quarter turn to the right: what was on top is on the right now.
        Pictures.load(context, page.uri, 4000f)!!.let {
            assertTrue(Color.red(it.getPixel(it.width - 5, it.height / 2)) < 60)
            assertTrue(Color.red(it.getPixel(5, it.height / 2)) > 200)
        }
        repeat(3) { page = draft.turn(page).single() }
        assertEquals(upright, shape(page), 0.01f)
    }

    @Test
    fun `the PDF has every page, in its own shape and not larger than asked`() = runBlocking {
        val uris = listOf(picture("a4", 2100, 2970), picture("wide", 2970, 2100), picture("slip", 600, 2400))
        val target = File(context.cacheDir, "made.pdf")
        val made = PdfScanner(context).imagesToPdf(uris, Uri.fromFile(target), ScanConfig(pageSize = ScanPageSize.AUTO, maxDpi = 100))
        assertTrue(made.success)
        assertEquals(3, made.pagesScanned)
        PDDocument.load(target).use { document ->
            val sizes = document.pages.map { it.mediaBox.width.toInt() to it.mediaBox.height.toInt() }
            assertEquals(listOf(595 to 841, 841 to 595, 210 to 841), sizes)
            val resources = document.getPage(0).resources
            val image = resources.getXObject(resources.xObjectNames.first()) as com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
            assertTrue("${image.height}", image.height in 1100..1240)
        }
    }

    @Test
    fun `Folix cannot go online`() {
        val asked = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions
        assertFalse(android.Manifest.permission.INTERNET in asked.orEmpty())
    }

    @Test
    fun `a scan is named after its day`() {
        assertEquals("Scan 26 Dec 2026", ScanToPdfViewModel.defaultName(GregorianCalendar(2026, 11, 26).time))
    }

    @Test
    fun `an open book becomes two pages at its fold, the left one first`() {
        val file = File(context.filesDir, "book.jpg")
        val book = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        Canvas(book).run {
            drawColor(Color.WHITE)
            drawRect(100f, 100f, 500f, 700f, android.graphics.Paint().apply { color = Color.RED })
            drawRect(720f, 100f, 1100f, 700f, android.graphics.Paint().apply { color = Color.BLUE })
        }
        file.outputStream().use { book.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val (single, double) = draft.add(listOf(picture("a"), Uri.fromFile(file)), cleaned = true)
        assertFalse(ScanDraft.isDouble(single)); assertTrue(ScanDraft.isDouble(double))
        assertFalse("lying on its side it is not wide", ScanDraft.isDouble(draft.turn(double)[1]))
        val pages = draft.halve(listOf(draft.turn(draft.turn(draft.turn(draft.pages()[1])[1])[1])[1]))
        assertEquals(3, pages.size); assertEquals(single, pages[0]); assertTrue(pages.all { it.cleaned })
        val (left, right) = pages.drop(1).map { Pictures.load(context, it.uri, 4000f)!! }
        assertEquals(610f, left.width.toFloat(), 12f); assertEquals(1200, left.width + right.width); assertEquals(800, right.height)
        assertTrue(Color.red(left.getPixel(300, 400)) > 200 && Color.blue(left.getPixel(300, 400)) < 60)
        assertTrue(Color.blue(right.getPixel(300, 400)) > 200 && Color.red(right.getPixel(300, 400)) < 60)
    }
}
