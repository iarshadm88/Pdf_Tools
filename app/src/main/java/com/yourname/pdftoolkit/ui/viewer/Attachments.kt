package com.yourname.pdftoolkit.ui.viewer

import android.util.Log
import android.webkit.MimeTypeMap
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDNameTreeNode
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/** A file that someone put into the PDF. [page] is where it is pinned, from 0, if it is. */
data class Attachment(val name: String, val size: Long, val page: Int?, val index: Int) {
    val type: String get() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}

object Attachments {
    private const val MAX = 500

    fun list(document: PDDocument): List<Attachment> = files(document).mapIndexed { index, (file, page) ->
        Attachment(nameOf(file), sizeOf(file), page, index)
    }

    /** Writes what is in the attachment to [target]. */
    fun copy(document: PDDocument, index: Int, target: File) {
        val stream = checkNotNull(streamOf(files(document)[index].first)) { "It is empty" }
        try {
            stream.createInputStream().use { input -> target.outputStream().use { input.copyTo(it) } }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    /** A name that is only a name, whatever the PDF says: no folders, nothing hidden. */
    internal fun safeName(name: String): String = name.replace('\\', '/').substringAfterLast('/')
        .map { if (it in ":*?\"<>|" || it.isISOControl() || it.category == CharCategory.FORMAT) ' ' else it }.joinToString("")
        .replace(Regex("\\s+"), " ").trim().trimStart('.').let { clean ->
            val end = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 && clean.length > it.length + 1 }
            val base = (if (end == null) clean else clean.dropLast(end.length + 1)).trim().take(80)
            (base.ifEmpty { "file" }) + (end?.let { ".$it" } ?: "")
        }

    private fun files(document: PDDocument): List<Pair<PDComplexFileSpecification, Int?>> {
        val found = mutableListOf<Pair<PDComplexFileSpecification, Int?>>()
        // One file can be named in the list and pinned to a page.
        val seen: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
        fun add(file: PDComplexFileSpecification?, page: Int?) {
            val stream = file?.let(::streamOf) ?: return
            if (found.size < MAX && seen.add(stream)) found += file to page
        }
        fun walk(node: PDNameTreeNode<PDComplexFileSpecification>, depth: Int) {
            node.names?.values?.forEach { add(it, null) }
            if (depth < 20) node.kids?.forEach { walk(it, depth + 1) }
        }
        try {
            document.documentCatalog.names?.embeddedFiles?.let { walk(it, 0) }
        } catch (e: Exception) {
            Log.w("Attachments", "The list cannot be read: ${e.javaClass.simpleName}")
        }
        document.pages.forEachIndexed { index, page ->
            try {
                if (page.cosObject.containsKey("Annots")) page.annotations.filterIsInstance<PDAnnotationFileAttachment>()
                    .forEach { add(it.file as? PDComplexFileSpecification, index) }
            } catch (e: Exception) {
                Log.w("Attachments", "Page $index: ${e.javaClass.simpleName}")
            }
        }
        return found
    }

    private fun streamOf(file: PDComplexFileSpecification): COSStream? {
        val files = file.cosObject.getDictionaryObject("EF") as? COSDictionary ?: return null
        return listOf("UF", "F", "Unix", "Mac", "DOS").firstNotNullOfOrNull { files.getDictionaryObject(it) as? COSStream }
    }

    private fun nameOf(file: PDComplexFileSpecification) = safeName(listOf(file.fileUnicode, file.file, file.filename).firstOrNull { !it.isNullOrBlank() }.orEmpty())

    private fun sizeOf(file: PDComplexFileSpecification): Long {
        val stream = streamOf(file) ?: return 0
        val told = (stream.getDictionaryObject("Params") as? COSDictionary)?.getLong("Size", -1) ?: -1
        return if (told >= 0) told else stream.length
    }
}
