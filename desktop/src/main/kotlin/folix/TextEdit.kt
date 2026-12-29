package folix

import folix.edit.EditableLine
import folix.edit.LineChange
import folix.edit.LineEditor
import folix.edit.LineReader
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import java.io.File

/** Changes a line of a PDF, with the same code as on Android. */
internal object TextEdit {
    private fun load(file: File) = PDDocument.load(file, MemoryUsageSetting.setupMixed(200_000_000))

    fun lines(file: File, page: Int): List<EditableLine> = load(file).use { LineReader.read(it, page).lines }

    /** [number] counts the lines of [lines]. */
    fun replace(source: File, target: File, page: Int, number: Int, expected: String, typed: String) = load(source).use { document ->
        LineEditor(document, AppFiles::face).replace(page, listOf(LineChange(number, expected, typed)))
        SafeSave.save(target) { document.save(it) }
    }
}
