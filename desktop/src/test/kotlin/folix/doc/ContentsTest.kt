package folix.doc

import folix.Attached
import folix.desk.Notes
import folix.desk.Tab
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The contents list, the files inside a PDF, and marks as text. */
class ContentsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun pdf(password: String? = null, dress: (PDDocument) -> Unit = {}): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            repeat(10) { i ->
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                PDPageContentStream(document, page).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 700f); it.showText("The rent of month ${i + 1}"); it.endText() }
            }
            dress(document)
            if (password != null) document.protect(StandardProtectionPolicy(password, password, AccessPermission()).apply { encryptionKeyLength = 256; isPreferAES = true })
            document.save(file)
        }
    }

    private fun outline(document: PDDocument) {
        fun item(name: String, page: Int?) = PDOutlineItem().apply { title = name; if (page != null) destination = PDPageFitDestination().apply { this.page = document.getPage(page - 1) } }
        document.documentCatalog.documentOutline = PDDocumentOutline().apply {
            addLast(item("House", 1).apply { addLast(item("Garden", 2)); addLast(item("Shed", 3)); openNode() })
            addLast(item("Our website", null).apply { action = PDActionURI().apply { uri = "https://example.com" } })
            addLast(item("Rent", 5).apply { addLast(item("When", 6)); closeNode() })
            addLast(item("End", 9))
            openNode()
        }
    }

    private fun tab(source: Source) = Tab(source, Content(List(source.sizes.size) { PageRef(source, it) }), "x.pdf").also { it.chapters = source.document.chapters() }
    private fun shown(source: Source) = source.document.chapters().map { "${"-".repeat(it.depth)}${it.title} ${it.page?.plus(1) ?: "elsewhere"}" }

    private fun saved(tab: Tab, password: String? = null): Source = File(folder.root, "saved${System.nanoTime()}.pdf").let { target -> Writer.save(tab.source, tab.content, target); Source.open(target, password) }

    @Test fun linesAreAddedRenamedAndRemovedAndTheRestStays() {
        for (password in listOf(null, "Gärten 7")) {
            val source = Source.open(pdf(password, ::outline), password)
            val tab = tab(source)
            fun place(id: Long) = tab.content.pages.indexOfFirst { it.id == id }
            tab.changeLines(Contents.with(tab.lines, "Neighbours", tab.content.pages[6].id, ::place))
            tab.changeLines(tab.lines.toMutableList().also { it[1] = it[1].copy(title = "The garden and पेड़") })
            tab.changeLines(Contents.without(tab.lines, tab.lines.indexOfFirst { it.title == "Rent" }))
            val out = saved(tab, password)
            assertEquals(listOf("House 1", "-The garden and पेड़ 2", "-Shed 3", "Our website elsewhere", "Neighbours 7", "End 9"), shown(out))
            PDDocument.load(out.file, password.orEmpty()).use { document ->
                val website = document.documentCatalog.documentOutline.children().first { it.title == "Our website" }
                assertEquals("https://example.com", (website.action as PDActionURI).uri)
                assertEquals(6, document.documentCatalog.documentOutline.openCount)
                assertEquals(password != null, document.isEncrypted)
            }
            // Step by step back to what was there.
            repeat(3) { tab.undo() }
            assertFalse(tab.isChanged)
            assertEquals("When", tab.lines[5].title)
            source.release(); out.release()
        }
    }

    @Test fun linesFollowTheirPagesAndCanBeginFromNothing() {
        val source = Source.open(pdf())
        val tab = tab(source)
        fun place(id: Long) = tab.content.pages.indexOfFirst { it.id == id }
        tab.changeLines(Contents.with(tab.lines, "Third", tab.content.pages[2].id, ::place))
        tab.changeLines(Contents.with(tab.lines, "First", tab.content.pages[0].id, ::place))
        // The last page goes to the front.
        tab.change(tab.content.with(listOf(tab.content.pages.last()) + tab.content.pages.dropLast(1)))
        val out = saved(tab)
        assertEquals(listOf("First 2", "Third 4"), shown(out))
        val next = tab(out)
        repeat(2) { next.changeLines(Contents.without(next.lines, 0)) }
        val empty = saved(next)
        assertEquals(emptyList<String>(), shown(empty))
        listOf(source, out, empty).forEach { it.release() }
    }

    @Test fun attachedFilesAreListedOnceAndComeOutWhole() {
        val data = ByteArray(70_000) { (it * 7).toByte() }
        for (password in listOf(null, "Gärten 7")) {
            val file = pdf(password) { document ->
                fun file(name: String, bytes: ByteArray) = PDComplexFileSpecification().apply { file = name; fileUnicode = name; embeddedFile = PDEmbeddedFile(document, bytes.inputStream()).apply { size = bytes.size } }
                val both = file("factur-x.xml", "<invoice/>".toByteArray())
                document.documentCatalog.names = PDDocumentNameDictionary(document.documentCatalog).apply { embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { names = mapOf("a" to both, "b" to file("..\\..\\evil/photo: one.jpg", data)) } }
                document.getPage(1).annotations = listOf(both, file("pinned", byteArrayOf(1, 2))).mapIndexed { i, one -> PDAnnotationFileAttachment().apply { this.file = one; rectangle = PDRectangle(10f + i * 40, 10f, 20f, 20f) } }
            }
            val source = Source.open(file, password)
            assertEquals(listOf("factur-x.xml", "photo one.jpg"), source.attachments().map { it.name })
            source.sizes.indices.forEach(source::read)
            val all = source.attachments()
            assertEquals(listOf("factur-x.xml", "photo one.jpg", "pinned"), all.map { it.name })
            assertEquals(listOf(10L, 70_000L, 2L), all.map { it.size })
            assertEquals(1, all[2].page)
            assertArrayEquals(data, source.document.attachment(all[1]))
            assertArrayEquals(byteArrayOf(1, 2), source.document.attachment(all[2]))
            source.release()
        }
    }

    @Test fun namesOfAttachedFilesAreOnlyNames() {
        assertEquals("evil.exe", Attached.plain("C:\\Windows\\evil.exe"))
        assertEquals("file CON.txt", Attached.plain("con.txt".uppercase().replace("TXT", "txt")))
        assertEquals("photo.jpg", Attached.plain("photo\u202E.jpg"))
        assertEquals("file", Attached.plain("../.."))
    }

    @Test fun marksBecomeTextWithTheirWords() {
        val source = Source.open(pdf())
        val tab = tab(source)
        source.sizes.indices.forEach(source::read)
        val text = source.text(4)
        val from = text.text.indexOf("rent")
        tab.add(tab.content.pages[4], Mark(MarkKind.HIGHLIGHT, 0xFFEE00, boxes = Tab.lines(tab.content.pages[4], from until from + 4)))
        tab.add(tab.content.pages[1], Mark(MarkKind.NOTE, 0xFFEE00, box = Box(10f, 10f, 30f, 30f), text = "Ask\nPriya"))
        tab.add(tab.content.pages[1], Mark(MarkKind.PEN, 0, points = listOf(Spot(1f, 1f), Spot(9f, 9f))))
        val lines = Notes.text(tab).lines()
        assertEquals("Marks in x.pdf", lines[0])
        assertEquals(listOf("", "Page 2", "- Note: Ask Priya", "", "Page 5", "- Highlight: rent", ""), lines.drop(2))
        source.release()
    }
}
