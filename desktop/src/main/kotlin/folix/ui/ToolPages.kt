package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import folix.desk.*
import folix.doc.Source
import folix.tools.*
import java.awt.BasicStroke
import java.awt.Cursor
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.geom.GeneralPath
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot

private val Blue = Color(0xFF1B3FE0)

@Composable
internal fun Modifier.placedAs(tool: ToolTab, width: Dp): Modifier { val wide = with(LocalDensity.current) { width.toPx() }; return onPlacedInWindow { tool.sheet = Triple(it.x, it.y, wide) } }

// region Crop

/** The page with a frame around what stays. The frame, its sides and its corners can be pulled. */
@Composable
fun CropPage(tool: ToolTab, source: Source, page: Int, width: Dp) = Box(Modifier.shadow(4.dp).placedAs(tool, width)) {
    SheetPicture(source, page, width)
    val crop = tool.crop ?: return@Box
    LaunchedEffect(page) { crop.page = page }
    val margins = crop.frame(page)
    val inUse = crop.chosen()?.contains(page) == true
    val now by rememberUpdatedState(margins)
    var cursor by remember { mutableIntStateOf(Cursor.DEFAULT_CURSOR) }
    var sides by remember { mutableStateOf(emptySet<CropMargins.Side>()) }
    val reach = with(LocalDensity.current) { 14.dp.toPx() }
    val line = LocalColours.current.accent
    fun held(at: Offset, size: Size, reach: Float): Set<CropMargins.Side> {
        val left = now.left * size.width; val right = (1 - now.right) * size.width; val top = now.top * size.height; val bottom = (1 - now.bottom) * size.height
        val reachX = minOf(reach, maxOf(6f, (right - left) / 3)); val reachY = minOf(reach, maxOf(6f, (bottom - top) / 3))
        val inX = at.x in left - reachX..right + reachX; val inY = at.y in top - reachY..bottom + reachY
        val near = buildSet {
            if (inY && minOf(abs(at.x - left), abs(at.x - right)) < reachX) add(if (abs(at.x - left) < abs(at.x - right)) CropMargins.Side.LEFT else CropMargins.Side.RIGHT)
            if (inX && minOf(abs(at.y - top), abs(at.y - bottom)) < reachY) add(if (abs(at.y - top) < abs(at.y - bottom)) CropMargins.Side.TOP else CropMargins.Side.BOTTOM)
        }
        return near.ifEmpty { if (inX && inY) CropMargins.Side.entries.toSet() else emptySet() }
    }
    Canvas(
        Modifier.matchParentSize().semantics { contentDescription = "What stays of page ${page + 1}" }.pointerHoverIcon(PointerIcon(Cursor(cursor)))
            .pointerInput(page) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val side = held(event.changes.first().position, Size(size.width.toFloat(), size.height.toFloat()), 14 * density)
                        val x = CropMargins.Side.LEFT in side || CropMargins.Side.RIGHT in side; val y = CropMargins.Side.TOP in side || CropMargins.Side.BOTTOM in side
                        cursor = when {
                            side.isEmpty() -> Cursor.DEFAULT_CURSOR; side.size == 4 -> Cursor.MOVE_CURSOR
                            x && y -> if ((CropMargins.Side.LEFT in side) == (CropMargins.Side.TOP in side)) Cursor.NW_RESIZE_CURSOR else Cursor.NE_RESIZE_CURSOR
                            x -> Cursor.E_RESIZE_CURSOR; else -> Cursor.N_RESIZE_CURSOR
                        }
                    }
                }
            }
            .pullAbout(page to crop, { at, room -> sides = held(at, Size(room.width.toFloat(), room.height.toFloat()), reach) }) { by, room -> if (sides.isNotEmpty()) crop.drag(sides, by.x / room.width, by.y / room.height) }
    ) {
        val from = Offset(margins.left * size.width, margins.top * size.height)
        val to = Offset((1 - margins.right) * size.width, (1 - margins.bottom) * size.height)
        val shade = Color.Black.copy(alpha = if (inUse) 0.5f else 0.12f)
        clipRect(from.x, from.y, to.x, to.y, androidx.compose.ui.graphics.ClipOp.Difference) { drawRect(shade) }
        drawRect(line, from, Size(to.x - from.x, to.y - from.y), style = Stroke(2.dp.toPx()))
        val grip = 9.dp.toPx()
        for (x in listOf(from.x, (from.x + to.x) / 2, to.x)) for (y in listOf(from.y, (from.y + to.y) / 2, to.y)) if (x != (from.x + to.x) / 2 || y != (from.y + to.y) / 2) {
            drawRect(Color.White, Offset(x - grip / 2, y - grip / 2), Size(grip, grip)); drawRect(line, Offset(x - grip / 2, y - grip / 2), Size(grip, grip), style = Stroke(1.5.dp.toPx()))
        }
    }
}

// endregion

// region Sign

@Composable
fun SignPage(tool: ToolTab, source: Source, page: Int, width: Dp) = Box(Modifier.shadow(4.dp).placedAs(tool, width)) {
    SheetPicture(source, page, width)
    val signature = tool.signature ?: return@Box
    val picture = remember(signature) { org.jetbrains.skia.Image.makeFromEncoded(signature).toComposeImageBitmap() }
    val size = source.sizes[page]
    val scale = with(LocalDensity.current) { width.toPx() } / size.width
    val place = tool.place
    val shrink = minOf(1f, size.width / place.width, size.height / place.height)
    val wide = place.width * shrink; val high = place.height * shrink
    val left = (size.width - wide) * place.across; val top = (size.height - high) * place.down
    val inUse = tool.chosen(source.sizes.size)?.contains(page) == true
    val now by rememberUpdatedState(listOf(left, top, wide, high))
    fun put(left: Float, top: Float, wide: Float, high: Float) {
        tool.place = SignPlace(if (size.width - wide < 1) 0f else (left / (size.width - wide)).coerceIn(0f, 1f), if (size.height - high < 1) 0f else (top / (size.height - high)).coerceIn(0f, 1f), wide, high)
    }
    var resizing by remember { mutableStateOf(false) }
    val corner = with(LocalDensity.current) { 18.dp.toPx() }
    Canvas(Modifier.matchParentSize().semantics { contentDescription = "Your signature on page ${page + 1}" }.pointerHoverIcon(PointerIcon(Cursor(Cursor.MOVE_CURSOR))).pullAbout(Triple(page, scale, signature), { at, _ ->
        val (l, t, w, h) = now
        resizing = hypot(at.x - (l + w) * scale, at.y - (t + h) * scale) < corner
        // Pressing on an empty place brings it there.
        if (!resizing && (at.x / scale !in l..l + w || at.y / scale !in t..t + h)) put(at.x / scale - w / 2, at.y / scale - h / 2, w, h)
    }) { by, _ ->
        // From where it is now: the window may not have been drawn again since the last move.
        val (l, t, w, h) = tool.place.let { p -> val k = minOf(1f, size.width / p.width, size.height / p.height); listOf((size.width - p.width * k) * p.across, (size.height - p.height * k) * p.down, p.width * k, p.height * k) }
        if (resizing) { val wider = (w + by.x / scale).coerceIn(24f, size.width - l); val factor = minOf(wider / w, (size.height - t) / h); put(l, t, w * factor, h * factor) } else put(l + by.x / scale, t + by.y / scale, w, h)
    }) {
        val at = androidx.compose.ui.unit.IntOffset((left * scale).toInt(), (top * scale).toInt())
        drawImage(picture, dstOffset = at, dstSize = androidx.compose.ui.unit.IntSize((wide * scale).toInt(), (high * scale).toInt()), alpha = if (inUse) 1f else 0.25f, filterQuality = FilterQuality.Medium)
        drawRect(Blue, Offset(left, top) * scale, Size(wide, high) * scale, style = Stroke(1.dp.toPx()))
        drawCircle(Color.White, 6.dp.toPx(), Offset(left + wide, top + high) * scale); drawCircle(Blue, 6.dp.toPx(), Offset(left + wide, top + high) * scale, style = Stroke(2.dp.toPx()))
    }
    val letters = with(LocalDensity.current) { (9f * scale).toSp() }
    tool.below.forEachIndexed { row, text ->
        Box(Modifier.offset(with(LocalDensity.current) { (left * scale).toDp() }, with(LocalDensity.current) { ((top + high + 9f * (0.55f + 1.3f * row)) * scale).toDp() })) { androidx.compose.foundation.text.BasicText(text, style = TextStyle(Color.Black, letters), maxLines = 1) }
    }
}

@Composable
fun SignSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    LaunchedEffect(Unit) { desk.tools.readSignatures() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Words("Your signature", weight = FontWeight.SemiBold)
        desk.tools.kept.take(5).forEach { file ->
            val bytes = remember(file) { runCatching { file.readBytes() }.getOrNull() } ?: return@forEach
            val on = tool.signature?.contentEquals(bytes) == true
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White).border(if (on) 2.dp else 1.dp, if (on) colours.accentLine else colours.line, RoundedCornerShape(8.dp)).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val picture = remember(file) { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }
                Image(picture, "Use this signature", Modifier.weight(1f).height(56.dp).clickable(role = Role.RadioButton) { desk.tools.useSignature(tool, bytes, false) }.semantics { selected = on }.padding(6.dp), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium)
                CompositionLocalProvider(LocalColours provides Light) { IconPress(LightboxIcons.Delete, "Delete this signature", width = 30.dp, height = 30.dp, sign = 15.dp) { desk.tools.forget(file); if (on) tool.signature = null } }
            }
        }
        Row { Press("Draw", icon = LightboxIcons.Annotate, height = 32.dp) { desk.ask = Ask.Pad(tool, true) }; Press("Type", icon = LightboxIcons.Text, height = 32.dp) { desk.ask = Ask.Pad(tool, false) }; Press("Picture", icon = LightboxIcons.Image, height = 32.dp) { desk.pickSignature(tool) } }
        Words(if (tool.signature == null) "Draw it, type it, or take a photo of it on white paper. The paper is taken away." else "Pull it to where it should be. Its corner makes it larger or smaller.", color = colours.muted, lines = 3)
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Words("Below it", weight = FontWeight.SemiBold)
        Field(tool.signer, { tool.signer = it }, "Your name, can stay empty", Modifier.fillMaxWidth())
        Tick("Today's date", tool.withDate) { tool.withDate = it }
    }
    LaunchedEffect(Unit) { if (tool.which == Pages.NOT_FIRST || tool.which == Pages.ALL && tool.signature == null) tool.which = Pages.THIS }
    if ((tool.current?.pages ?: 1) > 1) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Words("Sign on", weight = FontWeight.SemiBold)
        Choose(listOf(Pages.THIS to "Page ${tool.page + 1}", Pages.ALL to "Every page", Pages.SOME to "Some"), tool.which) { tool.which = it }
        if (tool.which == Pages.SOME) Field(tool.some, { tool.some = it }, "1-3, 7, 10-12", Modifier.fillMaxWidth())
    }
}

private val HANDS = listOf("Segoe Script", "Ink Free", "Lucida Handwriting", "Brush Script MT", "Freestyle Script", "Mistral")

/** Where a signature is drawn or typed. */
@Composable
fun SignPad(draws: Boolean, onClose: () -> Unit, onDone: (ByteArray, Boolean) -> Unit) {
    // Not a state: it is another one each time the pad is drawn, and nobody draws it.
    val finish = remember { arrayOf({}) }
    val here = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (draws) here.requestFocus() }
    Card(Modifier.padding(8.dp).width(600.dp).onKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) { finish[0](); true } else false }.focusRequester(here).focusable(), 20.dp) { Pad(draws, onClose, onDone, { finish[0]() }) { finish[0] = it } }
}

@Composable
private fun ColumnScope.Pad(draws: Boolean, onClose: () -> Unit, onDone: (ByteArray, Boolean) -> Unit, finish: () -> Unit, onReady: (() -> Unit) -> Unit) {
    val colours = LocalColours.current
    var ink by remember { mutableIntStateOf(0x101820) }
    var keep by remember { mutableStateOf(true) }
    val lines = remember { mutableStateListOf<List<Triple<Float, Float, Long>>>() }
    var text by remember { mutableStateOf("") }
    val hands = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet().let { all -> HANDS.filter { it in all } }.ifEmpty { listOf(Font.SERIF) } }
    var hand by remember { mutableStateOf(hands.first()) }
    val picture = if (draws) null else remember(text, hand, ink) { if (text.isBlank()) null else typed(text, hand, ink) }
    Words(if (draws) "Draw your signature" else "Type your signature", size = 18, weight = FontWeight.Bold)
    if (!draws) Field(text, { text = it.take(60) }, "Your name", Modifier.fillMaxWidth().padding(top = 12.dp), onDone = { finish() }, focus = remember { FocusRequester() }.also { LaunchedEffect(Unit) { it.requestFocus() } })
    val isReady = if (draws) lines.isNotEmpty() else picture != null
    fun use() { if (isReady) onDone(png(if (draws) drawn(lines, ink) else picture!!), keep) }
    SideEffect { onReady(::use) }
    Box(Modifier.padding(vertical = 14.dp).fillMaxWidth().weight(1f, false).height(200.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).border(1.dp, colours.line, RoundedCornerShape(10.dp)), Alignment.Center) {
        if (draws) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Draw here" }.pointerHoverIcon(PointerIcon(Cursor(Cursor.CROSSHAIR_CURSOR))).pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first()
                        fun at() = Triple(change.position.x / density, change.position.y / density, change.uptimeMillis)
                        if (change.pressed && !change.previousPressed) lines += listOf(at())
                        else if (change.pressed && lines.isNotEmpty()) lines[lines.lastIndex] = lines.last() + at()
                        change.consume()
                    }
                }
            }) {
                drawLine(Color(0x33000000), Offset(30.dp.toPx(), size.height * 0.74f), Offset(size.width - 30.dp.toPx(), size.height * 0.74f), 1.dp.toPx())
                strokes(lines).forEach { (from, middle, to, wide) ->
                    drawPath(Path().apply { moveTo(from.x * density, from.y * density); quadraticTo(middle.x * density, middle.y * density, to.x * density, to.y * density) }, Color(ink or -0x1000000), style = Stroke(wide * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            if (lines.isEmpty()) Words("Hold the mouse button and draw", color = Color(0xFF50565B))
        } else picture?.let { Image(it.toComposeImageBitmap(), null, Modifier.fillMaxSize().padding(20.dp), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) }
    }
    if (!draws && hands.size > 1) Row(Modifier.horizontalScroll(rememberScrollState())) { hands.forEach { name -> Press(name, if (hand == name) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { hand = name } } }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        listOf("Black" to 0x101820, "Blue" to 0x1A3A9C).forEach { (name, color) -> InkDot(name, color or -0x1000000, ink == color) { ink = color } }
        Spacer(Modifier.weight(1f))
        if (draws) Press("Clear", enabled = lines.isNotEmpty(), height = 32.dp) { lines.clear() }
    }
    Tick("Keep it on this computer for next time", keep) { keep = it }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
        Press("Cancel", onClick = onClose)
        Press("Use it", Kind.MAIN, isReady, onClick = ::use)
    }
}

private data class Curve(val from: Offset, val middle: Offset, val to: Offset, val wide: Float)

/** Curves through the middles of what the mouse did, thinner where it was quick, as a pen writes. */
private fun strokes(lines: List<List<Triple<Float, Float, Long>>>): List<Curve> = lines.flatMap { line ->
    val points = line.filterIndexed { i, p -> i == 0 || i == line.lastIndex || hypot(p.first - line[i - 1].first, p.second - line[i - 1].second) > 0.4f }
    fun at(i: Int) = Offset(points[i].first, points[i].second)
    if (points.size < 2) return@flatMap listOf(Curve(at(0), at(0), at(0) + Offset(0.1f, 0f), 3f))
    var wide = 2.6f
    (1 until points.size).map { i ->
        val speed = hypot(points[i].first - points[i - 1].first, points[i].second - points[i - 1].second) / (points[i].third - points[i - 1].third).coerceAtLeast(1)
        wide += ((3.6f - speed * 1.1f).coerceIn(1.5f, 3.6f) - wide) * 0.25f
        Curve(if (i == 1) at(0) else (at(i - 2) + at(i - 1)) / 2f, at(i - 1), if (i == points.lastIndex) at(i) else (at(i - 1) + at(i)) / 2f, wide)
    }
}

private fun drawn(lines: List<List<Triple<Float, Float, Long>>>, ink: Int): BufferedImage {
    val curves = strokes(lines)
    val all = lines.flatten()
    val left = all.minOf { it.first } - 5; val top = all.minOf { it.second } - 5
    val by = 3f
    return BufferedImage(((all.maxOf { it.first } - left + 5) * by).toInt().coerceAtLeast(1), ((all.maxOf { it.second } - top + 5) * by).toInt().coerceAtLeast(1), BufferedImage.TYPE_INT_ARGB).also { image ->
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            scale(by.toDouble(), by.toDouble()); translate(-left.toDouble(), -top.toDouble())
            color = java.awt.Color(ink)
            curves.forEach { (from, middle, to, wide) -> stroke = BasicStroke(wide, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND); draw(GeneralPath().apply { moveTo(from.x, from.y); quadTo(middle.x, middle.y, to.x, to.y) }) }
            dispose()
        }
    }
}

private fun typed(text: String, hand: String, ink: Int): BufferedImage {
    val font = Font(hand, if (hand == Font.SERIF) Font.ITALIC else Font.PLAIN, 1).deriveFont(110f)
    val layout = java.awt.font.TextLayout(text.trim(), font, java.awt.font.FontRenderContext(null, true, true))
    val shape = layout.getOutline(null)
    val box = shape.bounds
    return BufferedImage(box.width + 16, box.height + 16, BufferedImage.TYPE_INT_ARGB).also { image ->
        image.createGraphics().apply { setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); translate(8 - box.x, 8 - box.y); color = java.awt.Color(ink); fill(shape); dispose() }
    }
}

private fun png(image: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()

// endregion

// region Fill forms

/** Goes to the field [by] places on, also onto another page. */
fun stepField(tool: ToolTab, by: Int) {
    val places = tool.form?.places ?: return
    val at = tool.field?.plus(by) ?: places.indexOfFirst { it.page >= tool.page }
    if (at !in places.indices) return
    tool.page = places[at].page
    tool.field = at
}

/** A page of the form. Its fields are filled in right there. */
@Composable
fun FormPage(desk: Desk, tool: ToolTab, page: Int, roomWide: Dp, roomHigh: Dp) {
    val source = tool.blank ?: return
    val form = tool.form ?: return
    val size = source.sizes[page]
    val width = minOf(roomWide - 14.dp, maxOf(roomHigh * (size.width / size.height), 700.dp))
    val height = width * (size.height / size.width)
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(tool.field) {
        val place = tool.field?.let(form.places::getOrNull) ?: return@LaunchedEffect
        val top = with(density) { (height * place.box.top).toPx() }; val bottom = with(density) { (height * place.box.bottom).toPx() }; val view = with(density) { roomHigh.toPx() }
        if (top < scroll.value + 40 || bottom > scroll.value + view - 40) scroll.animateScrollTo((top - view * 0.4f).toInt().coerceAtLeast(0))
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(scroll), Alignment.TopCenter) {
            Box(Modifier.size(width, height).shadow(4.dp).placedAs(tool, width)) {
                SheetPicture(source, page, width)
                form.places.forEachIndexed { number, place ->
                    if (place.page == page) key(number) {
                        val on = tool.field == number
                        Box(
                            Modifier.offset(width * place.box.left, height * place.box.top).size(width * (place.box.right - place.box.left), height * (place.box.bottom - place.box.top))
                                .background(Blue.copy(alpha = if (on) 0.04f else 0.10f)).border(if (on) 1.5.dp else 0.5.dp, Blue.copy(alpha = if (on) 1f else 0.45f))
                        ) { Place(desk, tool, number, place, width.value / size.width) }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

@Composable
private fun Place(desk: Desk, tool: ToolTab, number: Int, place: FormPlace, scale: Float) {
    val value = tool.values[place.field].orEmpty()
    val name = place.label ?: "Field ${number + 1}"
    val focus = remember { FocusRequester() }
    LaunchedEffect(tool.field == number) { if (tool.field == number) runCatching { focus.requestFocus() } }
    // At any scaling of Windows, letters are as large as the page wants them.
    val letters = with(LocalDensity.current) { (place.letterSize * scale).dp.toSp() }
    val keys = Modifier.onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) false else when {
            it.key == Key.Tab -> { stepField(tool, if (it.isShiftPressed) -1 else 1); true }
            it.key == Key.Enter && place.kind == FormPlace.Kind.TEXT && !place.isMultiline -> { stepField(tool, 1); true }
            else -> false
        }
    }
    var open by remember { mutableStateOf(false) }
    if (place.kind == FormPlace.Kind.TEXT || place.kind == FormPlace.Kind.LIST && place.canType) {
        var focused by remember { mutableStateOf(false) }
        DisposableEffect(focused) { val had = focused; if (had) desk.fieldFocused = true; onDispose { if (had) desk.fieldFocused = false } }
        BasicTextField(
            value, { typed -> tool.values[place.field] = place.longest?.let(typed::take) ?: typed },
            Modifier.fillMaxSize().padding(horizontal = (2 * scale).dp).then(keys).focusRequester(focus).onFocusChanged { focused = it.isFocused; if (it.isFocused && tool.field != number) tool.field = number }.semantics { contentDescription = name },
            textStyle = TextStyle(Color(0xFF10131A), letters, lineHeight = letters * 1.2f), singleLine = !place.isMultiline, cursorBrush = SolidColor(Blue),
            visualTransformation = if (place.isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { inner -> Box(Modifier.fillMaxSize(), if (place.isMultiline) Alignment.TopStart else Alignment.CenterStart) { inner() } }
        )
        if (place.kind == FormPlace.Kind.LIST) Box(Modifier.fillMaxSize(), Alignment.CenterEnd) { Box(Modifier.clickable { tool.field = number; open = true }.padding(4.dp)) { Sign(LightboxIcons.Down, 12.dp, Blue) } }
    } else {
        val chosen = if (place.kind == FormPlace.Kind.CHECK) value == Forms.ON else value.isNotEmpty() && value == place.option
        fun use() {
            tool.field = number
            when (place.kind) { FormPlace.Kind.CHECK -> tool.values[place.field] = if (chosen) "" else Forms.ON; FormPlace.Kind.RADIO -> tool.values[place.field] = place.option; else -> open = true }
        }
        Box(
            Modifier.fillMaxSize().then(keys).focusRequester(focus).clickable(role = when (place.kind) { FormPlace.Kind.CHECK -> Role.Checkbox; FormPlace.Kind.RADIO -> Role.RadioButton; else -> Role.DropdownList }, onClick = ::use)
                .semantics { contentDescription = if (place.kind == FormPlace.Kind.RADIO) "$name, ${place.option}" else name; selected = chosen }, if (place.kind == FormPlace.Kind.LIST) Alignment.CenterStart else Alignment.Center
        ) {
            when (place.kind) {
                FormPlace.Kind.CHECK -> if (chosen) Canvas(Modifier.fillMaxSize()) { drawPath(Path().apply { moveTo(size.width * 0.2f, size.height * 0.52f); lineTo(size.width * 0.42f, size.height * 0.74f); lineTo(size.width * 0.8f, size.height * 0.26f) }, Color(0xFF10131A), style = Stroke(size.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
                FormPlace.Kind.RADIO -> if (chosen) Box(Modifier.fillMaxSize(0.55f).background(Color(0xFF10131A), CircleShape))
                else -> { androidx.compose.foundation.text.BasicText(value, Modifier.padding(horizontal = (2 * scale).dp), TextStyle(Color(0xFF10131A), letters), maxLines = 1); Box(Modifier.fillMaxSize().padding(end = 4.dp), Alignment.CenterEnd) { Sign(LightboxIcons.Down, 12.dp, Blue) } }
            }
        }
    }
    if (open) Popover({ open = false }) { Card(Modifier.widthIn(min = 160.dp, max = 320.dp).heightIn(max = 320.dp)) { Column(Modifier.verticalScroll(rememberScrollState())) {
        MenuItem("Nothing", icon = if (value.isEmpty()) LightboxIcons.Check else null) { open = false; tool.values[place.field] = "" }
        place.options.forEach { option -> MenuItem(option, icon = if (value == option) LightboxIcons.Check else null) { open = false; tool.values[place.field] = option } }
    } } }
}

@Composable
fun FormSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    val places = tool.form?.places ?: return
    if (places.isEmpty()) return Words("This PDF has no fields to fill in. To write on it anyway, open it and use Text under Annotate.", color = colours.muted, lines = 4)
    val names = places.map { it.field }.distinct()
    Column {
        Words("${names.count { !tool.values[it].isNullOrEmpty() }} of ${names.size} filled in", size = 18, weight = FontWeight.SemiBold)
        Words("Click a field and type. Tab goes to the next one.", color = colours.muted, lines = 2)
    }
    Row { Press("Field before", icon = LightboxIcons.Previous, height = 32.dp, enabled = (tool.field ?: 0) > 0) { stepField(tool, -1) }; Press("Next field", icon = LightboxIcons.Next, height = 32.dp, enabled = (tool.field ?: -1) < places.lastIndex) { stepField(tool, 1) } }
    Column {
        Tick("Fix what is filled in", tool.fix) { tool.fix = it }
        Words("It becomes a part of the page and cannot be changed later.", Modifier.padding(start = 34.dp), colours.muted, lines = 2)
    }
}

// endregion
