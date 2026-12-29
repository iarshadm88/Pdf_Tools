package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import folix.desk.Desk
import folix.desk.Mode
import folix.desk.Tab
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Pages on their way to another place, and where they would land now. */
private class Carrying(val from: Tab, val ids: Set<Long>) {
    var at by mutableStateOf(Offset.Zero)
    var moves by mutableStateOf(false)
    var to by mutableStateOf<Pair<Tab, Int>?>(null)
}

private class Pane(val tab: Tab) {
    var bounds by mutableStateOf(Rect.Zero)
    val cells = HashMap<Int, Rect>()
    /** The page picked last, from which Shift picks on. */
    var anchor = 0

    /** Before which page something dropped at [at] would go. */
    fun place(at: Offset): Int? {
        if (at !in bounds) return null
        val row = cells.filterKeys { it < tab.content.pages.size }.entries
        val near = row.minByOrNull { (_, cell) -> maxOf(cell.top - at.y, at.y - cell.bottom, 0f) * 10 + kotlin.math.abs(cell.center.x - at.x) } ?: return tab.content.pages.size
        return if (at.x > near.value.center.x) near.key + 1 else near.key
    }
}

@Composable
fun Organiser(desk: Desk, tab: Tab) {
    val colours = LocalColours.current
    val beside = desk.beside?.takeIf { it in desk.tabs && it !== tab }
    val left = remember(tab) { Pane(tab) }
    val right = remember(beside) { beside?.let(::Pane) }
    var carrying by remember { mutableStateOf<Carrying?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(tab) { if (tab.pages.isEmpty()) tab.content.pages.getOrNull(tab.page)?.let { tab.pages = setOf(it.id) }; left.anchor = tab.page }

    fun active() = if (beside != null && beside.pages.isNotEmpty() && tab.pages.isEmpty()) beside else tab
    val busy = desk.busy != null
    Column(Modifier.fillMaxSize()) {
        val target = active()
        val picked = target.pages
        val some = picked.isNotEmpty()
        val end = target.content.pages.indexOfLast { it.id in picked } + 1
        Row(Modifier.fillMaxWidth().background(colours.surface).height(52.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            Press("Done", icon = LightboxIcons.Back) { tab.mode = Mode.READ; tab.pages = emptySet(); beside?.pages = emptySet() }
            Line(Modifier.padding(horizontal = 10.dp).size(1.dp, 22.dp))
            Press("Left", icon = LightboxIcons.TurnLeft, enabled = some) { desk.turn(target, picked, -1) }
            Press("Right", icon = LightboxIcons.TurnRight, enabled = some) { desk.turn(target, picked, 1) }
            Press("Extract", icon = LightboxIcons.Extract, enabled = some && !busy) { desk.extract(target, picked) }
            InsertButton(desk, target, if (some) end else target.content.pages.size)
            Press("Delete", icon = LightboxIcons.Delete, enabled = some) { desk.drop(target, picked) }
            Spacer(Modifier.weight(1f))
            BesideButton(desk, tab, beside)
            IconPress(LightboxIcons.Undo, "Undo", "Ctrl Z", enabled = target.canUndo) { target.undo() }
            IconPress(LightboxIcons.Redo, "Redo", "Ctrl Y", enabled = target.canRedo) { target.redo() }
            Press("Save", Kind.MAIN, enabled = target.isChanged && !busy, modifier = Modifier.padding(start = 6.dp)) { desk.save(target) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { origin = it.boundsInWindow().topLeft }) {
            Row(Modifier.fillMaxSize()) {
                Pages(desk, left, listOfNotNull(left, right), carrying, { carrying = it }, Modifier.weight(if (right == null) 1f else 0.62f))
                if (right != null) {
                    Line(Modifier.width(1.dp).fillMaxHeight())
                    Pages(desk, right, listOf(left, right), carrying, { carrying = it }, Modifier.weight(0.38f).background(colours.hover)) { desk.beside = null }
                }
            }
            carrying?.let { load -> Stack(load, origin) }
        }
        Line(Modifier.fillMaxWidth().height(1.dp))
        Row(Modifier.fillMaxWidth().background(colours.surface).height(36.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(desk.busy?.let { "$it…" } ?: desk.message ?: if (right != null) "Drag pages to the other PDF to copy them. Hold Shift to move them instead." else "Drag pages to put them in another order. Open a second PDF beside this one to move pages between them.", Modifier.weight(1f), colours.muted)
            Words("Alt and the arrow keys move pages too", color = colours.muted)
        }
    }
}

@Composable
private fun InsertButton(desk: Desk, tab: Tab, at: Int) {
    var open by remember { mutableStateOf(false) }
    Box {
        Press("Insert", icon = LightboxIcons.Plus) { open = true }
        if (open) Popover({ open = false }) { Card(Modifier.width(220.dp)) {
            MenuItem("An empty page") { open = false; desk.insertBlank(tab, at) }
            MenuItem("A whole PDF") { open = false; desk.insertFile(tab, at) }
        } }
    }
}

@Composable
private fun BesideButton(desk: Desk, tab: Tab, beside: Tab?) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(end = 8.dp)) {
        Press(if (beside == null) "Open beside" else "Beside: ${beside.name.take(24)}", icon = TwoIcon) { open = true }
        if (open) Popover({ open = false }) { Card(Modifier.width(260.dp)) {
            desk.tabs.filter { it !== tab }.forEach { other -> MenuItem(other.name) { open = false; desk.beside = other } }
            MenuItem("Another PDF", icon = LightboxIcons.Folder) { open = false; desk.openBeside(tab) }
            if (beside != null) { MenuLine(); MenuItem("Close this side") { open = false; desk.beside = null } }
        } }
    }
}

@Composable
private fun Pages(desk: Desk, pane: Pane, panes: List<Pane>, carrying: Carrying?, onCarry: (Carrying?) -> Unit, modifier: Modifier, onClose: (() -> Unit)? = null) {
    val colours = LocalColours.current
    val tab = pane.tab
    val pages = tab.content.pages
    val state = rememberLazyGridState((tab.page - 6).coerceAtLeast(0))
    val density = LocalDensity.current.density
    var menu by remember { mutableStateOf<Offset?>(null) }
    // Near the edge, the pages come along.
    LaunchedEffect(carrying) {
        while (carrying != null) {
            val at = carrying.at
            if (at.x in pane.bounds.left..pane.bounds.right) {
                val reach = 60 * density
                val by = when { at.y < pane.bounds.top + reach -> -(pane.bounds.top + reach - at.y); at.y > pane.bounds.bottom - reach -> at.y - pane.bounds.bottom + reach; else -> 0f }
                if (by != 0f) { state.scrollBy(by.coerceIn(-reach, reach) / 4); carrying.to = panes.firstNotNullOfOrNull { p -> p.place(at)?.let { p.tab to it } } }
            }
            delay(16)
        }
    }
    Column(modifier.fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(start = 26.dp, end = 16.dp, top = 14.dp, bottom = 6.dp).heightIn(min = 32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Words(tab.name.removeSuffix(".pdf"), Modifier.weight(1f, false), size = 18, weight = FontWeight.SemiBold)
            Words(if (tab.pages.isEmpty()) (if (pages.size == 1) "1 page" else "${pages.size} pages") else "${tab.pages.size} of ${pages.size} pages picked", color = colours.muted)
            Spacer(Modifier.weight(0.01f))
            if (onClose != null) IconPress(LightboxIcons.Close, "Close this side", width = 28.dp, height = 28.dp, sign = 13.dp, onClick = onClose)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { pane.bounds = it.boundsInWindow() }) {
            val columns = (maxWidth / 176.dp).toInt().coerceIn(2, 12)
            SideEffect { tab.columns = columns }
            LazyVerticalGrid(
                GridCells.Fixed(columns), Modifier.fillMaxSize().padding(horizontal = 20.dp).pointerInput(tab) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Press && !e.changes.first().isConsumed) tab.pages = emptySet() } } },
                state, PaddingValues(top = 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                itemsIndexed(pages, key = { _, page -> page.id }) { i, page ->
                    val on = page.id in tab.pages
                    val carried = carrying?.from === tab && page.id in carrying.ids
                    val number by rememberUpdatedState(i)
                    DisposableEffect(page.id) { onDispose { pane.cells.values.remove(pane.cells[number]) } }
                    var place by remember { mutableStateOf(Offset.Zero) }
                    Box(Modifier.onGloballyPositioned { place = it.boundsInWindow().topLeft; pane.cells[number] = it.boundsInWindow(); it.boundsInWindow().center.let { c -> tab.places[page.id] = Triple(c.x, c.y, 1f) } }.pointerInput(page.id, panes) {
                        awaitEachGesture {
                            val event = awaitPointerEvent()
                            val down = event.changes.first()
                            if (event.type != PointerEventType.Press || down.isConsumed) return@awaitEachGesture
                            down.consume()
                            panes.filter { it !== pane }.forEach { it.tab.pages = emptySet() }
                            tab.page = number
                            val keys = event.keyboardModifiers
                            val was = page.id in tab.pages
                            if (event.buttons.isSecondaryPressed) {
                                if (!was) { tab.pages = setOf(page.id); pane.anchor = number }
                                menu = place + down.position
                                return@awaitEachGesture
                            }
                            when {
                                keys.isShiftPressed -> tab.pages = tab.content.pages.subList(minOf(pane.anchor, number), maxOf(pane.anchor, number).coerceAtMost(tab.content.pages.lastIndex) + 1).map { it.id }.toSet()
                                keys.isCtrlPressed -> { tab.pages = if (was) tab.pages - page.id else tab.pages + page.id; pane.anchor = number }
                                !was -> { tab.pages = setOf(page.id); pane.anchor = number }
                            }
                            var load: Carrying? = null
                            while (true) {
                                val next = awaitPointerEvent()
                                val change = next.changes.firstOrNull { it.id == down.id } ?: break
                                if (load == null && (change.position - down.position).getDistance() > 6 * density && page.id in tab.pages) load = Carrying(tab, tab.pages).also(onCarry)
                                load?.let {
                                    it.at = place + change.position
                                    it.moves = next.keyboardModifiers.isShiftPressed
                                    it.to = panes.firstNotNullOfOrNull { p -> p.place(it.at)?.let { at -> p.tab to at } }
                                }
                                change.consume()
                                if (!change.pressed) break
                            }
                            onCarry(null)
                            val done = load
                            if (done == null) { if (was && !keys.isCtrlPressed && !keys.isShiftPressed) { tab.pages = setOf(page.id); pane.anchor = number } } else done.to?.let { (to, at) ->
                                if (to === tab) desk.move(tab, done.ids, at) else desk.put(tab, tab.content.pages.filter { it.id in done.ids }, to, at, done.moves)
                            }
                        }
                    }.semantics { contentDescription = "Page ${i + 1}"; selected = on }) {
                        Cell(tab, page, i, on, carried)
                        // Where the pages would land.
                        val to = carrying?.to?.takeIf { it.first === tab }?.second
                        if (to == i || to == pages.size && i == pages.lastIndex) Box(Modifier.matchParentSize()) { Box(Modifier.align(if (to == i) Alignment.CenterStart else Alignment.CenterEnd).offset(x = if (to == i) (-12).dp else 12.dp).width(4.dp).fillMaxHeight().background(colours.accentLine, RoundedCornerShape(2.dp))) }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
        }
    }
    menu?.let { at -> Popover({ menu = null }, IntOffset(at.x.roundToInt(), at.y.roundToInt())) { PagesMenu(desk, tab) { menu = null } } }
}

@Composable
private fun Cell(tab: Tab, page: folix.doc.PageRef, i: Int, on: Boolean, carried: Boolean) {
    val colours = LocalColours.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(0.707f), Alignment.Center) {
            val width: Dp = minOf(maxWidth, maxHeight * (page.size.width / page.size.height))
            Box(if (on) Modifier.border(3.dp, colours.accentLine, RoundedCornerShape(2.dp)).padding(6.dp) else Modifier.padding(6.dp)) { PagePicture(tab, page, width - 12.dp, wait = 90, modifier = Modifier.alpha(if (carried) 0.4f else 1f)) }
        }
        Box(Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).background(if (on) colours.accentLine else Color.Transparent).padding(horizontal = 9.dp, vertical = 1.dp)) {
            Words("${i + 1}", color = if (on) colours.ground else colours.ink, weight = if (on) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable
private fun PagesMenu(desk: Desk, tab: Tab, onClose: () -> Unit) = Card(Modifier.width(250.dp)) {
    val picked = tab.pages
    val end = tab.content.pages.indexOfLast { it.id in picked } + 1
    MenuItem("Open this page", "Enter") { onClose(); tab.mode = Mode.READ; tab.go(tab.page, false) }
    MenuLine()
    MenuItem("Turn left", "L") { onClose(); desk.turn(tab, picked, -1) }
    MenuItem("Turn right", "R") { onClose(); desk.turn(tab, picked, 1) }
    MenuItem("Repeat", "Ctrl D") { onClose(); desk.put(tab, tab.content.pages.filter { it.id in picked }, tab, end, false) }
    MenuItem("Save as a new PDF") { onClose(); desk.extract(tab, picked) }
    MenuLine()
    MenuItem("Insert an empty page after") { onClose(); desk.insertBlank(tab, end) }
    MenuItem("Insert a PDF after") { onClose(); desk.insertFile(tab, end) }
    MenuLine()
    MenuItem(if (picked.size == 1) "Delete this page" else "Delete ${picked.size} pages", "Del", danger = true) { onClose(); desk.drop(tab, picked) }
}

/** What hangs on the mouse. */
@Composable
private fun Stack(load: Carrying, origin: Offset) {
    val pages = load.from.content.pages.filter { it.id in load.ids }.take(3).reversed()
    val density = LocalDensity.current.density
    val other = load.to?.first?.let { it !== load.from } == true
    Box(Modifier.offset { IntOffset((load.at.x - origin.x - 76 * density).roundToInt(), (load.at.y - origin.y - 90 * density).roundToInt()) }) {
        pages.forEachIndexed { i, page -> Box(Modifier.rotate(listOf(3f, -2f, -7f)[pages.lastIndex - i]).shadow(10.dp)) { PagePicture(load.from, page, 124.dp, wait = 0) } }
        val count = if (load.ids.size == 1) "1 page" else "${load.ids.size} pages"
        Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(8.dp)).background(LocalColours.current.accent).padding(horizontal = 12.dp, vertical = 7.dp)) {
            Words(if (other && !load.moves) "Copy $count" else "Move $count", color = Color.White, weight = FontWeight.SemiBold)
        }
    }
}
