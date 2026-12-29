package folix.tools

import folix.Pdfium
import folix.Samples
import folix.WebToPdf
import folix.WordToPdf
import folix.edit.LiveWords
import folix.edit.PickedRow
import folix.edit.Typing
import folix.edit.Hold
import folix.edit.LineChange
import folix.tools.studio.*
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.util.Matrix
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File

private const val FACE = "FolixBook-Regular.ttf"

class MoreToolsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file(name: String) = File(folder.root, name)

    private fun PDPageContentStream.words(text: String, x: Float, y: Float, size: Float = 14f, turn: Double = 0.0, font: PDType1Font = PDType1Font.HELVETICA) { beginText(); setFont(font, size); setTextMatrix(Matrix.getRotateInstance(Math.toRadians(turn), x, y)); showText(text); endText() }

    /** @param stamp draws a watermark over what is there */
    private fun pdf(name: String, pages: Int = 5, rotation: Int = 0, password: String? = null, dress: (PDDocument) -> Unit = {}, stamp: (PDDocument, PDPage, PDPageContentStream, Int) -> Unit = { _, _, _, _ -> }): File = file("$name.pdf").also { file ->
        PDDocument().use { document ->
            repeat(pages) { i ->
                val page = PDPage(PDRectangle.A4).apply { this.rotation = rotation }.also(document::addPage)
                PDPageContentStream(document, page).use { cs ->
                    cs.words("Report of the year, page ${i + 1}", 72f, 780f, 10f)
                    cs.words("What was seen on day number ${"abcdefghijklmnop"[i % 16]} at the river", 72f, 700f)
                    cs.words("The water was ${listOf("high", "low", "calm", "wild", "clear")[i % 5]} and the path was dry", 72f, 680f)
                }
                PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stamp(document, page, it, i) }
            }
            dress(document)
            if (password != null) document.protect(org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(password, password, org.apache.pdfbox.pdmodel.encryption.AccessPermission()))
            document.save(file)
        }
    }

    private fun texts(file: File, password: String? = null) = Pdfium.open(file, password).use { pdf -> (0 until pdf.pageCount).map { pdf.words(it).replace(Regex("\\s+"), " ").trim() } }
    private fun picture(file: File, page: Int = 0, password: String? = null) = Pdfium.open(file, password).use { val s = it.size(page); it.image(page, s.width.toInt(), s.height.toInt()) }
    private fun ink(image: BufferedImage, left: Int = 0, top: Int = 0, right: Int = image.width, bottom: Int = image.height) = (top until bottom).sumOf { y -> (left until right).count { x -> Color(image.getRGB(x, y)).let { it.red + it.green + it.blue < 720 } } }
    private fun same(a: BufferedImage, b: BufferedImage): Int = (0 until a.height).sumOf { y -> (0 until a.width).count { x -> val p = Color(a.getRGB(x, y)); val q = Color(b.getRGB(x, y)); Math.abs(p.red - q.red) + Math.abs(p.green - q.green) + Math.abs(p.blue - q.blue) > 60 } }

    // region Watermarks

    private fun gone(file: File, plain: File, wanted: (Repeated) -> Boolean, all: Boolean = true) {
        val before = file.readBytes()
        val found = Unmark.find(Input(file))
        val item = found.items.filter { Unmark.isWorthy(it, found.looked) }.firstOrNull(wanted) ?: throw AssertionError("Not found among ${found.items.map { "${it.kind} ${it.title} ${it.pages.size}x${it.most} ${it.chance}" }}")
        val out = file("out.pdf")
        assertEquals(item.pages.size, Unmark.remove(Input(file), out, setOf(item.key)))
        assertEquals("The words that were there before stay", texts(plain), texts(out))
        for (page in listOf(0, 3)) assertTrue("Page $page looks as it did without it: ${same(picture(plain, page), picture(out, page))}", same(picture(plain, page), picture(out, page)) < 12)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun takesOffRepeatedSlantedText() = gone(pdf("text") { _, _, cs, _ ->
        cs.setNonStrokingColor(200, 200, 200)
        for (x in 0..2) for (y in 0..3) cs.words("Made with PDF Maker Trial", 40f + x * 180, 80f + y * 200, 18f, 35.0)
    }, pdf("plain"), { it.most == 12 && "Trial" in it.title && it.kind == "Slanted text" })

    @Test fun takesOffTheSamePictureEvenIfStoredAgainOnEachPage() {
        val logo = BufferedImage(200, 80, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 200) for (y in 0 until 80) setRGB(x, y, x * 1000 + y) }
        gone(pdf("picture") { document, _, cs, _ -> val image = LosslessFactory.createFromImage(document, logo); cs.saveGraphicsState(); cs.drawImage(image, 150f, 300f, 300f, 120f); cs.restoreGraphicsState() }, pdf("plain"), { it.kind == "Picture" && it.pages.size == 5 })
        PDDocument.load(file("out.pdf")).use { assertTrue("The picture is not in the file either", it.pages.all { page -> page.resources.xObjectNames.none() }) }
    }

    @Test fun takesOffADrawingKeptOnce() {
        var form: PDFormXObject? = null
        var of: PDDocument? = null
        gone(pdf("form") { document, _, cs, _ ->
            if (of !== document) { of = document; form = PDFormXObject(document).apply { bBox = PDRectangle(400f, 100f); resources = PDResources() }; PDPageContentStream(document, form!!, form!!.stream.createOutputStream()).use { it.words("EVALUATION COPY", 10f, 30f, 40f) } }
            cs.saveGraphicsState(); cs.transform(Matrix.getRotateInstance(Math.toRadians(45.0), 150f, 250f)); cs.drawForm(form); cs.restoreGraphicsState()
        }, pdf("plain"), { it.kind == "Drawing" && "EVALUATION" in it.title })
    }

    @Test fun knowsItsOwnAndThoseOfOffice() {
        val plain = pdf("plain")
        val marked = file("marked.pdf")
        for (mark in listOf(Watermark("DRAFT"), Watermark("خفیہ", spot = WaterSpot.TILED))) {
            Watermarks.write(Input(plain), marked, mark)
            gone(marked, plain, { it.marked })
        }
    }

    @Test fun takesOffNotesAndLinks() = gone(pdf("link", dress = { document -> document.pages.forEach { page ->
        page.annotations = page.annotations + org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink().apply { rectangle = PDRectangle(100f, 20f, 200f, 20f); borderStyle = org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary().apply { width = 0f }; action = org.apache.pdfbox.pdmodel.interactive.action.PDActionURI().apply { uri = "https://example.com/buy" } }
    } }), pdf("plain"), { it.kind == "Link" })

    @Test fun doesNotCallThePageItselfAWatermark() {
        val found = Unmark.find(Input(pdf("plain")))
        val shown = found.items.filter { Unmark.isWorthy(it, found.looked) }
        assertEquals("Only the header repeats", listOf("“Report of the year, page 1”"), shown.map { it.title })
        // Two at once, one of them between the letters of the page.
        val both = pdf("both") { _, _, cs, _ -> cs.words("Trial version", 200f, 400f, 30f, 45.0); cs.words("www.example.com", 200f, 30f, 9f) }
        val keys = Unmark.find(Input(both)).items.filter { "Trial" in it.title || "example" in it.title }.map { it.key }.toSet()
        assertEquals(2, keys.size)
        Unmark.remove(Input(both), file("out.pdf"), keys)
        assertEquals(texts(pdf("plain")), texts(file("out.pdf")))
    }

    // endregion

    @Test fun changesWordsAndUndoesIt() {
        val source = pdf("edit", password = "open")
        EditSession(Input(source, password = "open"), Fonts(file("fonts"))).use { edit ->
            val line = edit.lines(1).first { "water" in it.text }
            assertEquals("The water was low and the path was dry", line.text)
            assertNotNull(edit.look(1, line.number, 0, line.text.length))
            edit.change(EditSession.Step(1, listOf(LineChange(line.number, line.text, "The water was deep and the path was dry")), emptyList(), null))
            edit.change(EditSession.Step(1, listOf(LineChange(line.number, "The water was deep and the path was dry", "")), emptyList(), null))
            val page = file("page.pdf")
            edit.page(1, page)
            assertFalse("path" in texts(page, "open").single())
            assertEquals(1, edit.undo())
            edit.page(1, page)
            assertTrue("deep" in texts(page, "open").single())
            val out = file("out.pdf")
            edit.save(out)
            assertTrue(texts(out, "open").toString(), "deep" in texts(out, "open")[1] && "low" !in texts(out, "open")[1] && "high" in texts(out, "open")[0])
            // It goes on after saving, and what is saved next is right too.
            edit.undo()
            edit.save(out)
            assertEquals(texts(source, "open"), texts(out, "open"))
            assertThrows(java.io.IOException::class.java) { edit.change(EditSession.Step(0, listOf(LineChange(0, "nothing", "x")), emptyList(), Hold.LEFT)) }
        }
    }

    @Test fun showsWhatIsTypedInTheLettersOfThePdf() {
        val source = pdf("live", password = "open")
        EditSession(Input(source, password = "open"), Fonts(file("fonts"))).use { edit ->
            val line = edit.lines(1).first { "water" in it.text }
            val typing = Typing(1, listOf(PickedRow(line, 14, 17)), edit.look(1, line.number, 0, line.text.length)!!, null)
            val size = androidx.compose.ui.geometry.Size(1190f, 1684f)
            val rehearsal = edit.rehearsal(1)
            fun live(text: String) = typing.changes(text).let { (changes, more) -> LiveWords.of(typing, text, rehearsal.tried(changes, more, null, 1190, 1684).lines, size)!! }
            // Nothing typed yet: among the letters of the page itself.
            val still = LiveWords.of(typing, typing.before, edit.lines(1), size)!!
            line.spots.forEachIndexed { i, spot -> assertEquals(spot.x, still.place(i - typing.start).foot.x, 0.001f) }
            val typed = "The water was quite deep and the path was dry"
            val live = live(typed)
            val places = typed.indices.map { live.place(it).foot.x }
            assertEquals("From left to right", places.sorted(), places)
            assertEquals(places.size, places.distinct().size)
            typed.indices.forEach { i -> val foot = live.place(i).foot; assertEquals(i, live.nearest(androidx.compose.ui.geometry.Offset(foot.x * 1190, foot.y * 1684 - 5), size)) }
            // A blank at the end is not drawn, but the caret goes on.
            assertTrue(live("$typed ").place(typed.length + 1).foot.x > live.place(typed.length).foot.x)
            // It is what will be saved, dot for dot.
            val seen = typing.changes(typed).let { (changes, more) -> rehearsal.tried(changes, more, null, 1190, 1684) }
            edit.change(typing.changes(typed).let { (changes, more) -> EditSession.Step(1, changes, more, null) })
            val out = file("out.pdf")
            edit.save(out)
            assertEquals(0, same(seen.picture, Pdfium.open(out, "open").use { it.image(1, 1190, 1684) }))
        }
    }

    /** Showing a page of a locked PDF locks a copy of it. What is open must not notice. */
    @Test fun showingAPageLeavesALockedPdfAlone() {
        val source = pdf("noted", password = "open", dress = { document -> document.pages.forEach { page ->
            page.annotations = page.annotations + org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText().apply { rectangle = PDRectangle(20f, 20f, 20f, 20f); contents = "Remember the boots" }
        } })
        // Windows has Arial, which stands in for the font of this PDF.
        val fonts = Fonts(file("fonts")).apply { keep("Helvetica", file("arial.ttf").apply { writeBytes(folix.AppFiles.face(FACE).readBytes()) }) }
        repeat(20) { round ->
            EditSession(Input(source, password = "open"), fonts).use { edit ->
                val line = edit.lines(1).first { "water" in it.text }
                edit.change(EditSession.Step(1, listOf(LineChange(line.number, line.text, "The water was deep and the path was dry")), emptyList(), null))
                repeat(3) { edit.page(1, file("page.pdf")) }
                val out = file("out.pdf")
                edit.save(out)
                PDDocument.load(out, "open").use { document -> document.pages.forEach { page -> assertEquals("Remember the boots", page.annotations.single().contents) } }
                val words = texts(out, "open")
                assertTrue("Round $round: $words", "deep" in words[1] && "low" !in words[1] && "high" in words[0])
            }
        }
    }

    @Test fun splitsALockedPdfWithFontsOfItsOwn() {
        val source = file("fonts.pdf")
        PDDocument().use { document ->
            val font = org.apache.pdfbox.pdmodel.font.PDType0Font.load(document, folix.AppFiles.face(FACE))
            repeat(4) { i -> val page = PDPage(PDRectangle.A4).also(document::addPage); PDPageContentStream(document, page).use { it.beginText(); it.setFont(font, 14f); it.newLineAtOffset(72f, 700f); it.showText("Part number ${i + 1} of the boat"); it.endText() } }
            document.protect(org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("open", "open", org.apache.pdfbox.pdmodel.encryption.AccessPermission()))
            document.save(source)
        }
        val input = Input(source, password = "open")
        val parts = Splitter.split(input, Splitter.pieces(Cut.Each, "Boat", 4), folder.newFolder("parts"))
        parts.forEachIndexed { i, part ->
            assertEquals(listOf("Part number ${i + 1} of the boat"), texts(part, "open"))
            assertEquals("Looks the same", 0, same(picture(source, i, "open"), picture(part, 0, "open")))
        }
    }

    @Test fun blacksOutForGood() {
        for (rotation in listOf(0, 90)) {
            val source = pdf("secret$rotation", 3, rotation, dress = { document ->
                document.documentInformation.title = "The water was low and more"
                document.documentCatalog.documentOutline = org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline().apply { addLast(org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem().apply { title = "Water was low" }) }
            })
            val found = Pdfium.open(source).use { Redactor.find(it, "water was") }
            assertEquals(setOf(0, 1, 2), found.keys)
            val out = file("out$rotation.pdf")
            Redactor.redact(Input(source), out, mapOf(1 to found.getValue(1)))
            val made = texts(out)
            assertTrue(made[1], "XXXX" in made[1] && "low" in made[1] && "water" !in made[1])
            assertTrue("water was high" in made[0])
            assertFalse(PDDocument.load(out).use { it.documentCatalog.documentOutline.firstChild.title }.contains("Water"))
            val size = Pdfium.open(source).use { it.size(1) }
            val box = found.getValue(1).single()
            assertEquals(Color.BLACK.rgb, picture(out, 1).getRGB(((box.left + box.right) / 2 * size.width).toInt(), ((box.top + box.bottom) / 2 * size.height).toInt()))
            assertFalse("Not in the bytes", String(out.readBytes(), Charsets.ISO_8859_1).contains("water was low"))
        }
    }

    @Test fun readsScans() {
        val scan = file("scan.pdf").also(Samples::scan)
        assertTrue(texts(scan).single().isEmpty())
        val out = file("read.pdf")
        val (pages, words) = Reading.searchable(Input(scan), out, false)
        assertEquals(1, pages)
        assertTrue("$words words", words > 50)
        assertTrue(texts(out).single(), "Photographs were taken every ten metres" in texts(out).single())
        assertTrue("It looks the same", same(picture(scan), picture(out)) < 5)
        // The word is where it is seen.
        val place = Pdfium.open(out).use { Redactor.find(it, "Photographs") }.getValue(0).single()
        val image = picture(out)
        assertTrue(ink(image, (place.left * image.width).toInt(), (place.top * image.height).toInt(), (place.right * image.width).toInt(), (place.bottom * image.height).toInt()) > 60)
        assertEquals(0, Reading.searchable(Input(pdf("text")), out, false).first)
        val text = Reading.text(Input(scan), listOf(0), headings = true, marks = false, read = true)
        assertTrue(text.text, text.text.startsWith("#") && "Bridge inspection" in text.text.lines().first())
        assertEquals(1, Reading.text(Input(scan), listOf(0), false, false, false).scans)
    }

    @Test fun takesTextAndPicturesOut() {
        val source = Input(pdf("text"))
        val text = Reading.text(source, listOf(0, 2), headings = false, marks = true, read = false)
        assertTrue(text.text, "river" in text.text && "\u2014 Page 3 \u2014" in text.text && "wild" !in text.text)
        val made = Reading.pictures(source, listOf(0, 1), folder.root, "text", PictureKind.PNG, 144, 90)
        assertEquals(listOf("text, page 1.png", "text, page 2.png"), made.map { it.name })
        Images.read(made[0].readBytes(), "").let { assertEquals(1191, it.width) }
    }

    @Test fun putsPagesOnSheets() {
        for (rotation in listOf(0, 90, 270)) {
            val source = Input(pdf("sheets$rotation", 6, rotation))
            val out = file("sheets.pdf")
            val base = ImpositionConfig(showCropMarks = false)
            assertEquals(2, StudioWriter.write(source, out, base.copy(gridRows = 2, gridCols = 2)))
            texts(out).let { assertTrue(it[0], (1..4).all { n -> "page $n" in it[0] } && "page 5" in it[1]) }
            // Each page is in its own quarter, upright.
            Pdfium.open(out).use { pdf -> val at = Redactor.find(pdf, "page 2").getValue(0).single(); assertTrue("$rotation $at", rotation != 0 || at.left > 0.5f && at.top < 0.2f) }
            assertEquals(4, StudioWriter.write(source, out, base.copy(mode = ImpositionToolMode.BOOKLET)))
            texts(out).let { assertTrue(it[0], "page 1" in it[0] && "page 2" !in it[0]); assertTrue(it[3], "page 4" in it[3] && "page 5" in it[3]) }
            assertEquals(1, StudioWriter.write(source, out, base.copy(mode = ImpositionToolMode.ZINE)))
            StudioWriter.write(source, out, base.copy(mode = ImpositionToolMode.REGISTRATION_MARKS, showCropMarks = true, showRegistrationTargets = true, showPageNumbers = true))
            assertTrue("$rotation ${ink(picture(out))} ${ink(picture(source.file))}", ink(picture(out)) > ink(picture(source.file)))
            StudioWriter.write(source, out, base.copy(gridRows = 1, gridCols = 2, fitMode = FitMode.FILL), only = 1)
            assertEquals(1, texts(out).size)
            assertTrue("page 3" in texts(out)[0])
        }
    }

    @Test fun repairsWhatIsBroken() {
        val good = pdf("good").readBytes()
        val text = String(good, Charsets.ISO_8859_1)
        // Without its end, where a PDF says what is where.
        val broken = file("broken.pdf").apply { writeBytes(good.copyOfRange(0, text.lastIndexOf("xref") - 10)) }
        val out = file("whole.pdf")
        assertTrue(Fixer.repair(Input(broken), out).isNotEmpty())
        assertEquals(5, texts(out).size)
        assertTrue("river" in texts(out)[4])
        file("noise.pdf").apply { writeBytes(ByteArray(5000) { (it * 31).toByte() }) }
        assertThrows(java.io.IOException::class.java) { Fixer.repair(Input(file("noise.pdf")), out) }
        assertTrue(Fixer.repair(Input(file("good.pdf")), out).single().startsWith("It was not damaged"))
        Pdfium.open(file("good.pdf")).use { it.copyTo(file("copy.pdf")) }
        assertEquals(texts(file("good.pdf")), texts(file("copy.pdf")))
    }

    @Test fun flattens() {
        val filled = file("filled.pdf")
        Forms.fill(Input(file("form.pdf").also(Samples::form)), filled, mapOf("name" to "Ada Example", "tools" to Forms.ON), false)
        val out = file("flat.pdf")
        assertTrue(Fixer.flatten(Input(filled), out, Flat()) > 0)
        assertTrue("Ada Example" in texts(out)[0])
        PDDocument.load(out).use { assertTrue(it.getPage(0).annotations.isEmpty()) }
        assertTrue("${same(picture(filled), picture(out))} dots differ", same(picture(filled), picture(out)) < 700)
        val locked = pdf("locked", password = "open")
        Fixer.flatten(Input(locked, password = "open"), out, Flat(pictures = true))
        assertThrows(folix.WrongPasswordException::class.java) { Pdfium.open(out) }
        assertTrue("river" in texts(out, "open")[0])
    }

    @Test fun invertsAndBack() {
        val source = pdf("light") { _, _, cs, _ -> cs.setNonStrokingColor(200, 30, 30); cs.addRect(100f, 100f, 200f, 200f); cs.fill() }
        val dark = file("dark.pdf")
        Fixer.invert(Input(source), dark)
        val image = picture(dark)
        assertEquals(Color(0, 0, 0), Color(image.getRGB(20, 20)))
        assertEquals(Color(55, 225, 225), Color(image.getRGB(200, 640)))
        assertEquals("Still text", texts(source), texts(dark))
        Fixer.invert(Input(dark), file("again.pdf"))
        assertTrue(same(picture(source), picture(file("again.pdf"))) < 30)
    }

    @Test fun detailsChangeAndGo() {
        val source = pdf("about", dress = { it.documentInformation.apply { title = "Old"; author = "Ada"; creator = "Writer 7" } })
        assertEquals("Ada", Fixer.about(Input(source)).first.author)
        assertTrue(Fixer.about(Input(source)).second.contains("Made in" to "Writer 7"))
        val out = file("out.pdf")
        Fixer.describe(Input(source), out, About("Neu: Übersicht", "", "", "a, b"))
        Fixer.about(Input(out)).first.let { assertEquals("Neu: Übersicht", it.title); assertEquals("", it.author) }
        Fixer.clean(Input(source), out, Cleaning(attachments = true))
        Fixer.about(Input(out)).let { (about, facts) -> assertEquals(About(), about); assertTrue(facts.none { it.first == "Made in" || it.first == "Made on" }) }
        assertFalse(String(out.readBytes(), Charsets.ISO_8859_1).contains("Writer 7"))
    }

    @Test fun webPages() {
        assertEquals("https://example.com/a", WebToPdf.address("example.com/a"))
        assertNull(WebToPdf.address("file:///C:/secret.txt")); assertNull(WebToPdf.address("javascript:alert(1)")); assertNull(WebToPdf.address("two words")); assertNull(WebToPdf.address("word"))
        assumeTrue(WordToPdf.browser != null)
        val html = file("page.html").apply { writeText("<title>Offer</title><style>h1{color:#c00}</style><h1>Garden work</h1><p id=a>offline</p><script>fetch('https://example.com').then(()=>a.textContent='online')</script>") }
        val out = file("web.pdf")
        assertEquals("Offer", WebToPdf.ofHtml(html, out, WebToPdf.Paper(wide = true)))
        assertTrue("Garden work" in texts(out)[0] && "offline" in texts(out)[0])
        Pdfium.open(out).use { assertTrue(it.size(0).width > it.size(0).height) }
    }
}
