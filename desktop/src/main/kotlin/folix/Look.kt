package folix

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours of the Android app (ui/theme/Color.kt), with two more for windows: the bar with tabs, and what the mouse is on. */
class Colours(val ground: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color, val accentLine: Color, val bar: Color, val hover: Color) {
    val accent = Color(0xFF1B3FE0)
}

val Light = Colours(Color(0xFFE4E7EA), Color.White, Color(0xFF0A0B0C), Color(0xFF50565B), Color(0x426B7176), Color(0xFF1B3FE0), Color(0xFFCFD4D9), Color(0xFFEDEFF2))
val Dark = Colours(Color(0xFF121416), Color(0xFF26292C), Color(0xFFF5F6F7), Color(0xFFA9B0B6), Color(0x428B9298), Color(0xFF8FA5FF), Color(0xFF08090A), Color(0xFF35393D))

val LocalColours = staticCompositionLocalOf { Light }

val Onest = FontFamily(
    Font("font/onest_regular.ttf", FontWeight.Normal), Font("font/onest_medium.ttf", FontWeight.Medium),
    Font("font/onest_semibold.ttf", FontWeight.SemiBold), Font("font/onest_bold.ttf", FontWeight.Bold)
)

@Composable
fun Words(text: String, modifier: Modifier = Modifier, color: Color = LocalColours.current.ink, weight: FontWeight = FontWeight.Normal, size: Int = 13, lines: Int = 1) =
    BasicText(text, modifier, TextStyle(color, size.sp, weight, fontFamily = Onest, lineHeight = (size + 5).sp), overflow = TextOverflow.Ellipsis, maxLines = lines)

enum class Kind { PLAIN, CHOSEN, MAIN }

@Composable
fun Press(text: String, kind: Kind = Kind.PLAIN, enabled: Boolean = true, onClick: () -> Unit) {
    val colours = LocalColours.current
    val touch = remember { MutableInteractionSource() }
    val hovered by touch.collectIsHoveredAsState()
    val back = when {
        kind == Kind.MAIN -> colours.accent
        kind == Kind.CHOSEN -> colours.ink
        hovered && enabled -> colours.hover
        else -> Color.Transparent
    }
    Box(
        Modifier.alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).background(back).hoverable(touch)
            .clickable(touch, null, enabled, role = Role.Button, onClick = onClick).height(36.dp).padding(horizontal = 13.dp),
        Alignment.Center
    ) { Words(text, color = when (kind) { Kind.MAIN -> Color.White; Kind.CHOSEN -> colours.surface; else -> colours.ink }, weight = FontWeight.SemiBold) }
}
