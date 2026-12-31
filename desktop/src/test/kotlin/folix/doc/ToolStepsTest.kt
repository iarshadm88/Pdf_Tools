package folix.doc

import folix.desk.Tab
import folix.tools.Going
import folix.tools.Input
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Tools that change the PDF in a tab, before anything is saved. */
class ToolStepsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun pdf(name: String, vararg pages: String) = File(folder.root, name).also { file ->
        PDDocument().use { document ->
            pages.forEach { text -> PDPage().also(document::addPage).let { page -> PDPageContentStream(document, page).use { it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(72f, 700f); it.showText(text); it.endText() } } }
            document.save(file)
        }
    }

    private fun open(file: File) = Source.open(file).let { Tab(it, Content(List(it.sizes.size) { i -> PageRef(it, i) }), file.name) }
    private fun words(file: File) = PDDocument.load(file).use { document -> List(document.numberOfPages) { i -> PDFTextStripper().apply { startPage = i + 1; endPage = i + 1 }.getText(document).trim() } }
    private fun saved(tab: Tab) = File(folder.root, "saved${System.nanoTime()}.pdf").also { Writer.save(tab.base, tab.content, it) }

    @Test
    fun aToolIsOneStepAndUndoGoesBackOverIt() {
        val tab = open(pdf("a.pdf", "one", "two"))
        val page = tab.content.pages[1]
        tab.add(page, Mark(MarkKind.LINE, 0, 2f, listOf(Spot(1f, 1f), Spot(9f, 9f)), id = "m"))
        tab.apply(Source.open(pdf("b.pdf", "ONE", "TWO")), "Changed")
        assertEquals(listOf("Changed"), tab.done.map { it.first })
        assertEquals("the pages keep their numbers", page.id, tab.content.pages[1].id)
        assertEquals(listOf("ONE", "TWO"), words(saved(tab)))
        assertTrue("the file is still the one it is saved to", tab.isChanged && tab.file!!.name == "a.pdf")
        tab.apply(Source.open(pdf("c.pdf", "1", "2", "3")), "More pages")
        tab.go(2)
        assertEquals(3, tab.content.pages.size)
        tab.backTo(tab.done[1].second)
        assertEquals(1, tab.page); assertEquals(listOf("ONE", "TWO"), words(saved(tab)))
        tab.backTo(tab.done[0].second)
        assertTrue(tab.done.isEmpty() && tab.marks(tab.content.pages[1]).single().id == "m")
        assertEquals(listOf("one", "two"), words(saved(tab)))
        tab.redo(); tab.redo()
        assertEquals(listOf("1", "2", "3"), words(saved(tab)))
        tab.sources().forEach { it.release() }
    }

    @Test
    fun whatWasRedactedIsNotInWhatIsSaved() {
        val tab = open(pdf("secret.pdf", "account 12345678", "nothing"))
        val made = File(folder.root, "made.pdf")
        folix.tools.Redactor.redact(Input(tab.file!!), made, mapOf(0 to listOf(folix.edit.PageBox(0f, 0f, 1f, 0.3f))), Going(alive = { true }))
        tab.apply(Source.open(made), "Redacted")
        tab.add(tab.content.pages[1], Mark(MarkKind.LINE, 0, 2f, listOf(Spot(1f, 1f), Spot(9f, 9f))))
        val target = saved(tab)
        assertFalse("12345678" in words(target)[0])
        PDDocument.load(target).use { document -> document.document.objects.forEach { item -> (item.`object` as? org.apache.pdfbox.cos.COSStream)?.createInputStream()?.use { assertFalse("12345678" in String(it.readBytes(), Charsets.ISO_8859_1)) } } }
        assertTrue("12345678" in words(tab.file!!)[0])
        tab.sources().forEach { it.release() }
    }

    @Test
    fun theOldestVersionsGoFirst() {
        val tab = open(pdf("a.pdf", "0"))
        for (n in 1..20) { tab.apply(Source.open(pdf("v$n.pdf", "$n")), "Step $n"); tab.thin(most = 5) }
        assertEquals(20, tab.done.size)
        assertEquals("20", words(saved(tab)).single())
        assertEquals(-1, tab.done[3].second)
        while (tab.canUndo) tab.undo()
        assertEquals("16", words(saved(tab)).single())
        assertTrue(tab.isChanged)
        tab.sources().forEach { it.release() }
    }
}
