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

    /** Whether what is thrown away from this drive can be got back. Windows has a Recycle Bin on built-in drives only. */
    fun hasBin(file: File): Boolean {
        if (!isWindows) return true
        val root = file.absoluteFile.toPath().root?.toString() ?: return false
        if (root.startsWith("\\\\")) return false
        return runCatching { com.sun.jna.Function.getFunction("kernel32", "GetDriveTypeW", com.sun.jna.Function.ALT_CONVENTION).invokeInt(arrayOf(com.sun.jna.WString(root))) }.getOrDefault(0) == 3
    }

    fun <T> inTempFolder(name: String, use: (File) -> T): T {
        val folder = kotlin.io.path.createTempDirectory("folix-$name").toFile()
        return try { use(folder) } finally { folder.deleteRecursively() }
    }
}
