package folix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** Below what it belongs to, or at a point in the window, and always inside the window. */
@Composable
fun Popover(onClose: () -> Unit, at: IntOffset? = null, content: @Composable () -> Unit) {
    val place = remember(at) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = at?.x ?: anchorBounds.left
                val y = at?.y ?: (anchorBounds.bottom + 4)
                val left = if (at == null && x + popupContentSize.width > windowSize.width - 8) anchorBounds.right - popupContentSize.width else x
                val top = if (y + popupContentSize.height > windowSize.height - 8) (if (at != null) y - popupContentSize.height else anchorBounds.top - popupContentSize.height - 4) else y
                return IntOffset(left.coerceIn(8, maxOf(8, windowSize.width - popupContentSize.width - 8)), top.coerceIn(8, maxOf(8, windowSize.height - popupContentSize.height - 8)))
            }
        }
    }
    val desk = LocalDesk.current
    DisposableEffect(Unit) { desk?.let { it.menus++ }; onDispose { desk?.let { it.menus-- } } }
    Popup(place, onClose, PopupProperties(focusable = true)) { content() }
}
