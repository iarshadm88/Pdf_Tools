package folix.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import folix.desk.*
import folix.doc.Mark
import folix.doc.MarkKind
import folix.doc.PageTint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.awt.datatransfer.DataFlavor
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalComposeUiApi::class)
internal val DragAndDropEvent.isFiles get() = awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)

/** The files that were dropped, if they are files. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun DragAndDropEvent.files(): List<File>? = runCatching { (awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>() }.getOrNull()

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun App(desk: Desk, speaker: Speaker, chrome: Chrome) {
    val system = isSystemInDarkTheme()
    val contrast = rememberContrast()
    val colours = contrast ?: when (desk.store.settings.theme) { Theme.LIGHT -> Light; Theme.DARK -> Dark; Theme.BLACK -> Black; Theme.SYSTEM -> if (system) Dark else Light }
    var menu by remember { mutableStateOf<PageMenu?>(null) }
    var dropping by remember { mutableStateOf(false) }
    val drop = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dropping = true }
            override fun onExited(event: DragAndDropEvent) { dropping = false }
            override fun onEnded(event: DragAndDropEvent) { dropping = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropping = false
                val files = event.files() ?: return false
                desk.toolTab?.takeIf { it.tool != Tool.WEB }?.let { desk.tools.add(it, files) } ?: desk.open(files)
                return true
            }
        }
    }
    // A message goes away by itself.
    LaunchedEffect(desk.message) { if (desk.message != null) { delay(7000); desk.message = null } }
    // Unsaved work is kept on the disk shortly after each change.
    desk.tabs.forEach { tab -> key(tab) { LaunchedEffect(tab) { snapshotFlow { tab.content }.collectLatest { delay(1500); desk.rescue(tab) } } } }
    desk.tools.open.forEach { tool -> key(tool) { LaunchedEffect(tool) { snapshotFlow { listOf(tool.edits, tool.boxes, tool.values.toMap(), tool.about, tool.outcome) }.collectLatest { delay(1200); desk.tools.rescue(tool) } } } }
    val keyboard = remember { FocusRequester() }
    val tab = desk.tab
    LaunchedEffect(tab, desk.toolTab, tab?.mode, tab?.typing, desk.ask, desk.store.settings.layout, desk.refocus) { if (tab?.typing == null && desk.ask == null) runCatching { keyboard.requestFocus() } }
    val screen = androidx.compose.ui.platform.LocalDensity.current
    CompositionLocalProvider(LocalColours provides colours, LocalDesk provides desk, androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(screen.density, screen.fontScale * desk.store.settings.letters)) {
        Column(Modifier.fillMaxSize().background(colours.ground).dragAndDropTarget({ it.isFiles }, drop)) {
            // In full screen there is only the page.
            LaunchedEffect(desk.full, desk.tab) { if (desk.full && desk.tab == null) desk.full = false; chrome.full(desk.full) }
            if (!desk.full) TabStrip(desk, chrome)
            Box(Modifier.weight(1f).fillMaxWidth().focusRequester(keyboard).semantics { contentDescription = desk.toolTab?.title ?: tab?.name ?: "Home" }.focusable()) {
                val tool = desk.toolTab
                when {
                    tool != null -> {
                        key(tool) { ToolView(desk, tool) }
                        (desk.busy?.let { "$it…" } ?: desk.message)?.let { text -> Card(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp), 0.dp) { Words(text, Modifier.padding(horizontal = 18.dp, vertical = 11.dp), lines = 3) } }
                    }
                    tab == null -> {
                        (if (desk.onNewTab) desk.newTabLook else desk.homeLook).let { look -> key(look) { Home(desk, look) } }
                        (desk.busy?.let { "$it…" } ?: desk.message)?.let { text -> Card(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp), 0.dp) { Words(text, Modifier.padding(horizontal = 18.dp, vertical = 11.dp), lines = 3) } }
                    }
                    tab.mode == Mode.PAGES -> key(tab) { Organiser(desk, tab) }
                    else -> key(tab) { Reader(desk, tab, speaker) { menu = it } }
                }
                menu?.let { now -> Popover({ menu = null }, IntOffset(now.at.x.roundToInt(), now.at.y.roundToInt())) { RightMenu(desk, speaker, now) { menu = null } } }
                Questions(desk)
                if (dropping) Box(Modifier.fillMaxSize().padding(10.dp).border(3.dp, colours.accentLine, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)))
            }
        }
    }
}

/** Follows Windows when a contrast theme is turned on or off. */
@Composable
private fun rememberContrast(): Colours? {
    var now by remember { mutableStateOf(contrastColours()) }
    DisposableEffect(Unit) {
        val kit = java.awt.Toolkit.getDefaultToolkit()
        val listener = java.beans.PropertyChangeListener { now = contrastColours() }
        kit.addPropertyChangeListener("win.highContrast.on", listener)
        onDispose { kit.removePropertyChangeListener("win.highContrast.on", listener) }
    }
    return now
}

@Composable
private fun RightMenu(desk: Desk, speaker: Speaker, menu: PageMenu, onClose: () -> Unit) = Card(Modifier.width(256.dp)) {
    val tab = menu.tab
    val page = menu.page
    val picked = tab.pickedMark()?.takeIf { it.first.id == page.id }?.second
    val chosen = tab.chosen?.takeIf { tab.chosenOn(page) != null }
    @Composable fun item(text: String, keys: String = "", enabled: Boolean = true, danger: Boolean = false, run: () -> Unit) = MenuItem(text, keys, enabled = enabled, danger = danger) { onClose(); run() }
    fun mark(kind: MarkKind) {
        tab.markChosen(kind, desk.pens.value[kind]?.color ?: Desk.RED)
    }
    if (picked != null) {
        if (picked.kind == MarkKind.TEXT || picked.kind == MarkKind.NOTE) item("Change the words") { if (picked.kind == MarkKind.TEXT) tab.change(tab.content.with(page, tab.marks(page))); tab.typing = page.id to picked.id }
        if (picked.kind.isItem && picked.turn != 0f) item("Stand it straight") { tab.replace(page, picked.copy(turn = 0f)) }
        item("Bring to the front") { tab.change(tab.content.with(page, tab.marks(page) - picked + picked)) }
        item("Delete", "Del", danger = true) { tab.remove(page, picked.id); tab.picked = null }
        MenuLine()
    } else if (chosen != null) {
        val words = remember(chosen) { if (chosen.page == chosen.end) tab.text(chosen) else "" }
        item("Copy", "Ctrl C") { Sharing.copyText(desk, tab, chosen) }
        if (words.isNotBlank()) item("Search for this") { desk.search(tab, words.replace('\n', ' ').take(80)) }
        MenuLine()
        item("Highlight", "Ctrl H") { mark(MarkKind.HIGHLIGHT) }
        item("Underline") { mark(MarkKind.UNDERLINE) }
        item("Strike through") { mark(MarkKind.STRIKE) }
        MenuLine()
    }
    item("Add a note here") {
        val s = menu.spot
        val note = Mark(MarkKind.NOTE, Desk.YELLOW, box = folix.doc.Box(s.x, s.y, s.x + Mark.NOTE, s.y + Mark.NOTE))
        tab.add(page, note)
        tab.typing = page.id to note.id
    }
    if (page.source?.let { runCatching { folix.tools.Reading.isScan(it.document, page.index) }.getOrDefault(false) } == true) item("Read the words on this page") { desk.readPage(tab) }
    item("Read aloud from here") { speaker.start(desk, tab, tab.chosenOn(page)?.first ?: 0) }
    MenuLine()
    val marked = tab.page in desk.bookmarks(tab)
    item(if (marked) "Take the bookmark off" else "Bookmark this page", "Ctrl B") { desk.bookmark(tab, tab.page) }
    item("Turn this page right") { desk.turn(tab, setOf(page.id), 1) }
    item("Print", "Ctrl P") { desk.ask = Ask.Print(tab) }
}

private val PLACES = listOf(
    Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight,
    Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8
)

/** The keyboard, wherever it is in the window. True if the key was used. */
fun keys(desk: Desk, speaker: Speaker, window: ComposeWindow, event: KeyEvent, typing: () -> Boolean): Boolean {
    if (event.type != KeyEventType.KeyDown || desk.ask != null || desk.menus > 0) return false
    val tab = desk.tab
    val key = event.key
    if (key == Key.F1) { desk.ask = Ask.Keys; return true }
    if (key == Key.F11) { desk.fullScreen(!desk.full); return true }
    if (key == Key.Escape && desk.full) { desk.full = false; return true }
    if (event.isCtrlPressed && !event.isAltPressed) {
        when (key) {
            Key.O -> desk.pickAndOpen()
            Key.T -> if (event.isShiftPressed) desk.reopen() else desk.openNewTab()
            Key.N -> desk.openNewTab()
            Key.K -> {
                // Beside the PDF, or on the home page.
                desk.full = false
                desk.toolTab?.let { desk.show(it.on) }
                desk.tab?.let { if (it.mode == Mode.PAGES) it.mode = Mode.READ; desk.toolsOpen = true }
                desk.toolWords = ""
                desk.findTool++
            }
            in PLACES -> desk.frontAt(PLACES.indexOf(key) % 8)
            Key.Nine, Key.NumPad9 -> desk.frontAt(desk.row.lastIndex)
            Key.W, Key.F4 -> desk.toolTab?.let(desk::close) ?: tab?.let(desk::close) ?: if (desk.front != null) desk.closeNewTab() else return false
            Key.Tab -> {
                val all: List<Any?> = listOf(null) + desk.row
                desk.front(all[(all.indexOf(desk.front) + (if (event.isShiftPressed) -1 else 1) + all.size) % all.size])
            }
            Key.S -> if (desk.toolTab != null) desk.toolTab?.let { if (it.outcome == null) desk.tools.run(it) } else if (tab == null || desk.busy != null) return false else if (event.isShiftPressed) desk.saveAs(tab) else desk.save(tab)
            Key.A -> if (event.isShiftPressed && desk.row.size > 1) desk.tabsOpen = true else return if (tab == null || typing()) false else control(desk, tab, event)
            Key.P -> tab?.let { desk.ask = Ask.Print(it) } ?: return false
            Key.Z, Key.Y -> if (desk.toolTab?.tool == Tool.EDIT && desk.toolTab?.typing == null) undoEdit(desk, desk.toolTab!!, key == Key.Y || event.isShiftPressed) else return if (tab == null || typing()) false else control(desk, tab, event)
            else -> return if (tab == null || typing() && key != Key.F) false else control(desk, tab, event)
        }
        return true
    }
    desk.toolTab?.let { tool ->
        if (tool.tool == Tool.REDACT && !typing() && (key == Key.Delete || key == Key.Backspace)) return dropBox(tool)
        val step = when (key) { Key.PageDown -> 1; Key.PageUp -> -1; Key.DirectionRight -> 1; Key.DirectionLeft -> -1; else -> 0 }
        if (typing() || step == 0 || tool.current == null) return false
        tool.page = (tool.page + step).coerceIn(0, tool.current!!.pages - 1)
        return true
    }
    if (tab == null) return false
    if (key == Key.F4 && !event.isAltPressed) { desk.store.change { it.copy(sidebar = !it.sidebar) }; return true }
    if (key == Key.F3 && tab.search != null) { desk.next(tab, if (event.isShiftPressed) -1 else 1); return true }
    if (typing()) return false
    if (tab.mode == Mode.PAGES) return organise(desk, tab, event)
    when (key) {
        Key.Escape -> when {
            desk.stamp != null -> desk.stamp = null
            tab.picked != null -> tab.picked = null
            tab.chosen != null -> tab.chosen = null
            tab.search != null -> desk.search(tab, "")
            speaker.isOn -> speaker.stop()
            tab.mode == Mode.ANNOTATE -> tab.mode = Mode.READ
            else -> return false
        }
        Key.Delete, Key.Backspace -> tab.pickedMark()?.let { (page, mark) -> tab.remove(page, mark.id); tab.picked = null } ?: return false
        else -> {
            val picked = tab.pickedMark()?.takeIf { !it.second.kind.isOnText && tab.mode == Mode.ANNOTATE }
            val step = if (event.isShiftPressed) 10f else 1f
            val by = when (key) { Key.DirectionLeft -> folix.doc.Spot(-step, 0f); Key.DirectionRight -> folix.doc.Spot(step, 0f); Key.DirectionUp -> folix.doc.Spot(0f, -step); Key.DirectionDown -> folix.doc.Spot(0f, step); else -> null }
            if (picked != null && by != null) { tab.replace(picked.first, picked.second.moved(by)); return true }
            return read(desk, tab, key, event.isShiftPressed)
        }
    }
    return true
}

private fun control(desk: Desk, tab: Tab, event: KeyEvent): Boolean {
    when (event.key) {
        Key.F -> { if (tab.mode == Mode.PAGES) tab.mode = Mode.READ; desk.scope.launch { delay(30); runCatching { SearchFocus.requestFocus() } } }
        Key.Z -> if (event.isShiftPressed) tab.redo() else tab.undo()
        Key.Y -> tab.redo()
        Key.Equals, Key.Plus, Key.NumPadAdd -> zoomBy(desk, 1.2f)
        Key.Minus, Key.NumPadSubtract -> zoomBy(desk, 1 / 1.2f)
        Key.Zero, Key.NumPad0 -> desk.store.change { it.copy(zoom = 1f) }
        Key.C -> tab.chosen?.let { Sharing.copyText(desk, tab, it) } ?: return false
        Key.H -> if (tab.chosen != null) tab.markChosen(MarkKind.HIGHLIGHT, desk.pens.value[MarkKind.HIGHLIGHT]!!.color) else return false
        Key.B -> desk.bookmark(tab, tab.page)
        Key.A -> if (tab.mode == Mode.PAGES) tab.pages = tab.content.pages.map { it.id }.toSet() else tab.content.pages.getOrNull(tab.page)?.let { page ->
            fun length(of: folix.doc.PageRef) = of.source?.text(of.index)?.text?.length ?: 0
            val one = Chosen(page.id, 0, length(page))
            // This page at first, and all of them the second time.
            tab.chosen = if (tab.chosen == one && tab.content.pages.size > 1) tab.content.pages.let { all -> Chosen(all.first().id, 0, length(all.last()), all.last().id) } else one
        }
        Key.D -> if (tab.mode == Mode.PAGES && tab.pages.isNotEmpty()) desk.put(tab, tab.content.pages.filter { it.id in tab.pages }, tab, tab.content.pages.indexOfLast { it.id in tab.pages } + 1, false) else return false
        else -> return false
    }
    return true
}

private fun read(desk: Desk, tab: Tab, key: Key, shift: Boolean): Boolean {
    val fit = desk.store.settings.layout == Layout.FIT
    when (key) {
        Key.DirectionRight, Key.PageDown -> turnPage(desk, tab, 1)
        Key.DirectionLeft, Key.PageUp -> turnPage(desk, tab, -1)
        Key.MoveHome -> tab.go(0)
        Key.MoveEnd -> tab.go(tab.content.pages.lastIndex)
        Key.DirectionDown, Key.DirectionUp, Key.Spacebar -> {
            val down = key == Key.DirectionDown || key == Key.Spacebar && !shift
            if (fit) turnPage(desk, tab, if (down) 1 else -1)
            else tab.list.dispatchRawDelta((if (key == Key.Spacebar) tab.list.layoutInfo.viewportSize.height * 0.85f else 70 * desk.density) * if (down) 1 else -1)
        }
        else -> return false
    }
    return true
}

private fun organise(desk: Desk, tab: Tab, event: KeyEvent): Boolean {
    val pages = tab.content.pages
    val picked = tab.pages
    val step = when (event.key) { Key.DirectionRight -> 1; Key.DirectionLeft -> -1; Key.DirectionDown -> tab.columns; Key.DirectionUp -> -tab.columns; else -> 0 }
    when {
        step != 0 && event.isAltPressed -> {
            val first = pages.indexOfFirst { it.id in picked }
            val last = pages.indexOfLast { it.id in picked }
            if (first < 0) return true
            desk.move(tab, picked, if (step > 0) minOf(last + 1 + step, pages.size) else maxOf(first + step, 0))
        }
        step != 0 -> {
            val to = (tab.page + step).coerceIn(0, pages.lastIndex)
            tab.page = to
            tab.pages = if (event.isShiftPressed) picked + pages[to].id else setOf(pages[to].id)
        }
        event.key == Key.Delete || event.key == Key.Backspace -> if (picked.isNotEmpty()) desk.drop(tab, picked)
        event.key == Key.R -> if (picked.isNotEmpty()) desk.turn(tab, picked, 1)
        event.key == Key.L -> if (picked.isNotEmpty()) desk.turn(tab, picked, -1)
        event.key == Key.Enter -> { tab.mode = Mode.READ; tab.go(tab.page, false) }
        event.key == Key.Escape -> if (picked.isNotEmpty()) tab.pages = emptySet() else tab.mode = Mode.READ
        else -> return false
    }
    return true
}
