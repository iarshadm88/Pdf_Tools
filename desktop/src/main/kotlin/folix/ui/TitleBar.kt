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
import folix.desk.Desk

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
fun TabStrip(desk: Desk, chrome: Chrome, logo: Painter) {
    val colours = LocalColours.current
    var end by remember { mutableStateOf(0f) }
    LaunchedEffect(colours.isDark) { chrome.dark(colours.isDark) }
    Row(
        Modifier.fillMaxWidth().height(Chrome.HEIGHT.dp).background(colours.bar)
            .onPointerEvent(PointerEventType.Move) { chrome.mouse(it.changes.first().position.x < end) }.onPointerEvent(PointerEventType.Enter) { chrome.mouse(it.changes.first().position.x < end) }
            .padding(start = 8.dp, end = chrome.right.dp), verticalAlignment = Alignment.Bottom
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val count = (desk.tabs.size + desk.tools.open.size).coerceAtLeast(1)
            val room = maxWidth - 96.dp - 4.dp * count
            // The one that is open keeps its name, however many there are.
            val front = (room / count).coerceIn(136.dp, 216.dp)
            val each = if (room / count >= 136.dp) front else ((room - front) / (count - 1).coerceAtLeast(1)).coerceIn(44.dp, 216.dp)
            Row(Modifier.horizontalScroll(rememberScrollState()).onGloballyPositioned { end = it.size.width.toFloat() + it.positionInBar() }, Arrangement.spacedBy(4.dp), Alignment.Bottom) {
                val home = desk.tab == null && desk.toolTab == null
                Hint("Home") {
                    Box(Modifier.size(44.dp, 34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (home) colours.ground else colours.bar).clickable(role = Role.Tab) { desk.show(null) }.semantics { contentDescription = "Home"; selected = home }, Alignment.Center) {
                        Image(logo, null, Modifier.size(24.dp))
                    }
                }
                desk.tabs.forEach { tab ->
                    key(tab) {
                        val on = desk.tab === tab
                        Hint(tab.file?.path ?: tab.name) {
                            Row(
                                Modifier.width(if (on) front else each).height(34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (on) colours.surface else colours.bar)
                                    .onPointerEvent(PointerEventType.Press) { if (it.button == PointerButton.Tertiary) desk.close(tab) }
                                    .clickable(role = Role.Tab) { desk.show(tab) }.semantics { selected = on }.padding(start = 12.dp, end = 5.dp),
                                Arrangement.spacedBy(6.dp), Alignment.CenterVertically
                            ) {
                                Words(tab.name, Modifier.weight(1f), if (on) colours.ink else colours.muted, if (on) FontWeight.SemiBold else FontWeight.Normal)
                                if (tab.isChanged) Box(Modifier.size(8.dp).background(colours.accentLine, CircleShape).semantics { contentDescription = "Not saved yet" })
                                if (on || each > 110.dp) IconPress(LightboxIcons.Close, "Close ${tab.name}", if (on) "Ctrl W" else null, width = 24.dp, height = 24.dp, sign = 11.dp) { desk.close(tab) }
                            }
                        }
                    }
                }
                desk.tools.open.forEach { tool ->
                    key(tool) {
                        val on = desk.toolTab === tool
                        Row(
                            Modifier.width(if (on) front else each).height(34.dp).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(if (on) colours.surface else colours.bar)
                                .onPointerEvent(PointerEventType.Press) { if (it.button == PointerButton.Tertiary) desk.close(tool) }
                                .clickable(role = Role.Tab) { desk.showTool(tool) }.semantics { selected = on }.padding(start = 10.dp, end = 5.dp),
                            Arrangement.spacedBy(7.dp), Alignment.CenterVertically
                        ) {
                            Sign(signOf(tool.tool), 15.dp, if (on) colours.ink else colours.muted)
                            Words(tool.tool.title, Modifier.weight(1f), if (on) colours.ink else colours.muted, if (on) FontWeight.SemiBold else FontWeight.Normal)
                            if (on || each > 110.dp) IconPress(LightboxIcons.Close, "Close ${tool.tool.title}", if (on) "Ctrl W" else null, width = 24.dp, height = 24.dp, sign = 11.dp) { desk.close(tool) }
                        }
                    }
                }
                Box(Modifier.height(34.dp), Alignment.Center) { IconPress(LightboxIcons.Plus, "Open a PDF", "Ctrl O", width = 32.dp, height = 28.dp, sign = 15.dp) { desk.pickAndOpen() } }
            }
        }
    }
}

private fun androidx.compose.ui.layout.LayoutCoordinates.positionInBar(): Float = parentLayoutCoordinates?.parentLayoutCoordinates?.localPositionOf(this, androidx.compose.ui.geometry.Offset.Zero)?.x ?: 0f
