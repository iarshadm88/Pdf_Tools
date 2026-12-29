package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.roundToInt

private fun Offset.on(size: IntSize) = Offset(x * size.width, y * size.height)

/** The area of a line from character [from] up to [to], with a little air. */
private fun LineOnPage.area(from: Int, to: Int, size: IntSize, air: Float = 0f): Path {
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

/**
 * Everything on a page while its own text is changed: a tap picks a line or a cell, the dots choose where the
 * change begins and ends, and typing happens in the text's own place.
 */
@Composable
internal fun BoxScope.EditTextLayer(
    lines: List<LineOnPage>, editing: TextEditing, page: Int, picture: Bitmap?, size: IntSize, zoom: ViewerZoom, scope: CoroutineScope,
    rehearse: suspend (Int) -> Rehearsal? = { null }
) {
    val pick = editing.pick?.takeIf { it.page == page }
    val typing = editing.typing?.takeIf { it.page == page }
    val picking = remember(lines, size) { TextPicking(lines, Size(size.width.toFloat(), size.height.toFloat())) }
    val rows = remember(picking, pick) { pick?.let(picking::rows).orEmpty() }
    val haptic = LocalHapticFeedback.current
    val colour = Lightbox.colors.accent
    val now by rememberUpdatedState(Triple(pick, typing, picking))

    fun choose(next: TextPick?) = editing.choose(next, next?.let(picking::rows).orEmpty())

    Canvas(
        Modifier.matchParentSize()
            .pointerInput(size) {
                detectTapGestures(
                    onTap = { at ->
                        val (chosen, busy, on) = now
                        val reach = 20.dp.toPx() / zoom.scale
                        if (busy != null) {
                            if (!busy.finished) editing.onDone()
                            return@detectTapGestures
                        }
                        if (on.isEmpty) {
                            editing.onNothing()
                            return@detectTapGestures
                        }
                        val caret = chosen?.let { on.caretIn(it, at, reach / 2f) }
                        if (caret != null) editing.onType(caret)
                        else on.stretchAt(at, reach).let {
                            if (it != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            editing.choose(it, it?.let(on::rows).orEmpty())
                        }
                    },
                    onLongPress = { at ->
                        val (_, busy, on) = now
                        if (busy == null) on.wordAt(at, 20.dp.toPx() / zoom.scale)?.let {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            editing.choose(it, on.rows(it))
                        }
                    }
                )
            }
            .pointerInput(size) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val (chosen, busy, _) = now
                    if (chosen == null || busy != null) return@awaitEachGesture
                    val ends = dots(editing.rows, size, 11.dp.toPx() / zoom.scale) ?: return@awaitEachGesture
                    val from = (down.position - ends.first.second).getDistance()
                    val to = (down.position - ends.second.second).getDistance()
                    if (minOf(from, to) > 28.dp.toPx() / zoom.scale) return@awaitEachGesture
                    val start = from < to
                    val spot = if (start) ends.first.first else ends.second.first
                    val held = spot - down.position
                    down.consume()
                    zoom.held = true
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            val (last, _, on) = now
                            val next = on.moved(last ?: break, start, change.position + held)
                            if (next.from != last.from || next.to != last.to) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                editing.choose(next, on.rows(next))
                            }
                        }
                    } finally {
                        zoom.held = false
                    }
                }
            }
    ) {
        if (typing != null) return@Canvas
        val dp = 1.dp.toPx() / zoom.scale
        lines.forEach { line ->
            line.stretches.filter { line.hasWords(it) }.forEach { drawPath(line.area(it.first, it.last + 1, size, 1.5f * dp), colour.copy(alpha = 0.07f)) }
        }
        rows.forEach { drawPath(it.line.area(it.from, it.to, size), colour.copy(alpha = 0.26f)) }
        dots(rows, size, 11 * dp)?.toList()?.forEach { (foot, middle) ->
            drawLine(colour, foot, middle, 2 * dp)
            drawCircle(colour, 8 * dp, middle)
        }
    }

    // For TalkBack: touches are handled for the page as a whole.
    val density = LocalDensity.current
    val edit = stringResource(R.string.tool_edit_text)
    if (typing == null) lines.forEach { line ->
        line.stretches.filter { line.hasWords(it) }.forEach { range ->
            val box = remember(line, range, size) { line.area(range.first, range.last + 1, size).getBounds() }
            Box(
                Modifier.offset { androidx.compose.ui.unit.IntOffset(box.left.toInt(), box.top.toInt()) }
                    .size(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
                    .semantics {
                        contentDescription = line.text.substring(range)
                        onClick(edit) {
                            choose(TextPick(page, TextSpot(line.number, range.first), TextSpot(line.number, range.last + 1), range.last + 1))
                            true
                        }
                    }
            )
        }
    }
    else key(typing) { TypingField(typing, lines, picture, size, zoom, scope, rehearse, editing.onDone) }
}

private fun LineOnPage.hasWords(range: IntRange) = range.any { text[it].isLetterOrDigit() }

/** Where the chosen part begins and ends, each with the middle of its dot below the line. */
private fun dots(rows: List<PickedRow>, size: IntSize, drop: Float): Pair<Pair<Offset, Offset>, Pair<Offset, Offset>>? {
    val first = rows.firstOrNull() ?: return null
    val last = rows.last()
    fun dot(row: PickedRow, at: Int): Pair<Offset, Offset> {
        val up = row.line.up.on(size)
        val spot = row.line.spots[at].on(size)
        return spot to spot - up * 0.3f - up / up.getDistance().coerceAtLeast(0.01f) * drop
    }
    return dot(first, first.from) to dot(last, last.to)
}

/** The paper and the letters of a drawn line. */
private fun coloursOf(picture: Bitmap?, line: LineOnPage, from: Int, to: Int): Pair<Color, Color> {
    val plain = Color.White to Color.Black
    if (picture == null || picture.isRecycled) return plain
    return try {
        val box = line.area(from, to, IntSize(picture.width, picture.height)).getBounds()
        val left = box.left.toInt().coerceIn(0, picture.width - 1)
        val top = box.top.toInt().coerceIn(0, picture.height - 1)
        val width = ceil(box.width).toInt().coerceIn(1, picture.width - left)
        val height = ceil(box.height).toInt().coerceIn(1, picture.height - top)
        val pixels = IntArray(width * height)
        picture.getPixels(pixels, 0, width, left, top, width, height)
        val paper = pixels.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return plain
        fun off(a: Int, shift: Int) = abs((a shr shift and 0xFF) - (paper shr shift and 0xFF))
        Color(paper) to Color(pixels.maxByOrNull { off(it, 0) + off(it, 8) + off(it, 16) } ?: return plain)
    } catch (e: RuntimeException) {
        // A picture kept in graphics memory cannot be asked.
        plain
    }
}

/** The text field in the place of the text. It is laid out as large as it looks, so that it is as sharp as any other. */
@OptIn(ExperimentalTextApi::class)
@Composable
private fun BoxScope.TypingField(
    typing: Typing, lines: List<LineOnPage>, picture: Bitmap?, size: IntSize, zoom: ViewerZoom, scope: CoroutineScope, rehearse: suspend (Int) -> Rehearsal?, onDone: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val line = typing.rows.first().line
    val look = typing.look
    val k = zoom.scale
    val accent = Lightbox.colors.accent
    val (paper, ink) = remember { coloursOf(picture, line, typing.start, typing.end) }
    val family = remember(typing.own, look.face) {
        try {
            FontFamily(typing.own?.let(Typeface::createFromFile) ?: Typeface.createFromAsset(context.assets, "text_faces/${look.face}.ttf"))
        } catch (e: RuntimeException) {
            FontFamily.Default
        }
    }
    val whole = Size(size.width.toFloat(), size.height.toFloat())
    // What is typed is put into a copy of the page at once, and that is what is shown: the PDF's own letters, just as they will be.
    LaunchedEffect(typing, size) {
        var rehearsal: Rehearsal? = null
        try {
            // Sharp enough for now, but not drawn again for every step of zooming.
            snapshotFlow { listOf(typing.value.text, typing.hold, typing.own, ceil(zoom.scale * 2f) / 2f) }.collectLatest { (text, hold, _, sharp) ->
                if (typing.finished) return@collectLatest
                if (text == typing.before && hold == null) {
                    typing.strip = null
                    typing.live = LiveWords.of(typing, typing.before, lines, whole)
                    return@collectLatest
                }
                val next = withContext(Dispatchers.IO) {
                    try {
                        val page = rehearsal ?: rehearse(typing.page)?.also { rehearsal = it } ?: return@withContext null
                        val (changes, more) = typing.changes(text as String)
                        val seen = page.tried(changes, more, hold as Hold?)
                        val live = LiveWords.of(typing, text, seen, whole) ?: return@withContext null
                        // Only the lines that change are drawn, with a little around them.
                        val boxes = (typing.rows.map { it.line } + live.lines).map { it.area(0, it.text.length, size, it.up.on(size).getDistance() * 0.2f).getBounds() }
                        val part = Rect(
                            (boxes.minOf { it.left } / size.width).coerceIn(0f, 1f), (boxes.minOf { it.top } / size.height).coerceIn(0f, 1f),
                            (boxes.maxOf { it.right } / size.width).coerceIn(0f, 1f), (boxes.maxOf { it.bottom } / size.height).coerceIn(0f, 1f)
                        )
                        live to Typing.Strip(page.draw(part, size.width * sharp as Float, size.height * sharp), part)
                    } catch (e: CannotEditException) {
                        null
                    } catch (e: java.io.IOException) {
                        null
                    } catch (e: RuntimeException) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        null
                    }
                }
                if (typing.finished) return@collectLatest
                typing.strip = next?.second
                typing.live = next?.first
            }
        } finally {
            rehearsal?.close()
        }
    }
    val live = typing.live
    val measurer = rememberTextMeasurer()
    val base = TextStyle(
        color = ink, fontFamily = family, fontSize = with(density) { (look.size * size.width * k).toSp() },
        lineHeight = if (typing.single) TextUnit.Unspecified else with(density) { (look.step * size.width * k).toSp() },
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None),
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    fun widthOf(text: String, style: TextStyle) = measurer.measure(AnnotatedString(text), style, softWrap = false).size.width.toFloat()

    // As wide as the original, whatever small difference there is between the fonts.
    val old = (line.spots[typing.end].on(size) - line.spots[typing.start].on(size)).getDistance() * k
    val match = remember(k, family) {
        val plain = widthOf(line.text.substring(typing.start, typing.end), base)
        if (plain > 0f && old > 0f) (old / plain).coerceIn(0.6f, 1.6f) else 1f
    }
    val natural = remember(typing.value.text, k, family) { widthOf(typing.value.text, base.copy(textGeometricTransform = TextGeometricTransform(match))) }
    val hold = typing.hold ?: look.hold
    val page = size.width * k
    val room = when (hold) {
        Hold.LEFT -> look.right * page
        Hold.RIGHT -> look.left * page + old
        Hold.MIDDLE -> old + 2 * minOf(look.left * page, look.right * page - old)
        Hold.BOTH -> old * 1.03f
    }.coerceAtLeast(old)
    val fit = if (typing.single && natural > room) room / natural else 1f
    // It was tried, so it fits.
    SideEffect { typing.fit = if (live != null) 1f else fit }
    val style = if (live != null) base.copy(color = Color.Transparent) else base.copy(textGeometricTransform = TextGeometricTransform(match * fit.coerceAtLeast(LineEditor.NARROWEST)))
    val tone = accent.copy(alpha = 0.13f)
    // The field cannot be seen then, but its caret and its choice can. So its letters take up exactly as much room as those of the PDF.
    val gaps = remember(live, typing.value.text, k, family) { live?.let { words -> roomsOf(words, typing.value.text, whole, k) { widthOf(it, base) } } }
    fun dressed(text: String): AnnotatedString {
        val end = (text.length - typing.tail.length).coerceAtLeast(typing.head.length)
        val spans = mutableListOf(AnnotatedString.Range(SpanStyle(background = tone), typing.head.length, end))
        val large = look.size * size.width * k
        gaps?.forEachIndexed { i, gap -> if (i < text.length && gap != 0f) spans += AnnotatedString.Range(SpanStyle(letterSpacing = (gap / large).em), i, i + 1) }
        return AnnotatedString(text, spans)
    }
    val laid = remember(typing.value.text, k, fit, family, gaps) { measurer.measure(dressed(typing.value.text), style, softWrap = false) }

    val slack = with(density) { 3.dp.toPx() }
    val width = laid.size.width + slack
    val height = laid.size.height.toFloat()
    val foot = laid.firstBaseline
    val shift = if (live != null) live.along(0, whole) * k else when (hold) { Hold.RIGHT -> old - laid.size.width; Hold.MIDDLE -> (old - laid.size.width) / 2f; else -> 0f }
    // Several lines share one edge: that of the one that begins first.
    val at = remember {
        val up = line.up.on(size)
        val run = Offset(-up.y, up.x)
        val start = line.spots[typing.start].on(size)
        if (typing.single || run.getDistance() == 0f) start else {
            val unit = run / run.getDistance()
            start + unit * typing.rows.minOf { (it.line.spots.first().on(size) - start).let { by -> by.x * unit.x + by.y * unit.y } }
        }
    }
    val turn = remember { line.up.on(size).let { Math.toDegrees(atan2(it.x, -it.y).toDouble()).toFloat() } }

    val caretNow by rememberUpdatedState(
        laid.getCursorRect(typing.value.selection.end.coerceAtMost(laid.layoutInput.text.length)).let { cursor ->
            val down = line.up.on(size).let { if (it.getDistance() > 0f) -it / it.getDistance() else Offset(0f, 1f) }
            at + Offset(down.y, -down.x) * ((shift + cursor.left) / k) + down * ((cursor.bottom - foot) / k)
        }
    )

    Canvas(Modifier.matchParentSize()) {
        val strip = typing.strip
        if (strip != null) strip.place.let { part ->
            drawImage(
                strip.picture.asImageBitmap(), dstOffset = IntOffset((part.left * size.width).roundToInt(), (part.top * size.height).roundToInt()),
                dstSize = IntSize((part.width * size.width).roundToInt(), (part.height * size.height).roundToInt()), filterQuality = FilterQuality.Medium
            )
        } else if (live == null) typing.rows.forEach { row -> cover(row.line, if (typing.single) typing.start else 0, if (typing.single) typing.end else row.line.text.length, size, paper, 1.dp.toPx() / k) }
    }

    val focus = remember { FocusRequester() }
    val label = stringResource(R.string.viewer_edit_line)
    val marked = remember(typing, gaps) { VisualTransformation { text -> TransformedText(dressed(text.text), OffsetMapping.Identity) } }
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(Modifier.matchParentSize().onGloballyPositioned { here = it })
    Box(
        Modifier.layout { measurable, _ ->
            val field = measurable.measure(Constraints.fixed(ceil(width).toInt().coerceAtLeast(1), ceil(height).toInt().coerceAtLeast(1)))
            layout(0, 0) {
                // The start of the text's foot stays on its spot, whatever the size and the angle.
                field.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(-shift / field.width, foot / field.height)
                    translationX = at.x + shift
                    translationY = at.y - foot
                    scaleX = 1f / k
                    scaleY = 1f / k
                    rotationZ = turn
                }
            }
        }
    ) {
        BasicTextField(
            typing.value, { if (!typing.finished) typing.offer(it) },
            Modifier.fillMaxSize().focusRequester(focus).semantics { contentDescription = label },
            textStyle = style, singleLine = typing.single, visualTransformation = marked, cursorBrush = SolidColor(accent),
            // Changing words of a document by itself is the last thing a keyboard should do here.
            keyboardOptions = KeyboardOptions(
                KeyboardCapitalization.None, autoCorrect = false, imeAction = if (typing.single) ImeAction.Done else ImeAction.Default
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() })
        )
    }

    // Large enough to read, and clear of the keyboard.
    val keyboard by rememberUpdatedState(WindowInsets.ime.getBottom(density))
    LaunchedEffect(typing) {
        val began = zoom.scale
        try {
            try { focus.requestFocus() } catch (e: IllegalStateException) { /* It is gone again. */ }
            val letter = look.size * size.width
            val middle = (line.spots[typing.start].on(size) + line.spots[typing.end].on(size)) / 2f
            val caret = line.spots[(typing.start + typing.value.selection.end).coerceAtMost(line.text.length)].on(size)
            val wide = zoom.viewport.width * 0.86f
            // Large letters if the whole text can be seen then, and otherwise just large enough.
            val target = (wide / (old / k)).coerceIn(with(density) { 13.dp.toPx() } / letter, with(density) { 20.dp.toPx() } / letter)
                .coerceIn(zoom.scale, maxOf(zoom.scale, 4f))
            val fits = old / k * target < zoom.viewport.width * 0.95f
            fun shown() = here?.takeIf { it.isAttached }?.localToRoot(if (fits) middle else caret)
            zoom.approach(target, ::shown) { Offset(zoom.viewport.width * 0.5f, zoom.viewport.height * 0.3f) }
            // The caret never leaves the screen.
            launch {
                snapshotFlow { caretNow }.collectLatest { spot ->
                    withFrameNanos { }
                    val x = here?.takeIf { it.isAttached }?.localToRoot(spot)?.x ?: return@collectLatest
                    val edge = with(density) { 28.dp.toPx() }
                    val by = if (x < edge) edge - x else if (x > zoom.viewport.width - edge) zoom.viewport.width - edge - x else 0f
                    if (by != 0f) zoom.pan(Offset(by, 0f), zoom.scroll)
                }
            }
            snapshotFlow { keyboard }.collectLatest { covered ->
                delay(80)
                val low = here?.takeIf { it.isAttached }?.localToRoot(typing.rows.last().line.spots.first().on(size))?.y ?: return@collectLatest
                val limit = zoom.viewport.height - covered - with(density) { 170.dp.toPx() }
                zoom.liftTo((zoom.lift + low - limit).coerceAtLeast(0f))
            }
        } finally {
            zoom.release(scope, backTo = if (began <= ViewerZoom.MIN) ViewerZoom.MIN else null)
        }
    }
}

/** How much wider or narrower each letter of [text] has to be than [natural], in dots, to stand where it does in the PDF. */
internal fun roomsOf(words: LiveWords, text: String, page: Size, k: Float, natural: (String) -> Float): FloatArray {
    val known = HashMap<Char, Float>()
    val same = text.commonPrefixWith(words.text).length
    val tail = text.commonSuffixWith(words.text).length.coerceAtMost(minOf(text.length, words.text.length) - same)
    /** The place in what was shown last. What was typed since then is not in it yet. */
    fun then(i: Int) = if (i <= same) i else if (i >= text.length - tail) i - text.length + words.text.length else -1
    return FloatArray(text.length) { i ->
        val from = then(i)
        val to = then(i + 1)
        if (text[i] == '\n' || text[i].isSurrogate() || from < 0 || to != from + 1 || !words.isSameLine(from, to, page)) 0f else {
            val wide = (words.along(to, page) - words.along(from, page)) * k
            if (wide <= 0f) 0f else wide - known.getOrPut(text[i]) { natural(text[i].toString()) }
        }
    }
}

private fun DrawScope.cover(line: LineOnPage, from: Int, to: Int, size: IntSize, paper: Color, air: Float) = drawPath(line.area(from, to, size, air), paper)

/** The look-alike fonts that come with the app. */
internal object BundledFaces {
    fun of(context: Context): (String) -> InputStream = context.applicationContext.assets.let { assets -> { assets.open("text_faces/$it") } }
}
