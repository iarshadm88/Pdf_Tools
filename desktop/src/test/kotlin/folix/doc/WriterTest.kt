package folix.doc

import folix.Pdfium
import folix.Samples
import folix.WrongPasswordException
import folix.desk.Desk
import folix.desk.Tab
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/** Whatever is saved is opened again, by another program than the one that wrote it. */
class WriterTest {
    @get:Rule val folder = TemporaryFolder()

    private fun pdf(name: String, words: String, pages: Int = 5, rotation: Int = 0, dress: (PDDocument) -> Unit = {}): File = folder.newFile("$name.pdf").also { file ->
        PDDocument().use { document ->
            repeat(pages) { i ->
                val page = PDPage(PDRectangle.A4).apply { this.rotation = rotation }
                document.addPage(page)
                PDPageContentStream(document, page).use {
                    it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 700f); it.showText("$words ${i + 1}"); it.endText()
                }
            }
            dress(document)
            document.save(file)
        }
    }

    private fun texts(file: File, password: String = "") = PDDocument.load(file, password).use { document ->
        (1..document.numberOfPages).map { page -> PDFTextStripper().apply { startPage = page; endPage = page }.getText(document).filter { it != '\n' && it != '\r' }.trim() }
    }

    private fun whole(source: Source) = Content(List(source.sizes.size) { PageRef(source, it) })

    private fun png() = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 40) for (y in 0 until 20) setRGB(x, y, 0x00AA00) }, "png", it) }.toByteArray()

    private fun every(): List<Mark> {
        val line = listOf(Spot(100f, 300f), Spot(200f, 330f))
        return listOf(
            Mark(MarkKind.PEN, Desk.RED, 3f, listOf(Spot(100f, 200f), Spot(150f, 220f), Spot(200f, 200f))), Mark(MarkKind.HIGHLIGHTER, Desk.YELLOW, 12f, line),
            Mark(MarkKind.HIGHLIGHT, Desk.YELLOW, boxes = listOf(Box(72f, 130f, 140f, 146f))), Mark(MarkKind.UNDERLINE, Desk.RED, boxes = listOf(Box(72f, 130f, 140f, 146f))),
            Mark(MarkKind.STRIKE, Desk.RED, boxes = listOf(Box(72f, 130f, 140f, 146f))), Mark(MarkKind.RECTANGLE, Desk.RED, 2f, line), Mark(MarkKind.ELLIPSE, Desk.RED, 2f, line),
            Mark(MarkKind.ARROW, Desk.RED, 2f, line), Mark(MarkKind.LINE, Desk.RED, 2f, line),
            Mark(MarkKind.TEXT, Desk.BLACK, box = Lettering.textBox("Two lines\nof words", 14f, Spot(100f, 400f)), text = "Two lines\nof words", turn = 20f),
            Mark(MarkKind.TEXT, Desk.BLACK, box = Lettering.textBox("نمونہ नमूना", 14f, Spot(100f, 460f)), text = "نمونہ नमूना"),
            Mark(MarkKind.STAMP, STAMPS[0].second, box = Lettering.stampBox("APPROVED", 20f, Spot(300f, 500f)), text = "APPROVED", size = 20f, turn = -15f),
            Mark(MarkKind.NOTE, Desk.YELLOW, box = Box(400f, 100f, 420f, 120f), text = "Ask about the gate"),
            Mark(MarkKind.PICTURE, 0, box = Box(400f, 500f, 480f, 540f), picture = Pictures.add(png()))
        )
    }

    @Test
    fun `every kind of mark is saved, found again and drawn where it was put`() {
        for (rotation in listOf(0, 90)) {
            val file = pdf("marks$rotation", "Words", 2, rotation)
            val target = File(folder.root, "marked$rotation.pdf")
            val source = Source.open(file)
            val content = whole(source).let { it.with(it.pages[1], every()) }
            Writer.save(source, content, target)
            assertEquals(texts(file), texts(target))
            val again = Source.open(target)
            again.read(0); again.read(1)
            assertEquals(emptyList<Mark>(), again.marks(0))
            assertEquals(every().map { it.kind }, again.marks(1).map { it.kind })
            assertEquals(content.marks(content.pages[1]).map { it.copy(id = "") }, again.marks(1).map { it.copy(id = "") })
            assertEquals(0, again.others(1).size)

            // Another program draws them. The window hides them, because it draws them itself.
            val size = again.sizes[1]
            Pdfium.open(target).use { other ->
                val drawn = other.image(1, size.width.toInt(), size.height.toInt())
                fun ink(x: Int, y: Int) = drawn.getRGB(x, y) and 0xFFFFFF
                assertNotEquals("The pen, turned $rotation", 0xFFFFFF, ink(150, 219))
                assertEquals("The picture, turned $rotation", 0x00AA00, ink(440, 520))
                assertTrue("The highlight, turned $rotation", ink(138, 133).let { it shr 16 and 255 > 200 && it and 255 < 160 })
                other.annotations(1).forEach { annotation ->
                    val mark = Mark.read(annotation.own!!)!!
                    val box = mark.outside()
                    if (mark.kind != MarkKind.NOTE) {
                        assertEquals("$mark", box.left, annotation.box.left, 1f)
                        assertEquals("$mark", box.top, annotation.box.top, 1f)
                    }
                }
            }
            val shown = again.document.image(1, size.width.toInt(), size.height.toInt())
            assertEquals("Drawn twice", 0xFFFFFF, shown.getRGB(440, 520) and 0xFFFFFF)
            source.release(); again.release()
        }
    }

    @Test
    fun `marks turn with their page`() {
        for (rotation in listOf(0, 90)) for (turn in 1..3) {
            val file = pdf("t$rotation$turn", "Words", 1, rotation)
            val source = Source.open(file)
            val page = PageRef(source, 0, turn)
            Writer.save(source, Content(listOf(page), mapOf(page.id to every())), file, before = source::release)
            val again = Source.open(file)
            again.read(0)
            every().zip(again.marks(0)).forEach { (old, new) ->
                assertEquals(old.kind, new.kind)
                // The same corners, in the same places of the turned page.
                if (old.kind == MarkKind.NOTE) return@forEach
                fun Mark.places() = corners() + paths().flatten().takeIf { !kind.isItem && kind != MarkKind.ELLIPSE && kind != MarkKind.HIGHLIGHT }.orEmpty()
                val places = new.places()
                old.places().map(page::toShown).forEach { spot -> assertTrue("$rotation+$turn $old: $spot in $places", places.any { kotlin.math.hypot(it.x - spot.x, it.y - spot.y) < 0.6f }) }
            }
            Pdfium.open(file).use { other ->
                val size = other.size(0)
                val green = page.toShown(Spot(440f, 520f))
                assertEquals("$rotation+$turn", 0x00AA00, other.image(0, size.width.toInt(), size.height.toInt()).getRGB(green.x.toInt(), green.y.toInt()) and 0xFFFFFF)
            }
            // Turning again without touching the marks, as another app would.
            val next = PageRef(again, 0, 1)
            Writer.save(again, Content(listOf(next)), file, before = again::release)
            val third = Source.open(file)
            third.read(0)
            val picture = third.marks(0).last()
            val middle = next.toShown(page.toShown(Spot(440f, 520f)))
            assertEquals(middle.x, picture.extent.middle.x, 1f)
            assertEquals(middle.y, picture.extent.middle.y, 1f)
            third.release()
        }
    }

    @Test
    fun `a mark that was saved can be taken off again`() {
        val file = pdf("erase", "Words", 1)
        val source = Source.open(file)
        val content = whole(source)
        Writer.save(source, content.with(content.pages[0], every()), file, before = source::release)
        val again = Source.open(file)
        again.read(0)
        val next = whole(again)
        val left = again.marks(0).filter { it.kind == MarkKind.NOTE }
        Writer.save(again, next.with(next.pages[0], left), file, before = again::release)
        PDDocument.load(file).use { assertEquals(listOf("Text"), it.getPage(0).annotations.map { a -> a.subtype }) }
    }

    @Test
    fun `marks of other apps stay until they are taken off`() {
        val file = pdf("others", "Words", 1) { document ->
            document.getPage(0).annotations = listOf(100f, 200f).map { x ->
                PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT).apply { rectangle = PDRectangle(x, 600f, 50f, 20f); quadPoints = floatArrayOf(x, 620f, x + 50, 620f, x, 600f, x + 50, 600f); contents = "At $x" }
            }
        }
        val source = Source.open(file)
        source.read(0)
        assertEquals(listOf("At 100.0", "At 200.0"), source.others(0).map { it.contents })
        val content = whole(source)
        Writer.save(source, content.without(content.pages[0], source.others(0)[0].index).let { it.with(it.pages[0], every().take(1)) }, file, before = source::release)
        PDDocument.load(file).use { assertEquals(listOf("At 200.0", null), it.getPage(0).annotations.map { a -> a.contents }) }
    }

    @Test
    fun `pages move, turn, repeat, go and come from other files`() {
        val first = pdf("first", "Apple", 5) { document ->
            document.documentCatalog.documentOutline = PDDocumentOutline().apply {
                listOf(1, 3).forEach { i -> addLast(PDOutlineItem().apply { title = "Chapter $i"; destination = PDPageFitDestination().apply { page = document.getPage(i) } }) }
            }
        }
        val second = pdf("second", "Pear", 3) { document ->
            document.getPage(0).annotations = listOf(
                PDAnnotationLink().apply { rectangle = PDRectangle(10f, 10f, 50f, 50f); destination = PDPageFitDestination().apply { page = document.getPage(2) } },
                PDAnnotationLink().apply { rectangle = PDRectangle(70f, 10f, 50f, 50f); action = PDActionURI().apply { uri = "https://example.org/" } }
            )
        }
        val a = Source.open(first)
        val b = Source.open(second)
        val target = File(folder.root, "both.pdf")
        val order = listOf(PageRef(a, 3), PageRef(b, 0), PageRef(a, 0, turn = 1), PageRef(null, 0), PageRef(a, 3), PageRef(a, 1))
        Writer.save(a, Content(order, mapOf(order[2].id to every().take(1))), target)
        assertEquals(listOf("Apple 4", "Pear 1", "Apple 1", "", "Apple 4", "Apple 2"), texts(target))
        PDDocument.load(target).use { document ->
            assertEquals(90, document.getPage(2).rotation)
            assertEquals(listOf("https://example.org/"), document.getPage(1).annotations.map { ((it as PDAnnotationLink).action as PDActionURI).uri })
            val raw = target.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(raw.contains("Apple 3") || raw.contains("Pear 3"))
        }
        val made = Pdfium.open(target)
        assertEquals(listOf("Chapter 1" to 5, "Chapter 3" to 0), made.chapters().map { it.title to it.page })
        // The mark turned with its page.
        assertEquals(1, made.annotations(2).size)
        made.close()
        assertEquals(5, texts(first).size)
        listOf(a, b).forEach(Source::release)
    }

    @Test
    fun `a locked PDF stays locked, with the same password`() {
        val file = pdf("locked", "Secret", 2) { it.protect(StandardProtectionPolicy("owner", "open sesame", AccessPermission())) }
        assertThrows(WrongPasswordException::class.java) { Source.open(file) }
        val source = Source.open(file, "open sesame")
        val content = whole(source)
        Writer.save(source, content.with(content.pages[0], every().take(2)), file, before = source::release)
        assertThrows(WrongPasswordException::class.java) { Pdfium.open(file) }
        assertEquals(listOf("Secret 1", "Secret 2"), texts(file, "open sesame"))
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("open sesame"))
    }

    @Test
    fun `if saving fails, the file is as it was`() {
        val file = pdf("safe", "Words", 2)
        val before = file.readBytes()
        val source = Source.open(file)
        val content = whole(source)
        assertThrows(IllegalStateException::class.java) { Writer.save(source, content.with(content.pages[0], every()), file) { error("The computer stops here") } }
        assertArrayEquals(before, file.readBytes())
        assertEquals(1, folder.root.listFiles()!!.size)
        source.release()
    }

    @Test
    fun `undoing works after saving`() {
        val file = pdf("undo", "Words", 2)
        val source = Source.open(file)
        val tab = Tab(source, whole(source), "undo.pdf")
        source.read(0)
        val page = tab.content.pages[0]
        tab.add(page, every()[0])
        tab.add(page, every()[1])
        val content = tab.content
        Writer.save(source, content, file, before = source::release)
        source.reopen(file, mapOf(0 to content.marks(page)))
        tab.savedInPlace(mapOf(page.id to emptyList()))
        assertFalse(tab.isChanged)
        assertEquals(2, tab.marks(page).size)
        tab.undo(); tab.undo()
        assertTrue(tab.isChanged)
        assertEquals(0, tab.marks(page).size)
        Writer.save(source, tab.content, file, before = source::release)
        PDDocument.load(file).use { assertEquals(0, it.getPage(0).annotations.size) }
    }

    @Test
    fun `text is found whatever its letters look like`() {
        val file = pdf("find", "The Quick  Brown", 3)
        val source = Source.open(file)
        val page = PageRef(source, 1)
        val text = source.text(1)
        val (plain, places) = Desk.folded(text.text)
        val at = plain.indexOf("quick brown 2")
        assertTrue(at >= 0)
        val lines = Tab.lines(page, places[at]..places[at + "quick brown 2".length - 1])
        assertEquals(1, lines.size)
        assertTrue("${lines[0]}", lines[0].left in 95f..103f && lines[0].top in 125f..135f && lines[0].bottom in 140f..148f)
        assertEquals("Brown", Tab.wordAt(page, text.text.indexOf("rown")).let { text.text.substring(it.first, it.last + 1) })
        source.release()
    }

    @Test
    fun `points go to a turned page and back`() {
        val source = Source.open(pdf("turn", "Words", 1))
        for (turn in 0..3) {
            val page = PageRef(source, 0, turn)
            val spot = Spot(100f, 50f)
            val back = page.toFlat(page.toShown(spot))
            assertEquals(spot.x, back.x, 0.01f)
            assertEquals(spot.y, back.y, 0.01f)
        }
        // A quarter turn clockwise brings the top left corner to the top right.
        assertEquals(841.9f, PageRef(source, 0, 1).toShown(Spot(0f, 0f)).x, 0.2f)
        source.release()
    }

    @Test
    fun `a large file takes no longer than it should`() {
        val file = File(folder.root, "large.pdf")
        Samples.long(file, 1200, 0)
        val source = Source.open(file)
        val content = whole(source)
        val start = System.nanoTime()
        Writer.save(source, content.with(content.pages[600], every()), file, before = source::release)
        val seconds = (System.nanoTime() - start) / 1e9
        println("Saving 1200 pages took %.1f s".format(seconds))
        assertTrue(seconds < 30)
        assertEquals(COSName.CATALOG, PDDocument.load(file).use { it.documentCatalog.cosObject.getCOSName(COSName.TYPE) })
    }
}
