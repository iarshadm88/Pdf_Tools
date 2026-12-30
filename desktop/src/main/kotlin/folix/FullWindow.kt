package folix

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer

/**
 * Full screen as browsers do it: an ordinary window without a border, over the whole screen. Java's own way takes the
 * screen for itself, which can leave it black. Only on Windows. [handle] is the window.
 */
class FullWindow(private val handle: Pointer) {
    private var style = 0L
    private var place: Memory? = null
    private var edges = IntArray(4)
    val isOn get() = place != null

    private fun call(name: String, vararg arguments: Any?) = Function.getFunction("user32", name, Function.ALT_CONVENTION).invokeInt(arguments)
    private fun long(name: String, vararg arguments: Any?) = Function.getFunction("user32", name, Function.ALT_CONVENTION).invokeLong(arguments)

    fun enter(): Boolean {
        if (isOn) return true
        val screen = Function.getFunction("user32", "MonitorFromWindow", Function.ALT_CONVENTION).invoke(Pointer::class.java, arrayOf(handle, NEAREST)) as Pointer? ?: return false
        val about = Memory(40).apply { clear(); setInt(0, 40) }
        val before = Memory(44).apply { clear(); setInt(0, 44) }
        if (call("GetMonitorInfoW", screen, about) == 0 || call("GetWindowPlacement", handle, before) == 0) return false
        // As large as it gets is a state of its own, which Windows only gives back whole to a window that is not in it.
        if (before.getInt(8) == LARGEST) call("ShowWindow", handle, RESTORE)
        val outside = Memory(16).apply { clear() }
        call("GetWindowRect", handle, outside)
        edges = IntArray(4) { outside.getInt(it * 4L) }
        val whole = IntArray(4) { about.getInt(4L + it * 4) }
        style = long("GetWindowLongPtrW", handle, STYLE)
        place = before
        long("SetWindowLongPtrW", handle, STYLE, style and FRAME.inv())
        val at = whole.copyOf()
        // What is inside the window has to fill the screen. A frame that is still there goes past its edges.
        for (go in 0..1) {
            call("SetWindowPos", handle, null, at[0], at[1], at[2] - at[0], at[3] - at[1], NO_OWNER or FRAME_CHANGED)
            val inside = inside()
            for (i in 0..3) at[i] += whole[i] - inside[i]
            if (inside.contentEquals(whole)) break
        }
        return true
    }

    fun leave() {
        val before = place ?: return
        place = null
        long("SetWindowLongPtrW", handle, STYLE, style)
        call("SetWindowPlacement", handle, before)
        if (before.getInt(8) == LARGEST) call("SetWindowPos", handle, null, 0, 0, 0, 0, NO_MOVE or NO_SIZE or NO_ORDER or NO_OWNER or FRAME_CHANGED)
        else call("SetWindowPos", handle, null, edges[0], edges[1], edges[2] - edges[0], edges[3] - edges[1], NO_ORDER or NO_OWNER or FRAME_CHANGED)
    }

    /** Left, top, right and bottom of the inside of the window, on the screen. */
    fun inside(): IntArray {
        val size = Memory(16).apply { clear() }
        val corner = Memory(8).apply { clear() }
        call("GetClientRect", handle, size)
        call("ClientToScreen", handle, corner)
        val (x, y) = corner.getInt(0) to corner.getInt(4)
        return intArrayOf(x, y, x + size.getInt(8), y + size.getInt(12))
    }

    companion object {
        private const val STYLE = -16
        private const val FRAME = 0x00C00000L or 0x00040000L
        private const val NEAREST = 2
        private const val NO_SIZE = 1
        private const val NO_MOVE = 2
        private const val NO_ORDER = 4
        private const val LARGEST = 3
        private const val RESTORE = 9
        private const val FRAME_CHANGED = 0x20
        private const val NO_OWNER = 0x200

        /** The title and the kind of the window that is in front, for the tour. */
        fun inFront(): String = runCatching {
            val front = Function.getFunction("user32", "GetForegroundWindow", Function.ALT_CONVENTION).invoke(Pointer::class.java, arrayOf()) as Pointer? ?: return "nothing"
            fun ask(name: String) = Memory(512).apply { clear() }.also { Function.getFunction("user32", name, Function.ALT_CONVENTION).invokeInt(arrayOf(front, it, 255)) }.getWideString(0)
            "“${ask("GetWindowTextW")}” of the kind ${ask("GetClassNameW")}"
        }.getOrElse { "$it" }
    }
}
