package com.yourname.pdftoolkit.ui.viewer

import android.util.Log
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.util.Collections
import java.util.IdentityHashMap

/** One line of a PDF's contents. [page] counts from 0; [level] says how deep it is nested. */
data class Chapter(val title: String, val page: Int, val level: Int)

object Chapters {
    private const val MAX = 3000
    private const val MAX_LEVEL = 5

    /** Entries that lead nowhere are left out. A damaged list gives what can be read of it. */
    fun read(document: PDDocument): List<Chapter> {
        val found = mutableListOf<Chapter>()
        try {
            val outline = document.documentCatalog?.documentOutline ?: return emptyList()
            val pages = IdentityHashMap<COSBase, Int>()
            document.pages.forEachIndexed { index, page -> pages[page.cosObject] = index }
            // Broken files can point back at themselves.
            val seen: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
            fun walk(items: Iterable<PDOutlineItem>, level: Int) {
                for (item in items) {
                    if (found.size >= MAX || !seen.add(item.cosObject)) return
                    val page = try {
                        item.findDestinationPage(document)?.let { pages[it.cosObject] }
                    } catch (e: Exception) {
                        null
                    }
                    val title = item.title.orEmpty().replace(Regex("\\s+"), " ").trim()
                    if (page != null && title.isNotEmpty()) found += Chapter(title, page, level)
                    if (level < MAX_LEVEL) walk(item.children(), level + 1)
                }
            }
            walk(outline.children(), 0)
        } catch (e: Exception) {
            Log.w("Chapters", "Contents could not be read: ${e.javaClass.simpleName}")
        }
        return found
    }

    /** The chapter [page] belongs to, or null before the first one. */
    fun at(chapters: List<Chapter>, page: Int): Chapter? =
        chapters.filter { it.page <= page }.maxWithOrNull(compareBy<Chapter> { it.page }.thenBy { it.level })
}
