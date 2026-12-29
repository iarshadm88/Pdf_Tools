package folix.ui

import androidx.compose.ui.awt.ComposeWindow
import folix.desk.Chooser
import folix.desk.Desk
import java.awt.FileDialog
import java.io.File
import javax.swing.JFileChooser

/** The windows that every Windows app uses for files. */
class WindowsChooser(private val window: ComposeWindow, private val desk: Desk) : Chooser {
    override suspend fun open(title: String, kinds: List<String>, many: Boolean): List<File>? {
        val dialog = FileDialog(window, title, FileDialog.LOAD)
        dialog.isMultipleMode = many
        dialog.file = kinds.joinToString(";") { "*.$it" }
        dialog.isVisible = true
        return dialog.files.toList().ifEmpty { null }
    }

    override suspend fun save(title: String, folder: File?, name: String): File? {
        val dialog = FileDialog(window, title, FileDialog.SAVE)
        if (folder?.isDirectory == true) dialog.directory = folder.path
        dialog.file = name
        dialog.isVisible = true
        val chosen = File(dialog.directory ?: return null, dialog.file ?: return null)
        if (chosen.extension.equals("pdf", true)) return chosen
        // Windows has asked about the name that was typed, but not about this one.
        val full = File(chosen.parentFile, chosen.name + ".pdf")
        if (full.exists() && desk.choose("Replace ${full.name}?", "There is already a file of that name in ${full.parentFile.name}.", "Replace", "Cancel")?.first != 0) return null
        return full
    }

    override suspend fun folder(title: String): File? {
        val dialog = JFileChooser(System.getProperty("user.home")).apply { dialogTitle = title; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
        return if (dialog.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) dialog.selectedFile else null
    }
}
