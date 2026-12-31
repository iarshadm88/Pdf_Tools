package com.yourname.pdftoolkit.domain.operations

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.PDFTextStripperByArea
import com.yourname.pdftoolkit.ui.crop.CropPages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot

/** Scans that lie crooked, pages in halves, PDFs without colours, and TIFF pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanToolsTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun picture(file: File, page: Int = 0): Bitmap = PDDocument.load(file).use { PDFRenderer(it).renderImage(page, 1f) }
    private fun light(color: Int) = (Color.red(color) + Color.green(color) + Color.blue(color)) / 3

    // region Straighten

    /** A sheet with lines of text on a dark lid, turned by [degrees] or pulled to [corners]. */
    private fun scan(degrees: Float, back: Int = Color.rgb(25, 25, 28), corners: FloatArray? = null): Bitmap = Bitmap.createBitmap(900, 1240, Bitmap.Config.ARGB_8888).also { image ->
        val canvas = Canvas(image)
        canvas.drawColor(back)
        if (corners != null) canvas.concat(android.graphics.Matrix().apply { setPolyToPoly(floatArrayOf(90f, 111f, 810f, 111f, 810f, 1129f, 90f, 1129f), 0, corners, 0, 4) }) else canvas.rotate(degrees, 450f, 620f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(246, 245, 240); canvas.drawRect(90f, 111f, 810f, 1129f, paint)
        paint.color = Color.rgb(40, 40, 45)
        val random = java.util.Random(3)
        for (line in 0 until 27) if (line % 8 != 7) { var x = 160f; while (x < 700) { val wide = 14f + random.nextInt(50); canvas.drawRect(x, 190f + line * 33, minOf(x + wide, 740f), 201f + line * 33, paint); x += wide + 9 } }
    }

    private fun pdfOf(image: Bitmap, more: (PDDocument) -> Unit = {}) = folder.newFile().also { file ->
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(540f, 744f)).also(document::addPage)
            PDPageContentStream(document, page).use { it.drawImage(JPEGFactory.createFromImage(document, image, 0.9f), 0f, 0f, 540f, 744f) }
            more(document)
            document.save(file)
        }
    }

    private fun straight(source: File): Pair<File, FoundSheet> = runBlocking {
        val pages = CropPages.open(source, emptyMap())
        val found = PDDocument.load(source).use { Straightener.find(it, pages, 0) }!!
        val target = folder.newFile()
        Straightener.write(pages, target, mapOf(0 to found.corners))
        pages.close()
        target to found
    }

    @Test
    fun aCrookedScanIsTurnedAndCut() {
        for (degrees in listOf(-5f, 2.4f)) {
            val source = pdfOf(scan(degrees)) { document -> PDPage(PDRectangle.A4).also(document::addPage).let { page -> PDPageContentStream(document, page).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 700f); it.showText("A page with real text on it"); it.endText() } } }
            val (made, found) = straight(source)
            assertTrue(found.hasEdges)
            assertEquals(degrees, found.degrees, 0.2f)
            val image = picture(made)
            assertEquals(432f, image.width.toFloat(), 6f); assertEquals(611f, image.height.toFloat(), 7f)
            for (x in listOf(3, image.width - 4)) for (y in listOf(3, image.height / 2, image.height - 4)) assertTrue("dark at $x $y", light(image.getPixel(x, y)) > 200)
            runBlocking { val pages = CropPages.open(source, emptyMap()); PDDocument.load(source).use { assertNull(Straightener.find(it, pages, 1)) }; pages.close() }
            assertTrue("The picture was packed again", made.length() < source.length() * 1.2)
        }
    }

    @Test
    fun aPhotoFromTheSideIsPulledFlat() {
        val corners = floatArrayOf(140f, 160f, 770f, 120f, 835f, 1130f, 70f, 1090f)
        val (made, found) = straight(pdfOf(scan(0f, Color.rgb(110, 80, 60), corners)))
        val on = found.corners.on(900f, 1240f).all
        for (i in 0..3) assertTrue("$i: ${on[i]}", hypot(on[i].x - corners[i * 2], on[i].y - corners[i * 2 + 1]) < 10)
        val image = picture(made)
        for (x in listOf(4, image.width - 5)) for (y in listOf(4, image.height / 2, image.height - 5)) assertTrue("dark at $x $y", light(image.getPixel(x, y)) > 180)
    }

    // endregion

    // region Halves

    @Test
    fun aSpreadBecomesTwoPages() {
        val source = folder.newFile()
        PDDocument().use { document ->
            repeat(3) { i ->
                val page = PDPage(if (i == 0) PDRectangle(300f, 420f) else PDRectangle(600f, 420f)).also(document::addPage)
                PDPageContentStream(document, page).use { cs -> for ((x, text) in if (i == 0) listOf(40f to "cover") else listOf(40f to "left$i", 340f to "right$i")) { cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 20f); cs.newLineAtOffset(x, 200f); cs.showText(text); cs.endText() } }
            }
            document.save(source)
        }
        fun seen(file: File) = PDDocument.load(file).use { document -> document.pages.map { page ->
            // The area counts from the corner of what is seen, as the page is shown.
            val area = PDFTextStripperByArea().apply { addRegion("page", android.graphics.RectF(0f, 0f, page.cropBox.width, page.cropBox.height)); extractRegions(page) }
            area.getTextForRegion("page").trim()
        } }
        val target = folder.newFile()
        assertEquals(5, Halver.write(source, target, mapOf(1 to Halving(), 2 to Halving())))
        assertEquals(listOf("cover", "left1", "right1", "left2", "right2"), seen(target))
        Halver.write(source, target, mapOf(1 to Halving(), 2 to Halving()), second = true)
        assertEquals(listOf("cover", "right1", "left1", "right2", "left2"), seen(target))
        PDDocument.load(target).use { assertEquals(300f, it.getPage(2).cropBox.width, 0.1f) }
    }

    // endregion

    // region Black and white

    @Test
    fun coloursBecomeGreysAndTextStaysText() {
        val source = folder.newFile()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(400f, 400f)).also(document::addPage)
            PDPageContentStream(document, page).use { cs ->
                cs.setNonStrokingColor(255, 0, 0); cs.addRect(10f, 10f, 80f, 80f); cs.fill()
                cs.setStrokingColor(0, 0, 255); cs.setLineWidth(20f); cs.moveTo(210f, 50f); cs.lineTo(290f, 50f); cs.stroke()
                val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(0, 200, 0)) }
                cs.drawImage(LosslessFactory.createFromImage(document, image), 10f, 110f, 80f, 80f)
                cs.drawImage(JPEGFactory.createFromImage(document, image), 110f, 110f, 80f, 80f)
                cs.beginText(); cs.setNonStrokingColor(200, 30, 90); cs.setFont(PDType1Font.HELVETICA_BOLD, 30f); cs.newLineAtOffset(10f, 330f); cs.showText("Red words"); cs.endText()
            }
            document.save(source)
        }
        val target = folder.newFile()
        assertEquals(1, Grey.write(source, target))
        val before = picture(source); val after = picture(target)
        for (y in 0 until 400 step 4) for (x in 0 until 400 step 4) after.getPixel(x, y).let { assertTrue("colour at $x $y", maxOf(Color.red(it), Color.green(it), Color.blue(it)) - minOf(Color.red(it), Color.green(it), Color.blue(it)) <= 3) }
        for ((x, y) in listOf(50 to 350, 250 to 350, 50 to 250, 150 to 250)) before.getPixel(x, y).let { assertEquals("$x $y", Grey.of(Color.red(it).toFloat(), Color.green(it).toFloat(), Color.blue(it).toFloat()), Color.red(after.getPixel(x, y)).toFloat(), 8f) }
        PDDocument.load(target).use { document ->
            assertTrue("Red words" in PDFTextStripper().getText(document))
            assertFalse(Regex("\\b(rg|RG|k|K|scn?)\\b").containsMatchIn(String(document.getPage(0).contents.readBytes(), Charsets.ISO_8859_1)))
        }
    }

    @Test
    fun ourOwnGreyJpegsAreRead() {
        val (width, height) = 203 to 131
        val grey = ByteArray(width * height) { i -> val x = i % width; val y = i / width; (if (x in 60..90 && y in 30..80) 20 else 120 + x / 2 + (y % 7) * 3).coerceIn(0, 255).toByte() }
        val bytes = ByteArrayOutputStream().also { GreyJpeg.write(grey, width, height, 90, it) }.toByteArray()
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(width, image.width); assertEquals(height, image.height)
        var sum = 0L
        for (y in 0 until height) for (x in 0 until width) sum += abs(Color.red(image.getPixel(x, y)) - (grey[y * width + x].toInt() and 255))
        assertTrue("off by ${sum.toDouble() / grey.size}", sum.toDouble() / grey.size < 3)
        assertTrue("${bytes.size}", bytes.size < grey.size / 2)
    }

    // endregion

    // region Grey pictures that the PDF library cannot show

    @Test
    fun compressingAGreyScanDoesNotMakeItBlank() {
        val (width, height) = 1000 to 1400
        fun dot(x: Int, y: Int) = if (x in 200..500 && y in 300..700) 30 + (x * 7 + y * 13) % 11 else 225 + (x * 31 + y * 17) % 19
        val eight = ByteArray(width * height) { i -> dot(i % width, i / width).toByte() }
        val four = ByteArray(width / 2 * height) { i -> val x = i % (width / 2) * 2; val y = i / (width / 2); (dot(x, y) / 16 shl 4 or dot(x + 1, y) / 16).toByte() }
        for ((bits, data, space) in listOf(Triple(8, eight, "grey"), Triple(4, four, "grey"), Triple(8, eight, "icc"))) {
            val source = folder.newFile(); val target = folder.newFile()
            PDDocument().use { document ->
                val page = PDPage(PDRectangle(500f, 700f)).also(document::addPage)
                val image = com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject(com.tom_roush.pdfbox.pdmodel.common.PDStream(document), null)
                image.cosObject.createOutputStream(com.tom_roush.pdfbox.cos.COSName.FLATE_DECODE).use { it.write(data) }
                image.width = width; image.height = height; image.bitsPerComponent = bits
                image.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.TYPE, com.tom_roush.pdfbox.cos.COSName.XOBJECT); image.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.SUBTYPE, com.tom_roush.pdfbox.cos.COSName.IMAGE)
                val kind: com.tom_roush.pdfbox.cos.COSBase = if (space == "grey") com.tom_roush.pdfbox.cos.COSName.DEVICEGRAY else com.tom_roush.pdfbox.cos.COSArray().apply {
                    add(com.tom_roush.pdfbox.cos.COSName.ICCBASED); add(document.document.createCOSStream().apply { setInt(com.tom_roush.pdfbox.cos.COSName.N, 1); setItem(com.tom_roush.pdfbox.cos.COSName.ALTERNATE, com.tom_roush.pdfbox.cos.COSName.DEVICEGRAY); createOutputStream().use { it.write(ByteArray(128)) } })
                }
                image.cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.COLORSPACE, kind)
                PDPageContentStream(document, page).use { it.drawImage(image, 0f, 0f, 500f, 700f) }
                document.save(source)
            }
            runBlocking { target.outputStream().use { PdfCompressor().compressPdf(context, android.net.Uri.fromFile(source), it, CompressionLevel.MEDIUM) {} } }.getOrThrow()
            PDDocument.load(target).use { document ->
                val image = document.getPage(0).resources.let { it.getXObject(it.xObjectNames.first()) } as com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
                val made = image.picture()!!
                val dark = light(made.getPixel(made.width * 35 / 100, made.height * 35 / 100)); val bright = light(made.getPixel(made.width * 80 / 100, made.height * 80 / 100))
                assertTrue("$bits $space: $dark and $bright", dark < 70 && bright > 200)
            }
        }
    }

    // endregion

    // region TIFF

    private fun tiff(name: String) = folder.newFile().also { file -> javaClass.getResourceAsStream("/tiff/$name.tif")!!.use { input -> file.outputStream().use { input.copyTo(it) } } }
    private fun pages(file: File) = ArrayList<Bitmap>().also { all -> Tiffs.read(file) { _, page -> all += page } }
    private fun near(what: String, color: Int, red: Int, green: Int, blue: Int, by: Int = 14) = assertTrue("$what: ${Color.red(color)} ${Color.green(color)} ${Color.blue(color)}", abs(Color.red(color) - red) <= by && abs(Color.green(color) - green) <= by && abs(Color.blue(color) - blue) <= by)

    @Test
    fun tiffsOfAllUsualKindsAreRead() {
        for (kind in listOf("rgb_raw", "rgb_tiff_lzw", "rgb_tiff_adobe_deflate", "rgb_packbits", "rgb_jpeg", "rgb_predictor", "palette", "cmyk")) {
            val image = pages(tiff(kind)).single()
            assertEquals(kind, 300 to 200, image.width to image.height)
            near(kind, image.getPixel(60, 60), 200, 30, 40); near(kind, image.getPixel(230, 140), 20, 60, 190); near(kind, image.getPixel(290, 10), 250, 250, 245)
        }
        pages(tiff("grey")).single().let { near("grey", it.getPixel(60, 60), 82, 82, 82); near("grey", it.getPixel(290, 10), 249, 249, 249) }
        for (kind in listOf("bw_group4", "bw_group3", "bw_tiff_ccitt", "bw_raw")) pages(tiff(kind)).single().let { near(kind, it.getPixel(60, 60), 0, 0, 0); near(kind, it.getPixel(230, 140), 0, 0, 0); near(kind, it.getPixel(290, 10), 255, 255, 255); near(kind, it.getPixel(5, 190), 255, 255, 255) }
        val turned = pages(tiff("turned")).single()
        assertEquals(200 to 300, turned.width to turned.height)
        near("turned", turned.getPixel(139, 60), 200, 30, 40)
        val all = pages(tiff("pages"))
        assertEquals(3, all.size)
        near("page 3", all[2].getPixel(240, 140), 82, 82, 82)
    }

    @Test
    fun tilesAndTheOtherOrderOfBytesAreReadToo() {
        // 40 by 20 dots in tiles of 16 by 16, the high byte first.
        val tiles = 6; val size = 16 * 16 * 3
        val out = ByteBuffer.allocate(8 + 2 + 11 * 12 + 4 + 6 + tiles * 8 + tiles * size)
        out.put("MM".toByteArray()).putShort(42).putInt(8)
        val after = 8 + 2 + 11 * 12 + 4
        fun entry(tag: Int, type: Int, count: Int, value: Int) { out.putShort(tag.toShort()).putShort(type.toShort()).putInt(count); if (type == 3 && count == 1) out.putShort(value.toShort()).putShort(0) else out.putInt(value) }
        out.putShort(11)
        entry(256, 3, 1, 40); entry(257, 3, 1, 20); entry(258, 3, 3, after); entry(259, 3, 1, 1); entry(262, 3, 1, 2); entry(277, 3, 1, 3); entry(284, 3, 1, 1)
        entry(322, 3, 1, 16); entry(323, 3, 1, 16); entry(324, 4, tiles, after + 6); entry(325, 4, tiles, after + 6 + tiles * 4)
        out.putInt(0); repeat(3) { out.putShort(8) }
        repeat(tiles) { out.putInt(after + 6 + tiles * 8 + it * size) }; repeat(tiles) { out.putInt(size) }
        repeat(tiles) { tile -> repeat(256) { i -> out.put((tile * 40).toByte()).put((i % 16 * 10).toByte()).put(7) } }
        val image = pages(folder.newFile().apply { writeBytes(out.array()) }).single()
        assertEquals(40 to 20, image.width to image.height)
        near("first", image.getPixel(3, 2), 0, 30, 7, 0); near("third", image.getPixel(35, 5), 80, 30, 7, 0); near("last", image.getPixel(39, 19), 200, 70, 7, 0)
    }

    @Test
    fun damagedTiffsSaySoAndDoNotStopTheApp() {
        val good = tiff("rgb_tiff_lzw").readBytes()
        val random = java.util.Random(8)
        repeat(120) { n ->
            val bad = if (n % 3 == 0) good.copyOf(8 + random.nextInt(good.size - 8)) else good.copyOf().also { bytes -> repeat(6) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() } }
            try { Tiffs.read(folder.newFile().apply { writeBytes(bad) }) { _, page -> page.recycle() } } catch (e: java.io.IOException) { /* What it should say. */ }
        }
        assertFalse(Tiffs.isOne(folder.newFile().apply { writeText("%PDF-1.4") })); assertTrue(Tiffs.isOne(tiff("grey")))
    }

    // endregion
}
