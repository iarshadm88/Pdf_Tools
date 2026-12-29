package folix.tools

import folix.Pdfium
import folix.SafeSave
import folix.doc.Writer
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import java.io.File
import java.io.IOException
import java.util.Calendar

data class Flat(val notes: Boolean = true, val forms: Boolean = true, val scripts: Boolean = true, val attachments: Boolean = false, val pictures: Boolean = false)

/** What a PDF says about itself. */
@kotlinx.serialization.Serializable
data class About(val title: String = "", val author: String = "", val subject: String = "", val keywords: String = "")

data class Cleaning(val about: Boolean = true, val traces: Boolean = true, val scripts: Boolean = true, val attachments: Boolean = false)

/** Repairs, flattens, inverts, and changes what a PDF says about itself. */
object Fixer {
    // region Repair

    /** Writes a PDF again from what can still be read. Returns what was found. */
    fun repair(input: Input, target: File, going: Going = Going()): List<String> {
        val notes = mutableListOf<String>()
        val opens = try { Pdfium.pageCount(input.file, input.password) } catch (e: folix.WrongPasswordException) { throw e } catch (e: IOException) { notes += "It did not open."; 0 }
        going.at(0.1f)
        val works = try { again(input, target, notes, going); true } catch (e: InvalidPasswordException) { throw IOException("It has a password. Unlock it first.") } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { false }
        // The other reader forgives other things.
        if (!works) try { SafeSave.save(target, input.password) { temp -> Pdfium.open(input.file, input.password).use { it.copyTo(temp) } } } catch (e: Exception) { throw IOException("Too much of it is missing. It cannot be repaired.") }
        val now = Pdfium.pageCount(target, input.password)
        if (opens in 1 until now) notes += "${now - opens} more ${if (now - opens == 1) "page is" else "pages are"} there now."
        if (opens > now) notes += "${opens - now} ${if (opens - now == 1) "page was" else "pages were"} too damaged to keep."
        going.at(1f)
        return if (notes.isEmpty()) listOf("It was not damaged. It has been written again, clean.") else notes + "$now ${if (now == 1) "page" else "pages"} saved."
    }

    private fun again(input: Input, target: File, notes: MutableList<String>, going: Going) {
        SafeSave.save(target, input.password) { temp ->
            PDDocument.load(input.file, input.password.orEmpty(), MemoryUsageSetting.setupMixed(200_000_000)).use { document ->
                val count = document.numberOfPages
                if (count == 0) throw IOException("No pages")
                val bad = (0 until count).filter { index ->
                    going.at(0.1f + 0.7f * index / count)
                    val page = document.getPage(index)
                    if (page.mediaBox == null || page.mediaBox.width < 1) { page.mediaBox = org.apache.pdfbox.pdmodel.common.PDRectangle.A4; notes += "Page ${index + 1} had no size." }
                    // A page whose instructions cannot be read at all would stop the next reader.
                    try { org.apache.pdfbox.pdfparser.PDFStreamParser(page).parse(); false } catch (e: Exception) { true }
                }
                if (bad.size == count) throw IOException("Nothing can be read")
                bad.reversed().forEach(document::removePage)
                Writer.protect(document, input.password)
                document.save(temp)
            }
        }
    }

    // endregion

    fun flatten(input: Input, target: File, how: Flat, going: Going = Going()): Int {
        if (!how.pictures) return fixed(input, target, how, going)
        // Drawn from what has been flattened first. It is locked too, if the PDF is.
        val half = File(target.absoluteFile.parentFile, ".folix-${System.nanoTime()}.tmp")
        try {
            val count = fixed(input, half, how, going.part(0f, 0.4f))
            Input(half, input.name, input.password).changed(target, going.part(0.4f, 1f)) { document ->
                Pdfium.open(half, input.password).use { drawn -> for (i in 0 until document.numberOfPages) { going.at(0.4f + 0.5f * i / document.numberOfPages); PageRebuild.toPicture(document, i, drawn, dots = 200f) } }
            }
            return count
        } finally { half.delete() }
    }

    private fun fixed(input: Input, target: File, how: Flat, going: Going): Int = input.changed(target, going) { document ->
        var count = 0
        if (how.forms) document.documentCatalog.acroForm?.let { form ->
            form.xfa = null
            count += form.fieldTree.count()
            try { form.flatten() } catch (e: Exception) { throw IOException("The form in ${input.name} is broken. Repair the file first.") }
        }
        if (how.notes) document.pages.forEachIndexed { i, page ->
            going.at(0.5f * i / document.numberOfPages)
            val all = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return@forEachIndexed
            val fixed = all.dictionaries().filter { it.getNameAsString(COSName.SUBTYPE) !in setOf("Link", "Widget", "Popup") }
            // A note in its little window has nothing to show on the page. Its words would be lost.
            val drawn = fixed.filter { it.containsKey(COSName.AP) && it.getNameAsString(COSName.SUBTYPE) != "Text" }
            if (drawn.isEmpty()) return@forEachIndexed
            Burn.into(document, page, drawn)
            count += drawn.size
            page.cosObject.setItem(COSName.ANNOTS, COSArray().apply { for (n in 0 until all.size()) if (drawn.none { it === all.getObject(n) }) add(all.get(n)) })
        }
        if (how.scripts) scripts(document)
        if (how.attachments) attachments(document)
        count
    }

    private fun scripts(document: PDDocument) {
        val catalog = document.documentCatalog.cosObject
        (catalog.getDictionaryObject(COSName.NAMES) as? COSDictionary)?.removeItem(COSName.getPDFName("JavaScript"))
        catalog.removeItem(COSName.AA)
        (catalog.getDictionaryObject(COSName.OPEN_ACTION) as? COSDictionary)?.let { if (it.getNameAsString(COSName.S) in PROGRAMS) catalog.removeItem(COSName.OPEN_ACTION) }
        document.pages.forEach { page ->
            page.cosObject.removeItem(COSName.AA)
            (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.dictionaries()?.forEach { note -> note.removeItem(COSName.AA); (note.getDictionaryObject(COSName.A) as? COSDictionary)?.let { if (it.getNameAsString(COSName.S) in PROGRAMS) note.removeItem(COSName.A) } }
        }
    }

    private val PROGRAMS = setOf("JavaScript", "Launch")

    private fun attachments(document: PDDocument) {
        val catalog = document.documentCatalog.cosObject
        (catalog.getDictionaryObject(COSName.NAMES) as? COSDictionary)?.removeItem(COSName.getPDFName("EmbeddedFiles"))
        catalog.removeItem(COSName.getPDFName("AF"))
        document.pages.forEach { page ->
            val all = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return@forEach
            if (all.dictionaries().any { it.getNameAsString(COSName.SUBTYPE) == "FileAttachment" }) page.cosObject.setItem(COSName.ANNOTS, COSArray().apply { for (n in 0 until all.size()) if ((all.getObject(n) as? COSDictionary)?.getNameAsString(COSName.SUBTYPE) != "FileAttachment") add(all.get(n)) })
        }
    }

    /**
     * Swaps light and dark. The page stays what it is, with its text: white is laid under it, and a white sheet over it
     * shows how far each colour is from white. Doing it twice gives the page back.
     */
    fun invert(input: Input, target: File, going: Going = Going()): Int = input.changed(target, going) { document ->
        val count = document.numberOfPages
        document.pages.forEachIndexed { i, page ->
            going.at(0.9f * i / count)
            val box = page.cropBox
            page.ownResources()
            PDPageContentStream(document, page, PDPageContentStream.AppendMode.PREPEND, true, false).use { cs -> cs.saveGraphicsState(); cs.setNonStrokingColor(1f, 1f, 1f); cs.addRect(box.lowerLeftX, box.lowerLeftY, box.width, box.height); cs.fill(); cs.restoreGraphicsState() }
            PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { blendMode = BlendMode.DIFFERENCE; nonStrokingAlphaConstant = 1f })
                cs.setNonStrokingColor(1f, 1f, 1f); cs.addRect(box.lowerLeftX, box.lowerLeftY, box.width, box.height); cs.fill()
            }
        }
        count
    }

    // region About the file

    fun about(input: Input): Pair<About, List<Pair<String, String>>> = input.opened { document ->
        val info = document.documentInformation
        fun day(date: Calendar?) = date?.let { java.text.SimpleDateFormat("d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(it.time) }
        val sizes = document.pages.map { folix.edit.PageGeometry.of(it) }.groupingBy { "${Math.round(it.width * 25.4 / 72)} × ${Math.round(it.height * 25.4 / 72)} mm" }.eachCount()
        val fonts = document.pages.take(50).flatMap { page -> try { page.resources?.fontNames?.mapNotNull { page.resources.getFont(it)?.name?.substringAfter('+') }.orEmpty() } catch (e: Exception) { emptyList() } }.distinct()
        About(info.title.orEmpty(), info.author.orEmpty(), info.subject.orEmpty(), info.keywords.orEmpty()) to listOfNotNull(
            "Pages" to "${document.numberOfPages}", "Page size" to if (sizes.size == 1) sizes.keys.first() else sizes.maxBy { it.value }.key + ", and ${sizes.size - 1} more",
            "File size" to folix.ui.size(input.file.length()), "PDF version" to "${document.version}", "Password" to if (document.isEncrypted) "Yes" else "No",
            info.creator?.ifBlank { null }?.let { "Made in" to it }, info.producer?.ifBlank { null }?.let { "Written by" to it }, day(info.creationDate)?.let { "Made on" to it }, day(info.modificationDate)?.let { "Changed on" to it },
            if (fonts.isEmpty()) null else "Fonts" to fonts.take(12).joinToString(", ") + if (fonts.size > 12) " and ${fonts.size - 12} more" else "",
            document.documentCatalog.acroForm?.let { "Form" to "${it.fieldTree.count()} fields" }, "Digital signature" to if (document.signatureDictionaries.isEmpty()) "No" else "Yes"
        )
    }

    fun describe(input: Input, target: File, about: About, going: Going = Going()) = input.changed(target, going) { document ->
        document.documentInformation.apply {
            title = about.title.trim().ifEmpty { null }; author = about.author.trim().ifEmpty { null }; subject = about.subject.trim().ifEmpty { null }; keywords = about.keywords.trim().ifEmpty { null }
            modificationDate = Calendar.getInstance()
        }
        // The same is said a second time there, and some apps believe that one.
        document.documentCatalog.metadata = null
    }

    fun clean(input: Input, target: File, how: Cleaning, going: Going = Going()) = input.changed(target, going) { document ->
        if (how.about) { document.documentInformation = PDDocumentInformation(); document.documentCatalog.metadata = null }
        if (how.traces) {
            document.documentCatalog.cosObject.removeItem(COSName.getPDFName("PieceInfo"))
            document.document.objects.forEach { item -> val part = item.`object` as? COSDictionary ?: return@forEach; if (part.getNameAsString(COSName.TYPE) != "Metadata" && part !== document.documentCatalog.cosObject) part.removeItem(COSName.METADATA); part.removeItem(COSName.getPDFName("PieceInfo")); part.removeItem(COSName.getPDFName("LastModified")) }
            document.pages.forEach { page -> page.cosObject.removeItem(COSName.getPDFName("Thumb")); (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.dictionaries()?.forEach { note -> if (note.getNameAsString(COSName.SUBTYPE) != "Widget") listOf(COSName.T, COSName.M, COSName.getPDFName("CreationDate")).forEach(note::removeItem) } }
        }
        if (how.scripts) scripts(document)
        if (how.attachments) attachments(document)
    }

    // endregion
}
