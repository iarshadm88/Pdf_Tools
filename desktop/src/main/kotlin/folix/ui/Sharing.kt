package folix.ui

import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import folix.AppFiles
import folix.desk.Desk
import folix.desk.Tab
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File

/** Lets files be pulled out of the window: into a folder, a mail or another app. They are copied. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.pulledOut(vararg files: File?): Modifier {
    val all = files.filterNotNull()
    if (all.isEmpty()) return this
    return dragAndDropSource({ drawRect(androidx.compose.ui.graphics.Color(0x331B3FE0)) }) {
        if (all.any { !it.exists() }) null else DragAndDropTransferData(DragAndDropTransferable(Sharing.Files(all)), listOf(DragAndDropTransferAction.Copy))
    }
}

object Sharing {
    class Files(private val files: List<File>) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
        override fun getTransferData(flavor: DataFlavor): Any = if (isDataFlavorSupported(flavor)) files else throw UnsupportedFlavorException(flavor)
    }

    private fun put(what: Transferable) = Toolkit.getDefaultToolkit().systemClipboard.setContents(what, null)

    fun copyText(desk: Desk, text: String) { runCatching { put(StringSelection(text)) }.onSuccess { desk.message = "Copied" }.onFailure { desk.message = "Another app is using the clipboard. Try again." } }

    fun copyText(desk: Desk, tab: Tab, chosen: folix.desk.Chosen) = desk.scope.launch { copyText(desk, kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { tab.text(chosen) }) }

    fun copy(desk: Desk, tab: Tab) {
        val file = tab.file ?: return
        runCatching { put(Files(listOf(file))) }.onSuccess { desk.message = if (tab.isChanged) "Copied as it was last saved. Your new changes are not in it." else "Copied. Paste it where you want it." }.onFailure { desk.message = "Another app is using the clipboard. Try again." }
    }

    fun copy(desk: Desk, files: List<File>) { runCatching { put(Files(files)) }.onSuccess { desk.message = "Copied. Paste ${if (files.size == 1) "it" else "them"} where you want." }.onFailure { desk.message = "Another app is using the clipboard. Try again." } }

    fun show(desk: Desk, tab: Tab) = tab.file?.let { show(desk, it) }

    fun show(desk: Desk, file: File) {
        desk.scope.launch {
            // One text for all of it: Explorer reads its own command line in its own way.
            runCatching { if (AppFiles.isWindows) Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", file.path)) else java.awt.Desktop.getDesktop().open(file.parentFile) }.onFailure { desk.message = "The folder could not be opened" }
        }
    }
}
