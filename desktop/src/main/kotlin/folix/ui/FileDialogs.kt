package folix.ui

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** What Windows shows in the list under the file's name. */
class Filter(val title: String, val kinds: List<String>)

/** The windows for files that Windows itself uses, reached through COM. Java only knows their forerunners. */
internal object FileDialogs {
    private interface Ole : Library {
        fun CoInitializeEx(reserved: Pointer?, how: Int): Int
        fun CoCreateInstance(kind: Pointer, outer: Pointer?, context: Int, id: Pointer, result: PointerByReference): Int
        fun CoTaskMemFree(memory: Pointer)
    }
    private interface Shell : Library { fun SHCreateItemFromParsingName(path: WString, context: Pointer?, id: Pointer, result: PointerByReference): Int }

    private val ole by lazy { Native.load("ole32", Ole::class.java) }
    private val shell by lazy { Native.load("shell32", Shell::class.java) }

    /** They want a thread of their own, always the same one. */
    private val thread = Executors.newSingleThreadExecutor { run -> Thread(run, "files").apply { isDaemon = true } }.asCoroutineDispatcher()

    private fun id(text: String) = Memory(16).apply {
        val parts = text.split('-')
        setInt(0, parts[0].toLong(16).toInt()); setShort(4, parts[1].toInt(16).toShort()); setShort(6, parts[2].toInt(16).toShort())
        (parts[3] + parts[4]).chunked(2).forEachIndexed { i, byte -> setByte(8L + i, byte.toInt(16).toByte()) }
    }

    /** Something made by COM: its first word leads to the table of what it can do. */
    private class Thing(private val pointer: Pointer) {
        fun call(at: Int, vararg with: Any?): Int = Function.getFunction(pointer.getPointer(0).getPointer(at * Native.POINTER_SIZE.toLong()), Function.ALT_CONVENTION).invokeInt(arrayOf(pointer, *with))
        fun get(at: Int, vararg with: Any?): Thing = PointerByReference().let { result -> check(call(at, *with, result)); Thing(result.value) }
        fun <T> use(how: (Thing) -> T): T = try { how(this) } finally { call(RELEASE) }
        val self get() = pointer
    }

    private class Failed(val code: Int) : Exception("Windows said ${Integer.toHexString(code)}")
    private fun check(code: Int) { if (code < 0) throw Failed(code) }

    private fun path(item: Thing): File {
        val result = PointerByReference()
        check(item.call(ITEM_NAME, FILE_PATH, result))
        return try { File(result.value.getWideString(0)) } finally { ole.CoTaskMemFree(result.value) }
    }

    suspend fun open(owner: Pointer?, title: String, filters: List<Filter>, many: Boolean) = shown(owner, false, title, FORCE_FILES or MUST_EXIST or (if (many) SEVERAL else 0), filters) { dialog ->
        dialog.get(GET_RESULTS).use { all ->
            val count = IntByReference()
            check(all.call(COUNT, count))
            (0 until count.value).map { all.get(ITEM_AT, it).use(::path) }
        }
    }

    suspend fun save(owner: Pointer?, title: String, folder: File?, name: String, filter: Filter) = shown(owner, true, title, FORCE_FILES or ASK_REPLACE, listOf(filter), {
        if (filter.kinds.first() != "*") check(it.call(SET_EXTENSION, WString(filter.kinds.first())))
        check(it.call(SET_NAME, WString(name)))
        if (folder?.isDirectory == true) {
            val result = PointerByReference()
            if (shell.SHCreateItemFromParsingName(WString(folder.absolutePath), null, id("43826d1e-e718-42ee-bc55-a1e261c37bfe"), result) >= 0) Thing(result.value).use { item -> it.call(SET_FOLDER, item.self) }
        }
    }) { it.get(GET_RESULT).use(::path) }

    suspend fun folder(owner: Pointer?, title: String) = shown(owner, false, title, FORCE_FILES or FOLDERS or MUST_EXIST, emptyList()) { it.get(GET_RESULT).use(::path) }

    /** Null if nothing was chosen. */
    private suspend fun <T> shown(owner: Pointer?, save: Boolean, title: String, options: Int, filters: List<Filter>, before: (Thing) -> Unit = {}, result: (Thing) -> T): T? = withContext(thread) {
        ole.CoInitializeEx(null, 2 or 4)
        val made = PointerByReference()
        check(ole.CoCreateInstance(id(if (save) "c0b4e2f3-ba21-4773-8dba-335ec946eb8b" else "dc1c5a9c-e88a-4dde-a5a1-60f82a20aef7"), null, 1, id(if (save) "84bccd23-5fde-4cdb-aea4-af64b83d78ab" else "d57c7288-d4ad-4768-be02-9d969532d960"), made))
        Thing(made.value).use { dialog ->
            val now = IntByReference()
            check(dialog.call(GET_OPTIONS, now))
            check(dialog.call(SET_OPTIONS, now.value or options or KEEP_FOLDER))
            check(dialog.call(SET_TITLE, WString(title)))
            // Kept until the dialog is gone: Windows reads from it.
            val texts = filters.flatMap { listOf(it.title, it.kinds.joinToString(";") { kind -> "*.$kind" }) }.map { text -> Memory((text.length + 1) * 2L).apply { setWideString(0, text) } }
            if (texts.isNotEmpty()) {
                val table = Memory(texts.size * Native.POINTER_SIZE.toLong())
                texts.forEachIndexed { i, text -> table.setPointer(i * Native.POINTER_SIZE.toLong(), text) }
                check(dialog.call(SET_TYPES, filters.size, table))
            }
            before(dialog)
            when (val code = dialog.call(SHOW, owner)) { CANCELLED -> null; else -> { check(code); result(dialog) } }.also { texts.size }
        }
    }

    // The places in the tables, and the choices, as Windows' own headers have them.
    private const val RELEASE = 2
    private const val SHOW = 3
    private const val SET_TYPES = 4
    private const val SET_OPTIONS = 9
    private const val GET_OPTIONS = 10
    private const val SET_FOLDER = 12
    private const val SET_NAME = 15
    private const val SET_TITLE = 17
    private const val GET_RESULT = 20
    private const val SET_EXTENSION = 22
    private const val GET_RESULTS = 27
    private const val ITEM_NAME = 5
    private const val COUNT = 7
    private const val ITEM_AT = 8
    private const val FILE_PATH = 0x80058000.toInt()
    private const val CANCELLED = 0x800704C7.toInt()
    private const val ASK_REPLACE = 0x2
    private const val KEEP_FOLDER = 0x8
    private const val FOLDERS = 0x20
    private const val FORCE_FILES = 0x40
    private const val SEVERAL = 0x200
    private const val MUST_EXIST = 0x1800
}
