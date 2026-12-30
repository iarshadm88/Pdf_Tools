package folix

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import java.nio.file.Files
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

    /**
     * Gives [file] the name of [target], in the same folder. If only capitals change, both are the same file to Windows,
     * and moving one to the other does nothing: then it goes by way of a third name.
     */
    fun rename(file: File, target: File): Boolean {
        val from = file.toPath()
        val to = target.toPath()
        if (!file.name.equals(target.name, true)) return runCatching { Files.move(from, to) }.isSuccess
        val between = from.resolveSibling(".folix-${System.nanoTime()}.tmp")
        if (runCatching { Files.move(from, between) }.isFailure) return false
        if (runCatching { Files.move(between, to) }.isSuccess) return true
        runCatching { Files.move(between, from) }
        return false
    }

    private fun kernel(name: String, vararg arguments: Any?): Any? = Function.getFunction("kernel32", name, Function.ALT_CONVENTION).invoke(Pointer::class.java, arguments)

    /**
     * Writes or reads what Windows keeps beside a file, such as where it came from. Java's own files refuse such a name.
     * Returns what is there, or null.
     */
    fun beside(file: File, name: String, text: String? = null): String? {
        if (!isWindows) return null
        val handle = kernel("CreateFileW", WString("${file.absolutePath}:$name"), if (text == null) READ else WRITE, 1, null, if (text == null) OPEN_THERE else CREATE_NEW_OR_EMPTY, 0x80, null) as Pointer?
        if (handle == null || Pointer.nativeValue(handle) == -1L) return null
        try {
            val count = IntByReference()
            if (text != null) {
                val bytes = text.toByteArray()
                val memory = Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }
                Function.getFunction("kernel32", "WriteFile", Function.ALT_CONVENTION).invokeInt(arrayOf(handle, memory, bytes.size, count, null))
                return text.takeIf { count.value == bytes.size }
            }
            val memory = Memory(4096)
            Function.getFunction("kernel32", "ReadFile", Function.ALT_CONVENTION).invokeInt(arrayOf(handle, memory, 4096, count, null))
            return String(memory.getByteArray(0, count.value))
        } finally {
            Function.getFunction("kernel32", "CloseHandle", Function.ALT_CONVENTION).invokeInt(arrayOf(handle))
        }
    }

    private const val READ = 0x80000000.toInt()
    private const val WRITE = 0x40000000
    private const val CREATE_NEW_OR_EMPTY = 2
    private const val OPEN_THERE = 3

    fun <T> inTempFolder(name: String, use: (File) -> T): T {
        val folder = kotlin.io.path.createTempDirectory("folix-$name").toFile()
        return try { use(folder) } finally { folder.deleteRecursively() }
    }
}
