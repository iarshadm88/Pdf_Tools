package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jetbrains.JBR
import com.jetbrains.WindowDecorations
import androidx.compose.ui.layout.positionInWindow
import folix.desk.Desk
import folix.desk.Tab
import folix.desk.ToolTab

/** Lets the tabs stand in the window's own title bar. Only the Java runtime that Folix is installed with can do that. */
class Chrome(private val window: ComposeWindow) {
    private val bar: WindowDecorations.CustomTitleBar? = try {
        if (JBR.isWindowDecorationsSupported()) JBR.getWindowDecorations().createCustomTitleBar().also {
            it.height = HEIGHT
            JBR.getWindowDecorations().setCustomTitleBar(window, it)
        } else null
    } catch (e: Throwable) { null }

    val isOurs get() = bar != null
    private var widest = 0f
    /** The room that Windows needs for its three buttons. Right after full screen they are not there yet, but they will be. */
    val right: Float get() { widest = maxOf(widest, bar?.rightInset ?: 0f); return widest }

    /** A window that fills the screen has no bar to hold, and no buttons over its page. */
    fun full(on: Boolean) {
        runCatching {
            bar?.height = if (on) 1f else HEIGHT
            bar?.putProperty("controls.visible", !on)
        }
    }

    fun dark(on: Boolean) { runCatching { bar?.putProperty("controls.dark", on) } }

    /** Says whether the mouse is on something of ours, or on the empty bar, which moves the window. */
    fun mouse(onContent: Boolean) { bar?.forceHitTest(onContent) }

    val state: Int get() = window.extendedState

    /** As large as the screen, or back. Only if Windows has not done it since it was [before]. */
    fun swapSize(before: Int) {
        if (bar == null || window.extendedState != before) return
        window.extendedState = if (before and java.awt.Frame.MAXIMIZED_BOTH == java.awt.Frame.MAXIMIZED_BOTH) java.awt.Frame.NORMAL else java.awt.Frame.MAXIMIZED_BOTH
    }

    companion object { const val HEIGHT = 40f }
}

/** How wide the tabs are, and whether they do not all fit. [front] is the one that is open. */
internal class Widths(val front: Dp, val others: Dp, val overflow: Boolean)

/** [room] is what is left for the tabs. The arrows take their part of it when they are needed. */
internal fun widthsOf(room: Dp, count: Int): Widths {
    val free = room - GAP * count
    val same = free / count.coerceAtLeast(1)
    if (same >= 136.dp) return Widths(same.coerceAtMost(216.dp), same.coerceAtMost(216.dp), false)
    val others = (free - 136.dp) / (count - 1).coerceAtLeast(1)
    return if (others >= LEAST) Widths(136.dp, others, false) else Widths(136.dp, LEAST, true)
}

private val GAP = 4.dp
/** Less than this, and too little of the name is left. */
private val LEAST = 124.dp
/** Stays empty, so that the window can always be moved. */
private val HOLD = 80.dp

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TabStrip(desk: Desk, chrome: Chrome) {
    val colours = LocalColours.current
    val dots = LocalDensity.current
    // Not a tab: the page behind the icon.
    val homeKey = Desk::class
    var menuOf by remember { mutableStateOf<Any?>(null) }
    val later = rememberCoroutineScope()
    LaunchedEffect(colours.isDark) { chrome.dark(colours.isDark) }
    Row(
        Modifier.fillMaxWidth().height(Chrome.HEIGHT.dp).background(colours.bar)
            // The answer holds for one event only. Without one at each press, the second click of two would not count.
            .pointerInput(Unit) {
                var last = 0L
                var at = Offset.Zero
                var before = 0
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.first()
                        val onContent = change.position.x < desk.stripEnd
                        chrome.mouse(onContent)
                        if (event.type != PointerEventType.Press || onContent || !event.buttons.isPrimaryPressed) continue
                        if (change.uptimeMillis - last < 500 && (change.position - at).getDistance() < 6 * density) {
                            val was = before
                            last = 0
                            later.launch { delay(250); chrome.swapSize(was) }
                        } else { last = change.uptimeMillis; at = change.position; before = chrome.state }
                    }
                }
            }
            .padding(start = 8.dp, end = chrome.right.dp), verticalAlignment = Alignment.Bottom
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val row = desk.row
            val hasList = row.size > 1
            val widths = widthsOf(maxWidth - HOLD - 44.dp - 32.dp - (if (hasList) 32.dp else 0.dp), row.size)
            val scroll = rememberScrollState()
            var wide by remember { mutableStateOf(0) }
            val step = with(dots) { (widths.others + GAP).toPx() }
            val front = with(dots) { widths.front.toPx() }
            // The tab that is open is always in view. If it is already, nothing moves.
            LaunchedEffect(desk.front, row.size, wide) {
                val at = row.indexOf(desk.front ?: return@LaunchedEffect)
                // A new tab has to be in the row first.
                repeat(2) { withFrameNanos { } }
                val left = at * step
                val to = when {
                    at < 0 || scroll.maxValue == 0 -> return@LaunchedEffect
                    left < scroll.value -> left - step / 2
                    left + front > scroll.value + wide -> left + front - wide + step / 2
                    else -> return@LaunchedEffect
                }
                scroll.animateScrollTo(to.roundToInt().coerceIn(0, scroll.maxValue))
            }
            Row(Modifier.widthIn(max = maxWidth - HOLD).onGloballyPositioned { desk.stripEnd = it.positionInWindow().x + it.size.width }, verticalAlignment = Alignment.Bottom) {
                val home = desk.front == null
                Box {
                    Hint("Home") {
                        Box(
                            Modifier.size(44.dp, 34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (home) colours.ground else colours.bar).onRightClick(Unit) { menuOf = homeKey }
                                .clickable(role = Role.Tab) { desk.show(null) }.semantics { contentDescription = "Home"; selected = home }, Alignment.Center
                        ) { Logo(28.dp) }
                    }
                    if (menuOf == homeKey) Popover({ menuOf = null }) { Card(Modifier.width(280.dp)) { ReopenItem(desk) { menuOf = null } } }
                }
                if (widths.overflow) SlideArrow(LightboxIcons.Previous, "Tabs to the left", scroll, -1, step)
                Row(
                    Modifier.weight(1f, fill = false).onGloballyPositioned { wide = it.size.width }.wheel(row.size) { turn, _, _ -> scroll.dispatchRawDelta(turn * step); true }.horizontalScroll(scroll),
                    Arrangement.spacedBy(GAP), Alignment.Bottom
                ) {
                    row.forEach { one ->
                        key(one) {
                            val on = desk.front === one
                            val width = if (on) widths.front else widths.others
                            Box {
                                val menu = { menuOf = one }
                                when (one) {
                                    is Tab -> TabInRow(one.name, one.file?.path ?: one.name, null, on, width, one.isChanged, menu, { desk.show(one) }) { desk.close(one) }
                                    is ToolTab -> TabInRow(one.title, one.title, signOf(one.tool), on, width, false, menu, { desk.showTool(one) }) { desk.close(one) }
                                    else -> TabInRow("Home", "Home", null, on, width, false, menu, { desk.openNewTab() }) { desk.closeNewTab() }
                                }
                                if (menuOf === one) Popover({ menuOf = null }) { TabMenu(desk, one) { menuOf = null } }
                            }
                        }
                    }
                }
                if (widths.overflow) SlideArrow(LightboxIcons.Next, "Tabs to the right", scroll, 1, step)
                Box(Modifier.height(34.dp), Alignment.Center) { IconPress(LightboxIcons.Plus, "New tab", "Ctrl T", width = 32.dp, height = 28.dp, sign = 15.dp) { desk.openNewTab() } }
                if (hasList) Box(Modifier.height(34.dp), Alignment.Center) {
                    IconPress(LightboxIcons.Down, "All tabs", "Ctrl Shift A", width = 32.dp, height = 28.dp, sign = 15.dp) { desk.tabsOpen = true }
                    if (desk.tabsOpen) Popover({ desk.tabsOpen = false; desk.refocus++ }) { TabList(desk) { desk.tabsOpen = false; desk.refocus++ } }
                }
            }
        }
    }
}

/** Slides the row of tabs: some tabs at each click, and on and on while it is held. */
@Composable
private fun SlideArrow(icon: ImageVector, label: String, scroll: ScrollState, way: Int, step: Float) {
    val colours = LocalColours.current
    val scope = rememberCoroutineScope()
    val can = if (way < 0) scroll.canScrollBackward else scroll.canScrollForward
    val by by rememberUpdatedState(step)
    val touch = remember { MutableInteractionSource() }
    val hovered by touch.collectIsHoveredAsState()
    suspend fun once() = scroll.animateScrollTo((scroll.value + way * by * 2).roundToInt().coerceIn(0, scroll.maxValue))
    Hint(label) {
        Box(
            Modifier.size(26.dp, 34.dp).padding(vertical = 3.dp).alpha(if (can) 1f else 0.3f).clip(RoundedCornerShape(6.dp)).background(if (hovered && can) colours.hover else Color.Transparent).hoverable(touch)
                .semantics { contentDescription = label; role = Role.Button; if (!can) disabled(); onClick { scope.launch { once() }; true } }
                .pointerInput(way) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        var held = true
                        scope.launch {
                            once()
                            delay(120)
                            // Ten tabs in a second, however fast the screen is.
                            var last = withFrameNanos { it }
                            while (held && (if (way < 0) scroll.canScrollBackward else scroll.canScrollForward)) {
                                val now = withFrameNanos { it }
                                scroll.scrollBy(way * by * 10 * ((now - last) / 1e9f).coerceAtMost(0.1f))
                                last = now
                            }
                        }
                        try { waitForUpOrCancellation() } finally { held = false }
                    }
                }, Alignment.Center
        ) { Sign(icon, 15.dp, colours.ink) }
    }
}

private fun nameOf(one: Any) = when (one) { is Tab -> one.name; is ToolTab -> one.title; else -> "Home" }
/** Closing it asks something first. */
private fun asks(one: Any) = one is Tab && one.isChanged || one is ToolTab && (one.isDirty || one.isBusy)
private fun close(desk: Desk, one: Any) { when (one) { is Tab -> desk.close(one); is ToolTab -> desk.close(one); else -> desk.closeNewTab() } }

@Composable
private fun ReopenItem(desk: Desk, onClose: () -> Unit) {
    val last = desk.lastClosed
    MenuItem(if (last == null) "Reopen closed tab" else "Reopen “${last.file.name}”", "Ctrl Shift T", enabled = last != null) { onClose(); desk.reopen() }
}

@Composable
private fun TabMenu(desk: Desk, one: Any, onClose: () -> Unit) = Card(Modifier.width(300.dp)) {
    val row = desk.row
    val after = row.drop(row.indexOf(one) + 1)
    MenuItem("Close", if (desk.front === one) "Ctrl W" else "") { onClose(); close(desk, one) }
    MenuItem("Close others", enabled = row.size > 1) { onClose(); desk.close(row - one, one) }
    MenuItem("Close tabs to the right", enabled = after.isNotEmpty()) { onClose(); desk.close(after, one) }
    MenuLine()
    ReopenItem(desk, onClose)
}

/** Every tab with its whole name, and a field to find one. */
@Composable
private fun TabList(desk: Desk, onClose: () -> Unit) = Card(Modifier.width(400.dp)) {
    val colours = LocalColours.current
    var words by remember { mutableStateOf("") }
    val row = desk.row
    val shown = row.filter { nameOf(it).contains(words.trim(), ignoreCase = true) }
    var at by remember { mutableStateOf(row.indexOf(desk.front).coerceAtLeast(0)) }
    val state = rememberLazyListState((at - 4).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    // Below the bar, however low the window is.
    val most = ((desk.window?.contentPane?.height ?: 800) - 170).coerceIn(108, 432).dp
    fun go(to: Any) { onClose(); desk.front(to) }
    fun mark(next: Int) { at = next.coerceIn(0, shown.lastIndex.coerceAtLeast(0)) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(row.size) { if (row.isEmpty()) onClose() else mark(at) }
    LaunchedEffect(at) {
        val seen = state.layoutInfo.visibleItemsInfo
        if (seen.isNotEmpty() && shown.isNotEmpty() && (at <= seen.first().index || at >= seen.last().index)) state.scrollToItem((if (at <= seen.first().index) at else at - seen.size + 2).coerceIn(0, shown.lastIndex))
    }
    Field(words, { words = it; at = 0 }, "Find an open tab", Modifier.fillMaxWidth().onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (it.key) {
            Key.DirectionDown -> mark(at + 1)
            Key.DirectionUp -> mark(at - 1)
            Key.Enter, Key.NumPadEnter -> shown.getOrNull(at)?.let(::go)
            else -> return@onPreviewKeyEvent false
        }
        true
    }, LightboxIcons.Search, focus = focus)
    Spacer(Modifier.height(6.dp))
    if (shown.isEmpty()) Words("No open tab has that name", Modifier.padding(12.dp, 10.dp), colours.muted)
    Box {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = most), state) {
            itemsIndexed(shown) { index, one ->
                val name = nameOf(one)
                val on = desk.front === one
                Row(
                    Modifier.fillMaxWidth().padding(end = 10.dp).clip(RoundedCornerShape(6.dp)).background(if (index == at) colours.hover else Color.Transparent)
                        .pressable(radius = 6.dp, role = Role.Tab) { go(one) }.semantics { selected = on }.height(36.dp).padding(start = 10.dp, end = 4.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically
                ) {
                    Sign(if (one is ToolTab) signOf(one.tool) else LightboxIcons.Document, 16.dp, if (on) colours.ink else colours.muted)
                    Words(name, Modifier.weight(1f), weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    // Two files of one name are told apart by their folders.
                    val file = (one as? Tab)?.file
                    if (file != null && row.count { nameOf(it) == name } > 1) Words(file.parentFile?.name.orEmpty(), Modifier.widthIn(max = 120.dp), colours.muted)
                    if (one is Tab && one.isChanged) Unsaved()
                    IconPress(LightboxIcons.Close, "Close $name", width = 26.dp, height = 26.dp, sign = 11.dp) { if (asks(one)) onClose(); close(desk, one) }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.matchParentSize().wrapContentWidth(Alignment.End), style = bars())
    }
    MenuLine()
    ReopenItem(desk, onClose)
}

@Composable
private fun Unsaved() = Box(Modifier.size(8.dp).background(LocalColours.current.accentLine, CircleShape).semantics { contentDescription = "Not saved yet" })

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TabInRow(name: String, hint: String, sign: ImageVector?, on: Boolean, width: Dp, isChanged: Boolean, onMenu: () -> Unit, onShow: () -> Unit, onClose: () -> Unit) {
    val colours = LocalColours.current
    val close by rememberUpdatedState(onClose)
    Hint(hint) {
        Row(
            Modifier.width(width).height(34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (on) colours.surface else colours.bar)
                .onPointerEvent(PointerEventType.Press) { if (it.button == PointerButton.Tertiary) close() }.onRightClick(Unit) { onMenu() }
                .clickable(role = Role.Tab, onClick = onShow).semantics { contentDescription = name; selected = on }.padding(start = if (sign != null) 10.dp else 12.dp, end = 5.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically
        ) {
            if (sign != null) Sign(sign, 15.dp, if (on) colours.ink else colours.muted)
            Words(name, Modifier.weight(1f), if (on) colours.ink else colours.muted, if (on) FontWeight.SemiBold else FontWeight.Normal)
            if (isChanged) Unsaved()
            IconPress(LightboxIcons.Close, "Close $name", if (on) "Ctrl W" else null, width = 24.dp, height = 24.dp, sign = 11.dp, onClick = onClose)
        }
    }
}
