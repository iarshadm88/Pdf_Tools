package folix

import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** The file could not be written where it should go. What was there is as it was. */
class CannotSaveException(message: String, cause: Exception? = null) : IOException(message, cause)

/** Writes beside the target, checks the result, and only then takes its place. */
object SafeSave {
    /**
     * @param password that the new file opens with, if any
     * @param before runs when the new file is good and is about to take its place, to let go of the old one
     */
    fun save(target: File, password: String? = null, before: () -> Unit = {}, write: (File) -> Unit) {
        val folder = target.absoluteFile.parentFile
        val temp = try { File.createTempFile(".folix-", ".tmp", folder) } catch (e: IOException) {
            throw CannotSaveException("Windows does not let Folix write in the folder ${folder.name}. Save a copy somewhere else.", e)
        }
        try {
            write(temp)
            if (Pdfium.pageCount(temp, password) < 1) throw IOException("The new file has no pages")
            if (target.exists() && !target.canWrite()) throw CannotSaveException("${target.name} may only be read. Save a copy under another name.")
            before()
            try {
                try {
                    Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (e: AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
                }
            } catch (e: FileSystemException) {
                val why = if (e is AccessDeniedException || "used by another" in e.message.orEmpty()) "is open in another app" else "cannot be replaced"
                throw CannotSaveException("${target.name} $why. Nothing in it has changed. Close it there, or save a copy.", e)
            }
        } finally {
            temp.delete()
        }
    }
}
