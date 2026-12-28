package com.yourname.pdftoolkit.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Moving pages by hand, without the screen: which order comes out. */
internal object PageMoves {
    /** [block] together, in the order they are in, around where [over] is: behind it when coming from the front. */
    fun dragged(order: List<Int>, block: Set<Int>, over: Int): List<Int> {
        if (over in block) return order
        val held = order.filter { it in block }
        val rest = order.filter { it !in block }
        val forward = order.indexOf(over) > order.indexOfFirst { it in block }
        val at = rest.indexOf(over) + if (forward) 1 else 0
        return rest.take(at) + held + rest.drop(at)
    }

    /** [block] together, so that its first is at [place], from 0. */
    fun placed(order: List<Int>, block: Set<Int>, place: Int): List<Int> {
        val rest = order.filter { it !in block }
        val at = place.coerceIn(0, rest.size)
        return rest.take(at) + order.filter { it in block } + rest.drop(at)
    }
}

/**
 * A grid of pages that can be dragged to another place. Holding a page picks it up; without moving it,
 * that only selects it.
 *
 * @param ids the pages in their order. A page keeps its id when it moves.
 * @param selected the pages that go along if one of them is dragged
 * @param onHold a page was held, before anything has moved
 * @param onMoved the pages were let go in this order, and which of them were dragged
 * @param page draws a page, and what floats under the finger if it is told how many are held
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PageDragGrid(
    ids: List<Int>,
    selected: Set<Int>,
    grid: LazyGridState,
    onHold: (Int) -> Unit,
    onMoved: suspend (List<Int>, Set<Int>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    padding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 240.dp),
    cell: Dp = 104.dp,
    page: @Composable (id: Int, position: Int, held: Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val startPadding = with(density) { padding.calculateLeftPadding(direction).toPx() }
    val edge = with(density) { 88.dp.toPx() }
    val bottomEdge = with(density) { padding.calculateBottomPadding().toPx() }.coerceAtLeast(edge)

    var order by remember { mutableStateOf(ids) }
    var block by remember { mutableStateOf(emptySet<Int>()) }
    var leader by remember { mutableStateOf<Int?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var settling by remember { mutableStateOf(false) }
    val live by rememberUpdatedState(Live(ids, selected, onHold, onMoved, enabled && !settling))
    LaunchedEffect(ids) { if (leader == null) order = ids }

    fun under(at: Offset): Int? {
        val info = grid.layoutInfo
        val x = at.x - startPadding
        val y = at.y + info.viewportStartOffset
        return info.visibleItemsInfo.firstOrNull { x >= it.offset.x && x < it.offset.x + it.size.width && y >= it.offset.y && y < it.offset.y + it.size.height }?.key as? Int
    }

    fun hover() {
        val over = under(finger) ?: return
        val next = PageMoves.dragged(order, block, over)
        if (next == order) return
        // A lazy grid follows its first page wherever that goes. It has to stay where it is.
        val first = grid.firstVisibleItemIndex
        val offset = grid.firstVisibleItemScrollOffset
        val moves = next.getOrNull(first) != order.getOrNull(first)
        order = next
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (moves) scope.launch { grid.scrollToItem(first, offset) }
    }

    // Near the top or the bottom the list goes on by itself, faster towards the edge.
    fun push(): Float {
        if (leader == null) return 0f
        val height = grid.layoutInfo.viewportSize.height
        return when {
            finger.y < edge -> ((finger.y - edge) / edge).coerceAtLeast(-1f)
            finger.y > height - bottomEdge -> ((finger.y - height + bottomEdge) / edge).coerceAtMost(1f)
            else -> 0f
        }
    }
    val pushing by remember(edge, bottomEdge) { derivedStateOf { push() != 0f } }
    LaunchedEffect(pushing) {
        if (pushing) while (isActive) {
            withFrameNanos { }
            if (grid.scrollBy(push() * edge * 0.22f) == 0f) {
                // The end. It goes on when the finger turns back.
                val at = finger
                snapshotFlow { finger }.first { it != at }
            } else hover()
        }
    }

    Box(
        modifier.pointerInput(grid) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!live.enabled) return@awaitEachGesture
                val id = under(down.position) ?: return@awaitEachGesture
                // Held long enough without moving away or letting go?
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed || event.changes.size > 1) break
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    }
                }
                if (ended != null) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                val block0 = if (id in live.selected) live.selected else setOf(id)
                live.onHold(id)
                var moved = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        // Neither the page below nor the list may have this touch any more.
                        event.changes.forEach { it.consume() }
                        if (!change.pressed) break
                        if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            order = live.ids
                            block = block0
                            leader = id
                        }
                        if (moved) {
                            finger = change.position
                            hover()
                        }
                    }
                } finally {
                    val result = order
                    leader = null
                    if (moved && result != live.ids) {
                        settling = true
                        scope.launch {
                            try {
                                live.onMoved(result, block0)
                            } finally {
                                // If it did not work, everything is where it was.
                                order = live.ids
                                block = emptySet()
                                settling = false
                            }
                        }
                    } else {
                        order = live.ids
                        block = emptySet()
                    }
                }
            }
        }
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(cell), state = grid, modifier = Modifier.fillMaxSize(), contentPadding = padding,
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(order.size, key = { order[it] }) { position ->
                val id = order[position]
                Box(Modifier.animateItemPlacement().graphicsLayer { alpha = if (leader != null && id in block) 0.35f else 1f }) { page(id, position, 0) }
            }
        }
        val held = leader
        if (held != null) {
            val size = grid.layoutInfo.visibleItemsInfo.firstOrNull()?.size
            if (size != null) {
                val width = with(density) { size.width.toDp() }
                Box(
                    Modifier.width(width).graphicsLayer {
                        // Above the finger, or it could not be seen.
                        translationX = finger.x - size.width / 2f
                        translationY = finger.y - size.height * 0.75f
                        scaleX = 1.08f
                        scaleY = 1.08f
                        shadowElevation = 12.dp.toPx()
                    }
                ) { page(held, order.indexOf(held), block.size) }
            }
        }
    }
}

private class Live(val ids: List<Int>, val selected: Set<Int>, val onHold: (Int) -> Unit, val onMoved: suspend (List<Int>, Set<Int>) -> Unit, val enabled: Boolean)
