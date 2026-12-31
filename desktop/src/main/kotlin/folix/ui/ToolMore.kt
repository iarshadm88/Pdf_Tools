package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import folix.AppFiles
import folix.desk.*
import folix.doc.Source
import folix.edit.*
import folix.tools.*
import folix.tools.studio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Cursor
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

private val Blue = Color(0xFF1B3FE0)

@Composable
private fun Part(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) { if (title != null) Words(title, weight = FontWeight.SemiBold); content() }

@Composable
private fun Note(text: String, indent: Boolean = false) = Words(text, if (indent) Modifier.padding(start = 34.dp) else Modifier, LocalColours.current.muted, lines = 7)

/** A page that can be scrolled, at a size at which its letters can be read. */
@Composable
internal fun Sheet(roomWide: Dp, roomHigh: Dp, shape: Float, least: Dp, scroll: ScrollState = rememberScrollState(), content: @Composable BoxScope.(Dp, Dp) -> Unit) {
    val width = minOf(roomWide - 16.dp, maxOf(roomHigh * shape, least))
    val height = width / shape
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(scroll), if (height < roomHigh) Alignment.Center else Alignment.TopCenter) { Box(Modifier.size(width, height).shadow(4.dp).background(Color.White)) { content(width, height) } }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

// region Edit text

private fun Offset.on(size: Size) = Offset(x * size.width, y * size.height)

/** The area of a line from character [from] up to [to], with a little air. */
private fun LineOnPage.area(from: Int, to: Int, size: Size, air: Float = 0f): Path {
    val a = spots[from].on(size)
    val b = spots[to].on(size)
    val up = up.on(size)
    val run = Offset(-up.y, up.x).let { if (it.getDistance() > 0f) it / it.getDistance() * air else Offset.Zero }
    return Path().apply {
        (a - up * 0.32f - run).let { moveTo(it.x, it.y) }
        listOf(b - up * 0.32f + run, b + up * 1.12f + run, a + up * 1.12f - run).forEach { lineTo(it.x, it.y) }
        close()
    }
}

/** Puts what was typed into the PDF. What does not fit stays open, with a word about why. */
internal fun finishTyping(desk: Desk, tool: ToolTab, then: () -> Unit = {}) {
    val typing = tool.typing ?: return then()
    val edit = tool.edit ?: return
    if (typing.finished) return
    if (!typing.changed) { tool.typing = null; return then() }
    typing.finished = true
    desk.scope.launch {
        try {
            val (changes, more) = typing.changes()
            withContext(Dispatchers.IO) { edit.change(EditSession.Step(typing.page, changes, more, typing.hold)) }
            tool.edits++
            then()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            typing.finished = false
            desk.message = e.message
        }
    }
}

internal fun undoEdit(desk: Desk, tool: ToolTab, redo: Boolean) {
    val edit = tool.edit ?: return
    if (tool.typing != null) { tool.typing = null; return }
    desk.scope.launch { withContext(Dispatchers.IO) { if (redo) edit.redo() else edit.undo() }?.let { tool.page = it; tool.edits++ } }
}

/** The page with its own text ready to be changed: click into a line and type. */
@Composable
internal fun EditPage(desk: Desk, tool: ToolTab, item: Item, page: Int, roomWide: Dp, roomHigh: Dp) {
    val edit = tool.edit ?: return
    val shape = item.source!!.sizes[page].let { it.width / it.height }
    val density = LocalDensity.current
    // The picture and the lines of the same moment.
    class Shown(val page: Int, val picture: BufferedImage, val image: ImageBitmap, val lines: List<LineOnPage>)
    var shown by remember(edit) { mutableStateOf<Shown?>(null) }
    val width = minOf(roomWide - 16.dp, maxOf(roomHigh * shape, 760.dp))
    val dots = with(density) { width.toPx() }
    LaunchedEffect(edit, page, tool.edits, dots) {
        val next = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(desk.copies, "edit-${System.nanoTime()}.pdf")
                edit.page(page, file)
                val picture = folix.Pdfium.open(file, item.input.password).use { it.image(0, dots.roundToInt(), (dots / shape).roundToInt()) }
                file.delete()
                Shown(page, picture, picture.toComposeImageBitmap(), edit.lines(page))
            }
        }
        next.onSuccess { shown = it; if (tool.typing?.finished == true || tool.typing?.page != page) tool.typing = null }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; /* Closed while it was drawn: nobody waits for it. */ if (tool.edit === edit && tool in desk.tools.open) desk.message = "This page cannot be read: ${it.message}" }
    }
    Sheet(roomWide, roomHigh, shape, 760.dp) { wide, _ ->
        val now = shown?.takeIf { it.page == page }
        val size = Size(dots, dots / shape)
        val trying = tool.typing?.takeIf { it.page == page }?.live?.image
        if (now != null) Image(trying ?: now.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium)
        val lines = now?.lines.orEmpty()
        val picking = remember(lines, size) { TextPicking(lines, size) }
        val reach = with(density) { 8.dp.toPx() }
        var from by remember { mutableStateOf<Offset?>(null) }
        var at by remember { mutableStateOf(Offset.Zero) }
        /** What was pulled over. */
        fun pulled(): TextPick? {
            val start = from ?: return null
            if ((at - start).getDistance() < reach) return null
            val whole = picking.stretchAt(start, reach * 3) ?: return null
            val caret = picking.caretIn(whole, start, reach * 3) ?: return null
            val text = lines.first { it.number == whole.from.line }.text
            val one = whole.copy(from = TextSpot(whole.from.line, caret.coerceAtMost(text.length - 1)), to = TextSpot(whole.from.line, (caret + 1).coerceAtMost(text.length)), caret = null)
            val on = picking.moved(one, false, at)
            return if (on !== one && on != one) on else picking.moved(one.copy(to = TextSpot(whole.from.line, caret.coerceAtLeast(1))), true, at)
        }
        fun begin(pick: TextPick, caret: Int?) {
            val rows = picking.rows(pick)
            val first = rows.firstOrNull() ?: return
            desk.scope.launch {
                val look = withContext(Dispatchers.IO) { edit.look(page, first.line.number, first.from, first.to) } ?: return@launch
                val typing = Typing(page, rows, look, caret)
                typing.own = withContext(Dispatchers.IO) { if (typing.lacksFont) desk.tools.fonts.fileOf(look.font.name) else null }
                typing.ownName = typing.own?.let { look.font.name.let(FontNames::shown) }
                tool.typing = typing
            }
        }
        val onText = remember(picking, at) { picking.stretchAt(at, reach) != null }
        Canvas(
            Modifier.fillMaxSize().placedAs(tool, wide).semantics { contentDescription = "Page ${page + 1}. Click a line to change it." }
                .pointerHoverIcon(PointerIcon(Cursor(if (onText) Cursor.TEXT_CURSOR else Cursor.DEFAULT_CURSOR)))
                .pointerMoves { at = it }
                .pullTo(picking, { spot, _ -> from = spot; at = spot }, { _, _ -> }) {
                    val pick = pulled()
                    val start = from
                    from = null
                    if (now == null || start == null) return@pullTo
                    val click = if (pick == null) picking.stretchAt(start, reach) else null
                    finishTyping(desk, tool) {
                        if (pick != null) begin(pick, null)
                        else if (click != null) begin(click, picking.caretIn(click, start, reach * 2) ?: click.caret)
                    }
                    desk.refocus++
                }
        ) {
            if (tool.typing != null) return@Canvas
            val over = picking.stretchAt(at, reach)
            lines.forEach { line -> line.stretches.filter { range -> range.any { line.text[it].isLetterOrDigit() } }.forEach { range -> drawPath(line.area(range.first, range.last + 1, size, 2f), Blue.copy(alpha = if (over != null && over.from == TextSpot(line.number, range.first)) 0.16f else 0.06f)) } }
            if (from != null) pulled()?.let(picking::rows)?.forEach { drawPath(it.line.area(it.from, it.to, size), Blue.copy(alpha = 0.3f)) }
        }
        val typing = tool.typing?.takeIf { it.page == page }
        if (typing != null) key(typing) { TypingField(desk, tool, typing, now?.picture, now?.lines.orEmpty(), size) }
        else if (now != null && picking.isEmpty) Box(Modifier.align(Alignment.TopCenter).padding(12.dp)) { Card(padding = 12.dp) { Words("There is no text on this page, only a picture of it. Read scans makes it searchable, but does not let you change it.", Modifier.widthIn(max = 420.dp), lines = 3) } }
    }
}

/** The paper and the letters of a drawn line. */
private fun coloursOf(picture: BufferedImage?, line: LineOnPage, from: Int, to: Int): Pair<Color, Color> {
    if (picture == null) return Color.White to Color.Black
    val box = line.area(from, to, Size(picture.width.toFloat(), picture.height.toFloat())).getBounds()
    val left = box.left.toInt().coerceIn(0, picture.width - 1)
    val top = box.top.toInt().coerceIn(0, picture.height - 1)
    val wide = ceil(box.width).toInt().coerceIn(1, picture.width - left)
    val high = ceil(box.height).toInt().coerceIn(1, picture.height - top)
    val pixels = picture.getRGB(left, top, wide, high, null, 0, wide)
    val paper = pixels.toList().groupingBy { it }.eachCount().maxBy { it.value }.key
    fun off(a: Int) = listOf(0, 8, 16).sumOf { abs((a shr it and 0xFF) - (paper shr it and 0xFF)) }
    return Color(paper or -0x1000000) to Color(pixels.maxBy(::off) or -0x1000000)
}

/** The text field in the place of the text, as large and as wide as the text itself. */
@Composable
private fun BoxScope.TypingField(desk: Desk, tool: ToolTab, typing: Typing, picture: BufferedImage?, lines: List<LineOnPage>, size: Size) {
    val density = LocalDensity.current
    val line = typing.rows.first().line
    val look = typing.look
    val (paper, ink) = remember { coloursOf(picture, line, typing.start, typing.end) }
    val family = remember(typing.own, look.face) { runCatching { FontFamily(Font(typing.own ?: File(AppFiles.installed, "text_faces/${look.face}.ttf"))) }.getOrDefault(FontFamily.Default) }
    val measurer = rememberTextMeasurer()
    val base = TextStyle(ink, with(density) { (look.size * size.width).toSp() }, fontFamily = family, lineHeight = if (typing.single) TextUnit.Unspecified else with(density) { (look.step * size.width).toSp() })
    fun widthOf(text: String, style: TextStyle) = measurer.measure(AnnotatedString(text), style, softWrap = false).size.width.toFloat()
    // As wide as the original, whatever small difference there is between the fonts.
    val old = (line.spots[typing.end].on(size) - line.spots[typing.start].on(size)).getDistance()
    val match = remember(family, size) { val plain = widthOf(line.text.substring(typing.start, typing.end), base); if (plain > 0f && old > 0f) (old / plain).coerceIn(0.6f, 1.6f) else 1f }
    val natural = remember(typing.value.text, family, size) { widthOf(typing.value.text, base.copy(textGeometricTransform = TextGeometricTransform(match))) }
    val hold = typing.hold ?: look.hold
    val room = when (hold) {
        Hold.LEFT -> look.right * size.width
        Hold.RIGHT -> look.left * size.width + old
        Hold.MIDDLE -> old + 2 * minOf(look.left * size.width, look.right * size.width - old)
        Hold.BOTH -> old * 1.03f
    }.coerceAtLeast(old)
    val fit = if (typing.single && natural > room) room / natural else 1f
    SideEffect { typing.fit = fit }
    val style = base.copy(textGeometricTransform = TextGeometricTransform(match * fit.coerceAtLeast(LineEditor.NARROWEST)))
    val laid = remember(typing.value.text, fit, family, size) { measurer.measure(AnnotatedString(typing.value.text), style, softWrap = false) }
    val slack = with(density) { 3.dp.toPx() }
    val width = laid.size.width + slack
    val height = laid.size.height.toFloat()
    val foot = laid.firstBaseline
    val shift = when (hold) { Hold.RIGHT -> old - laid.size.width; Hold.MIDDLE -> (old - laid.size.width) / 2f; else -> 0f }
    val at = remember(size) {
        val up = line.up.on(size)
        val run = Offset(-up.y, up.x)
        val start = line.spots[typing.start].on(size)
        if (typing.single || run.getDistance() == 0f) start else { val unit = run / run.getDistance(); start + unit * typing.rows.minOf { (it.line.spots.first().on(size) - start).let { by -> by.x * unit.x + by.y * unit.y } } }
    }
    val turn = remember { line.up.on(size).let { Math.toDegrees(atan2(it.x, -it.y).toDouble()).toFloat() } }
    // What is typed is put into a copy of the page at once, and that is what is shown: the PDF's own letters, just as they will be.
    LaunchedEffect(typing, size) {
        var rehearsal: Rehearsal? = null
        snapshotFlow { Triple(typing.value.text, typing.hold, typing.own) }.collectLatest { (text, hold, _) ->
            if (text == typing.before && hold == null) {
                typing.problem = null
                typing.live = LiveWords.of(typing, text, lines, size)?.let { Typing.Live(it, null) }
                return@collectLatest
            }
            val next = withContext(Dispatchers.IO) {
                runCatching {
                    val page = rehearsal ?: tool.edit!!.rehearsal(typing.page).also { rehearsal = it }
                    val (changes, more) = typing.changes(text)
                    val seen = page.tried(changes, more, hold, size.width.roundToInt(), size.height.roundToInt())
                    LiveWords.of(typing, text, seen.lines, size)?.let { Typing.Live(it, seen.picture.toComposeImageBitmap()) }
                }
            }
            if (typing.finished) return@collectLatest
            next.onSuccess { typing.live = it; typing.problem = null }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; typing.live = null; typing.problem = (it as? java.io.IOException)?.message }
        }
    }
    val live = typing.live
    if (live == null) Canvas(Modifier.matchParentSize()) { typing.rows.forEach { row -> drawPath(row.line.area(if (typing.single) typing.start else 0, if (typing.single) typing.end else row.line.text.length, size, 1.dp.toPx()), paper) } }
    val focus = remember { FocusRequester() }
    val marked = remember(typing, live != null) {
        VisualTransformation { text ->
            val end = (text.length - typing.tail.length).coerceAtLeast(typing.head.length)
            TransformedText(AnnotatedString(text.text, listOf(AnnotatedString.Range(SpanStyle(background = if (typing.live != null) Color.Transparent else Blue.copy(alpha = 0.10f)), typing.head.length, end))), OffsetMapping.Identity)
        }
    }
    LaunchedEffect(typing) { delay(20); runCatching { focus.requestFocus() } }
    DisposableEffect(typing) { desk.fieldFocused = true; onDispose { desk.fieldFocused = false; desk.refocus++ } }
    val choice = if (live != null) TextSelectionColors(Color.Transparent, Color.Transparent) else TextSelectionColors(Blue, Blue.copy(alpha = 0.3f))
    CompositionLocalProvider(LocalTextSelectionColors provides choice) { Box(Modifier.layout { measurable, _ ->
        val field = measurable.measure(Constraints.fixed(ceil(width).toInt().coerceAtLeast(4), ceil(height).toInt().coerceAtLeast(4)))
        layout(0, 0) {
            // The start of the text's foot stays on its spot, whatever the size and the angle.
            field.placeWithLayer(0, 0) {
                transformOrigin = TransformOrigin(-shift / field.width, foot / field.height)
                translationX = at.x + shift
                translationY = at.y - foot
                rotationZ = turn
            }
        }
    }) {
        BasicTextField(
            typing.value, { if (!typing.finished) typing.offer(it) },
            Modifier.fillMaxSize().focusRequester(focus).semantics { contentDescription = "The words of this line" }.onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) false else when {
                    it.key == Key.Escape -> { tool.typing = null; true }
                    it.key in listOf(Key.Enter, Key.NumPadEnter) && (typing.single || it.isCtrlPressed) -> { finishTyping(desk, tool); true }
                    else -> false
                }
            },
            textStyle = if (live != null) style.copy(color = Color.Transparent) else style, singleLine = typing.single, visualTransformation = marked, cursorBrush = SolidColor(if (live != null) Color.Transparent else Blue)
        )
    } }
    if (live != null) LiveCaret(typing, live.words, size)
}

/** The caret and the choice among the PDF's own letters, and the mouse that moves them. */
@Composable
private fun BoxScope.LiveCaret(typing: Typing, words: LiveWords, size: Size) {
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(typing.value) { lit = true; while (true) { delay(530); lit = !lit } }
    var began by remember { mutableStateOf(0) }
    var clicked by remember { mutableStateOf(0L to Offset.Zero) }
    val now by rememberUpdatedState(words)
    var at by remember { mutableStateOf(Offset.Zero) }
    fun choose(from: Int, to: Int) = typing.offer(typing.value.copy(selection = TextRange(from, to)))
    Canvas(
        Modifier.matchParentSize().pointerHoverIcon(PointerIcon(Cursor(Cursor.TEXT_CURSOR))).pointerMoves { at = it }.pullTo(size, { spot, _ ->
            at = spot
            began = now.nearest(spot, size)
            val twice = System.currentTimeMillis() - clicked.first < 400 && (clicked.second - spot).getDistance() < 6
            clicked = System.currentTimeMillis() to spot
            val text = typing.value.text
            if (twice) {
                var from = began.coerceAtMost(text.length); var to = from
                while (from > 0 && !text[from - 1].isWhitespace()) from--
                while (to < text.length && !text[to].isWhitespace()) to++
                choose(from, to)
            } else choose(began, began)
        }, { _, _ -> choose(began, now.nearest(at, size)) }) {}
    ) {
        val value = typing.value
        words.areas(typing.head.length, words.text.length - typing.tail.length, size).forEach { drawPath(it, Blue.copy(alpha = 0.07f)) }
        if (!value.selection.collapsed) words.areas(value.selection.min, value.selection.max, size).forEach { drawPath(it, Blue.copy(alpha = 0.28f)) }
        else if (lit) words.place(value.selection.end).let { place ->
            val foot = Offset(place.foot.x * size.width, place.foot.y * size.height)
            val up = Offset(place.up.x * size.width, place.up.y * size.height)
            drawLine(Blue, foot - up * 0.28f, foot + up * 1.08f, 1.6.dp.toPx())
        }
    }
}

@Composable
internal fun EditSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    val typing = tool.typing
    // Read, so that the buttons follow.
    val edits = tool.edits
    Row { Press("Undo", icon = LightboxIcons.Undo, height = 32.dp, enabled = edits >= 0 && tool.edit?.canUndo == true) { undoEdit(desk, tool, false) }; Press("Redo", icon = LightboxIcons.Redo, height = 32.dp, enabled = edits >= 0 && tool.edit?.canRedo == true) { undoEdit(desk, tool, true) } }
    if (typing == null) {
        Note("Click a line and type. Enter puts it into the page, Escape leaves it as it was. To change several lines at once, pull over them.")
        Note("The old words are really gone from the new file, not just covered.")
        return
    }
    Part("What stays in place") {
        val hold = typing.hold ?: typing.look.hold
        Choose(listOf(Hold.LEFT to "Left", Hold.MIDDLE to "Middle", Hold.RIGHT to "Right", Hold.BOTH to "Both"), hold) { typing.hold = it }
        typing.problem?.let { Words(it, color = colours.danger, lines = 4) }
        if (typing.problem == null && typing.fit < 0.97f) Words(if (typing.fit < LineEditor.NARROWEST) "Too long for this place. Use fewer letters." else "The letters become ${((1 - typing.fit) * 100).roundToInt().coerceAtLeast(1)}% narrower to fit.", color = if (typing.fit < LineEditor.NARROWEST) colours.danger else colours.muted, lines = 2)
    }
    if (typing.lacksFont) Part("Font") {
        val name = FontNames.shown(typing.look.font.name)
        Note(if (typing.own != null) "$name is on this computer, and is used for what you type." else if (typing.look.font.isStored) "The PDF has only some letters of $name. A look-alike is used for the others." else "The PDF does not contain its font, $name. A look-alike is used.")
        Press(if (typing.own == null) "Choose the font file" else "Choose another file", icon = LightboxIcons.Folder, height = 32.dp) {
            desk.scope.launch {
                val file = desk.chooser.open("Choose the font $name", listOf("ttf"))?.firstOrNull() ?: return@launch
                try {
                    withContext(Dispatchers.IO) { desk.tools.fonts.keep(typing.look.font.name, file) }
                    typing.own = null
                    typing.own = desk.tools.fonts.fileOf(typing.look.font.name)
                    typing.ownName = name
                } catch (e: java.io.IOException) { desk.message = e.message }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Press("Put it in", Kind.MAIN, typing.changed && !typing.finished) { finishTyping(desk, tool) }; Press("Leave it") { tool.typing = null } }
}

// endregion

// region Redact

@Composable
internal fun RedactPage(desk: Desk, tool: ToolTab, source: Source, page: Int, roomWide: Dp, roomHigh: Dp) {
    val shape = source.sizes[page].let { it.width / it.height }
    Sheet(roomWide, roomHigh, shape, 700.dp) { width, _ ->
        SheetPicture(source, page, width)
        var start by remember { mutableStateOf<Offset?>(null) }
        var at by remember { mutableStateOf(Offset.Zero) }
        val boxes = tool.boxes[page].orEmpty()
        fun drawn(size: IntSize): PageBox? = start?.let { from ->
            fun x(v: Float) = (v / size.width).coerceIn(0f, 1f)
            fun y(v: Float) = (v / size.height).coerceIn(0f, 1f)
            PageBox(x(minOf(from.x, at.x)), y(minOf(from.y, at.y)), x(maxOf(from.x, at.x)), y(maxOf(from.y, at.y))).takeIf { (it.right - it.left) * size.width > 5 && (it.bottom - it.top) * size.height > 5 }
        }
        val now by rememberUpdatedState(boxes)
        var size by remember { mutableStateOf(IntSize(1, 1)) }
        Canvas(
            Modifier.fillMaxSize().placedAs(tool, width).semantics { contentDescription = "Page ${page + 1}. Pull a box over what should go." }.pointerHoverIcon(PointerIcon(Cursor(Cursor.CROSSHAIR_CURSOR)))
                .pullTo(page, { spot, room -> start = spot; at = spot; size = room }, { by, _ -> at += by }) {
                    val made = drawn(size)
                    val spot = Offset(at.x / size.width, at.y / size.height)
                    start = null
                    if (made != null) { tool.boxes = tool.boxes + (page to now + made); tool.box = now.size }
                    else tool.box = now.indexOfLast { spot.x in it.left..it.right && spot.y in it.top..it.bottom }.takeIf { it >= 0 }
                    desk.refocus++
                }
        ) {
            fun box(it: PageBox, on: Boolean) {
                val from = Offset(it.left * this.size.width, it.top * this.size.height)
                val room = Size((it.right - it.left) * this.size.width, (it.bottom - it.top) * this.size.height)
                drawRect(Color.Black.copy(alpha = 0.78f), from, room)
                if (on) drawRect(Blue, from, room, style = Stroke(2.dp.toPx()))
            }
            boxes.forEachIndexed { i, it -> box(it, tool.box == i) }
            drawn(IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()))?.let { box(it, true) }
        }
    }
}

internal fun dropBox(tool: ToolTab): Boolean {
    val at = tool.box ?: return false
    val boxes = tool.boxes[tool.page].orEmpty()
    if (at !in boxes.indices) return false
    tool.boxes = tool.boxes + (tool.page to boxes.filterIndexed { i, _ -> i != at })
    tool.box = null
    return true
}

@Composable
internal fun RedactSettings(desk: Desk, tool: ToolTab) {
    val source = tool.current?.source ?: return
    var found by remember { mutableStateOf<Map<Int, List<PageBox>>?>(null) }
    LaunchedEffect(tool.find, source) { found = null; if (tool.find.isBlank()) return@LaunchedEffect; delay(300); found = withContext(Dispatchers.IO) { Redactor.find(source.document, tool.find) } }
    Note("Pull a box over anything that should go. Click a box and press Delete to take it away again.")
    Part("Find words and cover them") {
        Field(tool.find, { tool.find = it }, "A name, a number…", Modifier.fillMaxWidth(), LightboxIcons.Search)
        val places = found
        if (tool.find.isNotBlank()) {
            val count = places?.values?.sumOf { it.size }
            if (count == 0) Note("Not found. In a scan there are no words to find: cover them by hand.")
            else Press(if (count == null) "Looking…" else if (count == 1) "Cover the 1 place" else "Cover all $count places", height = 32.dp, enabled = count != null) {
                places!!.forEach { (page, boxes) -> tool.boxes = tool.boxes + (page to (tool.boxes[page].orEmpty() + boxes).distinct()) }
                tool.page = places.keys.min()
                tool.find = ""
            }
        }
    }
    val pages = tool.boxes.filterValues { it.isNotEmpty() }
    if (pages.isNotEmpty()) Part("Covered") {
        pages.toSortedMap().entries.take(12).forEach { (page, boxes) -> MenuItem("Page ${page + 1}", if (boxes.size == 1) "1 box" else "${boxes.size} boxes") { tool.page = page } }
        if (pages.size > 12) Note("and ${pages.size - 12} more pages")
        Press("Take all boxes away", height = 28.dp) { tool.boxes = emptyMap(); tool.box = null }
    }
    Note("These pages become pictures, so nothing can hide under a box. Their other words can still be found. A box reads as ${Redactor.COVERED}.")
}

// endregion

// region Remove watermark

/** Before on the left and after on the right, once something is chosen. A click picks what stands there. */
@Composable
internal fun UnmarkPage(desk: Desk, tool: ToolTab, item: Item, page: Int, trial: Source?, roomWide: Dp, roomHigh: Dp) {
    val source = item.source ?: return
    val shape = source.sizes[page].let { it.width / it.height }
    val here by produceState(emptyList<Repeated>(), item, page) { value = emptyList(); value = runCatching { desk.tools.marksOn(item, page) }.getOrDefault(emptyList()) }
    var line by remember { mutableFloatStateOf(0.5f) }
    var at by remember { mutableStateOf(Offset(-1f, -1f)) }
    val isPicking = trial == null || tool.marks.isEmpty()
    Sheet(roomWide, roomHigh, shape, 640.dp) { width, _ ->
        SheetPicture(source, page, width)
        if (!isPicking) Box(Modifier.fillMaxSize().drawWithContent { clipRect(left = size.width * line) { this@drawWithContent.drawContent() } }) { SheetPicture(trial!!, 0, width) }
        var pulls by remember { mutableStateOf(false) }
        var wide by remember { mutableStateOf(1f) }
        fun under(spot: Offset) = here.filter { mark -> mark.places[0].orEmpty().any { spot.x in it.left..it.right && spot.y in it.top..it.bottom } }.minByOrNull { mark -> mark.places[0]!!.minOf { (it.right - it.left) * (it.bottom - it.top) } }
        val over = under(at)
        val reach = with(LocalDensity.current) { 16.dp.toPx() }
        Canvas(
            Modifier.fillMaxSize().placedAs(tool, width).semantics { contentDescription = "Page ${page + 1}, before and after. Click a watermark to choose it." }
                .pointerHoverIcon(PointerIcon(Cursor(if (!isPicking && abs(at.x - line) * wide < reach) Cursor.E_RESIZE_CURSOR else if (over != null) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)))
                .pointerMovesIn { spot, room -> at = Offset(spot.x / room.width, spot.y / room.height); wide = room.width.toFloat() }
                // Where the mouse is comes from above.
                .pullTo(Triple(page, here, isPicking), { spot, room -> pulls = !isPicking && abs(spot.x / room.width - line) * room.width < reach; at = Offset(spot.x / room.width, spot.y / room.height) }, { _, _ ->
                    if (pulls) line = at.x.coerceIn(0f, 1f)
                }) {
                    if (!pulls) under(at)?.let { mark ->
                        if (mark.key in tool.marks) tool.marks -= mark.key else {
                            tool.marks += mark.key
                            if (tool.finding?.items?.none { it.key == mark.key } != false && tool.clicked.none { it.key == mark.key }) tool.clicked += mark
                        }
                    }
                    desk.refocus++
                }
        ) {
            fun frame(it: PageBox, color: Color, fill: Boolean) {
                val from = Offset(it.left * size.width, it.top * size.height)
                val room = Size((it.right - it.left) * size.width, (it.bottom - it.top) * size.height)
                if (fill) drawRect(color.copy(alpha = 0.10f), from, room)
                drawRect(color, from, room, style = Stroke(1.5.dp.toPx()))
            }
            clipRect(right = if (isPicking) size.width else size.width * line) {
                here.filter { it.key in tool.marks }.forEach { mark -> mark.places[0].orEmpty().forEach { frame(it, Color(0xFFB3261E), true) } }
                if (over != null && over.key !in tool.marks) over.places[0].orEmpty().forEach { frame(it, Blue, true) }
            }
            if (!isPicking) {
                val x = size.width * line
                drawLine(Blue, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
                val y = minOf(size.height / 2, 320.dp.toPx())
                drawCircle(Blue, 18.dp.toPx(), Offset(x, y))
                for (side in listOf(-1, 1)) { val tip = Offset(x + side * 8.dp.toPx(), y); for (up in listOf(-1, 1)) drawLine(Color.White, tip, tip + Offset(-side * 5.dp.toPx(), up * 5.dp.toPx()), 2.dp.toPx()) }
            }
        }
    }
}

@Composable
internal fun UnmarkSettings(tool: ToolTab) {
    val colours = LocalColours.current
    val finding = tool.finding
    if (finding == null) return Note(tool.current?.problem ?: "Looking for what repeats, ${((tool.current?.share ?: 0f) * 100).roundToInt()}%")
    val shown = finding.items.filter { Unmark.isWorthy(it, finding.looked) }.take(20) + tool.clicked
    Note(if (shown.isEmpty()) "Nothing repeats on these pages. Click a watermark on the page to choose it." else "This stands on several pages, or several times on one. Tick only what should go: logos and page numbers repeat too.")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        shown.forEach { mark ->
            val on = mark.key in tool.marks
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) colours.hover else Color.Transparent).pressable { tool.marks = if (on) tool.marks - mark.key else tool.marks + mark.key; if (!on && tool.page !in mark.pages) mark.pages.minOrNull()?.let { tool.page = it } }.semantics { contentDescription = mark.title }.padding(8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(if (on) colours.accent else Color.Transparent).border(1.5.dp, if (on) colours.accent else colours.muted, RoundedCornerShape(4.dp)), Alignment.Center) { if (on) Sign(LightboxIcons.Check, 13.dp, Color.White) }
                Column(Modifier.weight(1f)) {
                    Words(mark.title, weight = FontWeight.SemiBold, lines = 2)
                    val where = if (mark in tool.clicked) "Clicked on the page" else if (finding.count == 1) "On this page" else if (mark.pages.size == finding.looked) "On every page" else "On ${mark.pages.size} of ${finding.looked} pages"
                    Words((if (mark.marked) "Marked as a watermark. " else "${mark.kind}. ") + where + if (mark.most > 1) ", up to ${mark.most} times" else "", color = colours.muted, lines = 3)
                }
            }
        }
    }
    if (finding.looked < finding.count) Note("${finding.looked} of ${finding.count} pages were looked at. What you tick is taken off all of them.")
    Note("Missing one? Click it on the page. A watermark that is part of a scan or photo cannot be taken off.")
    Note("Only for PDFs that are yours, or that you may change.")
}

// endregion

// region Text, web page

@Composable
internal fun TextPage(tool: ToolTab, item: Item, page: Int) {
    val colours = LocalColours.current
    val text by produceState<Pair<Int, String>?>(null, item, page, tool.headings, tool.read) {
        value = page to withContext(Dispatchers.IO) { runCatching { Reading.text(item.input, listOf(page), tool.headings, false, tool.read) }.map { if (it.words > 0) it.text else if (it.scans > 0) "This page is a picture. Tick “Read scanned pages too” to get its words." else "There is no text on this page." }.getOrElse { it.message ?: "This page cannot be read" } }
    }
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(colours.surface)) {
        SelectionContainer(Modifier.fillMaxSize().verticalScroll(scroll).padding(24.dp)) { BasicText(text?.takeIf { it.first == page }?.second ?: "Reading…", style = letters(colours.ink, 14)) }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

@Composable
internal fun WebPage(desk: Desk, tool: ToolTab, modifier: Modifier) = Column(modifier.fillMaxHeight().padding(28.dp), Arrangement.spacedBy(12.dp)) {
    val colours = LocalColours.current
    Choose(listOf(false to "Web address", true to "HTML"), tool.fromHtml) { tool.fromHtml = it }
    if (!tool.fromHtml) {
        Field(tool.address, { tool.address = it }, "www.example.com", Modifier.fillMaxWidth(), LightboxIcons.Web, back = colours.surface, onDone = { desk.tools.run(tool) })
        Words("Folix goes online only for this address, and only when you press the button. The page is loaded by Microsoft Edge without your sign-ins, so it looks as it does to a stranger.", color = colours.muted, lines = 4)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words("Type or paste HTML. It stays offline: pictures from the internet are not loaded.", Modifier.weight(1f), colours.muted, lines = 2)
            Press("Open an HTML file", height = 32.dp) { desk.scope.launch { desk.chooser.open("Choose an HTML file", listOf("html", "htm"))?.firstOrNull()?.let { file -> tool.html = withContext(Dispatchers.IO) { file.readText() }; if (tool.name == null) tool.name = file.nameWithoutExtension } } }
        }
        var focused by remember { mutableStateOf(false) }
        DisposableEffect(focused) { val had = focused; if (had) desk.fieldFocused = true; onDispose { if (had) desk.fieldFocused = false } }
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colours.surface).verticalScroll(scroll).padding(16.dp)) {
            BasicTextField(tool.html, { tool.html = it }, Modifier.fillMaxWidth().heightIn(min = 200.dp).onFocused { focused = it }.semantics { contentDescription = "HTML" }, textStyle = letters(colours.ink, 13).copy(fontFamily = FontFamily.Monospace), cursorBrush = SolidColor(colours.accentLine))
        }
    }
}

// endregion

// region Settings

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MoreSettings(desk: Desk, tool: ToolTab) {
    when (tool.tool) {
        Tool.EDIT -> EditSettings(desk, tool)
        Tool.REDACT -> RedactSettings(desk, tool)
        Tool.UNMARK -> UnmarkSettings(tool)
        Tool.OCR -> {
            Note("The copy looks the same, but its words can be searched, selected and copied. It is all done on this computer.")
            Column { Tick("Also pages that have text", tool.everyPage) { tool.everyPage = it }; Note("Normally only pages without any are read.", true) }
            Note("Printed text in Latin letters is read. Handwriting and other scripts are not.")
        }
        Tool.TEXT -> {
            SomePages(tool)
            Part("Kind of file") { Choose(listOf(false to "Text", true to "Markdown"), tool.headings) { tool.headings = it }; if (tool.headings) Note("Headings and lists are guessed from the size of the letters.") }
            Column { Tick("Mark where pages end", tool.between) { tool.between = it }; Tick("Read scanned pages too", tool.read) { tool.read = it } }
        }
        Tool.IMAGES -> {
            SomePages(tool)
            Part("Kind") { Choose(PictureKind.entries.map { it to it.title }, tool.kind ?: PictureKind.JPEG) { tool.kind = it } }
            Part("How sharp") {
                FlowRow { listOf(72 to "Small", 150 to "Screen", 300 to "Print", 600 to "Finest").forEach { (dots, name) -> Press("$name, $dots", if (tool.dots == dots) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { tool.dots = dots } } }
                tool.current?.source?.sizes?.getOrNull(tool.page)?.let { Note("This page becomes ${(it.width * tool.dots / 72).roundToInt()} × ${(it.height * tool.dots / 72).roundToInt()} dots.") }
            }
        }
        Tool.WEB -> {
            Part("Paper") {
                Choose(listOf(8.27 to "A4", 8.5 to "Letter", 11.69 to "A3"), tool.paper.width) { tool.paper = tool.paper.copy(width = it, height = when (it) { 8.27 -> 11.69; 8.5 -> 11.0; else -> 16.54 }) }
                Choose(listOf(false to "Upright", true to "Wide"), tool.paper.wide) { tool.paper = tool.paper.copy(wide = it) }
            }
            Part("Margins") { Choose(listOf(0.0 to "None", 0.4 to "Small", 0.8 to "Large"), tool.paper.margin) { tool.paper = tool.paper.copy(margin = it) } }
            Tick("Coloured backgrounds", tool.paper.backgrounds) { tool.paper = tool.paper.copy(backgrounds = it) }
        }
        Tool.STUDIO -> StudioSettings(tool)
        Tool.REPAIR -> Note("The PDF is written again from what can still be read. That fixes many files that do not open, or stop in the middle.")
        Tool.FLATTEN -> {
            val flat = tool.flat
            Column { Tick("Fix marks and stamps", flat.notes) { tool.flat = flat.copy(notes = it) }; Note("Highlights, drawings and stamps become a part of the page.", true) }
            Column { Tick("Fix form fields", flat.forms) { tool.flat = flat.copy(forms = it) }; Note("What is filled in stays, but cannot be changed.", true) }
            Column { Tick("Remove scripts", flat.scripts) { tool.flat = flat.copy(scripts = it) }; Tick("Remove attached files", flat.attachments) { tool.flat = flat.copy(attachments = it) } }
            Column { Tick("Turn pages into pictures", flat.pictures) { tool.flat = flat.copy(pictures = it) }; Note("Looks the same everywhere. Words can still be found, but links are gone.", true) }
        }
        Tool.INVERT -> { Note("Light becomes dark, and colours turn into their opposites, photos too. The text stays text. Doing it again gives the page back."); Note("Only want to read on dark pages? Open the PDF and choose dark pages at the bottom. That changes nothing in the file.") }
        Tool.GREY -> { Note("Text stays text, and pictures become grey. Light and dark stay as they are."); Note("Only want one paper copy? Printing has a switch for black and white too.") }
        Tool.STRAIGHT -> StraightSettings(tool)
        Tool.HALVE -> HalveSettings(tool)
        Tool.COMPARE -> CompareSettings(desk, tool)
        Tool.DETAILS -> DetailsSettings(tool)
        Tool.CLEAN -> {
            val how = tool.cleaning
            Column { Tick("Title, author and dates", how.about) { tool.cleaning = how.copy(about = it) }; Note("Also which app made it.", true) }
            Column { Tick("Traces of apps and people", how.traces) { tool.cleaning = how.copy(traces = it) }; Note("Working data, and who wrote which note.", true) }
            Column { Tick("Scripts", how.scripts) { tool.cleaning = how.copy(scripts = it) }; Tick("Attached files", how.attachments) { tool.cleaning = how.copy(attachments = it) } }
            Note("What is on the pages stays. To take words off a page, use Redact.")
        }
        else -> Unit
    }
}

@Composable
private fun SomePages(tool: ToolTab) = Part("Pages") {
    Choose(listOf(Pages.ALL to "All", Pages.THIS to "This one", Pages.SOME to "Some"), tool.which) { tool.which = it }
    if (tool.which == Pages.SOME) Field(tool.some, { tool.some = it }, "1-3, 7, 10-12", Modifier.fillMaxWidth())
}

@Composable
private fun DetailsSettings(tool: ToolTab) {
    val colours = LocalColours.current
    val about = tool.about
    Part("Title") { Field(about.title, { tool.about = about.copy(title = it) }, "None", Modifier.fillMaxWidth()) }
    Part("Author") { Field(about.author, { tool.about = about.copy(author = it) }, "None", Modifier.fillMaxWidth()) }
    Part("Subject") { Field(about.subject, { tool.about = about.copy(subject = it) }, "None", Modifier.fillMaxWidth()) }
    Part("Keywords") { Field(about.keywords, { tool.about = about.copy(keywords = it) }, "None", Modifier.fillMaxWidth()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { tool.facts.forEach { (name, value) -> Column { Words(name, color = colours.muted); SelectionContainer { Words(value, lines = 6) } } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioSettings(tool: ToolTab) {
    val now = tool.studio
    fun change(how: ImpositionConfig) { tool.studio = how; tool.shownSheet = 0 }
    @Composable fun number(title: String, value: Int, range: IntRange, unit: String = "", step: Int = 1, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
        Words(title, Modifier.weight(1f), weight = FontWeight.SemiBold)
        IconPress(LightboxIcons.Minus, "$title, less", width = 30.dp, height = 30.dp, sign = 13.dp, enabled = value > range.first) { onChange((value - step).coerceIn(range)) }
        Words("$value$unit", Modifier.width(52.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
        IconPress(LightboxIcons.Plus, "$title, more", width = 30.dp, height = 30.dp, sign = 13.dp, enabled = value < range.last) { onChange((value + step).coerceIn(range)) }
    }
    Part {
        listOf(
            Triple(ImpositionToolMode.N_UP, "Several on a sheet", "Saves paper"), Triple(ImpositionToolMode.BOOKLET, "Booklet", "Print on both sides, fold and staple"), Triple(ImpositionToolMode.CARDS, "Cards", "The same or one after the other, to cut out"),
            Triple(ImpositionToolMode.ZINE, "Little book from one sheet", "Eight pages, one cut, folded"), Triple(ImpositionToolMode.CROP_RESIZE, "Another paper size", "Each page on a sheet of its own"), Triple(ImpositionToolMode.REGISTRATION_MARKS, "Marks for the print shop", "Around each page"), Triple(ImpositionToolMode.POSTER, "Poster", "One page over several sheets, to glue together")
        ).forEach { (mode, title, note) -> Option(title, note, now.mode == mode) { change(now.copy(mode = mode, showCropMarks = mode == ImpositionToolMode.REGISTRATION_MARKS || mode == ImpositionToolMode.CARDS || mode == ImpositionToolMode.POSTER, posterPage = tool.page)) } }
    }
    val grid = now.mode == ImpositionToolMode.N_UP || now.mode == ImpositionToolMode.CARDS
    if (now.mode != ImpositionToolMode.REGISTRATION_MARKS) Part("Paper") {
        FlowRow { listOf(PaperPreset.A4, PaperPreset.A3, PaperPreset.A5, PaperPreset.LETTER, PaperPreset.LEGAL, PaperPreset.TABLOID).forEach { preset -> Press(preset.displayName.substringBefore(" ("), if (now.targetPaperSize.preset == preset) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { change(now.copy(targetPaperSize = PaperSize(preset))) } } }
        if (grid || now.mode == ImpositionToolMode.CROP_RESIZE || now.mode == ImpositionToolMode.POSTER) Choose(listOf(false to "Upright", true to "Wide"), now.isLandscape) { change(now.copy(isLandscape = it)) }
    }
    if (now.mode == ImpositionToolMode.POSTER) {
        Part("Page") { Choose(listOf(true to "Page ${(now.posterPage ?: tool.page) + 1}", false to "All pages"), now.posterPage != null) { one -> change(now.copy(posterPage = if (one) tool.page else null)) } }
        number("Sheets side by side", now.posterColumns, 1..10) { change(now.copy(posterColumns = it)) }
        number("Overlap for the glue", now.posterOverlapMm.roundToInt(), 0..30, " mm") { change(now.copy(posterOverlapMm = it.toFloat())) }
        tool.current?.source?.sizes?.getOrNull(now.posterPage ?: tool.page)?.let { page ->
            val (columns, rows) = StudioWriter.posterSize(page.width, page.height, now)
            val wide = PaperSize.pointsToMm(columns * now.targetPaperSize.width(now.isLandscape)) - columns * (now.marginLeftMm + now.marginRightMm) - (columns - 1) * now.posterOverlapMm
            Note("$columns × $rows, ${columns * rows} ${if (columns * rows == 1) "sheet" else "sheets"} of paper. Glued together, the page is about ${(wide / 10).roundToInt()} × ${(wide / 10 * page.height / page.width).roundToInt()} cm.")
        }
        number("Edge the printer leaves white", now.marginTopMm.roundToInt(), 0..25, " mm") { val mm = it.toFloat(); change(now.copy(marginTopMm = mm, marginBottomMm = mm, marginLeftMm = mm, marginRightMm = mm)) }
        Tick("Marks for cutting and gluing", now.showCropMarks) { change(now.copy(showCropMarks = it)) }
        Note("Cut along the lines, and lay the next sheet on the dashed ones. Each sheet says where it belongs.")
        return
    }
    if (grid) {
        number("Side by side", now.gridCols, 1..8) { change(now.copy(gridCols = it)) }
        number("Below each other", now.gridRows, 1..8) { change(now.copy(gridRows = it)) }
        number("Gap", now.gutterXMm.roundToInt(), 0..40, " mm") { change(now.copy(gutterXMm = it.toFloat(), gutterYMm = it.toFloat())) }
    }
    if (now.mode == ImpositionToolMode.N_UP && now.gridCols == 2 && now.gridRows == 2) Part("Order") {
        FlowRow { listOf(NUpLayoutMode.STANDARD to "As one reads", NUpLayoutMode.CUT_STACK_LTR to "To cut and stack", NUpLayoutMode.CUT_STACK_RTL to "To cut and stack, right to left").forEach { (mode, title) -> Press(title, if (now.nUpLayoutMode == mode) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { change(now.copy(nUpLayoutMode = mode)) } } }
    }
    if (now.mode == ImpositionToolMode.CARDS) Part("Cards") { FlowRow { listOf(CardMode.SEQUENTIAL to "Page by page", CardMode.REPEAT to "The same", CardMode.DUPLEX to "Front and back").forEach { (mode, title) -> Press(title, if (now.cardMode == mode) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { change(now.copy(cardMode = mode)) } } } }
    if (now.mode == ImpositionToolMode.BOOKLET) {
        Part("Bound on the") { FlowRow { listOf(BindingDirection.LEFT_WESTERN to "Left", BindingDirection.RIGHT_RTL to "Right", BindingDirection.TOP_CALENDAR to "Top", BindingDirection.BOTTOM_FLIPBOOK to "Bottom").forEach { (side, title) -> Press(title, if (now.bindingDirection == side) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { change(now.copy(bindingDirection = side)) } } } }
        Part("Pages in each part") { Choose(listOf(0 to "All in one", 16 to "16", 32 to "32"), now.signatureSize) { change(now.copy(signatureSize = it)) }; Note("Thick books are made of several parts, laid behind each other.") }
        number("Gap at the fold", now.gutterXMm.roundToInt(), 0..40, " mm") { change(now.copy(gutterXMm = it.toFloat(), gutterYMm = it.toFloat())) }
        Note("Print it on both sides, turned over on the short edge.")
    }
    if (now.mode != ImpositionToolMode.REGISTRATION_MARKS && now.mode != ImpositionToolMode.ZINE) {
        number("Margins", now.marginTopMm.roundToInt(), 0..40, " mm") { val mm = it.toFloat(); change(now.copy(marginTopMm = mm, marginBottomMm = mm, marginLeftMm = mm, marginRightMm = mm)) }
        Part("Size") { FlowRow { listOf(FitMode.FIT to "Fit", FitMode.FILL to "Fill", FitMode.STRETCH to "Stretch", FitMode.CENTER to "As it is").forEach { (mode, title) -> Press(title, if (now.fitMode == mode) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { change(now.copy(fitMode = mode)) } } } }
    }
    Column {
        if (now.mode != ImpositionToolMode.ZINE) Tick("Marks for cutting", now.showCropMarks) { change(now.copy(showCropMarks = it)) }
        Tick("Marks for lining up colours", now.showRegistrationTargets) { change(now.copy(showRegistrationTargets = it)) }
        Tick("Page numbers, to check the order", now.showPageNumbers) { change(now.copy(showPageNumbers = it)) }
    }
}

// endregion
