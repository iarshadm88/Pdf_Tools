package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.screens.PdfImageOverlay
import com.yourname.pdftoolkit.ui.screens.PdfTextOverlay
import com.yourname.pdftoolkit.ui.screens.PlacedItem
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlin.math.atan2
import kotlin.math.roundToInt

/** What a finger on the selected item has hold of. */
internal enum class Grip { BODY, SIZE, TURN }

private val REACH = 24.dp
private val KNOB = 13.dp
private val TURN_ARM = 34.dp

/** Where the round handles are, in points on the page. */
internal data class Knobs(val size: Offset, val turn: Offset)

/**
 * The size handle is on a corner and the turn handle above the item. When those are off the page,
 * where no finger can reach them, another corner or the space below is used.
 */
internal fun knobs(box: ItemBox, page: Size, arm: Float, edge: Float): Knobs {
    fun fits(p: Offset) = p.x in edge..(page.width - edge) && p.y in edge..(page.height - edge)
    fun kept(p: Offset) = Offset(
        p.x.coerceIn(edge, maxOf(edge, page.width - edge)), p.y.coerceIn(edge, maxOf(edge, page.height - edge))
    )
    val right = box.left + box.width
    val bottom = box.top + box.height
    val corners = listOf(Offset(right, bottom), Offset(box.left, bottom), Offset(right, box.top), Offset(box.left, box.top)).map(box::onPage)
    val ends = listOf(Offset(box.middle.x, box.top - arm), Offset(box.middle.x, bottom + arm)).map(box::onPage)
    return Knobs(corners.firstOrNull(::fits) ?: kept(corners.first()), ends.firstOrNull(::fits) ?: kept(ends.first()))
}

/** What is under [at], or null. All lengths are in points. A small item keeps its middle for moving. */
internal fun gripAt(at: Offset, box: ItemBox, knobs: Knobs, reach: Float): Grip? {
    val toMiddle = (at - box.middle).getDistance()
    val toSize = (at - knobs.size).getDistance()
    val toTurn = (at - knobs.turn).getDistance()
    val slack = Offset((reach - box.width / 2f).coerceAtLeast(0f), (reach - box.height / 2f).coerceAtLeast(0f))
    return when {
        toTurn <= reach && toTurn <= toSize && toTurn < toMiddle -> Grip.TURN
        toSize <= reach && toSize < toMiddle -> Grip.SIZE
        box.contains(at, slack) -> Grip.BODY
        else -> null
    }
}

/** One page's stamps, texts and pictures while they are being moved. */
internal class ItemMover(private val zoom: ViewerZoom) {
    var items: List<PlacedItem> = emptyList()
    var selectedId: String? = null
    var page = Size.Zero
    var onSelect: (String?) -> Unit = {}
    var onChange: (PlacedItem, PlacedItem) -> Unit = { _, _ -> }
    var onOpen: (PlacedItem) -> Unit = {}

    /** The item as it is under the finger. It is only handed on, and undoable, once let go. */
    var draft by mutableStateOf<PlacedItem?>(null)

    /** While a finger is on it the handles are out of the way. */
    var held by mutableStateOf(false)
        private set

    suspend fun detect(input: PointerInputScope) = with(input) {
        awaitEachGesture {
            // Before the page and its list see it.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || page.isEmpty() || size.width == 0) return@awaitEachGesture
            val perPoint = size.width / page.width
            val reach = REACH.toPx() / zoom.scale / perPoint
            val slop = viewConfiguration.touchSlop / zoom.scale
            val at = down.position / perPoint
            val chosen = items.firstOrNull { it.id == selectedId }
            val start = chosen?.box(page)
            val grip = start?.let { gripAt(at, it, knobs(it, page, TURN_ARM.toPx() / zoom.scale / perPoint, reach / 2f), reach) }

            if (chosen == null || start == null || grip == null) {
                val hit = items.lastOrNull { item ->
                    val box = item.box(page)
                    box.contains(at, Offset((reach - box.width / 2f).coerceAtLeast(0f), (reach - box.height / 2f).coerceAtLeast(0f)))
                }
                if (hit == null && selectedId == null) return@awaitEachGesture
                // A tap selects or lets go. Anything longer is still the page's to scroll.
                down.consume()
                if (endsAsTap(down, slop)) onSelect(hit?.id)
                return@awaitEachGesture
            }

            down.consume()
            zoom.held = true
            var middle = start.middle
            var scale = 1f
            var turn = chosen.turn
            var moved = false
            var letGo = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val fingers = event.changes.filter { it.pressed }
                    if (fingers.isEmpty()) {
                        event.changes.forEach { it.consume() }
                        letGo = true
                        break
                    }
                    val now = fingers.first().position
                    if (!moved && fingers.size == 1 && (now - down.position).getDistance() <= slop) {
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    if (grip == Grip.BODY) {
                        if (fingers.size > 1) {
                            // Two fingers move, size and turn it at once.
                            val from = event.calculateCentroid(useCurrent = false)
                            val to = event.calculateCentroid(useCurrent = true)
                            if (from != Offset.Unspecified && to != Offset.Unspecified) middle += (to - from) / perPoint
                            scale *= event.calculateZoom()
                            turn += event.calculateRotation()
                        } else if (moved) middle += fingers.first().positionChange() / perPoint
                    } else {
                        val from = at - start.middle
                        val to = now / perPoint - start.middle
                        if (grip == Grip.SIZE) scale = to.getDistance() / from.getDistance().coerceAtLeast(1f)
                        else turn = chosen.turn + degrees(to) - degrees(from)
                    }
                    moved = true
                    held = true
                    draft = chosen.placed(page, middle, scale, if (turn == chosen.turn) turn else snappedTurn(turn))
                    event.changes.forEach { it.consume() }
                }
            } finally {
                zoom.held = false
                held = false
                if (!letGo) draft = null
            }
            val result = draft
            if (!moved) onOpen(chosen)
            else if (result == null || result == chosen) draft = null
            else onChange(chosen, result)
        }
    }

    private suspend fun AwaitPointerEventScope.endsAsTap(down: PointerInputChange, slop: Float): Boolean {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || event.changes.size > 1 || (change.position - down.position).getDistance() > slop) return false
            if (!change.pressed) {
                change.consume()
                return true
            }
        }
    }

    private fun degrees(way: Offset) = (atan2(way.y, way.x) * 180f / Math.PI).toFloat()
}

/** Draws the items of a page, and the handles of the selected one. */
@Composable
internal fun BoxScope.PlacedItems(mover: ItemMover, items: List<PlacedItem>, page: Size, size: IntSize, selectedId: String?, enabled: Boolean, zoom: ViewerZoom) {
    // The page shows what was let go of until the change comes back, so it never jumps.
    LaunchedEffect(items) { if (!mover.held) mover.draft = null }
    if (page.isEmpty() || size.width == 0) return
    val perPoint = size.width / page.width
    val density = LocalDensity.current
    val draft = mover.draft
    val shown = if (draft == null) items else items.map { if (it.id == draft.id) draft else it }

    // What hangs over the edge is cut off, as it is in the saved file.
    Box(Modifier.matchParentSize().clipToBounds()) {
        shown.filterIsInstance<PdfImageOverlay>().forEach { picture ->
            AsyncImage(
                model = picture.uri, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.at(picture.box(page), perPoint, density.density)
            )
        }
    }
    val texts = shown.filterIsInstance<PdfTextOverlay>()
    if (texts.isNotEmpty()) Canvas(Modifier.matchParentSize().clipToBounds()) {
        drawIntoCanvas { canvas -> texts.forEach { canvas.nativeCanvas.drawItemText(it, page, perPoint) } }
    }

    // For TalkBack: touches are handled for the page as a whole.
    val pictureName = stringResource(R.string.viewer_inserted_picture)
    val moves = listOf(
        stringResource(R.string.viewer_move_up) to Offset(0f, -12f), stringResource(R.string.viewer_move_down) to Offset(0f, 12f),
        stringResource(R.string.viewer_move_left) to Offset(-12f, 0f), stringResource(R.string.viewer_move_right) to Offset(12f, 0f)
    )
    shown.forEach { item ->
        val box = item.box(page)
        Box(Modifier.at(box, perPoint, density.density).semantics {
            contentDescription = if (item is PdfTextOverlay) item.text else pictureName
            if (!enabled) return@semantics
            selected = item.id == selectedId
            onClick { if (item.id == selectedId) mover.onOpen(item) else mover.onSelect(item.id); true }
            customActions = moves.map { (name, by) ->
                CustomAccessibilityAction(name) { mover.onChange(item, item.placed(page, box.middle + by)); true }
            }
        })
    }

    val chosen = shown.firstOrNull { it.id == selectedId } ?: return
    if (!enabled) return
    val line = Lightbox.colors.accent
    Canvas(Modifier.matchParentSize()) {
        // The same size on screen however far the page is zoomed in.
        val dp = 1.dp.toPx() / zoom.scale
        val box = chosen.box(page)
        val corner = Offset(box.left, box.top) * perPoint
        val gap = 3f * dp
        rotate(box.turn, box.middle * perPoint) {
            val frame = Size(box.width * perPoint + 2 * gap, box.height * perPoint + 2 * gap)
            drawRect(Color.White, corner - Offset(gap, gap), frame, style = Stroke(3.5f * dp))
            drawRect(line, corner - Offset(gap, gap), frame, style = Stroke(1.75f * dp))
        }
        if (mover.held) return@Canvas
        val knobs = knobs(box, page, TURN_ARM.toPx() / zoom.scale / perPoint, REACH.toPx() / zoom.scale / perPoint / 2f)
        val size = knobs.size * perPoint
        val turn = knobs.turn * perPoint
        val radius = KNOB.toPx() / zoom.scale
        val middle = box.middle * perPoint
        // From the frame's edge to the turn handle.
        val towards = (turn - middle).let { if (it.getDistance() == 0f) it else it / it.getDistance() }
        drawLine(line, turn - towards * (TURN_ARM.toPx() / zoom.scale - gap), turn, 1.75f * dp)
        knob(turn, radius, line, dp)
        knob(size, radius, line, dp)
        val r = radius * 0.46f
        val thin = Stroke(1.75f * dp, cap = StrokeCap.Round)
        // Turn: most of a circle with an arrow head.
        drawArc(line, -60f, 290f, false, turn - Offset(r, r), Size(2 * r, 2 * r), style = thin)
        val tip = turn + Offset(r, 0f).turned(-60f)
        drawLine(line, tip, tip + Offset(-0.75f * r, -0.35f * r), thin.width, StrokeCap.Round)
        drawLine(line, tip, tip + Offset(-0.35f * r, 0.75f * r), thin.width, StrokeCap.Round)
        // Size: an arrow with two heads, pointing away from the item.
        val away = Math.toDegrees(atan2(size.y - middle.y, size.x - middle.x).toDouble()).toFloat()
        rotate(away, size) {
            drawLine(line, size - Offset(r * 1.2f, 0f), size + Offset(r * 1.2f, 0f), thin.width, StrokeCap.Round)
            listOf(1f, -1f).forEach { side ->
                val end = size + Offset(r * 1.2f * side, 0f)
                drawLine(line, end, end + Offset(-0.6f * r * side, 0.6f * r), thin.width, StrokeCap.Round)
                drawLine(line, end, end + Offset(-0.6f * r * side, -0.6f * r), thin.width, StrokeCap.Round)
            }
        }
    }
}

private fun DrawScope.knob(at: Offset, radius: Float, line: Color, dp: Float) {
    drawCircle(Color.White, radius, at)
    drawCircle(line, radius, at, style = Stroke(1.75f * dp))
}

private fun Modifier.at(box: ItemBox, perPoint: Float, density: Float) = this
    .offset { IntOffset((box.left * perPoint).roundToInt(), (box.top * perPoint).roundToInt()) }
    .wrapContentSize(Alignment.TopStart, unbounded = true)
    .size((box.width * perPoint / density).dp, (box.height * perPoint / density).dp)
    .graphicsLayer { rotationZ = box.turn }

@Composable
internal fun rememberItemMover(zoom: ViewerZoom) = remember(zoom) { ItemMover(zoom) }
