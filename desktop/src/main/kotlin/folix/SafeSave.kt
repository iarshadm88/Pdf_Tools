package folix

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Writes beside the target, checks the result, and only then takes its place. */
object SafeSave {
    fun save(target: File, write: (File) -> Unit) {
        val folder = target.absoluteFile.parentFile
        val temp = File.createTempFile(".folix-", ".tmp", folder)
        try {
            write(temp)
            if (Pdfium.pageCount(temp) < 1) throw IOException("The new file has no pages")
            try {
                Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
    }
}
