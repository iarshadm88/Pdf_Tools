package folix.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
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

/** Pulling things about. [onStart] gets where the button went down, however quick the mouse is. */
fun Modifier.pullAbout(key: Any?, onStart: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit, onMove: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit) = pointerInput(key) {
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
    }
}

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
