package com.yourname.pdftoolkit.ui.viewer

import android.util.Log
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.util.Collections
import java.util.IdentityHashMap

/** One line of a PDF's contents. [page] counts from 0; [level] says how deep it is nested. */
data class Chapter(val title: String, val page: Int, val level: Int)

/** What can be done to the contents. An index is that of the line in [Chapters.read]. */
sealed interface ChapterChange {
    data class Add(val title: String, val page: Int) : ChapterChange
    data class Rename(val index: Int, val title: String) : ChapterChange
    /** Along with everything under it. */
    data class Remove(val index: Int) : ChapterChange
}

object Chapters {
    private const val MAX = 3000
    private const val MAX_LEVEL = 5
    private const val MAX_TITLE = 300

    private class Node(val item: COSDictionary, val children: MutableList<Node>) {
        val isOpen = item.getInt(COSName.COUNT, 0) > 0
        /** The lines that are seen below this one. */
        val count: Int get() = children.sumOf { 1 + if (it.isOpen) it.count else 0 }
    }

    /** Entries that lead nowhere are left out. A damaged list gives what can be read of it. */
    fun read(document: PDDocument): List<Chapter> = try {
        listed(document, tree(document)).map { it.second }
    } catch (e: Exception) {
        Log.w("Chapters", "Contents could not be read: ${e.javaClass.simpleName}")
        emptyList()
    }

    private fun tree(document: PDDocument): MutableList<Node> {
        val outline = document.documentCatalog?.documentOutline ?: return mutableListOf()
        // Broken files can point back at themselves.
        val seen: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
        fun children(of: COSDictionary, depth: Int): MutableList<Node> {
            val found = mutableListOf<Node>()
            var next = of.getDictionaryObject(COSName.FIRST) as? COSDictionary
            while (next != null && seen.size < 50_000 && seen.add(next)) {
                val item = next
                found += Node(item, if (depth < 60) children(item, depth + 1) else mutableListOf())
                next = item.getDictionaryObject(COSName.NEXT) as? COSDictionary
            }
            return found
        }
        return children(outline.cosObject, 0)
    }

    private fun listed(document: PDDocument, tree: List<Node>): List<Pair<Node, Chapter>> {
        val pages = IdentityHashMap<COSBase, Int>()
        document.pages.forEachIndexed { index, page -> pages[page.cosObject] = index }
        val found = mutableListOf<Pair<Node, Chapter>>()
        fun walk(nodes: List<Node>, level: Int) {
            for (node in nodes) {
                if (found.size >= MAX) return
                val item = PDOutlineItem(node.item)
                val page = try {
                    item.findDestinationPage(document)?.let { pages[it.cosObject] }
                } catch (e: Exception) {
                    null
                }
                val title = item.title.orEmpty().replace(Regex("\\s+"), " ").trim()
                if (page != null && title.isNotEmpty()) found += node to Chapter(title, page, level)
                if (level < MAX_LEVEL) walk(node.children, level + 1)
            }
        }
        walk(tree, 0)
        return found
    }

    /** Changes the contents of [document]. Lines that this list does not show, like links to websites, stay as they are. */
    fun change(document: PDDocument, change: ChapterChange) {
        val tree = tree(document)
        val listed = listed(document, tree)
        fun title(text: String) = text.replace(Regex("\\s+"), " ").trim().take(MAX_TITLE).also { require(it.isNotEmpty()) { "No title" } }
        when (change) {
            is ChapterChange.Rename -> PDOutlineItem(listed[change.index].first.item).title = title(change.title)
            is ChapterChange.Remove -> {
                val gone = listed[change.index].first
                fun without(nodes: MutableList<Node>): Boolean = nodes.remove(gone) || nodes.any { without(it.children) }
                without(tree)
                link(document, tree)
            }
            is ChapterChange.Add -> {
                val page = document.getPage(change.page)
                val item = PDOutlineItem().apply {
                    title = title(change.title)
                    destination = PDPageXYZDestination().apply { this.page = page; top = page.cropBox.upperRightY.toInt() }
                }
                // After the last main chapter that begins before it.
                val starts = listed.associate { it.first to it.second.page }
                val at = tree.indexOfLast { (starts[it] ?: Int.MAX_VALUE) <= change.page } + 1
                tree.add(at, Node(item.cosObject, mutableListOf()))
                link(document, tree)
            }
        }
    }

    private fun link(document: PDDocument, tree: List<Node>) {
        if (tree.isEmpty()) {
            document.documentCatalog.documentOutline = null
            return
        }
        fun link(parent: COSDictionary, children: List<Node>) {
            if (children.isEmpty()) {
                listOf(COSName.FIRST, COSName.LAST, COSName.COUNT).forEach(parent::removeItem)
                return
            }
            parent.setItem(COSName.FIRST, children.first().item)
            parent.setItem(COSName.LAST, children.last().item)
            children.forEachIndexed { index, node ->
                node.item.setItem(COSName.PARENT, parent)
                if (index > 0) node.item.setItem(COSName.PREV, children[index - 1].item) else node.item.removeItem(COSName.PREV)
                if (index < children.lastIndex) node.item.setItem(COSName.NEXT, children[index + 1].item) else node.item.removeItem(COSName.NEXT)
                link(node.item, node.children)
                if (node.children.isNotEmpty()) node.item.setInt(COSName.COUNT, if (node.isOpen) node.count else -node.count)
            }
        }
        val outline = document.documentCatalog.documentOutline
            ?: PDDocumentOutline().also { document.documentCatalog.documentOutline = it }
        link(outline.cosObject, tree)
        outline.cosObject.setInt(COSName.COUNT, tree.sumOf { 1 + if (it.isOpen) it.count else 0 })
    }

    /** The chapter [page] belongs to, or null before the first one. */
    fun at(chapters: List<Chapter>, page: Int): Chapter? =
        chapters.filter { it.page <= page }.maxWithOrNull(compareBy<Chapter> { it.page }.thenBy { it.level })
}
