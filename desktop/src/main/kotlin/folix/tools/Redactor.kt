package folix.tools

import folix.Pdfium
import folix.edit.PageBox
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.pdmodel.interactive.form.PDField
import org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import java.io.File
import java.io.IOException

/**
 * Blacks parts of pages out for good. Such a page becomes a picture of itself, so that nothing under a box is left in
 * the file. Its other words can still be found, and a box reads as XXXX when it is copied.
 */
object Redactor {
    const val COVERED = "XXXX"

    /** The words under [boxes], to look for elsewhere in the file. */
    private fun words(text: folix.PageText, size: folix.PageSize, boxes: List<PageBox>): List<String> = boxes.map { box ->
        text.text.indices.filter { i -> text.isDrawn(i) && touches(text, i, size, box) }.map { text.text[it] }.joinToString("").trim()
    }.filter { it.length >= 4 }

    private fun touches(text: folix.PageText, i: Int, size: folix.PageSize, box: PageBox): Boolean = text.box(i).let {
        PageBox(it.left / size.width, it.top / size.height, it.right / size.width, it.bottom / size.height).intersects(box)
    }

    /** A hair larger than drawn, so that letters that are half covered go too. */
    private fun PageBox.grown() = PageBox(left - 0.001f, top - 0.001f, right + 0.001f, bottom + 0.001f)

    /** @param boxes by page, as shares of the shown page. They are checked in the finished file before it is kept. */
    fun redact(input: Input, target: File, boxes: Map<Int, List<PageBox>>, going: Going = Going()) {
        val wanted = boxes.filterValues { it.isNotEmpty() }
        input.changed(target, going) { document ->
            forgetCopies(document, wanted.keys)
            Pdfium.open(input.file, input.password).use { drawn ->
                val gone = mutableListOf<String>()
                wanted.entries.forEachIndexed { done, (index, places) ->
                    going.at(0.85f * done / wanted.size)
                    gone += words(drawn.text(index), drawn.size(index), places)
                    PageRebuild.toPicture(document, index, drawn, dots = 220f, quality = 0.92f, covered = places.map { it.grown() })
                }
                titles(document, gone.distinct())
            }
        }
        try { check(target, input.password, wanted) } catch (e: Throwable) { target.delete(); throw e }
    }

    /** Reads the result as anybody would: under the boxes there must be nothing but XXXX. */
    private fun check(file: File, password: String?, boxes: Map<Int, List<PageBox>>) = Pdfium.open(file, password).use { made ->
        boxes.forEach { (index, places) ->
            val text = made.text(index)
            val size = made.size(index)
            text.text.indices.forEach { i ->
                val at = text.box(i).let { PageBox(it.left / size.width, it.top / size.height, it.right / size.width, it.bottom / size.height) }
                val middle = (at.left + at.right) / 2 to (at.top + at.bottom) / 2
                if (text.isDrawn(i) && !text.text[i].isWhitespace() && text.text[i] != 'X' && places.any { middle.first in it.left..it.right && middle.second in it.top..it.bottom }) throw IOException("Something was still under a box on page ${index + 1}. The file was not kept.")
            }
        }
    }

    /** Copies of what is on a page can also live elsewhere: in form values, in what is read to blind people, in titles. */
    private fun forgetCopies(document: PDDocument, pages: Set<Int>) {
        val catalog = document.documentCatalog
        listOf("StructTreeRoot", "MarkInfo", "PieceInfo", "Metadata").forEach { catalog.cosObject.removeItem(COSName.getPDFName(it)) }
        val form = catalog.acroForm ?: return
        form.cosObject.removeItem(COSName.getPDFName("XFA"))
        val widgets: Set<COSBase> = pages.flatMap { index -> document.getPage(index).annotations.map { it.cosObject } }.toSet()
        fun touches(field: PDField): Boolean = if (field is PDNonTerminalField) field.children.any(::touches) else field.widgets.any { it.cosObject in widgets } || field.cosObject in widgets
        form.fields = form.fields.filterNot(::touches)
    }

    private fun titles(document: PDDocument, gone: List<String>) {
        fun plain(text: String) = text.filterNot { it.isWhitespace() }.lowercase()
        val wanted = gone.map(::plain).filter { it.length >= 4 }
        fun tells(text: String?) = text != null && wanted.any { it in plain(text) }
        fun walk(node: PDOutlineNode) { node.children().forEach { if (tells(it.title)) it.title = COVERED; walk(it) } }
        document.documentCatalog.documentOutline?.let(::walk)
        document.documentInformation.apply { if (tells(title)) title = null; if (tells(subject)) subject = null; if (tells(keywords)) keywords = null; if (tells(author)) author = null }
    }

    /** Every place where [words] stand, by page. */
    fun find(drawn: Pdfium.Document, words: String, going: Going = Going()): Map<Int, List<PageBox>> {
        val wanted = folix.desk.Desk.folded(words).first.trim()
        if (wanted.isEmpty()) return emptyMap()
        return (0 until drawn.pageCount).associateWith { page ->
            going.at(page / drawn.pageCount.toFloat())
            if (wanted !in folix.desk.Desk.folded(drawn.words(page)).first) return@associateWith emptyList()
            val text = drawn.text(page)
            val size = drawn.size(page)
            val (plain, places) = folix.desk.Desk.folded(text.text)
            val found = mutableListOf<PageBox>()
            var at = plain.indexOf(wanted)
            while (at >= 0) {
                // One box for each line it is on.
                val lines = mutableListOf<folix.doc.Box>()
                var before: folix.doc.Box? = null
                for (i in places[at]..places[at + wanted.length - 1]) if (text.isDrawn(i)) text.box(i).let { box ->
                    val last = lines.lastOrNull()
                    if (last != null && PageRebuild.goesOn(before!!, box)) lines[lines.lastIndex] = last with box else lines += box
                    before = box
                }
                found += lines.map { it.grown(1f) }.map { PageBox(it.left / size.width, it.top / size.height, it.right / size.width, it.bottom / size.height) }
                at = plain.indexOf(wanted, at + wanted.length)
            }
            found
        }.filterValues { it.isNotEmpty() }
    }
}
