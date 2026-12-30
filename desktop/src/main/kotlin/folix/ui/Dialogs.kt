package folix.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import folix.*
import folix.desk.*
import folix.doc.PageRanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A window inside the window. Nothing behind it can be pressed. */
@Composable
internal fun Front(onClose: () -> Unit, content: @Composable () -> Unit) = Box(
    Modifier.fillMaxSize().background(Color(0x73000000)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
        .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onClose(); true } else false }, Alignment.Center
) { content() }

@Composable
fun Questions(desk: Desk) {
    when (val ask = desk.ask) {
        null -> Unit
        is Ask.Choice -> Front({ ask.answer.complete(null) }) {
            var remember by remember(ask) { mutableStateOf(false) }
            val focus = remember(ask) { FocusRequester() }
            LaunchedEffect(ask) { focus.requestFocus() }
            Card(Modifier.width(440.dp), 24.dp) {
                Words(ask.title, size = 18, weight = FontWeight.Bold, lines = 3)
                Words(ask.text, Modifier.padding(top = 8.dp, bottom = 16.dp), LocalColours.current.muted, size = 14, lines = 8)
                if (ask.remember != null) Box(Modifier.padding(bottom = 14.dp)) { Tick(ask.remember, remember) { remember = it } }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (ask.buttons.last() != "Cancel") Press("Cancel") { ask.answer.complete(null) }
                    ask.buttons.withIndex().reversed().forEach { (i, text) -> Press(text, if (i == 0) Kind.MAIN else Kind.PLAIN, modifier = if (i == 0) Modifier.focusRequester(focus) else Modifier) { ask.answer.complete(i to remember) } }
                }
            }
        }
        is Ask.Password -> Front({ ask.answer.complete(null) }) {
            var typed by remember(ask) { mutableStateOf("") }
            val focus = remember(ask) { FocusRequester() }
            LaunchedEffect(ask) { focus.requestFocus() }
            Card(Modifier.width(400.dp).onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.Enter, Key.NumPadEnter) && typed.isNotEmpty()) { ask.answer.complete(typed); true } else false }, 24.dp) {
                Words("${ask.name} is locked", size = 18, weight = FontWeight.Bold, lines = 2)
                Words(if (ask.wrong) "That password does not open it. Try again." else "Folix never stores passwords.", Modifier.padding(top = 8.dp, bottom = 14.dp), if (ask.wrong) LocalColours.current.danger else LocalColours.current.muted, size = 14, lines = 3)
                Field(typed, { typed = it }, "Password", Modifier.fillMaxWidth(), LightboxIcons.Lock, secret = true, focus = focus)
                Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { Press("Cancel") { ask.answer.complete(null) }; Press("Open", Kind.MAIN, typed.isNotEmpty()) { ask.answer.complete(typed) } }
            }
        }
        is Ask.Name -> Front({ ask.answer.complete(null) }) {
            var typed by remember(ask) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(ask.first, androidx.compose.ui.text.TextRange(0, ask.first.length))) }
            val focus = remember(ask) { FocusRequester() }
            val problem = typed.text.takeIf { it.isNotBlank() && it != ask.first }?.let(ask.problem)
            val good = typed.text.isNotBlank() && problem == null
            LaunchedEffect(ask) { focus.requestFocus() }
            Card(Modifier.width(440.dp).onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.Enter, Key.NumPadEnter)) { if (good) ask.answer.complete(typed.text.trim()); true } else false }, 24.dp) {
                Words(ask.title, size = 18, weight = FontWeight.Bold, lines = 2)
                Words(problem ?: ask.text, Modifier.padding(top = 8.dp, bottom = 14.dp), if (problem != null) LocalColours.current.danger else LocalColours.current.muted, size = 14, lines = 3)
                Field(typed, { typed = it }, ask.hint, Modifier.fillMaxWidth(), focus = focus)
                Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { Press("Cancel") { ask.answer.complete(null) }; Press(ask.button, Kind.MAIN, good) { ask.answer.complete(typed.text.trim()) } }
            }
        }
        is Ask.Text -> Front({ desk.ask = null }) {
            Card(Modifier.width(560.dp).heightIn(max = 560.dp), 24.dp) {
                Words(ask.title, size = 18, weight = FontWeight.Bold)
                val scroll = rememberScrollState()
                Box(Modifier.weight(1f, false).padding(vertical = 14.dp)) {
                    SelectionContainer(Modifier.verticalScroll(scroll).fillMaxWidth()) { BasicText(ask.text, style = letters(LocalColours.current.ink, 14)) }
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd), style = bars())
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) { Press("Copy") { Sharing.copyText(desk, ask.text) }; Press("Close", Kind.MAIN) { desk.ask = null } }
            }
        }
        is Ask.Pad -> Front({ desk.ask = null }) { SignPad(ask.draws, { desk.ask = null }) { png, keep -> desk.ask = null; desk.tools.useSignature(ask.tool, png, keep) } }
        is Ask.Print -> Front({ desk.ask = null }) { PrintWindow(desk, ask.tab) }
    }
    if (desk.settingsOpen && desk.ask == null) Front({ desk.settingsOpen = false }) { SettingsWindow(desk) }
}

@Composable
private fun SettingsWindow(desk: Desk) = Card(Modifier.width(520.dp), 24.dp) {
    val settings = desk.store.settings
    val colours = LocalColours.current
    Words("Settings", size = 22, weight = FontWeight.Bold)
    Words("Look", Modifier.padding(top = 18.dp, bottom = 6.dp), weight = FontWeight.SemiBold)
    Choose(Theme.entries.map { it to it.title }, settings.theme) { theme -> desk.store.change { it.copy(theme = theme) } }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { Words("Size of letters", Modifier.padding(end = 10.dp)); Choose(listOf(1f to "Normal", 1.15f to "Large", 1.3f to "Larger"), settings.letters) { size -> desk.store.change { it.copy(letters = size) } } }
    Words("When Folix starts", Modifier.padding(top = 18.dp, bottom = 2.dp), weight = FontWeight.SemiBold)
    Tick("Open the tabs of last time again", settings.sessionReturns) { on -> desk.store.change { it.copy(sessionReturns = on) } }
    Words("Saving", Modifier.padding(top = 18.dp, bottom = 2.dp), weight = FontWeight.SemiBold)
    Tick("Ask before the opened file is replaced", !settings.replaceQuietly) { on -> desk.store.change { it.copy(replaceQuietly = !on) } }
    if (AppFiles.isWindows) {
        Words("Your PDF app", Modifier.padding(top = 18.dp, bottom = 2.dp), weight = FontWeight.SemiBold)
        Words("Only you can choose the app that opens PDFs. Windows shows you where.", Modifier.padding(horizontal = 6.dp), colours.muted, lines = 2)
        Press("Open the Windows settings") { runCatching { Runtime.getRuntime().exec(arrayOf("explorer.exe", "ms-settings:defaultapps")) } }
    }
    Words("What Folix remembers", Modifier.padding(top = 18.dp, bottom = 2.dp), weight = FontWeight.SemiBold)
    Words("The files you opened, the page you were on, pins and bookmarks. Only on this computer, and never a password.", Modifier.padding(horizontal = 6.dp), colours.muted, lines = 3)
    Press("Forget the files", Kind.DANGER) { desk.forgetFiles() }
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Words("Folix ${System.getProperty("jpackage.app-version") ?: ""}".trim(), color = colours.muted); Words("An App by Mohammed Arshadullah", color = colours.muted) }
        Press("Licences") { desk.showLicences() }
        Press("Done", Kind.MAIN) { desk.settingsOpen = false }
    }
}

@Composable
private fun PrintWindow(desk: Desk, tab: Tab) {
    val colours = LocalColours.current
    val pages = tab.content.pages
    var printers by remember { mutableStateOf<List<javax.print.PrintService>?>(null) }
    var printer by remember { mutableStateOf<javax.print.PrintService?>(null) }
    var sheets by remember { mutableStateOf(listOf(Printing.A4)) }
    var both by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf(PrintPlan(pages.indices.toList())) }
    var range by remember { mutableStateOf("") }
    var which by remember { mutableIntStateOf(0) }
    var shown by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { val all = Printing.printers(); printers = all; printer = Printing.usual()?.let { usual -> all.firstOrNull { it.name == usual.name } } ?: all.firstOrNull() } }
    LaunchedEffect(printer) { withContext(Dispatchers.IO) { val all = runCatching { Printing.sheets(printer) }.getOrDefault(listOf(Printing.A4)); val can = runCatching { Printing.canBoth(printer) }.getOrDefault(false); sheets = all; both = can; plan = plan.copy(sheet = all.firstOrNull { it.name == plan.sheet.name } ?: all.first(), both = if (can) plan.both else Both.ONE) } }
    LaunchedEffect(which, range) {
        problem = null
        val chosen = when (which) {
            0 -> pages.indices.toList()
            1 -> listOf(tab.page)
            else -> when (val result = PageRanges.parse(range, pages.size)) {
                is PageRanges.Result.Pages -> result.pages.map { it - 1 }
                is PageRanges.Result.NotANumber -> { problem = "“${result.text}” is not a page"; emptyList() }
                is PageRanges.Result.OutOfRange -> { problem = "There is no page ${result.page}"; emptyList() }
                PageRanges.Result.Empty -> emptyList()
            }
        }
        plan = plan.copy(pages = chosen)
        shown = 0
    }
    Card(Modifier.fillMaxSize(0.94f).widthIn(max = 1040.dp).heightIn(max = 760.dp), 0.dp) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)).background(colours.ground).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    val page = plan.pages.getOrNull(shown)?.let(pages::getOrNull)
                    if (page == null) Quiet("Choose the pages to print.") else {
                        val (paper, place) = plan.place(page.size)
                        val scale = minOf(maxWidth.value / paper.width, maxHeight.value / paper.height)
                        Box(Modifier.size((paper.width * scale).dp, (paper.height * scale).dp).shadow(8.dp).background(Color.White).clip(RoundedCornerShape(0.dp))) {
                            Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset((place[0] * scale).dp, (place[1] * scale).dp).then(if (plan.grey) Modifier.greyed() else Modifier)) { PagePicture(tab, page, (place[2] * scale).dp, wait = 0, printed = true) }
                        }
                    }
                }
                Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    IconPress(LightboxIcons.Previous, "Sheet before", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = shown > 0) { shown-- }
                    Words(if (plan.pages.isEmpty()) "Nothing" else "${shown + 1} of ${plan.pages.size}", weight = FontWeight.SemiBold)
                    IconPress(LightboxIcons.Next, "Next sheet", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = shown < plan.pages.lastIndex) { shown++ }
                }
            }
            Column(Modifier.width(360.dp).fillMaxHeight().padding(20.dp)) {
                Words("Print", size = 22, weight = FontWeight.Bold)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
                    val all = printers
                    if (all != null && all.isEmpty()) Words("Windows has no printer set up.", color = colours.danger, lines = 2)
                    else Pick("Printer", all.orEmpty().map { it to it.name }, printer) { printer = it }
                    Column {
                        Words("Pages", Modifier.padding(bottom = 4.dp), weight = FontWeight.SemiBold)
                        Choose(listOf(0 to "All", 1 to "This one", 2 to "Some"), which) { which = it }
                        if (which == 2) { Field(range, { range = it }, "1-3, 7, 10-12", Modifier.fillMaxWidth().padding(top = 6.dp)); problem?.let { Words(it, Modifier.padding(top = 4.dp), colours.danger) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Words("Copies", Modifier.weight(1f), weight = FontWeight.SemiBold)
                        IconPress(LightboxIcons.Minus, "One copy less", width = 30.dp, height = 30.dp, sign = 14.dp, enabled = plan.copies > 1) { plan = plan.copy(copies = plan.copies - 1) }
                        Words("${plan.copies}", Modifier.width(28.dp), weight = FontWeight.SemiBold, align = androidx.compose.ui.text.style.TextAlign.Center)
                        IconPress(LightboxIcons.Plus, "One copy more", width = 30.dp, height = 30.dp, sign = 14.dp, enabled = plan.copies < 99) { plan = plan.copy(copies = plan.copies + 1) }
                    }
                    if (plan.copies > 1) Tick("Whole sets, one after the other", plan.collate) { plan = plan.copy(collate = it) }
                    if (both) Pick("Sides", Both.entries.map { it to it.title }, plan.both) { plan = plan.copy(both = it) }
                    Pick("Paper", sheets.map { it to it.name }, plan.sheet) { plan = plan.copy(sheet = it) }
                    Column {
                        Words("Size", Modifier.padding(bottom = 4.dp), weight = FontWeight.SemiBold)
                        Choose(Fit.entries.map { it to it.title }, plan.fit) { plan = plan.copy(fit = it) }
                        if (plan.fit == Fit.OWN) Row(verticalAlignment = Alignment.CenterVertically) { Slide((plan.percent - 10) / 190f, "Size in percent", Modifier.weight(1f)) { plan = plan.copy(percent = 10 + (it * 190).toInt()) }; Words("${plan.percent}%", Modifier.width(52.dp).padding(start = 10.dp)) }
                    }
                    Pick("Direction", Way.entries.map { it to it.title }, plan.way) { plan = plan.copy(way = it) }
                    Tick("Print without colour", plan.grey) { plan = plan.copy(grey = it) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                    Press("Cancel") { desk.ask = null }
                    Press(if (plan.pages.size == 1) "Print 1 page" else "Print ${plan.pages.size} pages", Kind.MAIN, printer != null && plan.pages.isNotEmpty() && desk.busy == null) { desk.ask = null; desk.print(tab, printer, plan) }
                }
            }
        }
    }
}

private fun Modifier.greyed() = tintedBy(ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }))

/** One of several, from a list that opens. */
@Composable
internal fun <T> Pick(title: String, options: List<Pair<T, String>>, chosen: T?, onPick: (T) -> Unit) {
    val colours = LocalColours.current
    var open by remember { mutableStateOf(false) }
    Column {
        Words(title, Modifier.padding(bottom = 4.dp), weight = FontWeight.SemiBold)
        Box {
            Row(Modifier.fillMaxWidth().border(1.dp, colours.line, RoundedCornerShape(8.dp)).pressable { open = options.isNotEmpty() }.height(36.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Words(options.firstOrNull { it.first == chosen }?.second ?: "…", Modifier.weight(1f)); Sign(LightboxIcons.Down, 13.dp, colours.muted)
            }
            if (open) Popover({ open = false }) { Card(Modifier.width(320.dp).heightIn(max = 340.dp)) { Column(Modifier.verticalScroll(rememberScrollState())) { options.forEach { (value, text) -> MenuItem(text, icon = if (value == chosen) LightboxIcons.Check else null) { open = false; onPick(value) } } } } }
        }
    }
}
