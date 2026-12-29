package folix.tools

import folix.AppFiles
import folix.SafeSave
import folix.doc.Writer
import folix.edit.*
import org.apache.fontbox.ttf.TTFParser
import org.apache.pdfbox.pdmodel.PDDocument
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Font files for PDFs that only name their font: those the person added, and those that Windows has. Both stay on
 * this computer; only what is typed goes into the PDF.
 */
internal class Fonts(private val folder: File) {
    private fun key(wanted: String) = FontNames.plain(wanted).filter { it.isLetterOrDigit() }
    private fun kept(wanted: String) = File(folder, key(wanted) + ".ttf")

    fun find(wanted: String): OwnFace? {
        if (key(wanted).isEmpty()) return null
        kept(wanted).takeIf { it.isFile }?.let { file -> return OwnFace(FontNames.shown(wanted), false) { file.inputStream() } }
        val file = installed[FontNames.plain(wanted)] ?: return null
        return try { FontFile.read(file).let { OwnFace(it.name, false) { file.inputStream() } } } catch (e: FontFile.CannotUse) { null }
    }

    fun fileOf(wanted: String): File? = if (key(wanted).isEmpty()) null else kept(wanted).takeIf { it.isFile } ?: installed[FontNames.plain(wanted)]?.takeIf { find(wanted) != null }

    /** Uses [file] from now on for what PDFs call [wanted]. */
    fun keep(wanted: String, file: File) {
        val font = try { FontFile.read(file) } catch (e: FontFile.CannotUse) {
            throw IOException(when (e.problem) {
                FontFile.Problem.UNREADABLE -> "${file.name} is not a font file"
                FontFile.Problem.COLLECTION -> "${file.name} holds several fonts. Choose a file with one."
                FontFile.Problem.OUTLINES -> "${file.name} is a kind of font that cannot be put into a PDF here. A .ttf file works."
                FontFile.Problem.FORBIDDEN -> "The maker of ${file.name} does not allow it to be put into PDFs"
            })
        }
        folder.mkdirs()
        font.file.copyTo(kept(wanted), overwrite = true)
    }

    companion object {
        /** What Windows has, by the names PDFs use. Read once, when it is first needed. */
        private val installed: Map<String, File> by lazy {
            val places = if (AppFiles.isWindows) listOfNotNull(System.getenv("SystemRoot")?.let { "$it\\Fonts" }, System.getenv("LOCALAPPDATA")?.let { "$it\\Microsoft\\Windows\\Fonts" }) else listOf("/usr/share/fonts")
            val found = HashMap<String, File>()
            places.flatMap { File(it).walkTopDown().maxDepth(4).filter { file -> file.extension.equals("ttf", true) }.toList() }.forEach { file ->
                try {
                    TTFParser(false, true).parse(file).use { font ->
                        val names = font.naming
                        listOfNotNull(names?.postScriptName, listOfNotNull(names?.fontFamily, names?.fontSubFamily).joinToString(" ")).filter { it.isNotBlank() }.forEach { found.putIfAbsent(FontNames.plain(it), file) }
                    }
                } catch (e: Exception) { /* Not one we can use. */ }
            }
            found
        }
    }
}

/**
 * A PDF whose own words are being changed. Nothing is written until it is saved. Undoing starts again from the file and
 * does everything but the last step. Not for two threads at once: every call holds the lock.
 */
internal class EditSession(private val input: Input, private val fonts: Fonts) : Closeable {
    class Step(val page: Int, val changes: List<LineChange>, val more: List<String>, val hold: Hold?)

    private var document: PDDocument = load()
    private val steps = mutableListOf<Step>()
    private val undone = mutableListOf<Step>()
    val canUndo get() = steps.isNotEmpty()
    val canRedo get() = undone.isNotEmpty()

    private fun load() = PDDocument.load(input.file, input.password.orEmpty(), org.apache.pdfbox.io.MemoryUsageSetting.setupMixed(200_000_000))

    init { try { input.allowed(document) } catch (e: Throwable) { document.close(); throw e } }

    private fun editor() = LineEditor(document, AppFiles::face, fonts::find)

    @Synchronized fun lines(page: Int): List<LineOnPage> {
        val geometry = PageGeometry.of(document.getPage(page))
        return LineReader.read(document, page).lines.mapIndexed { i, line -> LineOnPage.of(page, i, line, geometry) }
    }

    @Synchronized fun look(page: Int, line: Int, from: Int, to: Int): TypingLook? = editor().look(page, line, from, to)

    @Synchronized fun change(step: Step) {
        run(step)
        steps += step
        undone.clear()
    }

    private fun run(step: Step) = try { editor().replace(step.page, step.changes, step.more, step.hold) } catch (e: CannotEditException) {
        throw IOException(when (e.reason) {
            CannotEditException.Reason.SCRIPT -> "Letters of this script join up, and that cannot be changed here yet"
            CannotEditException.Reason.LETTER -> "There is no font here with the letter “${e.letter}”"
            CannotEditException.Reason.CHANGED -> "This line is not there any more"
            CannotEditException.Reason.NO_ROOM -> "There is no room for so many letters. Use fewer, or change several lines at once."
        })
    }

    /** Returns the page that changes. */
    @Synchronized fun undo(): Int? = steps.removeLastOrNull()?.let { undone += it; again(); it.page }
    @Synchronized fun redo(): Int? = undone.removeLastOrNull()?.let { run(it); steps += it; it.page }

    private fun again() { document.close(); document = load(); steps.forEach(::run) }

    /** The page as it is now, as a PDF of its own. */
    @Synchronized fun page(index: Int, target: File) = SafeSave.save(target, input.password) { temp ->
        PDDocument().use { one ->
            Writer.foreign(one, document.getPage(index).also(Writer::settle), burn = false)
            Writer.lock(one, input.password, document.currentAccessPermission)
            one.save(temp)
        }
    }

    @Synchronized fun save(target: File, going: Going = Going()) {
        SafeSave.save(target, input.password) { temp ->
            going.at(0.2f)
            Writer.protect(document, input.password)
            document.save(temp)
        }
        // Locking changes the document in memory as well.
        if (document.isEncrypted) again()
        going.at(1f)
    }

    @Synchronized override fun close() = document.close()
}
