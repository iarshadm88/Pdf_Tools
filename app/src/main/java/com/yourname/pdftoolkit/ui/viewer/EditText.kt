package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.theme.Lightbox
import java.io.InputStream
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A line or paragraph of the PDF's own text that can be changed. [number] is its place in what [LineReader] finds. */
data class LineOnPage(
    val page: Int, val number: Int, val text: String, val box: PageBox,
    /** Where each character is, as shares of the page. */
    val spots: List<Offset> = emptyList(),
    /** Where typing begins. */
    val caret: Int = text.length
) {
    /** With the caret at the end of the word at [at]: that is where a correction starts most often. */
    fun touchedAt(at: Offset, page: Size): LineOnPage {
        val nearest = spots.indices.minByOrNull { hypot((spots[it].x - at.x) * page.width, (spots[it].y - at.y) * page.height) } ?: return this
        val end = text.indexOf(' ', nearest)
        return copy(caret = if (end < 0) text.length else end)
    }
}

/** The line under a finger, or the nearest one within [reach]. [at] and the boxes are shares of the page. */
internal fun lineAt(at: Offset, lines: List<LineOnPage>, page: Size, reach: Float): LineOnPage? {
    fun away(box: PageBox) = hypot(
        maxOf(box.left - at.x, at.x - box.right, 0f) * page.width, maxOf(box.top - at.y, at.y - box.bottom, 0f) * page.height
    )
    return lines.minByOrNull { away(it.box) }?.takeIf { away(it.box) <= reach }
}

/** Shows which lines can be changed. */
@Composable
internal fun BoxScope.EditableLines(lines: List<LineOnPage>, edited: LineOnPage?, size: IntSize, zoom: ViewerZoom, onEdit: (LineOnPage) -> Unit) {
    val line = Lightbox.colors.accent
    Canvas(Modifier.matchParentSize()) {
        val dp = 1.dp.toPx() / zoom.scale
        lines.forEach {
            val corner = Offset(it.box.left * this.size.width - 2 * dp, it.box.top * this.size.height - dp)
            val area = Size((it.box.right - it.box.left) * this.size.width + 4 * dp, (it.box.bottom - it.box.top) * this.size.height + 2 * dp)
            val on = it.number == edited?.number
            drawRoundRect(line.copy(alpha = if (on) 0.2f else 0.07f), corner, area, CornerRadius(3 * dp))
            drawRoundRect(line.copy(alpha = if (on) 1f else 0.45f), corner, area, CornerRadius(3 * dp), Stroke(if (on) 2 * dp else dp))
        }
    }
    // For TalkBack: touches are handled for the page as a whole.
    val density = LocalDensity.current
    val edit = stringResource(R.string.tool_edit_text)
    lines.forEach {
        Box(
            Modifier.offset { IntOffset((it.box.left * size.width).roundToInt(), (it.box.top * size.height).roundToInt()) }
                .size(with(density) { ((it.box.right - it.box.left) * size.width).toDp() }, with(density) { ((it.box.bottom - it.box.top) * size.height).toDp() })
                .semantics {
                    contentDescription = it.text
                    onClick(edit) { onEdit(it); true }
                }
        )
    }
}

/** The look-alike fonts that come with the app. */
internal object BundledFaces {
    fun of(context: Context): (String) -> InputStream = context.applicationContext.assets.let { assets -> { assets.open("text_faces/$it") } }
}
