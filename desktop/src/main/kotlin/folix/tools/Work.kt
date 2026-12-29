package folix.tools

import folix.CannotSaveException
import folix.SafeSave
import folix.doc.Writer
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDResources
import java.io.File
import java.util.concurrent.CancellationException

/** How far a job is, and whether somebody has stopped it. */
class Going(private val from: Float = 0f, private val to: Float = 1f, private val alive: () -> Boolean = { true }, private val tell: (Float) -> Unit = {}) {
    /** Call often. Ends the job if it was stopped. */
    fun at(share: Float) {
        if (!alive()) throw CancellationException("Stopped")
        tell(from + (to - from) * share.coerceIn(0f, 1f))
    }

    fun part(first: Float, last: Float) = Going(from + (to - from) * first, from + (to - from) * last, alive, tell)
}

/** A file for a tool. [name] is what the person calls it: the file itself may be a copy with changes that are not saved yet. */
class Input(val file: File, val name: String = file.name, val password: String? = null) {
    val plainName: String get() = name.substringBeforeLast('.', name)

    fun <T> opened(use: (PDDocument) -> T): T = PDDocument.load(file, password.orEmpty(), MemoryUsageSetting.setupMixed(200_000_000)).use(use)

    /** Writes a changed copy to [target]. It is locked as this one is, with the same password. This one is only read. */
    fun <T> changed(target: File, going: Going = Going(), how: (PDDocument) -> T): T {
        var result: T? = null
        SafeSave.save(target, password) { temp ->
            opened { document ->
                allowed(document)
                result = how(document)
                going.at(0.95f)
                Writer.protect(document, password)
                document.save(temp)
            }
        }
        going.at(1f)
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    fun allowed(document: PDDocument) {
        if (!document.isEncrypted) return
        val rights = document.currentAccessPermission
        if (!rights.isOwnerPermission && !rights.canModify()) throw CannotSaveException("The owner of $name does not allow changes to it. If you may change it, unlock it first.")
    }
}

/** Pages often share their resources. Afterwards this one has its own, so that something new is not on all of them. */
internal fun PDPage.ownResources(): PDResources {
    val own = COSDictionary(resources?.cosObject ?: COSDictionary())
    for (kind in listOf(COSName.XOBJECT, COSName.EXT_G_STATE, COSName.FONT, COSName.PROPERTIES)) (own.getDictionaryObject(kind) as? COSDictionary)?.let { own.setItem(kind, COSDictionary(it)) }
    return PDResources(own).also { resources = it }
}

internal fun COSArray.dictionaries(): List<COSDictionary> = (0 until size()).mapNotNull { getObject(it) as? COSDictionary }

/** A name that Windows can write, without anything that has a meaning in a path. */
fun tidyName(text: String): String = text.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ').take(120)

/** [wanted], or the same with a number if that is taken. */
fun freeName(wanted: File): File {
    if (!wanted.exists()) return wanted
    return generateSequence(2) { it + 1 }.map { File(wanted.parentFile, "${wanted.nameWithoutExtension} ($it)" + if (wanted.extension.isEmpty()) "" else ".${wanted.extension}") }.first { !it.exists() }
}
