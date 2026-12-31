package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import folix.desk.*
import folix.doc.Source
import folix.tools.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
private fun Part(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) { if (title != null) Words(title, weight = FontWeight.SemiBold); content() }

@Composable
private fun Note(text: String) = Words(text, color = LocalColours.current.muted, lines = 7)

// region Straighten scans

/** The scan with the corners of the paper, and next to it what it becomes. */
@Composable
internal fun StraightPage(desk: Desk, tool: ToolTab, item: Item, page: Int, maxWidth: Dp, maxHeight: Dp) {
    val source = item.source ?: return
    val colours = LocalColours.current
    val size = source.sizes[page]
    val gap = 28.dp
    val each = (maxWidth - gap) / 2
    val room = maxHeight - 30.dp
    val width = minOf(each.value - 20, room.value * size.width / size.height).coerceAtLeast(60f).dp
    val known = page in tool.found
    val isScan = tool.found[page] != null
    val corners = tool.cornersOf(page)
    var after by remember { mutableStateOf<Triple<Source, Int, Corners>?>(null) }
    LaunchedEffect(page, corners, known) {
        if (!known || corners.isWhole) return@LaunchedEffect
        delay(if (after == null) 0 else 180)
        val next = runCatching { desk.tools.trial(tool, item, page) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; return@LaunchedEffect }
        val old = after
        after = Triple(next, page, corners)
        if (old != null) { delay(400); withContext(Dispatchers.IO) { old.first.release(); old.first.file.delete() } }
    }
    DisposableEffect(Unit) { onDispose { after?.first?.let { it.release(); it.file.delete() } } }
    Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top) {
        Column(Modifier.width(each), horizontalAlignment = Alignment.CenterHorizontally) {
            Words("Now", Modifier.height(30.dp), weight = FontWeight.SemiBold)
            Box(Modifier.shadow(4.dp).placedAs(tool, width)) {
                SheetPicture(source, page, width)
                if (isScan && page !in tool.asIs) CornerFrame(tool, page, corners)
            }
        }
        Column(Modifier.width(each), horizontalAlignment = Alignment.CenterHorizontally) {
            Words("Afterwards", Modifier.height(30.dp), weight = FontWeight.SemiBold)
            val made = after?.takeIf { it.second == page && !corners.isWhole }
            if (!known) Quiet("Looking for the paper…")
            else if (corners.isWhole) Quiet(if (!isScan) "This page is not a scan. It stays as it is." else if (page in tool.asIs) "This page stays as it is." else "This page is straight already. Pull the corners if you want less of it.")
            else if (made != null) made.first.sizes[0].let { new -> SheetPicture(made.first, 0, minOf(each.value - 20, room.value * new.width / new.height).dp, Modifier.shadow(4.dp).semantics { contentDescription = "Page ${page + 1} afterwards" }) }
            else Box(Modifier.size(width, 10.dp).background(colours.surface))
        }
    }
}

@Composable
private fun BoxScope.CornerFrame(tool: ToolTab, page: Int, corners: Corners) {
    val line = LocalColours.current.accent
    val now by rememberUpdatedState(corners)
    var held by remember { mutableIntStateOf(-1) }
    Canvas(
        Modifier.matchParentSize().semantics { contentDescription = "Corners of the paper on page ${page + 1}" }.pointerHoverIcon(PointerIcon(Cursor(Cursor.CROSSHAIR_CURSOR)))
            .pullTo(page, { at, room -> held = now.all.indices.minBy { i -> hypot(now.all[i].x * room.width - at.x, now.all[i].y * room.height - at.y) } }, { by, room ->
                if (held >= 0) now.all[held].let { old -> now.with(held, At((old.x + by.x / room.width).coerceIn(-0.05f, 1.05f), (old.y + by.y / room.height).coerceIn(-0.05f, 1.05f))) }.let { if (it.isSound) tool.byHand[page] = it }
            }) { held = -1 }
    ) {
        val on = corners.all.map { Offset(it.x * size.width, it.y * size.height) }
        val frame = Path().apply { moveTo(on[0].x, on[0].y); on.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        val outside = Path().apply { addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }.let { all -> Path().apply { op(all, frame, androidx.compose.ui.graphics.PathOperation.Difference) } }
        drawPath(outside, Color.Black.copy(alpha = 0.45f))
        drawPath(frame, line, style = Stroke(2.dp.toPx()))
        on.forEachIndexed { i, at -> drawCircle(Color.White, (if (held == i) 9 else 7).dp.toPx(), at); drawCircle(line, (if (held == i) 9 else 7).dp.toPx(), at, style = Stroke(2.5.dp.toPx())) }
    }
}

@Composable
internal fun StraightSettings(tool: ToolTab) {
    val count = tool.current?.pages ?: 0
    val scans = tool.found.values.count { it != null }
    val changed = (0 until count).count { !tool.cornersOf(it).isWhole }
    if (tool.found.size < count) Words("Looked at ${tool.found.size} of $count pages", weight = FontWeight.SemiBold)
    else Words(if (scans == 0) "No scanned pages" else if (changed == 0) "Everything is straight" else if (changed == 1) "1 page gets straight" else "$changed pages get straight", weight = FontWeight.SemiBold)
    if (tool.found.size == count && scans in 1 until count) Note("${count - scans} ${if (count - scans == 1) "page has" else "pages have"} real text and ${if (count - scans == 1) "stays as it is" else "stay as they are"}.")
    if (tool.found.size == count && scans == 0) return Note("This tool is for scans and photos of pages. The pages in this PDF have real text, which is straight already.")
    Part { Option("Straighten and cut the edges off", "The lid, the table, dark borders", tool.cutEdges) { tool.cutEdges = true }; Option("Only straighten", "The page keeps its size", !tool.cutEdges) { tool.cutEdges = false } }
    val page = tool.page
    val found = tool.found[page] ?: return
    Part("Page ${page + 1}") {
        val turned = abs(found.degrees)
        val said = listOfNotNull(if (turned >= 0.05f) "It is turned by ${"%.1f".format(java.util.Locale.ENGLISH, turned)}°." else null, if (found.hasEdges) "The edges of the paper were found." else "The paper does not stand out from what is around it, so nothing is cut off by itself.")
        Note(if (page in tool.byHand) "You have set the corners yourself." else said.joinToString(" "))
        Note("Pull the corners in the picture if they are not right.")
        if (page in tool.byHand) Press("Back to what was found", height = 30.dp) { tool.byHand.remove(page) }
        Tick("Leave this page as it is", page in tool.asIs) { tool.asIs = if (it) tool.asIs + page else tool.asIs - page }
    }
}

// endregion

// region Halve pages

@Composable
internal fun HalvePage(tool: ToolTab, source: Source, page: Int, width: Dp) = Box(Modifier.shadow(4.dp).placedAs(tool, width)) {
    SheetPicture(source, page, width)
    val cut = tool.cuts[page] ?: return@Box
    val now by rememberUpdatedState(cut)
    val line = LocalColours.current.accent
    Canvas(
        Modifier.matchParentSize().semantics { contentDescription = "Where page ${page + 1} is cut" }.pointerHoverIcon(PointerIcon(Cursor(if (cut.across) Cursor.N_RESIZE_CURSOR else Cursor.E_RESIZE_CURSOR)))
            .pullTo(page, { at, room -> tool.cuts += page to now.copy(at = (if (now.across) at.y / room.height else at.x / room.width).coerceIn(0.05f, 0.95f)) }, { by, room ->
                tool.cuts += page to now.copy(at = (now.at + if (now.across) by.y / room.height else by.x / room.width).coerceIn(0.05f, 0.95f))
            }) {}
    ) {
        val from = if (cut.across) Offset(0f, cut.at * size.height) else Offset(cut.at * size.width, 0f)
        val to = if (cut.across) Offset(size.width, from.y) else Offset(from.x, size.height)
        drawLine(line, from, to, 3.dp.toPx())
        drawCircle(line, 13.dp.toPx(), Offset((from.x + to.x) / 2, (from.y + to.y) / 2))
        // Which half becomes which page.
        val first = tool.cuts.keys.count { it < page } + page + 1
        listOf(0, 1).forEach { half ->
            val middle = if (cut.across) Offset(size.width / 2, if (half == 0) from.y / 2 else (from.y + size.height) / 2) else Offset(if (half == 0) from.x / 2 else (from.x + size.width) / 2, size.height / 2)
            val number = first + if ((half == 0) == tool.otherFirst) 1 else 0
            drawCircle(Color.White.copy(alpha = 0.92f), 21.dp.toPx(), middle); drawCircle(line, 21.dp.toPx(), middle, style = Stroke(2.dp.toPx()))
            drawContext.canvas.nativeCanvas.let { canvas ->
                val font = org.jetbrains.skia.Font(org.jetbrains.skia.FontMgr.default.matchFamilyStyle("Segoe UI", org.jetbrains.skia.FontStyle.BOLD) ?: org.jetbrains.skia.FontMgr.default.matchFamilyStyle(null, org.jetbrains.skia.FontStyle.BOLD), 17.dp.toPx())
                val wide = font.measureTextWidth("$number")
                canvas.drawString("$number", middle.x - wide / 2, middle.y + 6.dp.toPx(), font, org.jetbrains.skia.Paint().apply { color = 0xFF111111.toInt() })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HalveSettings(tool: ToolTab) {
    val count = tool.current?.pages ?: 0
    val page = tool.page
    val cut = tool.cuts[page]
    Words(if (tool.cuts.isEmpty()) "No page is cut" else "$count ${if (count == 1) "page becomes" else "pages become"} ${count + tool.cuts.size}", size = 18, weight = FontWeight.Bold)
    if (tool.cuts.isEmpty()) Note("No page is wider than it is high. Cut this one all the same, or all of them.") else Note("Wide pages are cut where the two pages meet. Pull the line if it is not right.")
    Part("Page ${page + 1}") {
        Tick("Cut this page", cut != null) { tool.cuts = if (it) tool.cuts + (page to (tool.cuts.values.firstOrNull() ?: Halving())) else tool.cuts - page }
        if (cut != null) {
            FlowRow {
                Press("Left and right", if (!cut.across) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { tool.cuts += page to Halving() }
                Press("Top and bottom", if (cut.across) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { tool.cuts += page to Halving(across = true) }
            }
            if (tool.cuts.size > 1) Press("The same line on all that are cut", height = 32.dp) { tool.cuts = tool.cuts.mapValues { cut } }
        }
        if (tool.cuts.size < count) Press("Cut all pages", height = 32.dp) { tool.cuts = (0 until count).associateWith { tool.cuts[it] ?: cut ?: Halving() } }
    }
    val across = tool.cuts.values.firstOrNull()?.across == true
    Part("Which comes first") { Option(if (across) "The upper half" else "The left page", null, !tool.otherFirst) { tool.otherFirst = false }; Option(if (across) "The lower half" else "The right page", if (across) null else "Books that are read from right to left", tool.otherFirst) { tool.otherFirst = true } }
    Note("The other half is hidden on each page, not erased. Do not use this to hide something from others: that is what Redact is for.")
}

// endregion

// region Compare

private val ADDED = Color(0xFF2E9E4F)
private val GONE = Color(0xFFD8452F)
private val LOOKS = Color(0xFF2F6FE0)

private fun colourOf(kind: ChangeKind, isNew: Boolean) = if (kind == ChangeKind.LOOKS) LOOKS else if (isNew) ADDED else GONE

@Composable
internal fun ComparePages(desk: Desk, tool: ToolTab) = Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 8.dp, top = 14.dp), Arrangement.spacedBy(10.dp)) {
    listOf(0, 1).forEach { side ->
        val item = tool.items.getOrNull(side)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(38.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Words(if (side == 0) "Older" else "Newer", color = if (side == 0) GONE else ADDED, weight = FontWeight.Bold)
                Hint(item?.name ?: "") { Words(item?.name ?: "", weight = FontWeight.SemiBold) }
                Spacer(Modifier.weight(1f))
                if (item != null) IconPress(LightboxIcons.Close, "Take ${item.name} out", width = 28.dp, height = 28.dp, sign = 12.dp) { desk.tools.remove(tool, item); tool.comparison = null }
            }
            if (item == null) Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = 14.dp).border(2.dp, LocalColours.current.line, RoundedCornerShape(12.dp)), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Words("Drop the other version here", size = 16, weight = FontWeight.SemiBold); Press("Choose a PDF", Kind.MAIN) { desk.tools.pick(tool) }
            } else key(item) { Version(tool, item, side == 1, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Version(tool: ToolTab, item: Item, isNew: Boolean, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val source = item.source ?: return@BoxWithConstraints
    val state = rememberLazyListState()
    val width = maxWidth - 14.dp
    val comparison = tool.comparison
    val now = comparison?.changes?.getOrNull(tool.change)
    val marks = remember(comparison) { comparison?.changes.orEmpty().flatMapIndexed { i, change -> (if (isNew) change.new else change.old).map { Triple(it.page, i to change.kind, it.boxes) } }.groupBy { it.first } }
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(now) {
        if (now == null) return@LaunchedEffect
        val spot = (if (isNew) now.new else now.old).firstOrNull()
        val (page, top) = if (spot != null) spot.page to spot.boxes.minOf { it.top } else if (isNew) now.newAt else now.oldAt
        val size = source.sizes.getOrNull(page) ?: return@LaunchedEffect
        val high = with(density) { (width * (size.height / size.width)).toPx() }
        state.animateScrollToItem(page, (high * top - state.layoutInfo.viewportSize.height * 0.33f).roundToInt().coerceAtLeast(if (page == 0) 0 else -40))
    }
    LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(source.sizes) { page, size ->
            Box(Modifier.size(width, width * (size.height / size.width)).shadow(2.dp)) {
                SheetPicture(source, page, width)
                Canvas(Modifier.fillMaxSize()) {
                    marks[page].orEmpty().forEach { (_, which, boxes) ->
                        val colour = colourOf(which.second, isNew)
                        val on = which.first == tool.change
                        boxes.forEach { box ->
                            val at = Offset(box.left * this.size.width - 2, box.top * this.size.height - 1); val large = Size((box.right - box.left) * this.size.width + 4, (box.bottom - box.top) * this.size.height + 2)
                            drawRect(colour.copy(alpha = if (on) 0.3f else 0.2f), at, large)
                            if (on || which.second == ChangeKind.LOOKS) drawRect(colour, at, large, style = Stroke((if (on) 2.5f else 1f).dp.toPx()))
                        }
                    }
                }
            }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
}

@Composable
internal fun CompareSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    if (tool.items.size < 2) return Note("Choose two versions of the same PDF. Changed words are marked in both. Where the words are the same, pictures and lines are compared too.")
    Press("Swap older and newer", icon = LightboxIcons.Swap, modifier = Modifier.fillMaxWidth()) { desk.tools.swap(tool) }
    tool.problem?.let { return Words(it, color = colours.danger, lines = 4) }
    val comparison = tool.comparison ?: return Words("Comparing, ${((tool.items.last().share ?: 0f) * 100).roundToInt()}%", weight = FontWeight.SemiBold)
    val changes = comparison.changes
    Words(if (changes.isEmpty()) "No differences" else if (changes.size == 1) "1 change" else "${changes.size} changes", size = 18, weight = FontWeight.Bold)
    if (comparison.oldPages != comparison.newPages) Note("It had ${comparison.oldPages} pages, and has ${comparison.newPages} now.")
    if (comparison.unread > 0) Note("${comparison.unread} ${if (comparison.unread == 1) "page is a picture" else "pages are pictures"} without text. Only the look was compared there. “Read scans” makes the words comparable.")
    if (changes.isEmpty()) return Note(if (comparison.unread == comparison.newPages) "Both look the same." else "The words are the same in both, and the pages look the same.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconPress(LightboxIcons.Up, "Change before", width = 32.dp, height = 32.dp, sign = 14.dp, enabled = tool.change > 0) { tool.change-- }
        Words("${tool.change + 1} of ${changes.size}", Modifier.padding(horizontal = 8.dp), weight = FontWeight.SemiBold)
        IconPress(LightboxIcons.Down, "Next change", width = 32.dp, height = 32.dp, sign = 14.dp, enabled = tool.change < changes.lastIndex) { tool.change++ }
    }
    val state = rememberLazyListState()
    LaunchedEffect(tool.change) { if (state.layoutInfo.visibleItemsInfo.none { it.index == tool.change }) state.animateScrollToItem((tool.change - 1).coerceAtLeast(0)) }
    Box(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
        LazyColumn(Modifier.fillMaxWidth(), state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(changes) { i, change ->
                val on = i == tool.change
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) colours.hover else Color.Transparent).pressable { tool.change = i }.padding(horizontal = 10.dp, vertical = 7.dp), Arrangement.spacedBy(2.dp)) {
                    Row { Words(change.kind.title, Modifier.weight(1f), weight = FontWeight.SemiBold); Words("Page ${change.newAt.first + 1}", color = colours.muted) }
                    if (change.before.isNotEmpty()) Words(change.before, color = if (colours.isDark) Color(0xFFFF9A8A) else Color(0xFFB3301C), lines = if (on) 6 else 2)
                    if (change.after.isNotEmpty()) Words(change.after, color = if (colours.isDark) Color(0xFF7FDB9A) else Color(0xFF1D7A38), lines = if (on) 6 else 2)
                    if (change.kind == ChangeKind.LOOKS) Words("A picture or a line, see the blue frame", color = colours.muted, lines = 2)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().offset(x = 8.dp), style = bars())
    }
}

// endregion
