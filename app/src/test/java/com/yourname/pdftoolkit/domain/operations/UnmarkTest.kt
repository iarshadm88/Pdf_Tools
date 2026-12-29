package com.yourname.pdftoolkit.domain.operations

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import com.yourname.pdftoolkit.ui.viewer.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** Watermarks put on in the ways that other programs do it, fonts of one's own, and typing in the PDF's own letters. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnmarkTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val face by lazy { BundledFaces.of(context) }

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun PDPageContentStream.words(text: String, x: Float, y: Float, size: Float = 14f, turn: Double = 0.0) {
        beginText(); setFont(PDType1Font.HELVETICA, size); setTextMatrix(Matrix.getRotateInstance(Math.toRadians(turn), x, y)); showText(text); endText()
    }

    private fun pdf(password: String? = null, stamp: (PDDocument, PDPageContentStream) -> Unit = { _, _ -> }): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            repeat(5) { i ->
                val page = PDPage(PDRectangle.A4).also(document::addPage)
                PDPageContentStream(document, page).use {
                    it.words("Report of the year, page ${i + 1}", 72f, 780f, 10f)
                    it.words("The water was ${listOf("high", "low", "calm", "wild", "clear")[i]} and the path was dry", 72f, 680f)
                }
                PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stamp(document, it) }
            }
            if (password != null) document.protect(com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy(password, password, com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission()))
            document.save(file)
        }
    }

    private fun texts(file: File) = PDDocument.load(file).use { document -> (1..document.numberOfPages).map { page -> PDFTextStripper().apply { startPage = page; endPage = page; sortByPosition = true }.getText(document).trim() } }
    private fun picture(file: File, page: Int): Bitmap = PDDocument.load(file).use { PDFRenderer(it).renderImage(page, 1f) }
    private fun different(a: Bitmap, b: Bitmap): Int = (0 until a.height).sumOf { y -> (0 until a.width).count { x -> val p = a.getPixel(x, y); val q = b.getPixel(x, y); listOf(0, 8, 16).sumOf { abs((p shr it and 0xFF) - (q shr it and 0xFF)) } > 60 } }

    private fun gone(file: File, wanted: (Repeated) -> Boolean) {
        val plain = pdf()
        val found = Unmark.find(file, face)
        val item = found.items.filter { Unmark.isWorthy(it, found.looked) }.firstOrNull(wanted) ?: throw AssertionError("Not among ${found.items.map { "${it.kind} ${it.title} ${it.pages.size}x${it.most}" }}")
        val out = folder.newFile()
        assertEquals(5, Unmark.remove(file, out, setOf(item.key), face))
        assertEquals(texts(plain), texts(out))
        for (page in listOf(0, 3)) different(picture(plain, page), picture(out, page)).let { assertTrue("Page $page: $it dots differ", it < 12) }
    }

    @Test
    fun `slanted words, many times on each page`() = gone(pdf { _, cs -> for (x in 0..2) for (y in 0..3) cs.words("Made with PDF Maker Trial", 40f + x * 180, 80f + y * 200, 18f, 35.0) }) { it.most == 12 && it.kind == Kind.SLANTED && "Trial" in it.title!! }

    @Test
    fun `the same picture, stored again for each page`() {
        val logo = Bitmap.createBitmap(200, 80, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 200) for (y in 0 until 80) setPixel(x, y, 0xFF000000.toInt() or (x * 1000 + y)) }
        gone(pdf { document, cs -> cs.saveGraphicsState(); cs.drawImage(LosslessFactory.createFromImage(document, logo), 150f, 300f, 300f, 120f); cs.restoreGraphicsState() }) { it.kind == Kind.PICTURE }
    }

    @Test
    fun `a drawing that is kept once`() {
        var form: PDFormXObject? = null
        gone(pdf { document, cs ->
            val made = form ?: PDFormXObject(document).apply { bBox = PDRectangle(400f, 100f); resources = PDResources() }.also { new -> form = new; PDPageContentStream(document, new, new.stream.createOutputStream()).use { it.words("EVALUATION COPY", 10f, 30f, 40f) } }
            cs.saveGraphicsState(); cs.transform(Matrix.getRotateInstance(Math.toRadians(45.0), 150f, 250f)); cs.drawForm(made); cs.restoreGraphicsState()
        }) { it.kind == Kind.DRAWING && "EVALUATION" in it.title!! }
    }

    @Test
    fun `those that Folix put on, in any font and colour`() {
        val plain = pdf()
        val font = LetterFonts.own(context).first { it.name == "Montserrat" }
        for (place in listOf(WatermarkPosition.CENTER, WatermarkPosition.TILED)) {
            val marked = folder.newFile()
            val type = WatermarkType.Text("Draft for Sam", 40f, 45f, 0x7A2E8F, font, bold = true)
            val result = runBlocking { PdfWatermarker().addWatermark(context, Uri.fromFile(plain), Uri.fromFile(marked), WatermarkConfig(type, place, 1f)) }
            assertTrue(result.errorMessage, result.success)
            PDDocument.load(marked).use { document -> assertTrue(document.getPage(0).resources.let { all -> all.fontNames.any { all.getFont(it).let { font -> font.isEmbedded && "F27" in font.name.replace(" ", "") } } }) }
            val ink = picture(marked, 0).let { page -> (0 until page.width).any { x -> (0 until page.height).any { y -> page.getPixel(x, y) == 0xFF7A2E8F.toInt() } } }
            assertTrue("The colour is not there", ink)
            gone(marked) { it.marked }
        }
    }

    @Test
    fun `the page itself is not called a watermark`() {
        val found = Unmark.find(pdf(), face)
        assertEquals(listOf("Report of the year, page 1"), found.items.filter { Unmark.isWorthy(it, found.looked) }.map { it.title })
    }

    @Test
    fun `a header in every font that comes with Folix`() {
        val fonts = LetterFonts.own(context)
        assertTrue("${fonts.size}", fonts.size > 45)
        assertEquals(fonts.size, fonts.map { it.name }.distinct().size)
        for (font in fonts) for (bold in listOf(false, true)) {
            val out = folder.newFile()
            runBlocking { PdfHeaderFooter.write(pdf(), out, HeaderFooter(mapOf(EdgeSpot.TOP_LEFT to "Riverside é 12"), font = font, bold = bold, color = 0x0B7285)) }
            assertTrue(font.name + texts(out).first(), "Riverside" in texts(out).first())
        }
        assertEquals(fonts[3], LetterFonts.find(context, fonts[3].key))
        assertNull(LetterFonts.find(context, ""))
    }

    @Test
    fun `typing shows the letters of the PDF, as they will be saved`() {
        val source = pdf(password = "")
        PDDocument.load(source).use { document ->
            val geometry = PageGeometry.of(document.getPage(1))
            val lines = LineReader.read(document, 1).lines.mapIndexed { i, line -> LineOnPage.of(1, i, line, geometry) }
            val line = lines.first { "water" in it.text }
            val typing = Typing(1, listOf(PickedRow(line, 14, 17)), LineEditor(document, face).look(1, line.number, 0, line.text.length)!!, null, 0)
            val size = Size(1190f, 1684f)
            // Nothing typed yet: the caret stands among the letters of the page itself.
            val still = LiveWords.of(typing, typing.before, lines, size)!!
            line.spots.forEachIndexed { i, spot -> assertEquals(spot.x, still.place(i - typing.start).foot.x, 0.001f) }
            val typed = "The water was quite deep and the path was dry"
            Rehearsal.of(context, document, 1).use { page ->
                val (changes, more) = typing.changes(typed)
                val seen = page.tried(changes, more, null)
                val live = LiveWords.of(typing, typed, seen, size)!!
                val places = typed.indices.map { live.along(it, size) }
                assertEquals(places.sorted(), places)
                // The letters of the field take up as much room as those of the PDF.
                val rooms = roomsOf(live, typed, size, 2f) { 10f }
                var x = 0f
                typed.indices.forEach { i -> assertEquals(live.along(i, size) * 2f, x, 0.05f); x += 10f + rooms[i] }
                // What was typed since then takes its usual room, and the rest stays.
                val later = roomsOf(live, "The water was quite very deep and the path was dry", size, 2f) { 10f }
                assertEquals(0f, later[21], 0f)
                assertEquals(rooms[4], later[4], 0f)
                assertEquals(rooms.last(), later.last(), 0f)
                val strip = page.draw(Rect(0f, 0.1f, 1f, 0.3f), 595f, 842f)
                assertEquals(595, strip.width)
                assertTrue("Something is drawn", (0 until strip.width).any { a -> (0 until strip.height).any { b -> strip.getPixel(a, b) and 0xFF < 100 } })
            }
        }
    }
}
