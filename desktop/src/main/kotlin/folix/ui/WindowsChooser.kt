package folix.ui

import androidx.compose.ui.awt.ComposeWindow
import com.sun.jna.Native
import com.sun.jna.Pointer
import folix.AppFiles
import folix.desk.Chooser
import folix.desk.Desk
import folix.tools.Images
import java.awt.FileDialog
import java.io.File
import javax.swing.JFileChooser

/** The windows that every Windows app uses for files. */
class WindowsChooser(private val window: ComposeWindow, private val desk: Desk) : Chooser {
    private val owner: Pointer? get() = runCatching { Native.getComponentPointer(window) }.getOrNull()

    /** If Windows' own window does not come, Java's does. */
    private suspend fun <T> first(own: suspend () -> T?, other: suspend () -> T?): T? {
        if (AppFiles.isWindows) try { return own() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { /* The older one is better than none. */ }
        return other()
    }

    override suspend fun open(title: String, kinds: List<String>, many: Boolean): List<File>? = first({ FileDialogs.open(owner, title, filters(kinds), many) }) {
        val dialog = FileDialog(window, title, FileDialog.LOAD)
        dialog.isMultipleMode = many
        dialog.file = kinds.joinToString(";") { "*.$it" }
        dialog.isVisible = true
        dialog.files.toList().ifEmpty { null }
    }

    override suspend fun save(title: String, folder: File?, name: String): File? = first({ FileDialogs.save(owner, title, folder, name, Filter("PDF", listOf("pdf"))) }) {
        val dialog = FileDialog(window, title, FileDialog.SAVE)
        if (folder?.isDirectory == true) dialog.directory = folder.path
        dialog.file = name
        dialog.isVisible = true
        dialog.directory?.let { place -> dialog.file?.let { File(place, it) } }
    }?.let { chosen ->
        if (chosen.extension.equals("pdf", true)) return chosen
        // Windows has asked about the name that was typed, but not about this one.
        val full = File(chosen.parentFile, chosen.name + ".pdf")
        if (full.exists() && desk.choose("Replace ${full.name}?", "There is already a file of that name in ${full.parentFile.name}.", "Replace", "Cancel")?.first != 0) null else full
    }

    override suspend fun saveAny(title: String, folder: File?, name: String): File? {
        val kind = name.substringAfterLast('.', "").lowercase().ifEmpty { "*" }
        return first({ FileDialogs.save(owner, title, folder, name, Filter(if (kind == "txt") "Text" else if (kind == "*") "All files" else kind.uppercase(), listOf(kind))) }) {
            val dialog = FileDialog(window, title, FileDialog.SAVE)
            if (folder?.isDirectory == true) dialog.directory = folder.path
            dialog.file = name
            dialog.isVisible = true
            dialog.directory?.let { place -> dialog.file?.let { File(place, it) } }
        }
    }

    override suspend fun folder(title: String): File? = first({ FileDialogs.folder(owner, title) }) {
        val dialog = JFileChooser(System.getProperty("user.home")).apply { dialogTitle = title; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
        if (dialog.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) dialog.selectedFile else null
    }

    companion object {
        private val GROUPS = listOf("PDF" to listOf("pdf"), "Pictures" to Images.KINDS, "Word" to listOf("docx"), "Web pages" to listOf("html", "htm"), "Fonts" to listOf("ttf"))

        /** Everything at first, and then each kind on its own. */
        fun filters(kinds: List<String>): List<Filter> {
            val groups = GROUPS.mapNotNull { (title, group) -> group.filter { it in kinds }.takeIf { it.isNotEmpty() }?.let { Filter(title, it) } }
            return if (groups.size < 2) groups else listOf(Filter("Everything Folix can use", kinds)) + groups
        }
    }
}
