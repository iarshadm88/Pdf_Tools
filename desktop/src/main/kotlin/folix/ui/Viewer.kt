package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import folix.desk.*
import folix.doc.MarkKind
import folix.doc.PageRef
import folix.doc.PageTint
import folix.doc.STAMPS
import kotlinx.coroutines.flow.first
import java.awt.Cursor
import kotlin.math.roundToInt

/** Dots of the screen to a point at 100%, before the scaling of Windows. */
const val FULL = 96f / 72f

@Composable
fun Reader(desk: Desk, tab: Tab, speaker: Speaker, onMenu: (PageMenu) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val width = maxWidth
    val wide = width > 1500.dp
    val settings = desk.store.settings
    if (desk.full) {
        if (settings.layout == Layout.FIT) FitPages(desk, tab, onMenu) else ScrollingPages(desk, tab, onMenu)
        var hint by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(3500); hint = false }
        val said = desk.busy?.let { "$it…" } ?: "F11 or Esc brings everything back".takeIf { hint } ?: desk.message
        if (said != null) Card(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp), 0.dp) { Words(said, Modifier.padding(horizontal = 18.dp, vertical = 11.dp), lines = 3) }
        return@BoxWithConstraints
    }
    Column(Modifier.fillMaxSize()) {
        ReaderBar(desk, tab, width.value)
        if (tab.mode == Mode.ANNOTATE) PenBar(desk, tab, width.value)
        LaunchedEffect(tab, tab.base) {
            val source = tab.base ?: return@LaunchedEffect
            if (tab.ideaFor === source) return@LaunchedEffect
            tab.ideaFor = source
            tab.idea = null
            kotlinx.coroutines.delay(500)
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Idea.of(source) }.getOrNull() }
            // What was just done need not be suggested.
            if (found != null && tab.base === source && found.tool.done !in tab.content.done && Idea.isWanted(desk.store, tab.file, found)) tab.idea = found
        }
        val idea = tab.idea
        if (idea != null && tab.mode == Mode.READ) Row(Modifier.fillMaxWidth().background(LocalColours.current.hover).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Sign(when (idea) { Idea.FORM -> LightboxIcons.Form; Idea.SCAN -> LightboxIcons.Ocr; Idea.LARGE -> LightboxIcons.Compress }, 16.dp)
            Words(if (idea == Idea.LARGE) "This is a large file, ${size(tab.file?.length() ?: 0)}." else idea.text, Modifier.weight(1f))
            Press(idea.action, height = 28.dp) { Idea.settle(desk.store, tab, refused = false); desk.used(idea.tool.name); desk.tools.start(idea.tool, tab) }
            IconPress(LightboxIcons.Close, "Not for this PDF", width = 28.dp, height = 28.dp, sign = 12.dp) { Idea.settle(desk.store, tab, refused = true) }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (settings.sidebar) Sidebar(desk, tab)
            Box(Modifier.weight(1f).fillMaxHeight()) { if (settings.layout == Layout.FIT) FitPages(desk, tab, onMenu) else ScrollingPages(desk, tab, onMenu) }
            if (desk.toolsOpen) Column(Modifier.width(300.dp).fillMaxHeight().background(LocalColours.current.surface).padding(12.dp)) { ToolList(desk, tab, small = true) }
            else if (desk.marksOpen || wide && tab.mode == Mode.ANNOTATE) MarksPanel(desk, tab)
        }
        FootBar(desk, tab, speaker)
    }
}

// region Bars

@Composable
private fun ReaderBar(desk: Desk, tab: Tab, width: Float) {
    val colours = LocalColours.current
    Row(Modifier.fillMaxWidth().background(colours.surface).height(52.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        IconPress(PanelIcon, if (desk.store.settings.sidebar) "Hide the sidebar" else "Show the sidebar", "F4") { desk.store.change { it.copy(sidebar = !it.sidebar) } }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Press("Read", if (tab.mode == Mode.READ && !desk.toolsOpen) Kind.CHOSEN else Kind.PLAIN) { tab.mode = Mode.READ; desk.toolsOpen = false; tab.picked = null }
            Press("Annotate", if (tab.mode == Mode.ANNOTATE && !desk.toolsOpen) Kind.CHOSEN else Kind.PLAIN) { tab.mode = Mode.ANNOTATE; desk.toolsOpen = false }
            Press("Pages") { tab.mode = Mode.PAGES; desk.toolsOpen = false }
            Press("Tools", if (desk.toolsOpen) Kind.CHOSEN else Kind.PLAIN) { desk.toolsOpen = !desk.toolsOpen }
        }
        if (tab.mode != Mode.ANNOTATE && (tab.canUndo || tab.canRedo)) Row(Modifier.padding(start = 6.dp), Arrangement.spacedBy(2.dp)) {
            IconPress(LightboxIcons.Undo, "Undo", "Ctrl Z", enabled = tab.canUndo && desk.busy == null) { tab.undo() }
            IconPress(LightboxIcons.Redo, "Redo", "Ctrl Y", enabled = tab.canRedo && desk.busy == null) { tab.redo() }
        }
        Spacer(Modifier.weight(1f))
        if (tab.isChanged && tab.source != null) LookBack(desk, tab, width)
        if (tab.done.isNotEmpty()) DoneButton(desk, tab, width)
        SearchField(desk, tab, if (width < 1000) 180f else if (width < 1150 && tab.done.isNotEmpty()) 200f else 250f)
        IconPress(LightboxIcons.Print, "Print", "Ctrl P") { desk.ask = Ask.Print(tab) }
        ShareButton(desk, tab)
        Press("Save", Kind.MAIN, enabled = tab.isChanged && desk.busy == null) { desk.save(tab) }
    }
}

/** Shows the pages as they are in the file, for as long as it is held. */
@Composable
private fun LookBack(desk: Desk, tab: Tab, width: Float) {
    val on = desk.looksBack
    DisposableEffect(tab) { onDispose { desk.looksBack = false } }
    Hint("Hold to see the pages as they are in the file") {
        val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val focused by touch.collectIsFocusedAsState()
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) LocalColours.current.ink else Color.Transparent).border(if (focused) 2.dp else 0.dp, if (focused) LocalColours.current.accentLine else Color.Transparent, RoundedCornerShape(8.dp))
                .semantics(mergeDescendants = true) { contentDescription = "Original, hold to see it"; role = androidx.compose.ui.semantics.Role.Button; onClick { desk.looksBack = !desk.looksBack; true } }
                .onPreviewKeyEvent { event -> if (event.key != Key.Spacebar) false else { desk.looksBack = event.type == KeyEventType.KeyDown; true } }.focusable(interactionSource = touch)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (!event.buttons.isPrimaryPressed || event.changes.any { it.isConsumed }) continue
                            desk.looksBack = true
                            try { while (event.changes.first().id.let { id -> awaitPointerEvent().changes.also { all -> all.forEach { it.consume() } }.any { it.id == id && it.pressed } }) Unit } finally { desk.looksBack = false }
                        }
                    }
                }.height(36.dp).padding(horizontal = 11.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically
        ) {
            val ink = if (on) LocalColours.current.surface else LocalColours.current.ink
            Sign(ShowIcon, 18.dp, ink)
            if (width >= 1100) Words("Original", color = ink, weight = FontWeight.SemiBold)
        }
    }
}

/** What tools have done to the PDF since it was saved, and the way back. */
@Composable
private fun DoneButton(desk: Desk, tab: Tab, width: Float) {
    var open by remember { mutableStateOf(false) }
    val done = tab.done
    val colours = LocalColours.current
    Box {
        Hint("What was done and is not saved yet") { Press(if (width < 900) "${done.size}" else if (done.size == 1) "1 change" else "${done.size} changes", if (open) Kind.CHOSEN else Kind.PLAIN, icon = LightboxIcons.ListRows) { open = !open } }
        if (open) Popover({ open = false }) {
            Card(Modifier.width(320.dp)) {
                Words("Not saved yet", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), weight = FontWeight.SemiBold)
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    done.forEachIndexed { i, (what, before) ->
                        Row(Modifier.fillMaxWidth().padding(start = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Words("${i + 1}", color = colours.muted)
                            Words(what, Modifier.weight(1f), lines = 2)
                            Hint(if (i == done.lastIndex) "Undo this" else "Undo this and what came after it") { Press("Undo", height = 28.dp, enabled = before >= 0 && desk.busy == null) { open = false; tab.backTo(before) } }
                        }
                    }
                }
                MenuLine()
                Words("Your file stays as it was until you press Save. Undo brings back everything until then.", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), colours.muted, lines = 3)
            }
        }
    }
}

val SearchFocus = FocusRequester()

@Composable
private fun SearchField(desk: Desk, tab: Tab, width: Float) {
    var words by remember(tab) { mutableStateOf(tab.search?.words.orEmpty()) }
    LaunchedEffect(tab.search) { if (tab.search == null) words = "" else if (tab.search!!.words != words) words = tab.search!!.words }
    val search = tab.search
    Field(
        words, { words = it; desk.search(tab, it) }, "Search in this PDF",
        Modifier.width((if (search != null) width + 70 else width).dp).onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                Key.Enter, Key.NumPadEnter -> { desk.next(tab, if (it.isShiftPressed) -1 else 1); true }
                Key.Escape -> { words = ""; desk.search(tab, ""); desk.refocus++; true }
                else -> false
            }
        }, LightboxIcons.Search, focus = SearchFocus
    ) {
        if (search == null) Words("Ctrl F", color = LocalColours.current.muted) else {
            Words(if (search.hits.isEmpty()) (if (search.done >= 1f) "Not found" else "…") else "${search.current + 1} of ${search.hits.size}", color = LocalColours.current.muted)
            IconPress(LightboxIcons.Up, "The one before", "Shift Enter", width = 22.dp, height = 24.dp, sign = 13.dp) { desk.next(tab, -1) }
            IconPress(LightboxIcons.Down, "The next one", "Enter", width = 22.dp, height = 24.dp, sign = 13.dp) { desk.next(tab, 1) }
        }
    }
}

@Composable
private fun ShareButton(desk: Desk, tab: Tab) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconPress(LightboxIcons.Share, "Share", chosen = open) { open = !open }
        if (open) Popover({ open = false }) {
            Card(Modifier.width(250.dp)) {
                MenuItem("Copy the file", icon = LightboxIcons.Copy, enabled = tab.file != null) { open = false; Sharing.copy(desk, tab) }
                MenuItem("Show it in its folder", icon = LightboxIcons.Folder, enabled = tab.file != null) { open = false; Sharing.show(desk, tab) }
                MenuItem("Save a copy", "Ctrl Shift S", LightboxIcons.Save) { open = false; desk.saveAs(tab) }
                MenuLine()
                Words("Copy the file, then paste it into an email, a chat or a folder.", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), LocalColours.current.muted, lines = 3)
            }
        }
    }
}

private val TOOLS = listOf(
    Triple(null, HandIcon, "Pick marks"), Triple(MarkKind.PEN, LightboxIcons.Annotate, "Pen"), Triple(MarkKind.HIGHLIGHT, LightboxIcons.Highlighter, "Highlighter"),
    Triple(MarkKind.UNDERLINE, LightboxIcons.Underline, "Underline"), Triple(MarkKind.STRIKE, LightboxIcons.Strikethrough, "Strikethrough")
)
private val SHAPES = listOf(
    Triple(MarkKind.RECTANGLE, LightboxIcons.Rectangle, "Rectangle"), Triple(MarkKind.ELLIPSE, LightboxIcons.Circle, "Circle"),
    Triple(MarkKind.ARROW, LightboxIcons.Arrow, "Arrow"), Triple(MarkKind.LINE, LineIcon, "Line")
)

@Composable
private fun PenBar(desk: Desk, tab: Tab, width: Float) {
    val colours = LocalColours.current
    fun choose(kind: MarkKind?) { desk.tool = kind; desk.erasing = false; desk.stamp = null; tab.picked = null }
    val free = !desk.erasing && desk.stamp == null
    @Composable fun tool(kind: MarkKind?, icon: androidx.compose.ui.graphics.vector.ImageVector, name: String) = IconPress(icon, name, chosen = free && desk.tool == kind, width = 38.dp, height = 34.dp) { choose(kind) }
    Row(Modifier.fillMaxWidth().background(colours.surface).height(42.dp).padding(start = 12.dp, end = 12.dp, bottom = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        TOOLS.forEach { (kind, icon, name) -> tool(kind, icon, name) }
        ShapeButton(desk, free) { choose(it) }
        tool(MarkKind.TEXT, LightboxIcons.Text, "Type text")
        tool(MarkKind.NOTE, LightboxIcons.Note, "Note")
        StampButton(desk, tab)
        IconPress(LightboxIcons.Image, "Picture", width = 38.dp, height = 34.dp) { desk.pickPicture() }
        IconPress(LightboxIcons.Eraser, "Eraser", chosen = desk.erasing, width = 38.dp, height = 34.dp) { desk.erasing = !desk.erasing; desk.stamp = null; tab.picked = null }
        Line(Modifier.padding(horizontal = 10.dp).size(1.dp, 22.dp))
        val picked = tab.pickedMark()
        val color = picked?.second?.color ?: desk.pen.color
        fun colour(ink: Int) = if (picked != null) picked.let { (page, mark) -> if (mark.kind != MarkKind.PICTURE) tab.replace(page, mark.copy(color = ink)) } else desk.changePen(color = ink)
        Desk.INKS.forEach { (name, ink) -> InkDot(name, ink, ink == color) { colour(ink) } }
        AnyColour(desk, color, Desk.INKS.none { it.second == color }, live = false) { colour(it or -0x1000000) }
        val kind = picked?.second?.kind ?: desk.tool
        val sized = kind == null || kind.isDrawn || kind.isShape || kind == MarkKind.TEXT || kind == MarkKind.HIGHLIGHT && picked == null
        if (sized && width > 900) {
            Line(Modifier.padding(horizontal = 10.dp).size(1.dp, 22.dp))
            val isText = kind == MarkKind.TEXT
            Words(if (isText) "Size" else "Width", color = colours.muted)
            val range = if (isText) 8f..72f else 0.5f..24f
            val now = picked?.second?.let { if (isText) it.size else it.width } ?: desk.pen.width
            var pulling by remember { mutableStateOf(false) }
            Slide((now - range.start) / (range.endInclusive - range.start), if (isText) "Size" else "Width", Modifier.width(120.dp).padding(start = 8.dp), { pulling = false }) { share ->
                val value = range.start + share * (range.endInclusive - range.start)
                if (picked == null) desk.changePen(width = value) else picked.let { (page, mark) ->
                    val next = if (isText) mark.copy(size = value, box = folix.doc.Lettering.textBox(mark.text, value, folix.doc.Spot(mark.box!!.left, mark.box.top))) else mark.copy(width = value)
                    tab.replace(page, next, step = !pulling)
                    pulling = true
                }
            }
            Words(if (isText) "${now.roundToInt()} pt" else "${(now * 10).roundToInt() / 10f}", Modifier.width(44.dp).padding(start = 8.dp), colours.muted)
        }
        if (picked != null) IconPress(LightboxIcons.Delete, "Delete", "Del", width = 38.dp, height = 34.dp) { tab.remove(picked.first, picked.second.id); tab.picked = null }
        Spacer(Modifier.weight(1f))
        IconPress(LightboxIcons.ListRows, "All marks in this PDF", chosen = desk.marksOpen, height = 34.dp) { desk.marksOpen = !desk.marksOpen }
        IconPress(LightboxIcons.Undo, "Undo", "Ctrl Z", enabled = tab.canUndo, height = 34.dp) { tab.undo() }
        IconPress(LightboxIcons.Redo, "Redo", "Ctrl Y", enabled = tab.canRedo, height = 34.dp) { tab.redo() }
    }
}

@Composable
private fun ShapeButton(desk: Desk, free: Boolean, onChoose: (MarkKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val now = SHAPES.firstOrNull { it.first == desk.tool }
    Box {
        IconPress(now?.second ?: LightboxIcons.Shapes, now?.third ?: "Shapes", chosen = free && now != null, width = 38.dp, height = 34.dp) { open = !open }
        if (open) Popover({ open = false }) { Card(Modifier.width(170.dp)) { SHAPES.forEach { (kind, icon, name) -> MenuItem(name, icon = icon) { open = false; onChoose(kind) } } } }
    }
}

@Composable
private fun StampButton(desk: Desk, tab: Tab) {
    var open by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf("") }
    fun take(text: String, color: Int) {
        open = false
        desk.erasing = false
        tab.picked = null
        desk.stamp = folix.doc.Mark(MarkKind.STAMP, color, box = folix.doc.Lettering.stampBox(text, 22f, folix.doc.Spot(0f, 0f)), text = text, size = 22f)
        desk.message = "Click where the stamp should be"
    }
    Box {
        IconPress(LightboxIcons.Stamp, "Stamp", chosen = open || desk.stamp?.kind == MarkKind.STAMP, width = 38.dp, height = 34.dp) { open = !open }
        if (open) Popover({ open = false }) {
            Card(Modifier.width(240.dp)) {
                STAMPS.forEach { (text, color) -> Row(Modifier.fillMaxWidth().pressable(radius = 6.dp) { take(text, color) }.height(32.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) { Words(text, color = Color(color).let { if (LocalColours.current.isDark) androidx.compose.ui.graphics.lerp(it, Color.White, 0.45f) else it }, weight = FontWeight.Bold) } }
                MenuLine()
                Field(own, { own = it.take(40) }, "Your own words", Modifier.fillMaxWidth(), onDone = { if (own.isNotBlank()) take(own.trim(), Desk.INKS[3].second) })
            }
        }
    }
}

@Composable
private fun FootBar(desk: Desk, tab: Tab, speaker: Speaker) {
    val colours = LocalColours.current
    val settings = desk.store.settings
    Line(Modifier.fillMaxWidth().height(1.dp))
    Row(Modifier.fillMaxWidth().background(colours.surface).height(36.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        IconPress(LightboxIcons.Previous, "Page before", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = tab.page > 0) { turnPage(desk, tab, -1) }
        PageField(tab)
        IconPress(LightboxIcons.Next, "Next page", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = tab.page < tab.content.pages.lastIndex) { turnPage(desk, tab, 1) }
        if (tab.back.isNotEmpty()) Press("Back to page ${tab.back.last() + 1}", height = 28.dp) { val to = tab.back.removeAt(tab.back.lastIndex); tab.go(to, jump = false) }
        Words(desk.busy?.let { "$it…" } ?: desk.message.orEmpty(), Modifier.weight(1f).padding(horizontal = 12.dp), colours.muted)
        Press("Scroll", if (settings.layout == Layout.SCROLL) Kind.CHOSEN else Kind.PLAIN, icon = ScrollIcon, height = 28.dp) { desk.store.change { it.copy(layout = Layout.SCROLL) }; tab.go(tab.page, false) }
        Hint("The arrow keys turn the pages") { Press("Fit page", if (settings.layout == Layout.FIT) Kind.CHOSEN else Kind.PLAIN, icon = FitIcon, height = 28.dp) { desk.store.change { it.copy(layout = Layout.FIT) } } }
        IconPress(TwoIcon, if (settings.twoPages) "One page beside the other: on" else "Two pages side by side", chosen = settings.twoPages, width = 32.dp, height = 28.dp, sign = 15.dp) { desk.store.change { it.copy(twoPages = !it.twoPages) }; tab.go(tab.page, false) }
        Line(Modifier.padding(horizontal = 6.dp).size(1.dp, 18.dp))
        IconPress(LightboxIcons.Invert, "${settings.tint.title}. Press for the next colour", chosen = settings.tint != PageTint.WHITE, width = 32.dp, height = 28.dp, sign = 15.dp) { desk.store.change { it.copy(tint = PageTint.entries[(it.tint.ordinal + 1) % PageTint.entries.size]) } }
        IconPress(LightboxIcons.Speak, if (speaker.isOn) "Stop reading aloud" else "Read aloud from this page", chosen = speaker.isOn, width = 32.dp, height = 28.dp, sign = 15.dp) { if (speaker.isOn) speaker.stop() else speaker.start(desk, tab) }
        IconPress(FullIcon, "Full screen", "F11", width = 32.dp, height = 28.dp, sign = 15.dp) { desk.fullScreen(true) }
        Line(Modifier.padding(horizontal = 6.dp).size(1.dp, 18.dp))
        if (settings.layout == Layout.SCROLL) {
            IconPress(LightboxIcons.Minus, "Smaller", "Ctrl −", width = 28.dp, height = 28.dp, sign = 14.dp) { zoomBy(desk, 1 / 1.2f) }
            Hint("Back to 100%  Ctrl 0") { Press("${(settings.zoom * 100).roundToInt()}%", height = 28.dp) { desk.store.change { it.copy(zoom = 1f) } } }
            IconPress(LightboxIcons.Plus, "Larger", "Ctrl +", width = 28.dp, height = 28.dp, sign = 14.dp) { zoomBy(desk, 1.2f) }
        }
    }
}

@Composable
private fun PageField(tab: Tab) {
    val desk = LocalDesk.current
    val colours = LocalColours.current
    var inside by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (inside) desk?.fieldFocused = false } }
    var typed by remember(tab.page) { mutableStateOf("${tab.page + 1}") }
    BasicTextField(
        typed, { typed = it.filter(Char::isDigit).take(6) },
        Modifier.size(42.dp, 24.dp).border(1.dp, colours.line, RoundedCornerShape(6.dp)).semantics { contentDescription = "Page number" }.onFocusChanged { if (it.isFocused != inside) { inside = it.isFocused; desk?.fieldFocused = inside } }
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.Enter, Key.NumPadEnter)) { typed.toIntOrNull()?.let { page -> tab.go(page - 1) }; typed = "${tab.page + 1}"; desk?.refocus++; true } else false },
        textStyle = letters(colours.ink, weight = FontWeight.SemiBold).copy(textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(colours.accentLine),
        decorationBox = { Box(contentAlignment = Alignment.Center) { it() } }
    )
    Words("of ${tab.content.pages.size}", Modifier.padding(start = 4.dp))
}

fun turnPage(desk: Desk, tab: Tab, by: Int) {
    val step = if (desk.store.settings.twoPages) 2 else 1
    val from = if (step == 2) tab.page / 2 * 2 else tab.page
    val to = (from + by * step).coerceIn(0, tab.content.pages.lastIndex)
    if (to != tab.page) tab.go(to, jump = false)
}

fun zoomBy(desk: Desk, by: Float) = desk.store.change { it.copy(zoom = (it.zoom * by).coerceIn(0.2f, 5f)) }

// endregion

// region Pages

@Composable
private fun FitPages(desk: Desk, tab: Tab, onMenu: (PageMenu) -> Unit) {
    var last by remember { mutableStateOf(0L) }
    LaunchedEffect(tab.wanted) { tab.wanted = null }
    BoxWithConstraints(Modifier.fillMaxSize().wheel(tab, first = true) { turned, _, _ ->
        // One notch of the wheel is one page.
        val now = System.currentTimeMillis()
        if (now - last > 110) { last = now; turnPage(desk, tab, if (turned > 0) 1 else -1) }
        true
    }.padding(12.dp), Alignment.Center) {
        val pages = tab.content.pages
        val two = desk.store.settings.twoPages
        val first = if (two) tab.page / 2 * 2 else tab.page
        val shown = (first until minOf(first + if (two) 2 else 1, pages.size)).toList()
        val room = maxWidth - 14.dp * (shown.size - 1)
        val scale = minOf(room.value / shown.sumOf { pages[it].size.width.toDouble() }.toFloat().coerceAtLeast(1f), maxHeight.value / shown.maxOf { pages[it].size.height })
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            shown.forEach { i -> key(pages[i].id) { PageView(desk, tab, i, pages[i], (pages[i].size.width * scale).dp, onMenu) } }
        }
    }
}

@Composable
private fun ScrollingPages(desk: Desk, tab: Tab, onMenu: (PageMenu) -> Unit) {
    val settings = desk.store.settings
    val pages = tab.content.pages
    val columns = if (settings.twoPages) 2 else 1
    val zoom = settings.zoom * FULL
    val sideways = rememberScrollState()
    val gap = 14.dp
    LaunchedEffect(tab, tab.wanted) {
        val to = tab.wanted ?: return@LaunchedEffect
        snapshotFlow { tab.list.layoutInfo.totalItemsCount }.first { it > to / columns }
        val hit = tab.search?.let { it.hits.getOrNull(it.current) }?.takeIf { it.page == pages.getOrNull(to)?.id }
        tab.list.scrollToItem(to / columns)
        // A word that was searched for should be in sight, and not only its page.
        if (hit != null) Tab.lines(pages[to], hit.range).firstOrNull()?.let { box -> tab.list.dispatchRawDelta((pages[to].toShown(box).top * zoom * desk.density - tab.list.layoutInfo.viewportSize.height * 0.35f).coerceAtLeast(0f)) }
        tab.settled = tab.list.firstVisibleItemIndex to tab.list.firstVisibleItemScrollOffset
        tab.page = to
        tab.wanted = null
    }
    LaunchedEffect(tab, columns) {
        snapshotFlow { tab.list.firstVisibleItemIndex to tab.list.firstVisibleItemScrollOffset }.collect { at ->
            if (tab.wanted != null || at == tab.settled) return@collect
            tab.settled = null
            val info = tab.list.layoutInfo
            info.visibleItemsInfo.lastOrNull { it.offset < info.viewportSize.height / 2 }?.let { tab.page = (it.index * columns).coerceAtMost(tab.content.pages.lastIndex) }
        }
    }
    val density = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().wheel(tab, first = true) { turned, at, keys ->
        if (!keys.isCtrlPressed) return@wheel false
        val old = desk.store.settings.zoom
        zoomBy(desk, if (turned > 0) 1 / 1.12f else 1.12f)
        val times = desk.store.settings.zoom / old
        // What is under the mouse stays under it.
        tab.list.layoutInfo.visibleItemsInfo.lastOrNull { it.offset + tab.list.layoutInfo.beforeContentPadding <= at.y }?.let { item ->
            val inside = at.y - tab.list.layoutInfo.beforeContentPadding - item.offset
            tab.list.requestScrollToItem(item.index, (inside * times - at.y + tab.list.layoutInfo.beforeContentPadding).roundToInt())
        }
        sideways.dispatchRawDelta((sideways.value + at.x) * (times - 1))
        true
    }) {
        val widest = remember(pages, columns) { pages.chunked(columns).maxOf { row -> row.sumOf { it.size.width.toDouble() } }.toFloat() }
        val needed = (widest * zoom).dp + gap * (columns + 1)
        val room = maxWidth
        DisposableEffect(tab) { onDispose { tab.view = null } }
        Box(Modifier.fillMaxSize().onGloballyPositioned { tab.view = it.boundsInWindow() }.horizontalScroll(sideways)) {
            LazyColumn(Modifier.width(maxOf(needed, room)).fillMaxHeight(), tab.list, PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally) {
                items((pages.size + columns - 1) / columns, key = { pages[it * columns].id }) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (i in row * columns until minOf((row + 1) * columns, pages.size)) key(pages[i].id) { PageView(desk, tab, i, pages[i], (pages[i].size.width * zoom).dp, onMenu) }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(tab.list), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
        if (needed > maxWidth) HorizontalScrollbar(rememberScrollbarAdapter(sideways), Modifier.align(Alignment.BottomStart).fillMaxWidth(), style = bars())
    }
    SideEffect { desk.density = density }
}

@Composable
fun bars() = LocalColours.current.let { ScrollbarStyle(48.dp, 10.dp, RoundedCornerShape(5.dp), 200, it.muted.copy(alpha = 0.35f), it.muted.copy(alpha = 0.75f)) }

// endregion

// region Beside the pages

private enum class Side(val title: String) { PAGES("Pages"), CONTENTS("Contents"), BOOKMARKS("Bookmarks"), FILES("Files") }

@Composable
private fun Sidebar(desk: Desk, tab: Tab) {
    val colours = LocalColours.current
    val density = LocalDensity.current.density
    var width by remember { mutableStateOf(desk.store.settings.sidebarWidth) }
    var side by remember(tab) { mutableStateOf(Side.PAGES) }
    Row(Modifier.width(width.dp).fillMaxHeight()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val search = tab.search
            if (search != null) SearchResults(desk, tab, search) else {
                Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp)) {
                    val tight = tab.attached.isNotEmpty() && width < 280
                    Side.entries.filter { it != Side.FILES || tab.attached.isNotEmpty() }.forEach { one ->
                        val on = side == one
                        Box(Modifier.weight(one.title.length + 3f).height(34.dp).pressable(radius = 6.dp) { side = one }.semantics { selected = on }.drawBehind { if (on) drawRect(colours.accentLine, Offset(0f, size.height - 2.dp.toPx())) }, Alignment.Center) {
                            Words(one.title, color = if (on) colours.ink else colours.muted, weight = FontWeight.SemiBold, size = if (tight) 12 else 13)
                        }
                    }
                }
                when (side) {
                    Side.PAGES -> Thumbs(desk, tab, width)
                    Side.CONTENTS -> Contents(desk, tab)
                    Side.FILES -> Files(desk, tab)
                    Side.BOOKMARKS -> Bookmarks(desk, tab)
                }
            }
        }
        // The edge can be pulled.
        Box(Modifier.width(7.dp).fillMaxHeight().pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))).pull({ x -> width = (width + (x - 3) / density).coerceIn(190f, 520f) }, { desk.store.change { it.copy(sidebarWidth = width) } }), Alignment.CenterEnd) { Line(Modifier.width(1.dp).fillMaxHeight()) }
    }
}

@Composable
private fun Thumbs(desk: Desk, tab: Tab, width: Float) {
    val colours = LocalColours.current
    val bookmarks = desk.bookmarks(tab)
    var menu by remember { mutableStateOf<Long?>(null) }
    val state = rememberLazyGridState((tab.page - 4).coerceAtLeast(0))
    val columns = maxOf(1, ((width - 20) / 100).toInt())
    LaunchedEffect(tab.page) { if (state.layoutInfo.visibleItemsInfo.none { it.index == tab.page }) state.scrollToItem((tab.page - columns).coerceAtLeast(0)) }
    Box {
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().padding(horizontal = 12.dp), state, PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(tab.content.pages, key = { _, page -> page.id }) { i, page ->
                val on = i == tab.page
                // Marks that are in the file are known once the page was looked at.
                val source = page.source
                if (source != null && !source.isRead(page.index)) LaunchedEffect(page.id) { kotlinx.coroutines.delay(150); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { source.read(page.index) } } }
                val signs = signsOf(tab, page, i in bookmarks)
                Column(Modifier.onRightClick(page.id) { menu = page.id }.pressable(radius = 6.dp) { tab.go(i) }.semantics { contentDescription = "Go to page ${i + 1}" + signs.joinToString("") { ", " + it.first.lowercase() }; selected = on }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) { PagePicture(tab, page, maxWidth, wait = 120, modifier = if (on) Modifier.border(3.dp, colours.accentLine) else Modifier) }
                    Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
                        Words("${i + 1}", weight = if (on) FontWeight.Bold else FontWeight.Normal)
                        signs.forEach { (name, icon, colour) -> Hint(name) { if (icon != null) Sign(icon, 13.dp, colour) else Box(Modifier.size(12.dp, 7.dp).background(colour, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).border(0.5.dp, colours.muted, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))) } }
                    }
                    if (menu == page.id) Popover({ menu = null }) { PageMenu(desk, tab, page, i, i in bookmarks) { menu = null } }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

/** What is on a page that is not from the PDF's author: a name for it, its sign, and its colour. Without a sign it is a stripe of colour. */
private fun signsOf(tab: Tab, page: folix.doc.PageRef, isBookmarked: Boolean): List<Triple<String, androidx.compose.ui.graphics.vector.ImageVector?, Color>> = buildList {
    val marks = tab.marks(page)
    val others = tab.content.others(page)
    if (isBookmarked) add(Triple("Bookmark", LightboxIcons.Bookmarked, Color(0xFFE0523F)))
    // In the colour it was marked with.
    val lined = marks.firstOrNull { it.kind.isOnText || it.kind == folix.doc.MarkKind.HIGHLIGHTER }
    if (lined != null) add(Triple("Highlights", null, Color(lined.color or -0x1000000)))
    else if (others.any { it.subtype in 9..12 }) add(Triple("Highlights", null, Color(0xFFF2C230)))
    if (marks.any { it.kind == folix.doc.MarkKind.NOTE } || others.any { it.subtype == 1 }) add(Triple("Note", LightboxIcons.Note, Color(0xFF2F7DE0)))
    if (marks.any { !it.kind.isOnText && it.kind != folix.doc.MarkKind.HIGHLIGHTER && it.kind != folix.doc.MarkKind.NOTE }) add(Triple("Drawings or text", LightboxIcons.Annotate, Color(0xFF7A8288)))
}

@Composable
private fun PageMenu(desk: Desk, tab: Tab, page: folix.doc.PageRef, index: Int, isBookmarked: Boolean, onClose: () -> Unit) = Card(Modifier.width(230.dp)) {
    val only = setOf(page.id)
    val isLast = tab.content.pages.size == 1
    MenuItem("Turn left", icon = LightboxIcons.TurnLeft) { onClose(); desk.turn(tab, only, -1) }
    MenuItem("Turn right", icon = LightboxIcons.TurnRight) { onClose(); desk.turn(tab, only, 1) }
    MenuItem(if (isBookmarked) "Take the bookmark off" else "Bookmark", icon = LightboxIcons.Bookmark) { onClose(); desk.bookmark(tab, index) }
    MenuLine()
    MenuItem("Copy to paste elsewhere", icon = LightboxIcons.Copy) { onClose(); desk.copyPage(tab, page, index) }
    MenuItem("Save as a new PDF", icon = LightboxIcons.Extract) { onClose(); desk.extract(tab, only) }
    MenuLine()
    MenuItem("Delete this page", icon = LightboxIcons.Delete, enabled = !isLast, danger = true) { onClose(); if (desk.drop(tab, only)) desk.message = "Page ${index + 1} deleted. Ctrl Z brings it back, and the file changes only when you save." }
}

@Composable
private fun Contents(desk: Desk, tab: Tab) {
    val lines = tab.lines
    val pages = tab.content.pages
    val numbers = remember(pages) { pages.withIndex().associate { it.value.id to it.index } }
    val places = remember(lines, numbers) { lines.map { line -> line.page?.let(numbers::get) ?: -1 } }
    val now = places.indexOfLast { it >= 0 && it <= tab.page }
    val state = rememberLazyListState((now - 3).coerceAtLeast(0))
    var menu by remember(tab) { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Box(Modifier.padding(top = 8.dp)) { Press("Add page ${tab.page + 1}", icon = LightboxIcons.Plus) { desk.addLine(tab) } }
        if (lines.isEmpty()) Quiet("This PDF has no contents list. Go to where a chapter begins and add it. The list is saved in the PDF.")
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(vertical = 6.dp)) {
                itemsIndexed(lines) { i, line ->
                    Box {
                        Row(
                            Modifier.fillMaxWidth().onRightClick(i) { menu = i }.pressable(radius = 6.dp) { if (places[i] >= 0) tab.go(places[i]) }.padding(start = (8 + line.depth * 16).dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                            Arrangement.spacedBy(8.dp)
                        ) {
                            Words(line.title, Modifier.weight(1f), if (places[i] >= 0) LocalColours.current.ink else LocalColours.current.muted, if (i == now) FontWeight.Bold else FontWeight.Normal, lines = 3)
                            if (places[i] >= 0) Words("${places[i] + 1}", color = LocalColours.current.muted)
                        }
                        if (menu == i) Popover({ menu = null }) {
                            Card(Modifier.width(250.dp)) {
                                val below = lines.drop(i + 1).takeWhile { it.depth > line.depth }.size
                                MenuItem("Rename", icon = LightboxIcons.EditText) { menu = null; desk.renameLine(tab, i) }
                                MenuItem(if (below == 0) "Remove" else "Remove, with $below below it", icon = LightboxIcons.Delete) { menu = null; desk.removeLine(tab, i) }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
        }
        if (lines.isNotEmpty()) Words("Right-click a line to rename or remove it.", Modifier.padding(8.dp), LocalColours.current.muted, lines = 2)
    }
}

/** What is attached to the PDF. */
@Composable
private fun Files(desk: Desk, tab: Tab) = Column(Modifier.fillMaxSize().padding(8.dp)) {
    val colours = LocalColours.current
    Quiet("These files are inside this PDF. Only open them if you trust where it came from.")
    LazyColumn(Modifier.fillMaxSize()) {
        items(tab.attached) { file ->
            Row(Modifier.fillMaxWidth().pressable(radius = 8.dp) { desk.openAttached(tab, file) }.padding(start = 8.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Sign(LightboxIcons.Document, 18.dp, colours.muted)
                Column(Modifier.weight(1f)) {
                    Words(file.name, lines = 2)
                    Words(size(file.size) + (file.page?.let { ", page ${it + 1}" } ?: ""), color = colours.muted)
                }
                IconPress(LightboxIcons.Save, "Save ${file.name}", width = 32.dp, height = 32.dp, sign = 16.dp) { desk.saveAttached(tab, file) }
            }
        }
    }
}

@Composable
private fun Bookmarks(desk: Desk, tab: Tab) {
    val marked = desk.bookmarks(tab)
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Press(if (tab.page in marked) "Take the bookmark off page ${tab.page + 1}" else "Bookmark page ${tab.page + 1}", icon = if (tab.page in marked) LightboxIcons.Bookmarked else LightboxIcons.Bookmark) { desk.bookmark(tab, tab.page) }
        marked.filter { it < tab.content.pages.size }.forEach { page ->
            val here = tab.content.pages.withIndex().associate { it.value.id to it.index }
            val title = tab.lines.lastOrNull { line -> line.page?.let(here::get)?.let { it <= page } == true }?.title
            Row(Modifier.fillMaxWidth().pressable { tab.go(page) }.padding(10.dp), Arrangement.spacedBy(8.dp)) { Words("Page ${page + 1}", weight = FontWeight.SemiBold); Words(title.orEmpty(), Modifier.weight(1f), LocalColours.current.muted) }
        }
        if (marked.isEmpty()) Quiet("Bookmarks stay on this computer. They do not change the PDF.")
    }
}

@Composable
fun Quiet(text: String) = Words(text, Modifier.padding(14.dp), LocalColours.current.muted, lines = 6)

@Composable
private fun SearchResults(desk: Desk, tab: Tab, search: Search) {
    val colours = LocalColours.current
    val state = rememberLazyListState()
    val numbers = remember(tab.content.pages) { tab.content.pages.withIndex().associate { it.value.id to it.index } }
    LaunchedEffect(search.current) { if (search.current >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == search.current }) state.scrollToItem((search.current - 2).coerceAtLeast(0)) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Words(if (search.done < 1f) "Searching, ${(search.done * 100).roundToInt()}%" else if (search.hits.size == 1) "1 place" else "${search.hits.size} places", Modifier.weight(1f), weight = FontWeight.SemiBold)
        IconPress(LightboxIcons.Close, "End the search", "Esc", width = 30.dp, height = 30.dp, sign = 13.dp) { desk.search(tab, "") }
    }
    if (search.hits.isEmpty() && search.done >= 1f) Quiet("Nothing found. If the pages are scans, there is no text in them to search. Tools can read a page for you.")
    Box {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), state, PaddingValues(vertical = 6.dp)) {
            itemsIndexed(search.hits) { i, hit ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (i == search.current) colours.surface else Color.Transparent).pressable { search.current = i; desk.reveal(tab) }.padding(8.dp), Arrangement.spacedBy(8.dp)) {
                    BasicText(buildAnnotatedString { append(hit.before); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(hit.words) }; append(hit.after) }, Modifier.weight(1f), letters(colours.ink), maxLines = 2)
                    Words("${(numbers[hit.page] ?: 0) + 1}", color = colours.muted)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}


@Composable
private fun MarksPanel(desk: Desk, tab: Tab) {
    val colours = LocalColours.current
    val content = tab.content
    // Words are read once for each mark.
    val known = remember(tab) { HashMap<String, String>() }
    val entries = content.pages.flatMapIndexed { i, page -> Notes.of(i, page, content, known) }
    Column(Modifier.width(300.dp).fillMaxHeight().background(colours.surface).padding(horizontal = 10.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("Marks in this PDF", Modifier.weight(1f), size = 18, weight = FontWeight.SemiBold)
            if (entries.isNotEmpty()) IconPress(LightboxIcons.Save, "Save this list as text", width = 32.dp, height = 32.dp, sign = 16.dp) { desk.saveNotes(tab) }
        }
        if (entries.isEmpty()) Quiet("Nothing is marked yet. Choose a pen above and draw, or pull over words to highlight them.")
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries) { entry ->
                val on = entry.id != null && tab.picked?.second == entry.id
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) colours.hover else Color.Transparent).pressable {
                    tab.go(entry.page)
                    entry.id?.let { tab.mode = Mode.ANNOTATE; tab.picked = entry.ref.id to it }
                }.padding(10.dp), Arrangement.spacedBy(12.dp)) {
                    Sign(entry.kind?.let(::iconOf) ?: if (entry.isNote) LightboxIcons.Note else LightboxIcons.Annotate, 18.dp, colours.muted)
                    Column(Modifier.weight(1f)) { Words(entry.text, lines = 3); Words("Page ${entry.page + 1}", color = colours.muted) }
                }
            }
        }
    }
}

fun iconOf(kind: MarkKind) = when (kind) {
    MarkKind.PEN -> LightboxIcons.Annotate; MarkKind.HIGHLIGHT, MarkKind.HIGHLIGHTER -> LightboxIcons.Highlighter; MarkKind.UNDERLINE -> LightboxIcons.Underline
    MarkKind.STRIKE -> LightboxIcons.Strikethrough; MarkKind.RECTANGLE -> LightboxIcons.Rectangle; MarkKind.ELLIPSE -> LightboxIcons.Circle; MarkKind.ARROW -> LightboxIcons.Arrow
    MarkKind.LINE -> LineIcon; MarkKind.TEXT -> LightboxIcons.Text; MarkKind.STAMP -> LightboxIcons.Stamp; MarkKind.NOTE -> LightboxIcons.Note; MarkKind.PICTURE -> LightboxIcons.Image
}

// endregion
