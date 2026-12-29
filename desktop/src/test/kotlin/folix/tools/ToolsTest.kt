package folix.tools

import folix.AppFiles
import folix.Pdfium
import folix.Samples
import folix.WrongPasswordException
import folix.edit.PageBox
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.pdmodel.interactive.form.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CancellationException
import javax.imageio.ImageIO

/** What the tools make is opened again with PDFium, and the original must be as it was. */
class ToolsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file(name: String) = File(folder.root, name)

    private fun pdf(name: String, words: String, pages: Int = 5, rotation: Int = 0, password: String? = null, dress: (PDDocument) -> Unit = {}): File = file("$name.pdf").also { file ->
        PDDocument().use { document ->
            repeat(pages) { i ->
                val page = PDPage(PDRectangle.A4).apply { this.rotation = rotation }
                document.addPage(page)
                PDPageContentStream(document, page).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 700f); it.showText("$words ${i + 1}"); it.endText() }
            }
            dress(document)
            if (password != null) document.protect(org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(password, password, org.apache.pdfbox.pdmodel.encryption.AccessPermission()))
            document.save(file)
        }
    }

    private fun texts(file: File, password: String? = null) = Pdfium.open(file, password).use { pdf -> (0 until pdf.pageCount).map { pdf.words(it).replace(Regex("\\s+"), " ").trim() } }
    private fun picture(file: File, page: Int = 0, password: String? = null) = Pdfium.open(file, password).use { val s = it.size(page); it.image(page, s.width.toInt(), s.height.toInt()) }
    /** How many dots of a part of the page are not white. */
    private fun ink(image: BufferedImage, left: Int = 0, top: Int = 0, right: Int = image.width, bottom: Int = image.height) = (top until bottom).sumOf { y -> (left until right).count { x -> Color(image.getRGB(x, y)).let { it.red + it.green + it.blue < 720 } } }

    private fun jpg(name: String, width: Int = 400, height: Int = 300, exif: ByteArray? = null, tail: ByteArray = ByteArray(0)): File = file(name).also { file ->
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until width) for (y in 0 until height) setRGB(x, y, if (x < width / 2 && y < height / 2) 0xCC2222 else 0x2255CC) }
        val plain = Shrinker.jpeg(image, 0.9f)
        file.writeBytes(if (exif == null) plain + tail else plain.copyOfRange(0, 2) + byteArrayOf(-1, 0xE1.toByte(), ((exif.size + 8) shr 8).toByte(), (exif.size + 8).toByte()) + "Exif\u0000\u0000".toByteArray() + exif + plain.copyOfRange(2, plain.size) + tail)
    }

    /** As a phone writes it: the camera, how it was held, and the place. */
    private fun exif(turn: Int, place: Boolean = true): ByteArray {
        val b = java.nio.ByteBuffer.allocate(200).order(java.nio.ByteOrder.BIG_ENDIAN)
        b.put("MM".toByteArray()).putShort(42).putInt(8)
        b.putShort(if (place) 3 else 2)
        b.putShort(0x110).putShort(2).putInt(12).putInt(100)
        b.putShort(0x112).putShort(3).putInt(1).putShort(turn.toShort()).putShort(0)
        if (place) b.putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(130)
        b.putInt(0)
        b.position(100); b.put("Made Phone\u0000\u0000".toByteArray())
        b.position(130); b.putShort(1).putShort(1).putShort(2).putInt(2).put("N\u0000\u0000\u0000".toByteArray())
        return b.array()
    }

    @Test fun mergesPdfsAndPicturesInOrder() {
        val a = pdf("a", "First", 2)
        val b = pdf("b", "Second", 1, password = "open")
        val out = file("out.pdf")
        val before = a.readBytes()
        Merger.merge(listOf(Input(b, password = "open"), Input(jpg("wide.jpg")), Input(a), Input(jpg("held.jpg", exif = exif(6)))), out)
        assertEquals(listOf("Second 1", "", "First 1", "First 2", ""), texts(out))
        Pdfium.open(out).use { assertTrue(it.size(1).width > it.size(1).height); assertTrue("Turned the way it was held", it.size(4).height > it.size(4).width) }
        // Red was at the top left, and is at the top right once it is turned to the right.
        picture(out, 4).let { assertTrue(Color(it.getRGB(450, 100)).red > 150); assertTrue(Color(it.getRGB(100, 100)).blue > 150) }
        assertArrayEquals(before, a.readBytes())
    }

    @Test fun splitsInEveryWay() {
        val source = pdf("Lease", "Page", 7)
        val input = Input(source)
        assertEquals(7, Splitter.pieces(Cut.Each, "Lease", 7).size)
        assertEquals(listOf(3, 3, 1), Splitter.pieces(Cut.Every(3), "Lease", 7).map { it.pages.size })
        val chapters = Splitter.pieces(Cut.Chapters, "Lease", 7, listOf("Rent: costs" to 2, "Repairs" to 5))
        assertEquals(listOf(listOf(0, 1), listOf(2, 3, 4), listOf(5, 6)), chapters.map { it.pages })
        val made = Splitter.split(input, chapters, folder.root)
        assertEquals("Lease, 2 Rent costs.pdf", made[1].name)
        assertEquals(listOf("Page 3", "Page 4", "Page 5"), texts(made[1]))
        val some = Splitter.split(input, Splitter.pieces(Cut.Some(listOf(0, 2, 6)), "Lease", 7), folder.root).single()
        assertEquals("Lease, pages 1, 3, 7.pdf", some.name)
        assertEquals(listOf("Page 1", "Page 3", "Page 7"), texts(some))
        // A name that is taken is never written over.
        assertEquals("Lease, pages 1, 3, 7 (2).pdf", Splitter.split(input, Splitter.pieces(Cut.Some(listOf(0, 2, 6)), "Lease", 7), folder.root).single().name)
    }

    @Test fun piecesOfALockedPdfStayLocked() {
        val made = Splitter.split(Input(pdf("secret", "Page", 2, password = "open"), password = "open"), listOf(Piece("one", listOf(1))), folder.root).single()
        assertThrows(WrongPasswordException::class.java) { Pdfium.open(made) }
        assertEquals(listOf("Page 2"), texts(made, "open"))
    }

    @Test fun aStoppedJobLeavesNothingBehind() {
        val input = Input(pdf("long", "Page", 30))
        val target = File(folder.root, "made").apply { mkdirs() }
        var calls = 0
        assertThrows(CancellationException::class.java) { Splitter.split(input, Splitter.pieces(Cut.Each, "long", 30), target, Going(alive = { calls++ < 10 })) }
        assertThrows(CancellationException::class.java) { Watermarks.write(input, File(target, "w.pdf"), Watermark(), Going(alive = { calls++ < 15 })) }
        assertEquals(emptyList<String>(), target.list()!!.toList())
    }

    @Test fun makesPicturesSmallerAndKeepsTheText() {
        val source = file("survey.pdf").also { Samples.long(it, 6, 400) }
        val before = texts(source)
        val sizes = Smallness.entries.map { how ->
            val out = file("${how.name}.pdf")
            assertTrue(Shrinker.shrink(Input(source), out, Shrink(how)))
            assertEquals(before, texts(out))
            out.length()
        }
        assertEquals(sizes.sortedDescending(), sizes)
        assertTrue("${source.length()} to $sizes", sizes[1] < source.length() / 2)
        // The photo is still where it was, and looks alike.
        val was = picture(source, 1)
        val now = picture(file("BALANCED.pdf"), 1)
        val off = (300 until 700 step 7).flatMap { y -> (80 until 480 step 7).map { x -> val a = Color(was.getRGB(x, y)); val b = Color(now.getRGB(x, y)); Math.abs(a.red - b.red) + Math.abs(a.green - b.green) + Math.abs(a.blue - b.blue) } }.average()
        assertTrue("Colours are off by $off", off < 25)
    }

    @Test fun getsUnderASize() {
        val source = file("survey.pdf").also { Samples.long(it, 6, 400) }
        val out = file("small.pdf")
        val limit = source.length() / 4
        assertTrue(Shrinker.shrinkTo(Input(source), out, limit, false, true))
        assertTrue("${out.length()} of $limit", out.length() in limit * 6 / 10..limit)
        assertFalse(Shrinker.shrinkTo(Input(source), out, 2000, false, true))
        assertEquals(texts(source), texts(out))
    }

    @Test fun greyAndPagesAsPictures() {
        val source = file("survey.pdf").also { Samples.long(it, 3, 200) }
        val grey = file("grey.pdf")
        Shrinker.shrink(Input(source), grey, Shrink(Smallness.BALANCED, grey = true))
        val at = Color(picture(grey, 1).getRGB(300, 600))
        assertTrue("$at", Math.abs(at.red - at.blue) < 4)
        val flat = file("flat.pdf")
        Shrinker.shrink(Input(source), flat, Shrink(Smallness.BALANCED, keepText = false))
        assertTrue("Still searchable", texts(flat)[0].startsWith("Riverside survey, page 1"))
        assertEquals(ink(picture(source)).toDouble(), ink(picture(flat)).toDouble(), ink(picture(source)) * 0.5)
    }

    @Test fun picturesWithSeeThroughPartsKeepThem() {
        val source = file("logo.pdf")
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.A4).also(document::addPage)
            val logo = BufferedImage(900, 900, BufferedImage.TYPE_INT_ARGB).apply { for (x in 0 until 900) for (y in 0 until 900) if (x in 300..600) setRGB(x, y, -0x1000000 or (x * 7 % 256 shl 16) or (y * 3 % 256 shl 8) or (x * y % 256)) }
            val image = LosslessFactory.createFromImage(document, logo)
            PDPageContentStream(document, page).use { it.setNonStrokingColor(0, 160, 0); it.addRect(0f, 0f, 595f, 842f); it.fill(); it.drawImage(image, 100f, 100f, 300f, 300f) }
            document.save(source)
        }
        val out = file("out.pdf")
        assertTrue(Shrinker.shrink(Input(source), out, Shrink(Smallness.MUCH)))
        assertEquals("Green shows beside the logo", 160, Color(picture(out).getRGB(120, 600)).green)
    }

    @Test fun cropsHidingOrForGood() {
        for (rotation in listOf(0, 90)) {
            val source = pdf("crop$rotation", "Words", 2, rotation) { document -> document.pages.forEach { page -> PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 60f); it.showText("Secret"); it.endText() } } }
            val shown = Pdfium.open(source).use { it.size(0) }
            // Cuts off the third of the page that has the secret.
            val frame = if (rotation == 0) CropMargins(0f, 0f, 0f, 1 / 3f) else CropMargins(1 / 3f, 0f, 0f, 0f)
            val hidden = file("hidden$rotation.pdf")
            Cropper.crop(Input(source), hidden, mapOf(0 to frame), false)
            Pdfium.open(hidden).use { assertEquals(shown.width * shown.height * 2 / 3, it.size(0).width * it.size(0).height, 900f); assertEquals(shown, it.size(1)) }
            assertTrue("It is only hidden", raw(hidden).contains("Secret"))
            val back = file("back$rotation.pdf")
            assertEquals(1, Cropper.uncover(Input(hidden), back))
            Pdfium.open(back).use { assertEquals(shown, it.size(0)) }
            val gone = file("gone$rotation.pdf")
            assertEquals(1, Cropper.crop(Input(hidden), gone, mapOf(0 to CropMargins(0f, 0f, 0f, 0f)), true))
            assertTrue(texts(gone)[0].contains("Words 1"))
            assertFalse(raw(gone).contains("Secret"))
            assertTrue(ink(picture(gone)) > 100)
            // Nothing is out there: the page stays as it is, only smaller.
            assertEquals(0, Cropper.crop(Input(source), gone, mapOf(1 to if (rotation == 0) CropMargins(0f, 0.05f, 0f, 0f) else CropMargins(0f, 0f, 0.05f, 0f)), true))
        }
    }

    /** Everything the first page draws, seen or not. */
    private fun raw(file: File) = PDDocument.load(file).use { it.getPage(0).contents.use { all -> String(all.readBytes(), Charsets.ISO_8859_1) } }

    @Test fun findsTheContentOfAPage() {
        val margins = Pdfium.open(pdf("fit", "Words", 1)).use { Cropper.content(it, 0) }!!
        assertEquals(72f / 595, margins.left, 0.03f)
        assertEquals(1 - 700f / 842, margins.top, 0.04f)
        assertEquals(700f / 842, margins.bottom, 0.04f)
        assertNull(Pdfium.open(pdf("empty", "", 1) { it.getPage(0).setContents(emptyList()) }).use { Cropper.content(it, 0) })
    }

    @Test fun watermarksInAnyScript() {
        val source = pdf("plain", "Words", 3, rotation = 90)
        val out = file("marked.pdf")
        assertEquals(2, Watermarks.write(Input(source), out, Watermark("Draft copy", pages = setOf(0, 2), strength = 1f)))
        assertTrue(texts(out)[0].contains("Draft copy"))
        assertFalse(texts(out)[1].contains("Draft"))
        for (words in listOf("خفیہ دستاویز", "गोपनीय", "機密")) {
            Watermarks.write(Input(source), out, Watermark(words, turn = 0f, strength = 1f, size = 60f))
            if (java.awt.Font(java.awt.Font.DIALOG, 0, 10).canDisplayUpTo(words) < 0) picture(out).let { assertTrue(words, ink(it, it.width / 4, it.height / 3, it.width * 3 / 4, it.height * 2 / 3) > 300) }
        }
        Watermarks.write(Input(source), out, Watermark(picture = jpg("logo.jpg"), size = 200f, turn = 0f, strength = 1f, spot = WaterSpot.BOTTOM_RIGHT))
        picture(out).let { assertTrue(ink(it, it.width - 250, it.height - 200) > 25_000); assertEquals(0, ink(it, 100, it.height - 200, it.width - 260, it.height)) }
        Watermarks.write(Input(source), out, Watermark("SAMPLE", spot = WaterSpot.TILED, strength = 1f, size = 20f))
        picture(out).let { image -> for (x in 0..2) for (y in 0..2) assertTrue("Part $x, $y", ink(image, image.width * x / 3, image.height * y / 3, image.width * (x + 1) / 3, image.height * (y + 1) / 3) > 100) }
    }

    @Test fun headersAndFootersComeAndGo() {
        val source = pdf("report", "Words", 4)
        val out = file("numbered.pdf")
        val what = HeaderFooter(texts = mapOf(EdgeSpot.BOTTOM_CENTER to "Page [page] of [pages]", EdgeSpot.TOP_LEFT to "[chapter]"), logo = jpg("logo.jpg"), logoSpot = EdgeSpot.TOP_RIGHT, makeRoom = true, line = true)
        assertEquals(4, PdfHeaderFooter.write(Input(source), out, what) { i, n -> PageFacts(i, n, if (i < 2) "Start" else "End") })
        assertTrue(texts(out)[2], texts(out)[2].let { "Page 3 of 4" in it && "End" in it && "Words 3" in it })
        Pdfium.open(out).use { assertTrue(it.size(0).height > 842f) }
        assertTrue(PDDocument.load(out).use(PdfHeaderFooter::isIn))
        val again = file("again.pdf")
        PdfHeaderFooter.write(Input(out), again, HeaderFooter(texts = mapOf(EdgeSpot.BOTTOM_RIGHT to "New")))
        assertTrue(texts(again)[2].let { "Page 3" !in it && "New" in it })
        val clean = file("clean.pdf")
        assertEquals(4, PdfHeaderFooter.clean(Input(again), clean))
        assertEquals(texts(source), texts(clean))
        Pdfium.open(clean).use { assertEquals(842f, it.size(0).height, 0.2f) }
    }

    @Test fun locksAndUnlocks() {
        val source = Input(pdf("open", "Words", 1))
        val locked = file("locked.pdf")
        Locks.lock(source, locked, "Gärten 7", Rights(copy = false, edit = false), master = "chief")
        assertThrows(WrongPasswordException::class.java) { Pdfium.open(locked) }
        assertEquals(listOf("Words 1"), texts(locked, "Gärten 7"))
        PDDocument.load(locked, "Gärten 7").use { assertTrue(it.currentAccessPermission.canPrint()); assertFalse(it.currentAccessPermission.canExtractContent()); assertFalse(it.currentAccessPermission.canModify()) }
        PDDocument.load(locked, "chief").use { assertTrue(it.currentAccessPermission.isOwnerPermission) }
        assertThrows(folix.CannotSaveException::class.java) { Watermarks.write(Input(locked, password = "Gärten 7"), file("x.pdf"), Watermark()) }
        val out = file("unlocked.pdf")
        assertEquals(listOf("copying text", "editing"), Locks.unlock(Input(locked, password = "Gärten 7"), out))
        assertEquals(listOf("Words 1"), texts(out))
        assertTrue(Locks.isLocked(Input(locked, password = "chief")) && !Locks.isLocked(Input(out)))
        // Tools keep the lock.
        Locks.lock(source, locked, "same")
        Watermarks.write(Input(locked, password = "same"), out, Watermark())
        assertThrows(WrongPasswordException::class.java) { Pdfium.open(out) }
    }

    @Test fun signsWhereItShouldGo() {
        val ink = BufferedImage(600, 300, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply {
                paint = java.awt.GradientPaint(0f, 0f, Color(250, 248, 240), 600f, 300f, Color(190, 188, 180)); fillRect(0, 0, 600, 300)
                color = Color(20, 30, 120); stroke = java.awt.BasicStroke(9f); drawLine(150, 200, 300, 90); drawLine(300, 90, 450, 210); dispose()
            }
        }
        val photo = file("photo.png").also { ImageIO.write(ink, "png", it) }
        val signature = Signing.withoutPaper(photo.readBytes(), photo.name)
        val cut = ImageIO.read(signature.inputStream())
        assertEquals("Without its edges", 310.0, cut.width.toDouble(), 20.0)
        assertEquals(0, cut.getRGB(cut.width / 2, cut.height - 3) ushr 24)
        for (rotation in listOf(0, 270)) {
            val out = file("signed$rotation.pdf")
            Signing.sign(Input(pdf("contract$rotation", "Words", 3, rotation)), out, signature, SignPlace(1f, 0.9f, 150f, 60f), setOf(1), listOf("Ada Example", "29 December 2026"))
            assertTrue(texts(out)[1].contains("Ada Example"))
            assertFalse(texts(out)[0].contains("Ada"))
            picture(out, 1).let { val top = ((it.height - 60) * 0.9).toInt(); assertTrue(ink(it, it.width - 150, top, it.width, top + 60) > 200) }
        }
    }

    private fun form(name: String, undrawn: Boolean = false) = pdf(name, "Form", 2) { document ->
        val form = PDAcroForm(document).also { document.documentCatalog.acroForm = it }
        form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
        form.defaultAppearance = "/Helv 12 Tf 0 g"
        form.needAppearances = undrawn
        fun place(field: PDTerminalField, page: Int, x: Float, y: Float, w: Float, h: Float) { val widget = field.widgets[0]; widget.rectangle = PDRectangle(x, y, w, h); widget.page = document.getPage(page); widget.isPrinted = true; document.getPage(page).annotations = document.getPage(page).annotations + widget }
        val text = PDTextField(form).apply { partialName = "name"; alternateFieldName = "Your name"; defaultAppearance = "/Helv 12 Tf 0 g" }
        val list = PDComboBox(form).apply { partialName = "colour"; defaultAppearance = "/Helv 12 Tf 0 g"; setOptions(listOf("Red", "Green")) }
        val tick = PDCheckBox(form).apply { partialName = "agree" }
        form.fields = listOf(list, text, tick)
        place(text, 0, 72f, 600f, 200f, 20f); place(list, 0, 72f, 560f, 200f, 20f); place(tick, 1, 72f, 600f, 16f, 16f)
        val on = org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream(document).apply { bBox = PDRectangle(16f, 16f); resources = PDResources() }
        PDPageContentStream(document, on, on.stream.createOutputStream()).use { it.addRect(3f, 3f, 10f, 10f); it.fill() }
        val off = org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream(document).apply { bBox = PDRectangle(16f, 16f); resources = PDResources() }
        val looks = org.apache.pdfbox.cos.COSDictionary().apply { setItem(COSName.getPDFName("Yes"), on); setItem(COSName.OFF, off) }
        tick.widgets[0].cosObject.setItem(COSName.AP, org.apache.pdfbox.cos.COSDictionary().apply { setItem(COSName.N, looks) })
        tick.widgets[0].cosObject.setItem(COSName.AS, COSName.OFF)
    }

    @Test fun fillsForms() {
        for (undrawn in listOf(false, true)) {
            val source = Input(form("form$undrawn", undrawn))
            val blank = file("blank.pdf")
            val read = Forms.open(source, blank)
            assertEquals(listOf("name", "colour", "agree"), read.places.map { it.field })
            assertEquals("Your name", read.places[0].label)
            assertEquals(PageBox(72f / 595.28f, 1 - 620f / 841.89f, 272f / 595.28f, 1 - 600f / 841.89f).left, read.places[0].box.left, 0.001f)
            val out = file("filled.pdf")
            val values = mapOf("name" to "Ada Example", "colour" to "Green", "agree" to Forms.ON)
            assertEquals(emptyList<String>(), Forms.fill(source, out, values, false))
            assertEquals(values, Forms.open(Input(out), blank).values)
            assertTrue("The window shows what is in the fields", ink(picture(out), 72, 222, 272, 242) > 100)
            assertTrue(ink(picture(out, 1), 72, 225, 90, 243) > 50)
            Forms.fill(source, out, values, true)
            assertTrue("$undrawn: ${texts(out)}", texts(out)[0].let { "Ada Example" in it && "Green" in it })
            PDDocument.load(out).use { assertTrue(it.documentCatalog.acroForm.fields.isEmpty()) }
            assertEquals("Letters the form does not have", listOf("name"), Forms.fill(source, out, mapOf("name" to "عدا"), false))
        }
    }

    @Test fun whatIsFilledInComesAlongWithItsPage() {
        val filled = file("filled.pdf")
        Forms.fill(Input(form("form")), filled, mapOf("name" to "Ada Example", "agree" to Forms.ON), false)
        val pages = Splitter.split(Input(filled), Splitter.pieces(Cut.Each, "filled", 2), folder.root)
        assertTrue(texts(pages[0])[0], "Ada Example" in texts(pages[0])[0])
        assertTrue(ink(picture(pages[1]), 72, 225, 90, 243) > 50)
    }

    @Test fun picturesChangeSizeAndKind() {
        val photo = jpg("photo.jpg", 4000, 3000, exif(6))
        val job = Images.changed(photo.readBytes(), "photo.jpg", PictureJob(PictureKind.WEBP, 75, 1280, 720))
        assertEquals(PictureKind.WEBP, Images.kindOf(job))
        Images.read(job, "").let { assertEquals(540 to 720, it.width to it.height) }
        assertTrue(PictureDetails.of(job).isNothing)
        Images.read(Images.changed(photo.readBytes(), "", PictureJob(PictureKind.PNG, width = 100, height = 100, keepShape = false)), "").let { assertEquals(100 to 100, it.width to it.height) }
        Images.read(Images.changed(jpg("small.jpg").readBytes(), "", PictureJob(width = 3840, height = 2160)), "").let { assertEquals("Never larger", 400 to 300, it.width to it.height) }
        assertThrows(java.io.IOException::class.java) { Images.changed("nothing".toByteArray(), "x.jpg", PictureJob()) }
    }

    @Test fun hiddenDetailsGoWithoutTouchingThePicture() {
        val film = "This is where the film would be, with a place in it".toByteArray()
        val photo = jpg("photo.jpg", exif = exif(1), tail = film).readBytes()
        PictureDetails.of(photo).let { assertTrue(it.place); assertEquals("Made Phone", it.camera); assertEquals("The place, Made Phone", it.text) }
        val clean = Images.changed(photo, "photo.jpg", PictureJob(onlyDetails = true))
        assertTrue(PictureDetails.of(clean).isNothing)
        assertArrayEquals("Dot for dot the same", jpg("plain.jpg").readBytes(), clean)
        // Held sideways: it has to be turned before that is forgotten.
        Images.read(Images.changed(jpg("held.jpg", exif = exif(6)).readBytes(), "", PictureJob(onlyDetails = true)), "").let { assertEquals(300 to 400, it.width to it.height) }
        for (kind in listOf(PictureKind.PNG, PictureKind.WEBP)) {
            val other = Images.changed(photo, "", PictureJob(kind))
            val dressed = if (kind == PictureKind.PNG) {
                val part = java.nio.ByteBuffer.allocate(12 + 9).putInt(9).put("tEXtAuthor=Me".toByteArray()).putInt(0).array()
                other.copyOfRange(0, 33) + part + other.copyOfRange(33, other.size)
            } else other + "XMP ".toByteArray() + byteArrayOf(4, 0, 0, 0) + "Me!!".toByteArray()
            assertFalse(PictureDetails.of(dressed).isNothing)
            val result = Images.changed(dressed, "", PictureJob(onlyDetails = true))
            assertTrue(PictureDetails.of(result).isNothing)
            assertEquals(other.size, result.size)
            Images.read(result, "").close()
        }
    }

    @Test fun namesAreSafe() {
        assertEquals("a b c", tidyName("a/b\\c."))
        file("x.pdf").writeText("")
        assertEquals("x (2).pdf", freeName(file("x.pdf")).name)
    }
}
