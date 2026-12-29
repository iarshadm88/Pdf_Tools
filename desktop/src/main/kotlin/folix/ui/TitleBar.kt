package folix.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jetbrains.JBR
import com.jetbrains.WindowDecorations
import androidx.compose.ui.layout.positionInWindow
import folix.desk.Desk
import folix.desk.Tab
import folix.desk.ToolTab

/** Lets the tabs stand in the window's own title bar. Only the Java runtime that Folix is installed with can do that. */
class Chrome(private val window: ComposeWindow) {
    private val bar: WindowDecorations.CustomTitleBar? = try {
        if (JBR.isWindowDecorationsSupported()) JBR.getWindowDecorations().createCustomTitleBar().also {
            it.height = HEIGHT
            JBR.getWindowDecorations().setCustomTitleBar(window, it)
        } else null
    } catch (e: Throwable) { null }

    val isOurs get() = bar != null
    /** The room that Windows needs for its three buttons. */
    val right: Float get() = bar?.rightInset ?: 0f

    fun dark(on: Boolean) { runCatching { bar?.putProperty("controls.dark", on) } }

    /** Says whether the mouse is on something of ours, or on the empty bar, which moves the window. */
    fun mouse(onContent: Boolean) { bar?.forceHitTest(onContent) }

    companion object { const val HEIGHT = 40f }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TabStrip(desk: Desk, chrome: Chrome) {
    val colours = LocalColours.current
    var end by remember { mutableStateOf(0f) }
    LaunchedEffect(colours.isDark) { chrome.dark(colours.isDark) }
    Row(
        Modifier.fillMaxWidth().height(Chrome.HEIGHT.dp).background(colours.bar)
            .onPointerEvent(PointerEventType.Move) { chrome.mouse(it.changes.first().position.x < end) }.onPointerEvent(PointerEventType.Enter) { chrome.mouse(it.changes.first().position.x < end) }
            .padding(start = 8.dp, end = chrome.right.dp), verticalAlignment = Alignment.Bottom
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val row = desk.row
            val count = row.size.coerceAtLeast(1)
            val room = maxWidth - 96.dp - 4.dp * count
            // The one that is open keeps its name, however many there are. The others keep enough of theirs to be told apart; the wheel moves the row.
            val front = (room / count).coerceIn(136.dp, 216.dp)
            val each = if (room / count >= 136.dp) front else ((room - front) / (count - 1).coerceAtLeast(1)).coerceIn(74.dp, 216.dp)
            val scroll = rememberScrollState()
            var wide by remember { mutableStateOf(0) }
            val step = with(androidx.compose.ui.platform.LocalDensity.current) { (each + 4.dp).toPx() }
            LaunchedEffect(desk.front, row.size) {
                val at = row.indexOf(desk.front ?: return@LaunchedEffect)
                if (at >= 0 && scroll.maxValue > 0) scroll.animateScrollTo((at * step - wide / 3).toInt().coerceIn(0, scroll.maxValue))
            }
            Row(verticalAlignment = Alignment.Bottom) {
                val home = desk.front == null
                Hint("Home") {
                    Box(Modifier.size(44.dp, 34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (home) colours.ground else colours.bar).clickable(role = Role.Tab) { desk.show(null) }.semantics { contentDescription = "Home"; selected = home }, Alignment.Center) {
                        Logo(28.dp)
                    }
                }
                Row(
                    Modifier.weight(1f, fill = false).onGloballyPositioned { wide = it.size.width; end = it.positionInWindow().x + it.size.width + 44 * desk.density }.wheel(row.size) { turn, _, _ -> scroll.dispatchRawDelta(turn * step); true }.horizontalScroll(scroll),
                    Arrangement.spacedBy(4.dp), Alignment.Bottom
                ) {
                    row.forEach { one ->
                        key(one) {
                            val on = desk.front === one
                            when (one) {
                                is Tab -> TabInRow(one.name, one.file?.path ?: one.name, null, on, if (on) front else each, one.isChanged, { desk.show(one) }) { desk.close(one) }
                                is ToolTab -> TabInRow(one.title, one.title, signOf(one.tool), on, if (on) front else each, false, { desk.showTool(one) }) { desk.close(one) }
                                else -> TabInRow("Home", "Home", null, on, if (on) front else each, false, { desk.openNewTab() }) { desk.closeNewTab() }
                            }
                        }
                    }
                }
                Box(Modifier.height(34.dp), Alignment.Center) { IconPress(LightboxIcons.Plus, "New tab", "Ctrl T", width = 32.dp, height = 28.dp, sign = 15.dp) { desk.openNewTab() } }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TabInRow(name: String, hint: String, sign: androidx.compose.ui.graphics.vector.ImageVector?, on: Boolean, width: androidx.compose.ui.unit.Dp, isChanged: Boolean, onShow: () -> Unit, onClose: () -> Unit) {
    val colours = LocalColours.current
    val close by rememberUpdatedState(onClose)
    Hint(hint) {
        Row(
            Modifier.width(width).height(34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (on) colours.surface else colours.bar)
                .onPointerEvent(PointerEventType.Press) { if (it.button == PointerButton.Tertiary) close() }
                .clickable(role = Role.Tab, onClick = onShow).semantics { contentDescription = name; selected = on }.padding(start = if (sign != null) 10.dp else 12.dp, end = 5.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically
        ) {
            if (sign != null) Sign(sign, 15.dp, if (on) colours.ink else colours.muted)
            Words(name, Modifier.weight(1f), if (on) colours.ink else colours.muted, if (on) FontWeight.SemiBold else FontWeight.Normal)
            if (isChanged) Box(Modifier.size(8.dp).background(colours.accentLine, CircleShape).semantics { contentDescription = "Not saved yet" })
            if (on || width > 110.dp) IconPress(LightboxIcons.Close, "Close $name", if (on) "Ctrl W" else null, width = 24.dp, height = 24.dp, sign = 11.dp, onClick = onClose)
        }
    }
}
