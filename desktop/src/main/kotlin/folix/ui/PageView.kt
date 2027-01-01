package folix.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import folix.PageLink
import folix.desk.Chosen
import folix.desk.Desk
import folix.desk.Layout
import folix.desk.Mode
import kotlinx.coroutines.withTimeoutOrNull
import folix.desk.Tab
import folix.doc.Box as PageBox
import folix.doc.Lettering
import folix.doc.Mark
import folix.doc.MarkKind
import folix.doc.PageRef
import folix.doc.PageTint
import folix.doc.Spot
import folix.doc.simplified
import kotlinx.coroutines.*
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.awt.Cursor
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The menu of the right mouse button, open at [at] in the window. */
class PageMenu(val tab: Tab, val page: PageRef, val spot: Spot, val at: Offset)

private val drawing = Dispatchers.IO.limitedParallelism(2)
private val tidying = CoroutineScope(SupervisorJob() + Dispatchers.Default)

private fun PageRef.bitmap(width: Int, height: Int): ImageBitmap? = source?.document?.draw(index, width, height, turn = turn) { pixels ->
    val bitmap = Bitmap()
    bitmap.installPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), pixels.getByteArray(0, width * height * 4), width * 4)
    bitmap.setImmutable()
    bitmap.asComposeImageBitmap()
}

/** The page itself in the screen's own dots. The last drawing stays until the next is ready. */
@Composable
private fun rememberPicture(tab: Tab, page: PageRef, width: Float, wait: Long): ImageBitmap? {
    val density = LocalDensity.current.density
    var picture by remember(page.id) { mutableStateOf<ImageBitmap?>(null) }
    val document = page.source?.document
    LaunchedEffect(document, page.index, page.turn, width, density, tab.redraw) {
        if (document == null) return@LaunchedEffect
        delay(if (picture != null) 20 else wait)
        val high = page.size.height / page.size.width
        val dots = minOf(width * density, sqrt(MOST / high))
        val next = withContext(drawing) {
            runCatching { page.source?.read(page.index); page.bitmap(dots.roundToInt().coerceAtLeast(1), (dots * high).roundToInt().coerceAtLeast(1)) }.getOrNull()
        } ?: return@LaunchedEffect
        picture.let { old -> picture = next; old?.let(::forget) }
    }
    DisposableEffect(page.id) { onDispose { picture?.let(::forget) } }
    return picture
}

/** Pictures of pages are large, and Java does not see how large. */
private fun forget(picture: ImageBitmap) { tidying.launch { delay(400); picture.asSkiaBitmap().close() } }

private const val MOST = 36_000_000f

/** Colours a page together with what is drawn on it, so that a highlight still lets the words through. */
fun Modifier.tinted(tint: PageTint): Modifier = tint.filter?.let(::tintedBy) ?: this

fun Modifier.tintedBy(filter: ColorFilter): Modifier {
    return drawWithContent {
        drawIntoCanvas { it.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { colorFilter = filter }) }
        drawContent()
        drawIntoCanvas { it.restore() }
    }
}

/** A page and its marks, to look at. [width] is in dp. */
@Composable
fun PagePicture(tab: Tab, page: PageRef, width: Dp, tint: PageTint = PageTint.WHITE, wait: Long = 60, without: String? = null, modifier: Modifier = Modifier, printed: Boolean = false, /** In place of what is drawn on it now. */ drawn: List<Mark>? = null) {
    val picture = rememberPicture(tab, page, width.value, wait)
    val measurer = rememberTextMeasurer(64)
    Box(modifier.size(width, width * (page.size.height / page.size.width)).tinted(tint).background(Color.White)) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) }
        val marks = drawn ?: tab.marks(page)
        if (marks.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
            val scale = size.width / page.size.width
            onFlatPage(page, scale) { marks.forEach { if (it.id != without && !(printed && it.kind == MarkKind.NOTE)) drawMark(it, scale, measurer) } }
        }
    }
}

/** A page to read and to write on. */
@Composable
fun PageView(desk: Desk, tab: Tab, index: Int, page: PageRef, width: Dp, onMenu: (PageMenu) -> Unit) {
    val colours = LocalColours.current
    val density = LocalDensity.current
    val scale = with(density) { width.toPx() } / page.size.width
    var live by remember(page.id) { mutableStateOf<Mark?>(null) }
    var cursor by remember { mutableStateOf(Cursor.DEFAULT_CURSOR) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val pinnable = androidx.compose.ui.layout.LocalPinnableContainer.current
    val measurer = rememberTextMeasurer(64)
    val typing = tab.typing?.takeIf { it.first == page.id }?.let { (_, id) -> tab.marks(page).firstOrNull { it.id == id } }
    LaunchedEffect(page.source, page.index) { delay(120); withContext(Dispatchers.IO) { runCatching { page.source?.text(page.index); page.source?.links(page.index) } } }

    Box(
        Modifier.size(width, width * (page.size.height / page.size.width)).semantics { contentDescription = "Page ${index + 1}" }
            .onPlacedInWindow { origin = it; tab.places[page.id] = Triple(it.x, it.y, scale) }
            .pointerHoverIcon(PointerIcon(Cursor(cursor)))
            .pointerInput(tab, page, scale) { hover(desk, tab, page, scale) { cursor = it } }
            .pointerInput(tab, page, scale) { mouse(desk, tab, page, scale, density.density, { pinnable?.pin() }, { live = it }) { spot, at -> onMenu(PageMenu(tab, page, spot, origin + at)) } }
    ) {
        PagePicture(tab, page, width, desk.store.settings.tint, without = typing?.takeIf { it.kind == MarkKind.TEXT }?.id)
        Canvas(Modifier.fillMaxSize()) {
            onFlatPage(page, scale) {
                val multiply = if (desk.store.settings.tint == PageTint.DARK) BlendMode.Screen else BlendMode.Multiply
                tab.search?.let { search ->
                    search.hits.forEachIndexed { i, hit -> if (hit.page == page.id) boxes(Tab.lines(page, hit.range), scale, if (i == search.current) Color(0xFFFFA53A) else Color(0xFFFFE96B), multiply) }
                }
                tab.spoken?.takeIf { it.page == page.id }?.let { boxes(Tab.lines(page, it.range), scale, Color(0xFFCFE0FF), multiply) }
                tab.chosenOn(page)?.let { boxes(Tab.lines(page, it), scale, if (desk.store.settings.tint == PageTint.DARK) Color(0xFF3A4C9C) else Color(0xFFB9C8FF), multiply) }
                live?.let { drawMark(it, scale, measurer) }
                val picked = tab.picked?.takeIf { it.first == page.id && tab.mode == Mode.ANNOTATE }?.second
                tab.marks(page).firstOrNull { it.id == picked && it.id != typing?.id }?.let { with(Grips) { draw(it, scale, density.density, colours.accentLine.takeIf { !colours.isDark } ?: Color(0xFF1B3FE0)) } }
            }
        }
        if (typing != null) if (typing.kind == MarkKind.NOTE) NoteCard(tab, page, typing, scale) else Typing(tab, page, typing, scale)
        if (desk.looksBack) tab.original(index)?.let { (then, marks) ->
            BoxWithConstraints(Modifier.fillMaxSize().background(desk.store.settings.tint.let { if (it == PageTint.WHITE) Color.White else colours.ground }), androidx.compose.ui.Alignment.Center) {
                // It may have had another shape.
                val fits = minOf(maxWidth, maxHeight * (then.size.width / then.size.height))
                key(then.id, then.source) { PagePicture(tab, then, fits, desk.store.settings.tint, wait = 0, drawn = marks) }
            }
        }
        tab.chosenAt?.takeIf { it.first == page.id && tab.chosen != null && !desk.looksBack }?.let { (_, at) -> ChosenBar(desk, tab, at, width) }
    }
}

/** What is done most with chosen words, where the mouse is. */
@Composable
private fun ChosenBar(desk: Desk, tab: Tab, at: Offset, room: Dp) {
    val density = LocalDensity.current
    var wide by remember { mutableIntStateOf(0) }
    fun mark(kind: MarkKind) { tab.markChosen(kind, desk.pens.value[kind]?.color ?: Desk.RED); desk.refocus++ }
    Card(
        Modifier.offset {
            val gap = 14.dp.roundToPx()
            val high = 44.dp.roundToPx()
            // Above the words, unless that is out of sight.
            val top = tab.chosenAt?.first?.let { tab.places[it] }?.second ?: 0f
            val above = at.y.toInt() - high - gap
            IntOffset((at.x.toInt() - wide / 2).coerceIn(0, maxOf(0, room.roundToPx() - wide)), if (top + above > (tab.view?.top ?: 0f)) above else at.y.toInt() + gap + 8.dp.roundToPx())
        }.onSizeChanged { wide = it.width }.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().takeIf { it.type == PointerEventType.Press }?.changes?.forEach { it.consume() } } }, 4.dp
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconPress(LightboxIcons.Copy, "Copy", "Ctrl C") { tab.chosen?.let { Sharing.copyText(desk, tab, it) }; tab.chosenAt = null; desk.refocus++ }
            IconPress(LightboxIcons.Highlighter, "Highlight", "Ctrl H") { mark(MarkKind.HIGHLIGHT) }
            IconPress(LightboxIcons.Underline, "Underline") { mark(MarkKind.UNDERLINE) }
            IconPress(LightboxIcons.Redact, "Redact") { desk.used(folix.desk.Tool.REDACT.name); desk.redactChosen(tab) }
        }
    }
}

private fun DrawScope.boxes(boxes: List<PageBox>, scale: Float, color: Color, blend: BlendMode) =
    boxes.forEach { drawRect(color, Offset((it.left - 0.5f) * scale, (it.top - 0.5f) * scale), Size((it.width + 1f) * scale, (it.height + 1f) * scale), blendMode = blend) }

// region The mouse

private suspend fun PointerInputScope.hover(desk: Desk, tab: Tab, page: PageRef, scale: Float, onCursor: (Int) -> Unit) = awaitPointerEventScope {
    while (true) {
        val event = awaitPointerEvent()
        if (event.type != PointerEventType.Move && event.type != PointerEventType.Enter) continue
        if (event.buttons.isPrimaryPressed) continue
        val at = page.toFlat(event.changes.first().position.let { Spot(it.x / scale, it.y / scale) })
        val reach = 5 * density / scale
        fun onText() = Tab.letterAt(page, at, reach / 2) != null
        onCursor(
            when {
                tab.mode == Mode.ANNOTATE && desk.stamp != null -> Cursor.CROSSHAIR_CURSOR
                tab.mode == Mode.ANNOTATE && desk.erasing -> Cursor.CROSSHAIR_CURSOR
                tab.mode == Mode.ANNOTATE && grip(tab, page, at, scale, density) != null -> Cursor.HAND_CURSOR
                tab.mode == Mode.ANNOTATE && desk.tool == null -> if (tab.marks(page).any { it.isAt(at, reach) }) Cursor.MOVE_CURSOR else if (onText()) Cursor.TEXT_CURSOR else Cursor.DEFAULT_CURSOR
                tab.mode == Mode.ANNOTATE && (desk.tool == MarkKind.TEXT || desk.tool == MarkKind.NOTE) -> Cursor.CROSSHAIR_CURSOR
                tab.mode == Mode.ANNOTATE && desk.tool!!.isOnText -> if (onText()) Cursor.TEXT_CURSOR else Cursor.CROSSHAIR_CURSOR
                tab.mode == Mode.ANNOTATE -> Cursor.CROSSHAIR_CURSOR
                noteAt(tab, page, at) != null || linkAt(page, at) != null -> Cursor.HAND_CURSOR
                onText() -> Cursor.TEXT_CURSOR
                else -> Cursor.DEFAULT_CURSOR
            }
        )
    }
}

private fun linkAt(page: PageRef, at: Spot): PageLink? = runCatching { page.source?.links(page.index)?.lastOrNull { at in it.box } }.getOrNull()

/** The words of a note under the mouse, by Folix or by another app. */
private fun noteAt(tab: Tab, page: PageRef, at: Spot): String? =
    tab.marks(page).lastOrNull { it.kind == MarkKind.NOTE && it.isAt(at, 2f) }?.id ?: tab.content.others(page).lastOrNull { it.subtype == 1 && at in it.box }?.let { "" }

private fun grip(tab: Tab, page: PageRef, at: Spot, scale: Float, density: Float): Int? {
    val (ref, mark) = tab.pickedMark() ?: return null
    if (ref.id != page.id) return null
    return Grips.of(mark, scale / density).indexOfFirst { hypot(it.x - at.x, it.y - at.y) < 10 * density / scale }.takeIf { it >= 0 }
}

/** The page at [spot] in the window, or the nearest one that is seen, and the place on it. */
private fun pageUnder(desk: Desk, tab: Tab, first: PageRef, spot: Offset): Pair<PageRef, Spot> {
    val view = tab.view
    val columns = if (desk.store.settings.twoPages) 2 else 1
    val rows = if (desk.store.settings.layout == Layout.FIT) tab.page / columns..tab.page / columns else tab.list.layoutInfo.visibleItemsInfo.let { seen -> if (seen.isEmpty()) IntRange.EMPTY else seen.first().index..seen.last().index }
    val near = rows.flatMap { row -> (row * columns until minOf((row + 1) * columns, tab.content.pages.size)).map { tab.content.pages[it] } }
    val best = near.mapNotNull { page -> tab.places[page.id]?.let { (x, y, scale) -> Triple(page, androidx.compose.ui.geometry.Rect(x, y, x + page.size.width * scale, y + page.size.height * scale), scale) } }
        .filter { (_, place) -> view == null || place.bottom > view.top && place.top < view.bottom }
        .minByOrNull { (_, place) -> hypot(maxOf(place.left - spot.x, spot.x - place.right, 0f), maxOf(place.top - spot.y, spot.y - place.bottom, 0f)) } ?: return first to tab.places[first.id]!!.let { (x, y, scale) -> first.toFlat(Spot((spot.x - x) / scale, (spot.y - y) / scale)) }
    val (page, place, scale) = best
    return page to page.toFlat(Spot((spot.x - place.left) / scale, (spot.y - place.top) / scale))
}

private suspend fun PointerInputScope.mouse(desk: Desk, tab: Tab, page: PageRef, scale: Float, density: Float, pin: () -> androidx.compose.ui.layout.PinnableContainer.PinnedHandle?, onLive: (Mark?) -> Unit, onMenu: (Spot, Offset) -> Unit) {
    var lastPress = 0L
    var lastAt = Offset.Zero
    var clicks = 0
    awaitEachGesture {
        val event = awaitPointerEvent()
        if (event.type != PointerEventType.Press) return@awaitEachGesture
        val down = event.changes.first()
        if (down.isConsumed) return@awaitEachGesture
        fun flat(at: Offset) = page.toFlat(Spot(at.x / scale, at.y / scale))
        val start = flat(down.position)
        val reach = 5 * density / scale
        val index = tab.content.pages.indexOfFirst { it.id == page.id }
        if (index >= 0) tab.page = index
        if (event.buttons.isSecondaryPressed) {
            down.consume()
            tab.marks(page).lastOrNull { it.isAt(start, reach) }?.let { tab.picked = page.id to it.id; if (tab.mode == Mode.READ) tab.mode = Mode.ANNOTATE }
            // What was chosen stays, if the mouse is on it.
            val chosen = tab.chosenOn(page)
            val letter = Tab.letterAt(page, start, reach)
            if (chosen == null || letter == null || letter !in chosen) tab.chosen = letter?.takeIf { tab.picked == null }?.let { Tab.wordAt(page, it) }?.let { Chosen(page.id, it.first, it.last + 1) }
            tab.chosenAt = null
            onMenu(start, down.position)
            return@awaitEachGesture
        }
        if (!event.buttons.isPrimaryPressed) return@awaitEachGesture
        down.consume()
        clicks = if (down.uptimeMillis - lastPress < 400 && (down.position - lastAt).getDistance() < 5 * density) clicks + 1 else 1
        lastPress = down.uptimeMillis
        lastAt = down.position
        tab.typing = null
        val shift = event.keyboardModifiers.isShiftPressed

        /** Follows the mouse until it is let go. */
        suspend fun AwaitPointerEventScope.follow(onMove: (Spot, Boolean) -> Unit) {
            while (true) {
                val next = awaitPointerEvent()
                val change = next.changes.firstOrNull { it.id == down.id } ?: break
                if (change.positionChanged()) onMove(flat(change.position), next.keyboardModifiers.isShiftPressed)
                change.consume()
                if (!change.pressed) break
            }
        }

        suspend fun AwaitPointerEventScope.chooseText(letter: Int?) {
            val old = tab.chosen
            tab.chosenAt = null
            when {
                letter == null -> tab.chosen = null
                shift && old != null -> Tab.caretAt(page, start, reach)?.let { tab.chosen = old.copy(to = it, end = page.id) }
                clicks == 2 -> Tab.wordAt(page, letter).let { tab.chosen = Chosen(page.id, it.first, it.last + 1) }
                clicks >= 3 -> Tab.lineAt(page, letter).let { tab.chosen = Chosen(page.id, it.first, it.last + 1) }
                else -> tab.chosen = null
            }
            val from = if (shift && old != null) old.from else Tab.caretAt(page, start, reach * 6)
            if (from == null || clicks > 1) { follow { _, _ -> }; if (tab.chosen != null) tab.chosenAt = page.id to down.position; return }
            val anchor = if (shift && old != null) old.page else page.id
            var last = down.position
            fun choose() {
                // In the window, because the mouse may be on another page by now.
                val (left, top) = tab.places[page.id] ?: return
                val spot = Offset(left, top) + last
                val (on, at) = pageUnder(desk, tab, page, spot)
                Tab.caretAt(on, at, 4000f)?.let { if (it != from || on.id != anchor) tab.chosen = Chosen(anchor, from, it, on.id) }
            }
            // The page it began on has to stay, even when it is scrolled away.
            val held = pin()
            try {
                while (true) {
                    val next = withTimeoutOrNull(16) { awaitPointerEvent() }
                    if (next == null) {
                        // Held beyond the edge, the pages move on.
                        val view = tab.view ?: continue
                        val y = (tab.places[page.id] ?: continue).second + last.y
                        val beyond = if (y < view.top + 12 * density) y - view.top - 12 * density else if (y > view.bottom - 12 * density) y - view.bottom + 12 * density else 0f
                        if (beyond != 0f && desk.store.settings.layout == Layout.SCROLL && (last - down.position).getDistance() > 8 * density) {
                            val before = tab.places[page.id]!!.second
                            tab.list.dispatchRawDelta((beyond * 0.25f).coerceIn(-40f * density, 40f * density))
                            // The mouse has not moved, but the page under it has.
                            withTimeoutOrNull(1) { awaitPointerEvent() }
                            last = last.copy(y = last.y - ((tab.places[page.id]?.second ?: before) - before))
                            choose()
                        }
                        continue
                    }
                    val change = next.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.position != last) { last = change.position; choose() }
                    change.consume()
                    if (!change.pressed) break
                }
            } finally { held?.release() }
            if (tab.chosen != null) tab.chosenAt = tab.places[page.id]?.let { (left, top) ->
                val (on, _) = pageUnder(desk, tab, page, Offset(left, top) + last)
                tab.places[on.id]?.let { (x, y) -> on.id to Offset(left + last.x - x, top + last.y - y) }
            }
        }

        if (tab.mode != Mode.ANNOTATE) {
            val note = noteAt(tab, page, start)
            if (note != null) {
                if (note.isNotEmpty()) tab.typing = page.id to note
                else tab.content.others(page).last { it.subtype == 1 && start in it.box }.let { desk.ask = folix.desk.Ask.Text("Note on page ${index + 1}", it.contents) }
                return@awaitEachGesture
            }
            val link = linkAt(page, start)
            if (link != null && !shift) {
                var moved = false
                follow { at, _ -> if (hypot(at.x - start.x, at.y - start.y) > reach) moved = true }
                if (!moved) desk.follow(tab, page, link)
                return@awaitEachGesture
            }
            chooseText(Tab.letterAt(page, start, reach))
            return@awaitEachGesture
        }

        tab.chosen = null
        desk.stamp?.let { stamp ->
            // A page that was turned gets its stamps upright.
            val box = stamp.extent
            val placed = stamp.moved(start - box.middle).copy(turn = -90f * page.turn, id = java.util.UUID.randomUUID().toString())
            tab.add(page, placed)
            tab.picked = page.id to placed.id
            desk.stamp = null
            desk.tool = null
            follow { _, _ -> }
            return@awaitEachGesture
        }
        if (desk.erasing) {
            var begun = false
            fun erase(at: Spot) {
                val gone = tab.marks(page).filter { it.isAt(at, reach) }
                val other = tab.content.others(page).filter { it.subtype != 1 && at in it.box || it.subtype == 1 && at in it.box }
                if (gone.isEmpty() && other.isEmpty()) return
                var next = tab.content.with(page, tab.marks(page) - gone.toSet())
                other.forEach { next = next.without(page, it.index) }
                if (begun) tab.adjust(next) else tab.change(next)
                begun = true
            }
            erase(start)
            follow { at, _ -> erase(at) }
            return@awaitEachGesture
        }
        val grip = grip(tab, page, start, scale, density)
        if (grip != null) {
            val mark = tab.pickedMark()!!.second
            tab.change(tab.content.with(page, tab.marks(page)))
            follow { at, held ->
                val next = if (grip == 4) {
                    val angle = Math.toDegrees(atan2(at.y - mark.extent.middle.y, at.x - mark.extent.middle.x).toDouble()).toFloat() + 90f
                    // It likes to stand straight.
                    val straight = (angle / 45f).roundToInt() * 45f
                    mark.copy(turn = if (held || kotlin.math.abs(angle - straight) < 3f) straight else angle)
                } else Grips.pull(mark, grip, at, free = !held)
                tab.replace(page, next, step = false)
            }
            return@awaitEachGesture
        }
        val tool = desk.tool
        val under = tab.marks(page).lastOrNull { it.isAt(start, reach) }
        if (under != null && (tool == null || under.kind == tool && (tool == MarkKind.TEXT || tool == MarkKind.NOTE) || tab.picked == page.id to under.id)) {
            if (clicks == 2 && under.kind == MarkKind.TEXT || tool == MarkKind.TEXT && under.kind == MarkKind.TEXT) {
                tab.picked = null
                tab.change(tab.content.with(page, tab.marks(page)))
                tab.typing = page.id to under.id
                follow { _, _ -> }
                return@awaitEachGesture
            }
            tab.picked = page.id to under.id
            var begun = false
            follow { at, _ ->
                if (!begun && hypot(at.x - start.x, at.y - start.y) < 3 * density / scale || under.kind.isOnText) return@follow
                if (!begun) tab.change(tab.content.with(page, tab.marks(page)))
                begun = true
                tab.replace(page, under.moved(at - start), step = false)
            }
            if (!begun && under.kind == MarkKind.NOTE) tab.typing = page.id to under.id
            return@awaitEachGesture
        }
        tab.picked = null
        val pen = desk.pen
        when {
            tool == null -> chooseText(Tab.letterAt(page, start, reach))
            tool == MarkKind.TEXT -> {
                val mark = Mark(MarkKind.TEXT, pen.color, box = Lettering.textBox("", pen.width, Spot(start.x, start.y - pen.width * 0.7f)), size = pen.width, turn = 0f)
                tab.add(page, mark)
                follow { _, _ -> }
                tab.typing = page.id to mark.id
            }
            tool == MarkKind.NOTE -> {
                val mark = Mark(MarkKind.NOTE, pen.color, box = PageBox(start.x - Mark.NOTE / 2, start.y - Mark.NOTE / 2, start.x + Mark.NOTE / 2, start.y + Mark.NOTE / 2))
                tab.add(page, mark)
                follow { _, _ -> }
                tab.typing = page.id to mark.id
            }
            tool.isOnText && Tab.letterAt(page, start, reach) != null -> {
                val from = Tab.caretAt(page, start, reach)!!
                var mark: Mark? = null
                fun choose(range: IntRange) { mark = Tab.lines(page, range).takeIf { it.isNotEmpty() }?.let { Mark(tool, pen.color, boxes = it, text = "") }; onLive(mark) }
                if (clicks == 2) choose(Tab.wordAt(page, Tab.letterAt(page, start, reach)!!)) else if (clicks >= 3) choose(Tab.lineAt(page, Tab.letterAt(page, start, reach)!!))
                follow { at, _ -> Tab.caretAt(page, at, 2000f)?.let { choose(minOf(from, it) until maxOf(from, it)) } }
                onLive(null)
                mark?.let { tab.add(page, it) }
            }
            else -> {
                // Where there is no text, as on a scan, the highlighter draws and the lines are lines.
                val kind = when (tool) { MarkKind.HIGHLIGHT -> MarkKind.HIGHLIGHTER; MarkKind.UNDERLINE, MarkKind.STRIKE -> MarkKind.LINE; else -> tool }
                val points = mutableListOf(start)
                var mark = Mark(kind, pen.color, pen.width, points.toList())
                onLive(mark.takeIf { kind.isDrawn })
                follow { at, held ->
                    if (kind.isDrawn) {
                        if (held) { while (points.size > 1) points.removeAt(points.lastIndex) }
                        points += at
                    } else {
                        points.clear()
                        points += listOf(start, if (held) even(kind, start, at) else at)
                    }
                    mark = mark.copy(points = points.toList())
                    onLive(mark)
                }
                onLive(null)
                if (kind.isDrawn) tab.add(page, mark.copy(points = simplified(points)))
                else if (points.size == 2 && hypot(points[1].x - start.x, points[1].y - start.y) > 3f) {
                    tab.add(page, mark)
                    tab.picked = page.id to mark.id
                }
            }
        }
    }
}

/** With Shift held: squares, circles, and lines at neat angles. */
private fun even(kind: MarkKind, from: Spot, to: Spot): Spot {
    val dx = to.x - from.x
    val dy = to.y - from.y
    if (kind == MarkKind.RECTANGLE || kind == MarkKind.ELLIPSE) {
        val side = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
        return Spot(from.x + if (dx < 0) -side else side, from.y + if (dy < 0) -side else side)
    }
    val length = hypot(dx, dy)
    val angle = Math.toRadians((Math.toDegrees(atan2(dy, dx).toDouble()) / 15).roundToInt() * 15.0)
    return Spot(from.x + length * kotlin.math.cos(angle).toFloat(), from.y + length * kotlin.math.sin(angle).toFloat())
}

// endregion

// region Typing on the page

/** Letters right on the page, as they will be. */
@Composable
private fun Typing(tab: Tab, page: PageRef, mark: Mark, scale: Float) {
    val density = LocalDensity.current
    val focus = remember { FocusRequester() }
    var had by remember { mutableStateOf(false) }
    val box = page.toShown(mark.box ?: return)
    val size = mark.size * scale / density.density
    LaunchedEffect(mark.id) { focus.requestFocus() }
    DisposableEffect(mark.id) { onDispose { finishTyping(tab, page, mark.id) } }
    // A field needs a little more room than its letters, or the last one wraps.
    BasicTextField(
        mark.text, { typed -> tab.marks(page).firstOrNull { it.id == mark.id }?.let { now -> tab.replace(page, now.copy(text = typed, box = Lettering.textBox(typed, now.size, Spot(now.box!!.left, now.box.top))), step = false) } },
        Modifier.offset { IntOffset((box.left * scale).roundToInt(), (box.top * scale).roundToInt()) }.requiredWidth(((box.width * scale) / density.density + size * 2).dp).wrapContentSize(androidx.compose.ui.Alignment.TopStart, unbounded = true)
            .drawBehindFrame(Color(0xFF1B3FE0)).focusRequester(focus).onFocusChanged { if (it.isFocused) had = true else if (had && tab.typing?.second == mark.id) tab.typing = null }
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && (it.key == Key.Escape || it.key == Key.Enter && it.isCtrlPressed)) { tab.typing = null; true } else false },
        textStyle = TextStyle(Color(mark.color), (size / density.fontScale).sp, fontFamily = Onest, lineHeight = Mark.LINE_HEIGHT.em), cursorBrush = SolidColor(Color(0xFF1B3FE0))
    )
}

private fun Modifier.drawBehindFrame(color: Color) = drawWithContent {
    drawContent()
    drawRect(color, Offset(-4.dp.toPx(), -2.dp.toPx()), Size(size.width + 8.dp.toPx(), size.height + 4.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
}

/** Text without letters is not worth a step. */
private fun finishTyping(tab: Tab, page: PageRef, id: String) {
    val mark = tab.marks(page).firstOrNull { it.id == id } ?: return
    if (mark.text.isBlank()) tab.adjust(tab.content.with(page, tab.marks(page) - mark))
}

@Composable
private fun NoteCard(tab: Tab, page: PageRef, mark: Mark, scale: Float) {
    val colours = LocalColours.current
    val focus = remember { FocusRequester() }
    var typed by remember(mark.id) { mutableStateOf(mark.text) }
    val box = page.toShown(mark.box ?: return)
    LaunchedEffect(mark.id) { focus.requestFocus() }
    DisposableEffect(mark.id) {
        onDispose {
            val now = tab.marks(page).firstOrNull { it.id == mark.id }
            if (now != null) if (typed.isBlank()) tab.adjust(tab.content.with(page, tab.marks(page) - now)) else if (typed != now.text) { if (now.text.isEmpty()) tab.replace(page, now.copy(text = typed), step = false) else tab.replace(page, now.copy(text = typed)) }
        }
    }
    val left = if (box.middle.x > page.size.width * 0.6f) box.left * scale - with(LocalDensity.current) { 268.dp.toPx() } else (box.right + 4) * scale
    Card(Modifier.offset { IntOffset(left.roundToInt(), (box.top * scale).roundToInt()) }.requiredWidth(260.dp).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }, 12.dp) {
        BasicTextField(
            typed, { typed = it }, Modifier.fillMaxWidth().heightIn(72.dp, 220.dp).focusRequester(focus).semantics { contentDescription = "Note" }
                .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && (it.key == Key.Escape || it.key == Key.Enter && it.isCtrlPressed)) { tab.typing = null; true } else false },
            textStyle = letters(colours.ink, 14), cursorBrush = SolidColor(colours.accentLine), decorationBox = { inner -> if (typed.isEmpty()) Words("Write a note", color = colours.muted, size = 14); inner() }
        )
        Row(Modifier.fillMaxWidth(), Arrangement.End) {
            Press("Delete", Kind.DANGER, height = 32.dp) { typed = ""; tab.typing = null }
            Press("Done", Kind.CHOSEN, height = 32.dp) { tab.typing = null }
        }
    }
}

// endregion
