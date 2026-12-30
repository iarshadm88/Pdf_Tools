package folix.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours of the Android app (ui/theme/Color.kt), with two more for windows: the bar with tabs, and what the mouse is on. */
class Colours(val ground: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color, val accentLine: Color, val bar: Color, val hover: Color, val isDark: Boolean, val danger: Color) {
    val accent = Color(0xFF1B3FE0)
}

val Light = Colours(Color(0xFFE4E7EA), Color.White, Color(0xFF0A0B0C), Color(0xFF50565B), Color(0x426B7176), Color(0xFF1B3FE0), Color(0xFFCFD4D9), Color(0xFFEDEFF2), false, Color(0xFFB3261E))
val Dark = Colours(Color(0xFF121416), Color(0xFF26292C), Color(0xFFF5F6F7), Color(0xFFA9B0B6), Color(0x428B9298), Color(0xFF8FA5FF), Color(0xFF08090A), Color(0xFF35393D), true, Color(0xFFFFB4AB))
val Black = Colours(Color.Black, Color(0xFF161819), Color.White, Color(0xFFB4BABF), Color(0x428B9298), Color(0xFF8FA5FF), Color.Black, Color(0xFF26292C), true, Color(0xFFFFB4AB))

/** The colours that were chosen in Windows' contrast themes, or null if none is on. */
fun contrastColours(): Colours? = runCatching {
    val kit = java.awt.Toolkit.getDefaultToolkit()
    if (kit.getDesktopProperty("win.highContrast.on") != true) return null
    fun of(name: String) = kit.getDesktopProperty(name) as java.awt.Color
    fun java.awt.Color.here() = Color(rgb)
    val back = of("win.frame.backgroundColor").here()
    val ink = of("win.frame.textColor").here()
    val chosen = of("win.item.highlightColor").here()
    val isDark = back.red + back.green + back.blue < 1.5f
    Colours(back, back, ink, ink, ink, if (chosen.red + chosen.green + chosen.blue < 1.5f == isDark) ink else chosen, back, if (isDark) Color(0xFF333333) else Color(0xFFDDDDDD), isDark, ink)
}.getOrNull()

val LocalColours = staticCompositionLocalOf { Light }
val LocalDesk = staticCompositionLocalOf<folix.desk.Desk?> { null }

val Onest = FontFamily(
    Font("font/onest_regular.ttf", FontWeight.Normal), Font("font/onest_medium.ttf", FontWeight.Medium),
    Font("font/onest_semibold.ttf", FontWeight.SemiBold), Font("font/onest_bold.ttf", FontWeight.Bold)
)

fun letters(color: Color, size: Int = 13, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color, size.sp, weight, fontFamily = Onest, lineHeight = (size * 1.36f).sp, letterSpacing = if (size > 16) (-0.02 * size).sp else 0.sp)

@Composable
fun Words(text: String, modifier: Modifier = Modifier, color: Color = LocalColours.current.ink, weight: FontWeight = FontWeight.Normal, size: Int = 13, lines: Int = 1, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, letters(color, size, weight).copy(textAlign = align), overflow = TextOverflow.Ellipsis, maxLines = lines)

@Composable
fun Sign(icon: ImageVector, size: Dp = 18.dp, color: Color = LocalColours.current.ink, modifier: Modifier = Modifier) {
    val painter = rememberVectorPainter(icon)
    Box(modifier.size(size).drawBehind { with(painter) { draw(this@drawBehind.size, colorFilter = ColorFilter.tint(color)) } })
}

enum class Kind { PLAIN, CHOSEN, MAIN, DANGER }

/** Something to press. It shows where the keyboard is. */
@Composable
fun Modifier.pressable(kind: Kind = Kind.PLAIN, enabled: Boolean = true, radius: Dp = 8.dp, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val colours = LocalColours.current
    val touch = remember { MutableInteractionSource() }
    val hovered by touch.collectIsHoveredAsState()
    val focused by touch.collectIsFocusedAsState()
    val back = when {
        kind == Kind.MAIN -> if (hovered && enabled) Color(0xFF1735C0) else colours.accent
        kind == Kind.CHOSEN -> colours.ink
        hovered && enabled -> colours.hover
        else -> Color.Transparent
    }
    return alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(radius)).background(back)
        .then(if (focused) Modifier.border(2.dp, if (kind == Kind.CHOSEN || kind == Kind.MAIN) (if (kind == Kind.MAIN) Color.White else colours.surface) else colours.accentLine, RoundedCornerShape(radius)) else Modifier)
        .hoverable(touch).clickable(touch, null, enabled, role = role, onClick = onClick)
}

@Composable
private fun inkOf(kind: Kind) = LocalColours.current.let { when (kind) { Kind.MAIN -> Color.White; Kind.CHOSEN -> it.surface; Kind.DANGER -> it.danger; else -> it.ink } }

@Composable
fun Press(text: String, kind: Kind = Kind.PLAIN, enabled: Boolean = true, icon: ImageVector? = null, height: Dp = 36.dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.pressable(kind, enabled, onClick = onClick).height(height).padding(horizontal = if (height < 32.dp) 10.dp else 13.dp).semantics { selected = kind == Kind.CHOSEN },
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically
    ) {
        if (icon != null) Sign(icon, if (height < 32.dp) 15.dp else 18.dp, inkOf(kind))
        Words(text, color = inkOf(kind), weight = if (height < 32.dp) FontWeight.Normal else FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Hint(text: String, content: @Composable () -> Unit) {
    val colours = LocalColours.current
    TooltipArea(
        { Box(Modifier.shadow(6.dp, RoundedCornerShape(6.dp)).background(colours.ink, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 5.dp)) { Words(text, color = colours.surface) } },
        delayMillis = 550, tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 18.dp)), content = content
    )
}

/** An icon to press. [label] is read aloud and shown when the mouse rests on it; [keys] are only shown. */
@Composable
fun IconPress(icon: ImageVector, label: String, keys: String? = null, chosen: Boolean = false, enabled: Boolean = true, width: Dp = 36.dp, height: Dp = 36.dp, sign: Dp = 18.dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Hint(if (keys == null) label else "$label  $keys") {
        val kind = if (chosen) Kind.CHOSEN else Kind.PLAIN
        Box(modifier.pressable(kind, enabled, onClick = onClick).size(width, height).semantics { contentDescription = label; selected = chosen }, Alignment.Center) { Sign(icon, sign, inkOf(kind)) }
    }
}

@Composable
fun Line(modifier: Modifier = Modifier) = Box(modifier.background(LocalColours.current.line))

/** One line to type in. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, icon: ImageVector? = null, secret: Boolean = false, focus: FocusRequester? = null,
    back: Color = LocalColours.current.hover, onDone: () -> Unit = {}, end: @Composable () -> Unit = {}
) {
    val colours = LocalColours.current
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val desk = LocalDesk.current
    DisposableEffect(focused) {
        // As it is now: when this is taken back, the state already says something else.
        val had = focused
        if (had) desk?.fieldFocused = true
        onDispose { if (had) desk?.fieldFocused = false }
    }
    Row(
        modifier.height(36.dp).clip(RoundedCornerShape(8.dp)).background(back).border(if (focused) 1.5.dp else 0.dp, if (focused) colours.accentLine else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 11.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically
    ) {
        if (icon != null) Sign(icon, 16.dp, colours.muted)
        BasicTextField(
            value, onChange, Modifier.weight(1f).then(if (focus != null) Modifier.focusRequester(focus) else Modifier).semantics { contentDescription = hint }, singleLine = true, textStyle = letters(colours.ink),
            interactionSource = touch, cursorBrush = SolidColor(colours.accentLine), keyboardActions = KeyboardActions { onDone() }, keyboardOptions = KeyboardOptions.Default,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (value.isEmpty()) Words(hint, color = colours.muted); inner() } }
        )
        end()
    }
}

/** The same, for when some of the text is chosen from the start. */
@Composable
fun Field(
    value: androidx.compose.ui.text.input.TextFieldValue, onChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit, hint: String, modifier: Modifier = Modifier, icon: ImageVector? = null, secret: Boolean = false, focus: FocusRequester? = null,
    back: Color = LocalColours.current.hover, onDone: () -> Unit = {}, end: @Composable () -> Unit = {}
) {
    val colours = LocalColours.current
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val desk = LocalDesk.current
    DisposableEffect(focused) {
        // As it is now: when this is taken back, the state already says something else.
        val had = focused
        if (had) desk?.fieldFocused = true
        onDispose { if (had) desk?.fieldFocused = false }
    }
    Row(
        modifier.height(36.dp).clip(RoundedCornerShape(8.dp)).background(back).border(if (focused) 1.5.dp else 0.dp, if (focused) colours.accentLine else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 11.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically
    ) {
        if (icon != null) Sign(icon, 16.dp, colours.muted)
        BasicTextField(
            value, onChange, Modifier.weight(1f).then(if (focus != null) Modifier.focusRequester(focus) else Modifier).semantics { contentDescription = hint }, singleLine = true, textStyle = letters(colours.ink),
            interactionSource = touch, cursorBrush = SolidColor(colours.accentLine), keyboardActions = KeyboardActions { onDone() }, keyboardOptions = KeyboardOptions.Default,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (value.text.isEmpty()) Words(hint, color = colours.muted); inner() } }
        )
        end()
    }
}

@Composable
fun Tick(text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val colours = LocalColours.current
    Row(Modifier.pressable(enabled = enabled, role = Role.Checkbox) { onChange(!on) }.semantics { selected = on }.padding(horizontal = 6.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(if (on) colours.accent else Color.Transparent).border(1.5.dp, if (on) colours.accent else colours.muted, RoundedCornerShape(4.dp)), Alignment.Center) {
            if (on) Sign(LightboxIcons.Check, 13.dp, Color.White)
        }
        Words(text)
    }
}

@Composable
fun <T> Choose(options: List<Pair<T, String>>, chosen: T, modifier: Modifier = Modifier, onChoose: (T) -> Unit) = Row(modifier, Arrangement.spacedBy(2.dp)) {
    options.forEach { (value, text) -> Press(text, if (value == chosen) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { onChoose(value) } }
}

/** The card that menus and small windows are made of. */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 6.dp, content: @Composable ColumnScope.() -> Unit) {
    val colours = LocalColours.current
    Column(modifier.shadow(14.dp, RoundedCornerShape(10.dp)).background(colours.surface, RoundedCornerShape(10.dp)).border(1.dp, if (colours.isDark) colours.line else Color(0x1A000000), RoundedCornerShape(10.dp)).padding(padding), content = content)
}

@Composable
fun MenuItem(text: String, keys: String = "", icon: ImageVector? = null, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().pressable(enabled = enabled, radius = 6.dp, onClick = onClick).height(32.dp).padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val color = if (danger) LocalColours.current.danger else LocalColours.current.ink
        if (icon != null) Sign(icon, 16.dp, color)
        Words(text, Modifier.weight(1f), color)
        if (keys.isNotEmpty()) Words(keys, color = LocalColours.current.muted)
    }

@Composable
fun MenuLine() = Line(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).height(1.dp))

@Composable
fun InkDot(name: String, color: Int, chosen: Boolean, onClick: () -> Unit) {
    val colours = LocalColours.current
    Hint(name) {
        Box(Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClick = onClick).semantics { contentDescription = name; selected = chosen }.drawBehind {
            if (chosen) drawCircle(colours.accentLine, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
            drawCircle(Color(color), 10.dp.toPx())
            drawCircle(colours.line, 10.dp.toPx(), style = Stroke(1.dp.toPx()))
        })
    }
}

/** A line to pull along. [share] goes from 0 to 1. */
@Composable
fun Slide(share: Float, label: String, modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val colours = LocalColours.current
    var wide by remember { mutableIntStateOf(1) }
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    Box(modifier.height(24.dp).semantics {
        contentDescription = label
        progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(share.coerceIn(0f, 1f), 0f..1f)
        setProgress { change(it.coerceIn(0f, 1f)); done(); true }
    }.onKeyEvent { event ->
        val by = when (event.key) { Key.DirectionRight, Key.DirectionUp -> 0.02f; Key.DirectionLeft, Key.DirectionDown -> -0.02f; Key.PageUp -> 0.1f; Key.PageDown -> -0.1f; else -> 0f }
        if (by == 0f || event.type != KeyEventType.KeyDown) false else { change((share + by).coerceIn(0f, 1f)); done(); true }
    }.focusable(interactionSource = touch).border(if (focused) 1.5.dp else 0.dp, if (focused) colours.accentLine else Color.Transparent, RoundedCornerShape(6.dp)).pull({ x -> change((x / wide).coerceIn(0f, 1f)) }, { done() }).drawBehind {
        wide = size.width.toInt().coerceAtLeast(1)
        val y = size.height / 2
        val x = 7.dp.toPx() + (size.width - 14.dp.toPx()) * share.coerceIn(0f, 1f)
        drawLine(colours.line, Offset(0f, y), Offset(size.width, y), 4.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(colours.accentLine, Offset(0f, y), Offset(x, y), 4.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(colours.accentLine, 7.dp.toPx(), Offset(x, y))
    })
}
