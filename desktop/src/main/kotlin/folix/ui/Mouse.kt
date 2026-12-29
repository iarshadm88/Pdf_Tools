package folix.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/** Follows the mouse from pressing to letting go, in the measure of this place. */
fun Modifier.pull(onMove: (Float) -> Unit, onDone: () -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        onMove(down.position.x)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            onMove(change.position.x)
            change.consume()
            if (!change.pressed) break
        }
        onDone()
    }
}

/** The same in both directions, as shares of this place from its top left. */
fun Modifier.pullIn(onDone: () -> Unit = {}, onMove: (Float, Float) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        fun tell(at: androidx.compose.ui.geometry.Offset) = onMove((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f))
        val down = awaitFirstDown()
        down.consume()
        tell(down.position)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            tell(change.position)
            change.consume()
            if (!change.pressed) break
        }
        onDone()
    }
}

/** Pulling things about. [onStart] gets where the button went down, however quick the mouse is. */
fun Modifier.pullTo(key: Any?, onStart: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit, onMove: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit, onDone: () -> Unit) = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        onStart(down.position, size)
        var last = down.position
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (change.position != last) onMove(change.position - last, size)
            last = change.position
            change.consume()
            if (!change.pressed) break
        }
        onDone()
    }
}

fun Modifier.pullAbout(key: Any?, onStart: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit, onMove: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit) = pullTo(key, onStart, onMove) {}

/** Where the mouse is, pressed or not. */
fun Modifier.pointerMovesIn(onMove: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope { while (true) { val event = awaitPointerEvent(PointerEventPass.Initial); if (event.type == PointerEventType.Move || event.type == PointerEventType.Enter) onMove(event.changes.first().position, size) } }
}

fun Modifier.pointerMoves(onMove: (androidx.compose.ui.geometry.Offset) -> Unit) = pointerMovesIn { at, _ -> onMove(at) }

/** The wheel. True from [onTurn] if it was used up. */
fun Modifier.wheel(key: Any?, first: Boolean = false, onTurn: (Float, androidx.compose.ui.geometry.Offset, PointerKeyboardModifiers) -> Boolean) = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(if (first) PointerEventPass.Initial else PointerEventPass.Main)
            if (event.type != PointerEventType.Scroll) continue
            val change = event.changes.first()
            if (!change.isConsumed && change.scrollDelta.y != 0f && onTurn(change.scrollDelta.y, change.position, event.keyboardModifiers)) event.changes.forEach { it.consume() }
        }
    }
}

fun Modifier.onRightClick(key: Any?, onClick: (androidx.compose.ui.geometry.Offset) -> Unit) = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed && !event.changes.first().isConsumed) {
                event.changes.forEach { it.consume() }
                onClick(event.changes.first().position)
            }
        }
    }
}

fun Modifier.onPlacedInWindow(onPlace: (androidx.compose.ui.geometry.Offset) -> Unit) = onGloballyPositioned { onPlace(it.positionInWindow()) }

fun Modifier.onFocused(onChange: (Boolean) -> Unit) = onFocusChanged { onChange(it.isFocused) }
