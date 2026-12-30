package folix.doc

import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.util.Collections
import java.util.IdentityHashMap

/**
 * One line of a contents list. [page] is the id of a page, or null if the line leads elsewhere, like to a website.
 * [was] is its number in the file's own list, from 0, or null for a new one.
 */
data class ContentsLine(val title: String, val page: Long?, val depth: Int, val was: Int? = null)

object Contents {
    /** As deep as lists are shown. What lies deeper stays with the line above it. */
    const val DEEPEST = 12
    const val MOST = 20_000

    /** Takes a line out, along with everything under it. */
    fun without(lines: List<ContentsLine>, at: Int): List<ContentsLine> = lines.take(at) + lines.drop(at + 1).dropWhile { it.depth > lines[at].depth }

    /** Puts in a main line for [page], after the last main one that begins before it. [place] tells where in the PDF a page is. */
    fun with(lines: List<ContentsLine>, title: String, page: Long, place: (Long) -> Int): List<ContentsLine> {
        val last = lines.indexOfLast { it.depth == 0 && it.page != null && place(it.page) in 0..place(page) }
        val at = if (last < 0) 0 else last + 1 + lines.drop(last + 1).takeWhile { it.depth > 0 }.size
        return lines.take(at) + ContentsLine(title, page, 0) + lines.drop(at)
    }

    fun clean(title: String) = title.replace(Regex("\\s+"), " ").trim().take(300)

    /** Gives [document] these [lines]. Those that were in it keep everything else that belongs to them. */
    fun write(document: PDDocument, lines: List<ContentsLine>, page: (Long) -> PDPage?) {
        val old = items(document)
        class Node(val item: COSDictionary, val children: MutableList<Node> = mutableListOf(), val isOpen: Boolean = item.getInt(COSName.COUNT, 0) > 0) {
            val seen: Int get() = children.sumOf { 1 + if (it.isOpen) it.seen else 0 }
        }
        val roots = mutableListOf<Node>()
        val above = ArrayList<Node>()
        for (line in lines) {
            val was = line.was?.let(old::getOrNull)
            val item = was ?: PDOutlineItem().apply {
                line.page?.let(page)?.let { to -> destination = PDPageXYZDestination().apply { this.page = to; top = to.cropBox.upperRightY.toInt() } }
            }.cosObject
            if (was == null || clean(was.getString(COSName.TITLE).orEmpty()).ifEmpty { "Untitled" } != clean(line.title)) item.setString(COSName.TITLE, clean(line.title).ifEmpty { "Untitled" })
            val depth = line.depth.coerceIn(0, above.size)
            while (above.size > depth) above.removeAt(above.lastIndex)
            val node = Node(item)
            (above.lastOrNull()?.children ?: roots) += node
            above += node
        }
        if (roots.isEmpty()) { document.documentCatalog.documentOutline = null; return }
        fun link(parent: COSDictionary, children: List<Node>, depth: Int) {
            if (children.isEmpty()) {
                if (depth <= DEEPEST) listOf(COSName.FIRST, COSName.LAST, COSName.COUNT).forEach(parent::removeItem)
                return
            }
            parent.setItem(COSName.FIRST, children.first().item)
            parent.setItem(COSName.LAST, children.last().item)
            children.forEachIndexed { i, node ->
                node.item.setItem(COSName.PARENT, parent)
                if (i > 0) node.item.setItem(COSName.PREV, children[i - 1].item) else node.item.removeItem(COSName.PREV)
                if (i < children.lastIndex) node.item.setItem(COSName.NEXT, children[i + 1].item) else node.item.removeItem(COSName.NEXT)
                link(node.item, node.children, depth + 1)
                if (node.children.isNotEmpty()) node.item.setInt(COSName.COUNT, if (node.isOpen) node.seen else -node.seen)
            }
        }
        val outline = document.documentCatalog.documentOutline ?: PDDocumentOutline().also { document.documentCatalog.documentOutline = it }
        link(outline.cosObject, roots, 0)
        outline.cosObject.setInt(COSName.COUNT, roots.sumOf { 1 + if (it.isOpen) it.seen else 0 })
    }

    /** All lines of the file's list from the top down, as [folix.Pdfium.Document.chapters] counts them. */
    private fun items(document: PDDocument): List<COSDictionary> {
        val found = mutableListOf<COSDictionary>()
        val seen: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
        fun walk(of: COSDictionary, depth: Int) {
            var next = of.getDictionaryObject(COSName.FIRST) as? COSDictionary
            while (next != null && found.size < MOST && seen.add(next)) {
                val item = next
                found += item
                if (depth < DEEPEST) walk(item, depth + 1)
                next = item.getDictionaryObject(COSName.NEXT) as? COSDictionary
            }
        }
        document.documentCatalog.documentOutline?.let { walk(it.cosObject, 0) }
        return found
    }
}
