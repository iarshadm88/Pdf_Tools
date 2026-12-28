package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/** Puts the pages of a PDF in another order, or leaves some out. Contents, links and forms stay as they are. */
internal object PageArranger {
    /** @param order the pages to have, from 0, each at most once */
    suspend fun arrange(source: File, target: File, order: List<Int>) = withContext(Dispatchers.IO) {
        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            document.isAllSecurityToBeRemoved = true
            arrange(document, order)
            document.save(target)
        }
    }

    fun arrange(document: PDDocument, order: List<Int>) {
        val pages = document.pages.toList()
        require(order.isNotEmpty() && order.distinct().size == order.size && order.all { it in pages.indices }) { "Not an order of the pages" }
        // What a page takes from further up has to be its own, before it moves.
        pages.forEach { page ->
            page.resources?.let { page.resources = it }
            val media = page.mediaBox
            val crop = page.cropBox
            page.mediaBox = media
            page.cropBox = crop
            page.rotation = page.rotation
        }
        val root = document.pages.cosObject
        val kids = COSArray()
        order.forEach { index ->
            val page = pages[index].cosObject
            page.setItem(COSName.PARENT, root)
            kids.add(page)
        }
        root.setItem(COSName.KIDS, kids)
        root.setItem(COSName.COUNT, COSInteger.get(order.size.toLong()))
        // The numbers printed on the pages by name belong to the old order.
        document.documentCatalog.cosObject.removeItem(COSName.PAGE_LABELS)

        val gone: MutableSet<COSDictionary> = Collections.newSetFromMap(IdentityHashMap())
        (pages.indices - order.toSet()).forEach { gone += pages[it].cosObject }
        if (gone.isEmpty()) return
        forgetFields(document, gone)
        // A chapter or a link may still lead to a page that is gone. Nothing of it may stay behind in the file.
        gone.forEach { page ->
            page.clear()
            page.setItem(COSName.TYPE, COSName.PAGE)
        }
    }

    private fun forgetFields(document: PDDocument, gone: Set<COSDictionary>) {
        val form = document.documentCatalog.acroForm ?: return
        val onGone: MutableSet<COSDictionary> = Collections.newSetFromMap(IdentityHashMap())
        gone.forEach { page ->
            (page.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.forEach { item ->
                ((item as? com.tom_roush.pdfbox.cos.COSObject)?.`object` ?: item).let { if (it is COSDictionary) onGone += it }
            }
        }
        fun isGone(field: PDField): Boolean =
            if (field is PDNonTerminalField) field.children.isNotEmpty() && field.children.all(::isGone)
            else field.widgets.isNotEmpty() && field.widgets.all { it.cosObject in onGone || it.cosObject.getDictionaryObject(COSName.P) in gone }
        try {
            form.fields = form.fields.filterNot(::isGone)
        } catch (e: Exception) {
            // A broken form keeps its fields. They have no page any more.
        }
    }
}
