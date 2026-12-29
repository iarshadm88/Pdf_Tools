package folix

import java.io.File
import java.io.InputStream

/** Files that are installed next to the app, and where it may put its own. */
object AppFiles {
    val installed: File = File(System.getProperty("compose.application.resources.dir") ?: System.getProperty("folix.files") ?: "build/app-files/common").absoluteFile

    fun native(vararg names: String): String =
        names.map { File(installed, "native/$it") }.firstOrNull { it.exists() }?.path ?: error("Missing: ${names.toList()} in $installed")

    fun face(name: String): InputStream = File(installed, "text_faces/$name").inputStream()

    val isWindows = System.getProperty("os.name").startsWith("Windows")

    fun <T> inTempFolder(name: String, use: (File) -> T): T {
        val folder = kotlin.io.path.createTempDirectory("folix-$name").toFile()
        return try { use(folder) } finally { folder.deleteRecursively() }
    }
}
