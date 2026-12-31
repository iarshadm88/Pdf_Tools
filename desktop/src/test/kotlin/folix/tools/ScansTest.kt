package folix.tools

import folix.Pdfium
import folix.Samples
import folix.tools.studio.*
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot

class ScansTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file(name: String) = File(folder.root, name)

    /** A sheet with text and a picture, lying on a scanner or a table. [corners] are its corners in the scan, in dots. */
    private fun scene(corners: Corners, back: Color, wide: Int = 900, high: Int = 1240, paper: Color = Color(245, 244, 240), seed: Int = 1, photo: Boolean = true, shadow: Boolean = false, text: Boolean = true, face: String = Font.SANS_SERIF, extra: String? = null): BufferedImage {
        val sheet = BufferedImage(1000, 1414, BufferedImage.TYPE_INT_RGB)
        val random = Random(seed.toLong())
        sheet.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            color = paper; fillRect(0, 0, 1000, 1414)
            color = Color(40, 40, 45); font = Font(face, Font.PLAIN, 22)
            if (extra != null) drawString(extra, 300, 1340)
            if (text) for (line in 0 until 34) if (line % 9 != 8 && !(photo && line in 10..18)) drawString((0..12).joinToString(" ") { "abcdefghijklmnop".substring(0, 2 + random.nextInt(8)) }.take(66 - if (line % 9 == 7) 30 else 0), 110, 130 + line * 36)
            if (photo) { paint = GradientPaint(150f, 480f, Color(60, 90, 140), 850f, 800f, Color(210, 170, 90)); fillRect(150, 470, 700, 320) }
            dispose()
        }
        val from = sheet.getRGB(0, 0, 1000, 1414, null, 0, 1000)
        val slant = Slant(corners, Corners(At(0f, 0f), At(1000f, 0f), At(1000f, 1414f), At(0f, 1414f)))
        return BufferedImage(wide, high, BufferedImage.TYPE_INT_RGB).also { image ->
            for (y in 0 until high) for (x in 0 until wide) {
                val at = slant.at(x + 0.5f, y + 0.5f)
                var dot = if (at.x in 0f..999.4f && at.y in 0f..1413.4f) from[at.y.toInt() * 1000 + at.x.toInt()] else {
                    val near = maxOf(-at.x, at.x - 1000, -at.y, at.y - 1414)
                    if (shadow && near < 9) back.rgb and 0xFFFFFF - 0x303030 else back.rgb
                }
                val grain = random.nextInt(13) - 6
                dot = listOf(16, 8, 0).fold(0) { all, s -> (all shl 8) or ((dot shr s and 255) + grain).coerceIn(0, 255) }
                image.setRGB(x, y, dot)
            }
        }
    }

    private fun turned(degrees: Double, width: Float, height: Float, x: Float, y: Float): Corners {
        val c = Math.cos(Math.toRadians(degrees)).toFloat(); val s = Math.sin(Math.toRadians(degrees)).toFloat()
        fun at(a: Float, b: Float) = At(x + (a - width / 2) * c - (b - height / 2) * s, y + (a - width / 2) * s + (b - height / 2) * c)
        return Corners(at(0f, 0f), at(width, 0f), at(width, height), at(0f, height))
    }

    private fun find(image: BufferedImage) = Straight.find(Straightener.light(image), image.width, image.height)
    private fun miss(found: Corners, real: Corners, wide: Int, high: Int) = found.on(wide.toFloat(), high.toFloat()).all.zip(real.all).maxOf { (a, b) -> hypot(a.x - b.x, a.y - b.y) }

    @Test
    fun sheetsOnADarkLidAreFoundAtAnyAngle() {
        for (degrees in listOf(-7.0, -3.2, -0.9, 0.4, 1.7, 4.5, 8.0)) for (back in listOf(Color(20, 20, 22), Color(120, 118, 115), Color(120, 80, 50))) {
            val real = turned(degrees, 720f, 1018f, 455f, 610f)
            val found = find(scene(real, back))
            assertTrue("$degrees on $back: not found", found.hasEdges)
            assertEquals("$degrees on $back", degrees.toFloat(), found.degrees, 0.15f)
            assertTrue("$degrees on $back: off by ${miss(found.corners, real, 900, 1240)}", miss(found.corners, real, 900, 1240) < 7)
        }
    }

    @Test
    fun aWhiteLidOnlyGetsTheAngle() {
        for (degrees in listOf(-4.0, -1.1, 0.7, 2.6, 6.0)) {
            val found = find(scene(turned(degrees, 760f, 1075f, 450f, 620f), Color(245, 244, 240)))
            assertFalse("$degrees", found.hasEdges)
            assertEquals(degrees.toFloat(), found.degrees, 0.12f)
        }
    }

    @Test
    fun straightPagesStayAsTheyAre() {
        val whole = find(scene(turned(0.0, 900f, 1240f, 450f, 620f), Color.WHITE))
        assertTrue("${whole.degrees} ${whole.corners}", whole.isNothing || abs(whole.degrees) < 0.06f)
        assertTrue(find(BufferedImage(800, 1100, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = Color.WHITE; fillRect(0, 0, 800, 1100); dispose() } }).isNothing)
        // A cover that is dark up to its edges is not a sheet on a dark lid.
        val cover = BufferedImage(800, 1100, BufferedImage.TYPE_INT_RGB)
        val random = Random(5)
        cover.createGraphics().apply {
            paint = GradientPaint(0f, 0f, Color(30, 40, 90), 800f, 1100f, Color(120, 60, 40)); fillRect(0, 0, 800, 1100)
            repeat(260) { color = Color(random.nextInt(200), random.nextInt(200), random.nextInt(200)); fillOval(random.nextInt(800) - 30, random.nextInt(1100) - 30, 20 + random.nextInt(90), 20 + random.nextInt(90)) }
            dispose()
        }
        assertFalse(find(cover).hasEdges)
    }

    @Test
    fun aPhotoFromTheSideIsFoundToo() {
        val real = Corners(At(140f, 160f), At(760f, 120f), At(830f, 1120f), At(70f, 1080f))
        val found = find(scene(real, Color(105, 75, 55)))
        assertTrue(found.hasEdges)
        assertTrue("off by ${miss(found.corners, real, 900, 1240)}", miss(found.corners, real, 900, 1240) < 9)
    }

    @Test
    fun onlyOneDarkEdgeIsCutOffWhereThereIsOnlyOne() {
        // The sheet lies in the corner of the glass, a little turned, with the lid showing on the right and below.
        val real = turned(1.2, 800f, 1131f, 405f, 575f)
        val found = find(scene(real, Color(60, 60, 60)))
        assertTrue(found.hasEdges)
        assertEquals(1.2f, found.degrees, 0.15f)
        val on = found.corners.on(900f, 1240f)
        assertTrue("$on", abs(on.topRight.x - real.topRight.x) < 8 && abs(on.bottomLeft.y - real.bottomLeft.y) < 8)
    }

    private fun pdfOf(name: String, vararg images: BufferedImage, words: Boolean = false, more: (PDDocument) -> Unit = {}) = file(name).also { target ->
        PDDocument().use { document ->
            images.forEach { image ->
                val page = PDPage(PDRectangle(image.width * 0.6f, image.height * 0.6f)).also(document::addPage)
                PDPageContentStream(document, page).use {
                    it.drawImage(JPEGFactory.createFromImage(document, image, 0.85f), 0f, 0f, page.mediaBox.width, page.mediaBox.height)
                    if (words) { it.beginText(); it.setRenderingMode(org.apache.pdfbox.pdmodel.graphics.state.RenderingMode.NEITHER); it.setFont(PDType1Font.HELVETICA, 12f); it.newLineAtOffset(page.mediaBox.width / 2, page.mediaBox.height / 2); it.showText("findme"); it.endText() }
                }
            }
            more(document)
            document.save(target)
        }
    }

    private fun picture(file: File, page: Int = 0) = Pdfium.open(file, null).use { val s = it.size(page); it.image(page, s.width.toInt(), s.height.toInt()) }
    private fun light(image: BufferedImage, x: Int, y: Int) = Color(image.getRGB(x, y)).let { (it.red + it.green + it.blue) / 3 }

    @Test
    fun aCrookedScanBecomesItsSheet() {
        val real = turned(3.0, 720f, 1018f, 455f, 610f)
        val source = pdfOf("scan.pdf", scene(real, Color(20, 20, 22)), words = true) { document ->
            val page = PDPage(PDRectangle.A4).also(document::addPage)
            PDPageContentStream(document, page).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 700f); it.showText("This page has real text on it"); it.endText() }
        }
        val target = file("straight.pdf")
        val corners = Input(source).opened { document -> Pdfium.open(source, null).use { drawn -> assertNull(Straightener.find(document, drawn, 1)); Straightener.find(document, drawn, 0)!!.corners } }
        assertEquals(0, Straightener.write(Input(source), target, mapOf(0 to corners)))
        Pdfium.open(target, null).use { made ->
            assertEquals(720 * 0.6f, made.size(0).width, 5f); assertEquals(1018 * 0.6f, made.size(0).height, 6f)
            assertEquals("findme", made.words(0).trim())
            // Its place went along: from the middle of the scan to nearly the middle of the sheet.
            val box = made.text(0).box(0)
            assertEquals(made.size(0).width / 2, box.left, 12f); assertEquals(made.size(0).height / 2, box.bottom, 18f)
            assertTrue("real text" in made.words(1))
        }
        val image = picture(target)
        for (x in listOf(3, image.width - 4)) for (y in listOf(3, image.height / 2, image.height - 4)) assertTrue("dark at $x $y", light(image, x, y) > 200)
        assertTrue("The picture was not packed again", target.length() < source.length() * 1.1)
        // Level now.
        assertEquals(0f, find(image).degrees, 0.2f)
    }

    @Test
    fun aSlantedPhotoIsDrawnFromTheFront() {
        val real = Corners(At(140f, 160f), At(760f, 120f), At(830f, 1120f), At(70f, 1080f))
        val source = pdfOf("photo.pdf", scene(real, Color(105, 75, 55)), words = true)
        val target = file("front.pdf")
        val corners = Input(source).opened { document -> Pdfium.open(source, null).use { Straightener.find(document, it, 0)!!.corners } }
        assertEquals(1, Straightener.write(Input(source), target, mapOf(0 to corners)))
        val image = picture(target)
        for (x in listOf(4, image.width - 5)) for (y in listOf(4, image.height / 2, image.height - 5)) assertTrue("dark at $x $y: ${light(image, x, y)}", light(image, x, y) > 190)
        Pdfium.open(target, null).use { assertEquals("findme", it.words(0).trim()) }
        assertEquals(0f, find(image).degrees, 0.4f)
    }

    @Test
    fun turnedPagesAreStraightenedAsTheyAreSeen() {
        val real = turned(2.0, 720f, 1018f, 455f, 610f)
        val upright = scene(real, Color(20, 20, 22))
        // The scan lies on its side in the file, and the page says so.
        val lying = BufferedImage(1240, 900, BufferedImage.TYPE_INT_RGB).also { for (y in 0 until 1240) for (x in 0 until 900) it.setRGB(y, 899 - x, upright.getRGB(x, y)) }
        val source = pdfOf("lying.pdf", lying) { it.getPage(0).rotation = 90 }
        val target = file("lying straight.pdf")
        val corners = Input(source).opened { document -> Pdfium.open(source, null).use { Straightener.find(document, it, 0)!!.also { f -> assertEquals(2f, f.degrees, 0.2f) }.corners } }
        Straightener.write(Input(source), target, mapOf(0 to corners))
        val image = picture(target)
        assertTrue(image.height > image.width)
        for (x in listOf(3, image.width - 4)) for (y in listOf(3, image.height - 4)) assertTrue(light(image, x, y) > 200)
        assertEquals(0f, find(image).degrees, 0.2f)
    }

    @Test
    fun coloursBecomeGreysAndTextStaysText() {
        val source = file("colours.pdf")
        PDDocument().use { document ->
            repeat(2) { i ->
                val page = PDPage(PDRectangle(400f, 400f)).also(document::addPage)
                PDPageContentStream(document, page).use { cs ->
                    cs.setNonStrokingColor(Color.RED); cs.addRect(10f, 10f, 80f, 80f); cs.fill()
                    cs.setNonStrokingColor(0f, 1f, 1f, 0f); cs.addRect(110f, 10f, 80f, 80f); cs.fill()
                    cs.setStrokingColor(Color.BLUE); cs.setLineWidth(20f); cs.moveTo(210f, 50f); cs.lineTo(290f, 50f); cs.stroke()
                    val image = BufferedImage(60, 60, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = Color(0, 200, 0); fillRect(0, 0, 60, 60); dispose() } }
                    cs.drawImage(LosslessFactory.createFromImage(document, image), 10f, 110f, 80f, 80f)
                    cs.drawImage(JPEGFactory.createFromImage(document, image), 110f, 110f, 80f, 80f)
                    cs.beginText(); cs.setNonStrokingColor(Color(200, 30, 90)); cs.setFont(PDType1Font.HELVETICA_BOLD, 30f); cs.newLineAtOffset(10f, 330f); cs.showText("Red words"); cs.endText()
                    if (i == 1) {
                        val run = PDShadingType2(org.apache.pdfbox.cos.COSDictionary()).apply {
                            shadingType = 2; colorSpace = org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB.INSTANCE
                            coords = org.apache.pdfbox.cos.COSArray().apply { setFloatArray(floatArrayOf(210f, 110f, 290f, 190f)) }
                            function = org.apache.pdfbox.pdmodel.common.function.PDFunctionType2(org.apache.pdfbox.cos.COSDictionary().apply {
                                setInt(org.apache.pdfbox.cos.COSName.FUNCTION_TYPE, 2); setItem(org.apache.pdfbox.cos.COSName.DOMAIN, org.apache.pdfbox.cos.COSArray().apply { setFloatArray(floatArrayOf(0f, 1f)) }); setInt(org.apache.pdfbox.cos.COSName.N, 1)
                                setItem(org.apache.pdfbox.cos.COSName.C0, org.apache.pdfbox.cos.COSArray().apply { setFloatArray(floatArrayOf(1f, 0f, 0f)) }); setItem(org.apache.pdfbox.cos.COSName.C1, org.apache.pdfbox.cos.COSArray().apply { setFloatArray(floatArrayOf(0f, 0f, 1f)) })
                            })
                        }
                        cs.saveGraphicsState(); cs.addRect(210f, 110f, 80f, 80f); cs.clip(); cs.shadingFill(run); cs.restoreGraphicsState()
                    }
                }
            }
            document.save(source)
        }
        val target = file("grey.pdf")
        assertEquals(2, Grey.write(Input(source), target))
        for (page in 0..1) {
            val before = picture(source, page); val after = picture(target, page)
            for (y in 0 until 400 step 3) for (x in 0 until 400 step 3) {
                val a = Color(before.getRGB(x, y)); val b = Color(after.getRGB(x, y))
                assertTrue("colour at $x $y of ${page + 1}: $b", maxOf(b.red, b.green, b.blue) - minOf(b.red, b.green, b.blue) <= 2)
                if (a == b || y > 390) continue
            }
            for ((x, y) in listOf(50 to 350, 150 to 350, 250 to 350, 50 to 250, 150 to 250)) {
                val a = Color(before.getRGB(x, y)); val b = Color(after.getRGB(x, y))
                assertEquals("$x $y", Grey.of(a.red.toFloat(), a.green.toFloat(), a.blue.toFloat()), b.red.toFloat(), if (x == 150 && y == 350) 18f /* Everybody mixes inks a little differently. */ else 9f)
            }
            Pdfium.open(target, null).use { assertTrue("Red words" in it.words(page)) }
        }
        // Really no colour in the instructions of the first page, not only a sheet over them.
        PDDocument.load(target).use { document -> val text = String(document.getPage(0).contents.readBytes(), Charsets.ISO_8859_1); assertFalse(Regex("\\b(rg|RG|k|K|scn?)\\b").containsMatchIn(text)) }
        val plain = file("plain.pdf"); val again = file("plain grey.pdf")
        Samples.letter(plain)
        Grey.write(Input(plain), again)
        assertEquals(Pdfium.open(plain, null).use { it.words(0) }, Pdfium.open(again, null).use { it.words(0) })
    }

    @Test
    fun widePagesAreCutInTwoInReadingOrder() {
        val source = file("book.pdf")
        PDDocument().use { document ->
            repeat(3) { i ->
                val page = PDPage(if (i == 0) PDRectangle(300f, 420f) else PDRectangle(600f, 420f)).apply { if (i == 2) { mediaBox = PDRectangle(420f, 600f); rotation = 90 } }.also(document::addPage)
                PDPageContentStream(document, page).use { cs ->
                    if (i == 2) cs.transform(org.apache.pdfbox.util.Matrix(0f, 1f, -1f, 0f, 420f, 0f))
                    for ((x, text) in if (i == 0) listOf(40f to "cover") else listOf(40f to "left$i", 340f to "right$i")) { cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 20f); cs.newLineAtOffset(x, 200f); cs.showText(text); cs.endText() }
                }
            }
            document.documentCatalog.documentOutline = org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline().apply { addLast(org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem().apply { title = "Third"; setDestination(document.getPage(2)) }) }
            document.save(source)
        }
        fun visible(file: File) = Pdfium.open(file, null).use { pdf -> (0 until pdf.pageCount).map { page -> val s = pdf.size(page); val text = pdf.text(page); text.text.indices.filter { text.isDrawn(it) && text.box(it).middle.x in 0f..s.width }.map { text.text[it] }.joinToString("").trim() } }
        val target = file("halves.pdf")
        assertEquals(5, Halver.write(Input(source), target, mapOf(1 to Halving(), 2 to Halving(0.5f))))
        assertEquals(listOf("cover", "left1", "right1", "left2", "right2"), visible(target))
        Pdfium.open(target, null).use { assertEquals(3, it.chapters().single().page); assertEquals(300f, it.size(4).width, 0.5f); assertEquals(420f, it.size(4).height, 0.5f) }
        Halver.write(Input(source), target, mapOf(1 to Halving(), 2 to Halving()), second = true)
        assertEquals(listOf("cover", "right1", "left1", "right2", "left2"), visible(target))
        Pdfium.open(target, null).use { assertEquals(3, it.chapters().single().page) }
        assertTrue(target.length() < source.length() * 1.4)
    }

    @Test
    fun theFoldOfABookIsFound() {
        val image = BufferedImage(900, 620, BufferedImage.TYPE_BYTE_GRAY)
        image.createGraphics().apply {
            color = Color(235, 235, 235); fillRect(0, 0, 900, 620); color = Color(40, 40, 40); font = Font(Font.SANS_SERIF, Font.PLAIN, 13)
            for (line in 0..24) { drawString("some words of the left page again", 60, 60 + line * 20); drawString("some words of the right page here", 560, 60 + line * 20) }
            for (x in 440..480) { val d = 1 - abs(x - 460) / 20f; color = Color(0f, 0f, 0f, 0.45f * d); fillRect(x, 0, 1, 620) }
            dispose()
        }
        assertEquals(460f / 900, Halver.fold(Straightener.light(image), 900, 620), 0.006f)
        // Without a shadow: the stripe between the texts.
        val plain = BufferedImage(900, 620, BufferedImage.TYPE_BYTE_GRAY).apply { createGraphics().apply { color = Color.WHITE; fillRect(0, 0, 900, 620); color = Color.BLACK; font = Font(Font.SANS_SERIF, Font.PLAIN, 13); for (line in 0..24) { drawString("some words of the left page again and more, up to here", 60, 60 + line * 20); drawString("some words of the right page", 540, 60 + line * 20) }; dispose() } }
        assertTrue(Halver.fold(Straightener.light(plain), 900, 620) in 0.47f..0.6f)
    }

    private fun tiff(name: String, compression: String?, vararg images: BufferedImage) = file(name).also { target ->
        val writer = javax.imageio.ImageIO.getImageWritersByFormatName("tiff").next()
        javax.imageio.ImageIO.createImageOutputStream(target).use { out ->
            writer.output = out
            writer.prepareWriteSequence(null)
            images.forEach { image -> writer.writeToSequence(javax.imageio.IIOImage(image, null, null), writer.defaultWriteParam.apply { if (compression != null) { compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; compressionType = compression } }) }
            writer.endWriteSequence()
        }
    }

    @Test
    fun tiffsWithManyPagesOpen() {
        val colour = scene(turned(0.0, 720f, 1018f, 455f, 610f), Color(90, 40, 40))
        val lines = BufferedImage(1240, 1754, BufferedImage.TYPE_BYTE_BINARY).apply { createGraphics().apply { color = Color.WHITE; fillRect(0, 0, width, height); color = Color.BLACK; fillRect(200, 300, 500, 20); dispose() } }
        for (compression in listOf(null, "LZW", "Deflate", "PackBits", "JPEG")) {
            val file = tiff("scan $compression.tif", compression, colour, colour)
            val target = file("made.pdf")
            assertEquals(compression, 2, Tiffs.toPdf(file, target))
            val image = picture(target, 1)
            assertTrue(Color(image.getRGB(5, 5)).let { it.red > it.blue + 25 })
        }
        val fax = tiff("fax.tiff", "CCITT T.6", lines, lines, lines)
        val target = file("fax.pdf")
        assertEquals(3, Tiffs.toPdf(fax, target))
        assertTrue("${target.length()}", target.length() < 30_000)
        val pictures = Tiffs.toPictures(fax, folder.root)
        assertEquals(3, pictures.size)
        Images.read(pictures[2].readBytes(), "x").use { assertEquals(1240, it.width) }
        val broken = file("broken.tif").apply { writeText("not a picture") }
        try { Tiffs.toPdf(broken, target); fail() } catch (e: java.io.IOException) { assertTrue(e.message!!, "broken.tif is not a picture" in e.message!!) }
    }

    /** Pages of text, [height] lines on each, with a header and page numbers. */
    private fun text(name: String, words: List<String>, height: Int = 30, dress: (PDPageContentStream, Int) -> Unit = { _, _ -> }) = file(name).also { target ->
        PDDocument().use { document ->
            words.chunked(9).map { it.joinToString(" ") }.chunked(height).forEachIndexed { i, lines ->
                val page = PDPage(PDRectangle.A4).also(document::addPage)
                PDPageContentStream(document, page).use { cs ->
                    fun line(text: String, y: Float) { cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 11f); cs.newLineAtOffset(60f, y); cs.showText(text); cs.endText() }
                    line("Lease agreement of the river house", 805f); line("Page ${i + 1}", 30f)
                    lines.forEachIndexed { k, text -> line(text, 740f - k * 22) }
                    dress(cs, i)
                }
            }
            document.save(target)
        }
    }

    private val story = Random(4).let { random -> List(2400) { listOf("house", "river", "garden", "winter", "table", "window", "rent", "paper", "stone", "bridge", "letter", "market")[random.nextInt(12)] + if (random.nextInt(3) == 0) "s" else "" } }
    private fun compare(a: File, b: File) = Pdfium.open(a, null).use { x -> Pdfium.open(b, null).use { y -> Comparer.compare(x, y) } }

    @Test
    fun changedWordsAreFoundAlsoWhenEverythingMoves() {
        val old = text("old.pdf", story)
        // Two sentences come in on page 1, so that every line after them stands elsewhere, and pages break elsewhere.
        val now = story.toMutableList().apply { this[1700] = "forty"; removeAt(1200); removeAt(1200); addAll(100, "this part was written later and says that pets are welcome".split(' ')) }
        val new = text("new.pdf", now)
        val found = compare(old, new)
        assertEquals(found.changes.joinToString("\n") { "${it.kind}: ${it.before} -> ${it.after}" }, listOf(ChangeKind.ADDED, ChangeKind.REMOVED, ChangeKind.CHANGED), found.changes.map { it.kind })
        assertEquals("this part was written later and says that pets are welcome", found.changes[0].after)
        assertEquals("forty", found.changes[2].after); assertEquals(story[1700], found.changes[2].before)
        assertEquals(0, found.changes[0].newAt.first)
        assertEquals(0, compare(old, old).changes.size)
        val target = file("marked.pdf")
        Comparer.mark(Input(new), target, found.changes)
        PDDocument.load(target).use { document -> val notes = document.pages.flatMap { it.annotations }; assertTrue(notes.any { it is PDAnnotationTextMarkup && "Before: ${story[1700]}" == it.contents }); assertTrue(notes.any { it.contents.startsWith("Taken out here") }) }
    }

    @Test
    fun aLongDocumentIsComparedQuickly() {
        val many = List(12) { story.shuffled(Random(it.toLong())) }.flatten()
        val old = text("long.pdf", many); val new = text("longer.pdf", many.toMutableList().apply { for (i in 0 until 40) this[i * 600 + 7] = "other$i" })
        val start = System.nanoTime()
        val found = compare(old, new)
        assertEquals(40, found.changes.size)
        assertTrue("${(System.nanoTime() - start) / 1e9} s", System.nanoTime() - start < 60e9)
    }

    @Test
    fun picturesAreComparedWhereTheWordsAreTheSame() {
        val old = text("a.pdf", story.take(500)) { cs, page -> if (page == 1) { cs.setNonStrokingColor(Color.BLUE); cs.addRect(400f, 100f, 90f, 60f); cs.fill() } }
        val new = text("b.pdf", story.take(500)) { cs, page -> if (page == 1) { cs.setNonStrokingColor(Color.BLUE); cs.addRect(400f, 100f, 90f, 60f); cs.fill(); cs.addRect(200f, 60f, 50f, 30f); cs.fill() } }
        val found = compare(old, new).changes.single()
        assertEquals(ChangeKind.LOOKS, found.kind)
        val box = found.new.single().boxes.single()
        assertEquals(200f / 595, box.left, 0.03f); assertEquals(1 - 90f / 842, box.top, 0.03f)
        // Two scans of the same sheet, the second a little beside the first.
        for (face in listOf(Font.SANS_SERIF, Font.SERIF, Font.MONOSPACED, "Liberation Sans", "FreeMono", "FreeSerif", "Arial", "Courier New", "Segoe UI Light", "Times New Roman")) {
            val one = pdfOf("s1.pdf", scene(turned(0.0, 800f, 1131f, 450f, 620f), Color.WHITE, seed = 3, face = face))
            for ((degrees, x, y) in listOf(Triple(0.0, 454f, 623f), Triple(0.12, 447.4f, 618.3f), Triple(-0.1, 451.5f, 625.7f))) {
                val two = pdfOf("s2.pdf", scene(turned(degrees, 800f, 1131f, x, y), Color.WHITE, seed = 3, face = face))
                val scans = compare(one, two)
                assertEquals(1, scans.unread)
                assertTrue("$face at $degrees: " + scans.changes.joinToString { change -> change.new.joinToString { where -> where.boxes.toString() } }, scans.changes.isEmpty())
                // But three words more are seen.
                val other = compare(one, pdfOf("s3.pdf", scene(turned(degrees, 800f, 1131f, x, y), Color.WHITE, seed = 3, face = face, extra = "paid in full"))).changes.single()
                assertTrue("$face: ${other.new.single().boxes}", other.new.single().boxes.all { it.top > 0.88f })
            }
        }
    }

    @Test
    fun aPosterCoversThePageWithAnOverlap() {
        val source = text("one.pdf", story.take(270))
        val target = file("poster.pdf")
        val config = ImpositionConfig(mode = ImpositionToolMode.POSTER, posterColumns = 3, posterPage = 0)
        val count = StudioWriter.write(Input(source), target, config)
        assertEquals(9, count); assertEquals(9, StudioWriter.count(Input(source), config))
        // The same words appear in the overlap of neighbours, and every word is somewhere.
        val seen = Pdfium.open(target, null).use { pdf ->
            assertEquals(9, pdf.pageCount)
            (0 until 9).flatMap { page -> val s = pdf.size(page); val t = pdf.text(page); t.text.indices.filter { t.isDrawn(it) && t.box(it).let { b -> b.middle.x in 30f..s.width - 30 && b.middle.y in 30f..s.height - 30 } }.map { t.text[it] } }.size
        }
        val whole = Pdfium.open(source, null).use { pdf -> pdf.text(0).let { t -> t.text.indices.count { t.isDrawn(it) } } }
        assertTrue("$seen of $whole", seen >= whole && seen < whole * 1.4)
        assertEquals(picture(target, 4).width, StudioWriter.write(Input(source), file("p5.pdf"), config, only = 4).let { picture(file("p5.pdf")).width })
    }
}
