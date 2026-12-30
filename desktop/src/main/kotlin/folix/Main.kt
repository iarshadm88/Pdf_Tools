package folix

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import folix.desk.Desk
import folix.desk.Speaker
import folix.desk.Store
import folix.ui.App
import folix.ui.Chrome
import folix.ui.WindowsChooser
import folix.ui.keys
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    readerOn()
    fun after(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    after("--self-test")?.let { folder ->
        exitProcess(if (SelfTest(File(folder), after("--pages")?.toInt() ?: 1200, after("--picture-kb")?.toInt() ?: 1200).run()) 0 else 1)
    }
    val tour = after("--tour")?.let(::File)
    val files = if (tour != null) emptyList() else args.filter { !it.startsWith("--") }.map { File(it).absolutePath }
    val store = if (tour != null) Store(File(tour, "data").apply { deleteRecursively() }) else Store.standard()
    val one = OneFolix(store.folder)
    if (!one.isFirst(files)) return
    window(store, one, files.map(::File), tour)
    exitProcess(0)
}

/** Screen readers for Windows, such as NVDA and JAWS, reach Java apps over a bridge. It is only laid when one is running. Before the first window. */
private fun readerOn() {
    if (!AppFiles.isWindows) return
    runCatching {
        val on = com.sun.jna.ptr.IntByReference()
        com.sun.jna.Function.getFunction("user32", "SystemParametersInfoW", com.sun.jna.Function.ALT_CONVENTION).invokeInt(arrayOf(0x46, 0, on, 0))
        if (on.value != 0) System.setProperty("javax.accessibility.assistive_technologies", "com.sun.java.accessibility.AccessBridge")
    }
}

/** With [tour], the window goes through everything by itself, with made-up files, and writes down how it went. */
private fun window(store: Store, one: OneFolix, files: List<File>, tour: File?) = application {
    val desk = remember { Desk(store) }
    val speaker = remember { Speaker() }
    val scope = rememberCoroutineScope()
    val state = remember { place(store) }.let { (at, isMax) ->
        rememberWindowState(if (isMax) WindowPlacement.Maximized else WindowPlacement.Floating, position = WindowPosition(at.x.dp, at.y.dp), size = DpSize(at.width.dp, at.height.dp))
    }
    var before by remember { mutableStateOf(state.placement) }
    fun close() {
        if (desk.ask != null) return
        scope.launch {
            speaker.stop()
            if (desk.closeAll()) {
                store.change { it.copy(maximised = (if (desk.full) before else state.placement) == WindowPlacement.Maximized) }
                exitApplication()
            }
        }
    }
    Window(
        ::close, state, title = (desk.toolTab?.title ?: desk.tab?.name)?.let { "$it - Folix" } ?: "Folix",
        onPreviewKeyEvent = { event -> keys(desk, speaker, desk.window!!, event) { isTyping(desk) } }
    ) {
        desk.window = window
        // One for each size that Windows asks for. It would shrink a large one badly.
        LaunchedEffect(Unit) { window.iconImages = listOf(16, 20, 24, 30, 32, 36, 40, 48, 60, 64, 72, 96, 128, 256).map(folix.ui.Logo::picture) }
        val chrome = remember { Chrome(window).also { desk.tabsInTitle = it.isOurs } }
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(760, 420)
            desk.chooser = WindowsChooser(window, desk)
            one.listen { more -> scope.launch { desk.open(more); window.isMinimized = false; window.toFront(); window.requestFocus() } }
            if (tour != null) { Tour(desk, window, tour).run(); exitProcess(0) }
            desk.recover().join()
            if (store.settings.sessionReturns) desk.openLastSession().join()
            desk.open(files)
            // From here on, what is open is what comes back next time.
            snapshotFlow { desk.row.filterIsInstance<folix.desk.Tab>().map { it.file } to desk.tab }.collectLatest { delay(300); desk.rememberSession() }
        }
        LaunchedEffect(state) {
            snapshotFlow { state.position to state.size }.collectLatest { (at, size) ->
                delay(800)
                if (!desk.full && state.placement == WindowPlacement.Floating && at.isSpecified) store.change { it.copy(window = listOf(at.x.value, at.y.value, size.width.value, size.height.value).map(Float::toInt)) }
            }
        }
        val full = remember { lazy { FullWindow(com.sun.jna.Native.getWindowPointer(window)) } }
        LaunchedEffect(desk.full) {
            if (desk.full) before = state.placement
            if (AppFiles.isWindows) { if (desk.full) full.value.enter() else full.value.leave() }
            else if (desk.full) { state.placement = WindowPlacement.Fullscreen }
            else if (state.placement == WindowPlacement.Fullscreen) state.placement = before
        }
        App(desk, speaker, chrome)
    }
}

/** Whether the keyboard writes in a field now. Then letters and arrows are its own. */
private fun isTyping(desk: Desk) = desk.tab?.typing != null || desk.fieldFocused

/** Where the window was, if that is still on a screen, or a good place on this one. Never larger than the screen. */
private fun place(store: Store): Pair<Rectangle, Boolean> {
    val screens = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val room = screens.maximumWindowBounds
    val old = store.settings.window.takeIf { it.size == 4 }?.let { (x, y, w, h) -> Rectangle(x, y, w, h) }
    val seen = old != null && screens.screenDevices.any { it.defaultConfiguration.bounds.intersection(old).let { part -> part.width > 200 && part.height > 100 } }
    if (old != null && seen) return Rectangle(old.x, maxOf(old.y, room.y - 8), old.width.coerceIn(760, maxOf(760, screens.screenDevices.maxOf { it.defaultConfiguration.bounds.width })), old.height.coerceIn(520, maxOf(520, screens.screenDevices.maxOf { it.defaultConfiguration.bounds.height }))) to store.settings.maximised
    val width = minOf(1280, room.width - 40)
    val height = minOf(860, room.height - 40)
    // Small screens are for one window.
    return Rectangle(room.x + (room.width - width) / 2, room.y + (room.height - height) / 2, width, height) to (store.settings.maximised || room.width < 1300)
}
