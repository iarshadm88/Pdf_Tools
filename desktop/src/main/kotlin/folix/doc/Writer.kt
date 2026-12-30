package folix.doc

import folix.CannotSaveException
import folix.SafeSave
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSInteger
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSObject
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.interactive.form.PDField
import org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/** Puts together the PDF that a tab shows, and saves it. The only place where Folix writes a PDF. */
object Writer {
    private fun load(source: Source) = PDDocument.load(source.file, source.password.orEmpty(), MemoryUsageSetting.setupMixed(200_000_000))

    /**
     * @param base the file that keeps its contents list, form and details. Pages may also come from others.
     * @param before runs when the new file is good and about to take the place of [target]
     */
    fun save(base: Source?, content: Content, target: File, before: () -> Unit = {}) {
        require(content.pages.isNotEmpty()) { "A PDF needs at least one page" }
        val password = base?.password
        SafeSave.save(target, password, before) { file ->
            if (base != null && content.isWhole(base) && isUntouched(content)) {
                base.file.copyTo(file, overwrite = true)
                return@save
            }
            val others = HashMap<Source, PDDocument>()
            try {
                (base?.let(::load) ?: PDDocument()).use { document ->
                    if (base != null && document.isEncrypted) {
                        val allowed = document.currentAccessPermission
                        if (!allowed.isOwnerPermission && !(allowed.canModify() || allowed.canModifyAnnotations())) throw CannotSaveException("The owner of ${base.file.name} does not allow changes to it.")
                    }
                    val pages = arrange(document, base, content, others)
                    val writer = MarkWriter(document)
                    content.pages.forEachIndexed { i, page ->
                        val removed = content.removed.filter { it.page == page.id }.map { it.index }.toSet()
                        if (page.id in content.marks || removed.isNotEmpty()) writer.write(pages[i], content.marks(page), removed, page.turn)
                    }
                    writer.finish()
                    content.lines?.let { lines ->
                        val places = content.pages.withIndex().associate { it.value.id to it.index }
                        Contents.write(document, lines) { id -> places[id]?.let(pages::get) }
                    }
                    protect(document, password)
                    document.save(file)
                }
            } finally {
                others.values.forEach(PDDocument::close)
            }
        }
    }

    fun isUntouched(content: Content) = content.marks.isEmpty() && content.removed.isEmpty() && content.lines == null

    /** A locked PDF stays locked, with the password it was opened with. */
    internal fun protect(document: PDDocument, password: String?) {
        if (!document.isEncrypted) return
        if (password.isNullOrEmpty()) {
            // It opened without a password, and its owner allows changes: there is nothing to keep secret.
            document.isAllSecurityToBeRemoved = true
        } else {
            document.protect(StandardProtectionPolicy(password, password, document.currentAccessPermission).apply { encryptionKeyLength = 256; isPreferAES = true })
        }
    }

    /** The same for a new PDF with pages of a locked one, which gave [rights]. */
    internal fun lock(document: PDDocument, password: String?, rights: org.apache.pdfbox.pdmodel.encryption.AccessPermission) {
        if (!password.isNullOrEmpty()) document.protect(StandardProtectionPolicy(password, password, rights).apply { encryptionKeyLength = 256; isPreferAES = true })
    }

    /**
     * Saves [document], whose pages come from a locked PDF that is still needed. PDFBox locks what is in memory as it
     * writes, and the pages share their fonts and pictures with that PDF. So a copy is locked instead.
     */
    internal fun saveApart(document: PDDocument, password: String?, rights: org.apache.pdfbox.pdmodel.encryption.AccessPermission, target: File) {
        if (password.isNullOrEmpty()) return document.save(target)
        val open = java.io.ByteArrayOutputStream().also(document::save).toByteArray()
        PDDocument.load(open).use { copy -> lock(copy, password, rights); copy.save(target) }
    }

    private fun arrange(document: PDDocument, base: Source?, content: Content, others: MutableMap<Source, PDDocument>): List<PDPage> {
        val old = document.pages.toList()
        if (base != null && content.isWhole(base)) return old
        // What a page takes from further up has to be its own, before it moves.
        old.forEach(::settle)
        val used = HashSet<Int>()
        val pages = content.pages.map { page ->
            val source = page.source
            val made = when {
                source == null -> PDPage(PDRectangle(page.flat.width, page.flat.height))
                source === base && used.add(page.index) -> old[page.index]
                source === base -> foreign(document, old[page.index])
                else -> foreign(document, others.getOrPut(source) { load(source) }.getPage(page.index).also(::settle))
            }
            if (page.turn != 0) made.rotation = (made.rotation + page.turn * 90) % 360
            made
        }
        val root = document.pages.cosObject
        val kids = COSArray()
        pages.forEach { page ->
            page.cosObject.setItem(COSName.PARENT, root)
            kids.add(page.cosObject)
        }
        root.setItem(COSName.KIDS, kids)
        root.setItem(COSName.COUNT, COSInteger.get(pages.size.toLong()))
        // The numbers printed on the pages by name belong to the old order.
        document.documentCatalog.cosObject.removeItem(COSName.PAGE_LABELS)
        val gone: MutableSet<COSDictionary> = Collections.newSetFromMap(IdentityHashMap())
        old.indices.filter { it !in used }.forEach { gone += old[it].cosObject }
        if (gone.isNotEmpty()) {
            forgetFields(document, gone)
            // A chapter or a link may still lead to a page that is gone. Nothing of it may stay behind in the file.
            gone.forEach { it.clear(); it.setItem(COSName.TYPE, COSName.PAGE) }
        }
        return pages
    }

    internal fun settle(page: PDPage) {
        page.resources?.let { page.resources = it }
        val media = page.mediaBox
        val crop = page.cropBox
        page.mediaBox = media
        page.cropBox = crop
        page.rotation = page.rotation
    }

    /** A copy of a page that brings nothing along but what is on it. */
    internal fun foreign(document: PDDocument, page: PDPage, burn: Boolean = true): PDPage {
        val copy = document.importPage(page)
        copy.resources = page.resources
        listOf("StructParents", "B", "PieceInfo", "Metadata", "AA", "Tabs").forEach { copy.cosObject.removeItem(COSName.getPDFName(it)) }
        val annotations = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return copy
        val kept = COSArray()
        val fields = mutableListOf<COSDictionary>()
        for (i in 0 until annotations.size()) {
            val item = annotations.getObject(i) as? COSDictionary ?: continue
            val action = item.getDictionaryObject(COSName.A) as? COSDictionary
            when (item.getNameAsString(COSName.SUBTYPE)) {
                // Fields belong to the form of the other file. What is filled in becomes a part of the page.
                "Widget" -> if (burn) { fields += item; continue }
                "Popup" -> continue
                // Leads to pages that are not here. Addresses still work.
                "Link" -> if (action == null || action.getNameAsString(COSName.S) != "URI") continue
            }
            kept.add(COSDictionary(item).apply {
                setItem(COSName.P, copy.cosObject)
                listOf("Popup", "IRT", "StructParent", "Parent", "AA").forEach { removeItem(COSName.getPDFName(it)) }
            })
        }
        if (kept.size() == 0) copy.cosObject.removeItem(COSName.ANNOTS) else copy.cosObject.setItem(COSName.ANNOTS, kept)
        if (fields.isNotEmpty()) folix.tools.Burn.into(document, copy, fields)
        return copy
    }

    private fun forgetFields(document: PDDocument, gone: Set<COSDictionary>) {
        val form = document.documentCatalog.acroForm ?: return
        val onGone: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
        gone.forEach { page ->
            (page.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.forEach { item -> ((item as? COSObject)?.`object` ?: item)?.let { onGone += it } }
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
