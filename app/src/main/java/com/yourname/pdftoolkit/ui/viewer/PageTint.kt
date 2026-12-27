package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R

/**
 * The colour of the pages while reading. It is only how they are shown: the PDF, and everything
 * saved, shared or printed from it, keeps its own colours.
 *
 * @property matrix rows of red, green, blue, alpha and what is added (0 to 255)
 */
enum class PageTint(val titleRes: Int, internal val matrix: FloatArray?) {
    WHITE(R.string.viewer_tint_white, null),

    /** Like paper under a lamp: white turns into a warm yellow, black stays black. */
    WARM(
        R.string.viewer_tint_warm,
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 0.95f, 0f, 0f, 0f,
            0f, 0f, 0.73f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    ),

    /**
     * Light and dark change places, and colours keep their hue: a red word stays red. White ends
     * as a dark grey and black as a light one, which is easier on the eyes than the extremes.
     */
    DARK(
        R.string.viewer_tint_dark,
        floatArrayOf(
            0.4535f, -1.1297f, -0.1138f, 0f, 229.5f,
            -0.3365f, -0.3397f, -0.1138f, 0f, 229.5f,
            -0.3365f, -1.1297f, 0.6762f, 0f, 229.5f,
            0f, 0f, 0f, 1f, 0f
        )
    );

    val filter: ColorFilter? = matrix?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }

    /** What white paper turns into. */
    val paper: Color = shown(1f, 1f, 1f).let { (r, g, b) -> Color(r, g, b) }

    /** A colour from 0 to 1 the way it is shown. */
    internal fun shown(r: Float, g: Float, b: Float): List<Float> {
        val m = matrix ?: return listOf(r, g, b)
        return List(3) { row ->
            (m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4] / 255f).coerceIn(0f, 1f)
        }
    }

    companion object {
        fun named(name: String?): PageTint = entries.firstOrNull { it.name == name } ?: WHITE
    }
}

/** Pages and their thumbnails read this, so that it need not pass through everything in between. */
internal val LocalPageTint = staticCompositionLocalOf { PageTint.WHITE }

/**
 * Colours a page together with what is drawn on it, so that a highlight still lets the words
 * through. This needs a layer of its own for each page. A page with nothing on it does without:
 * there the picture alone is coloured.
 */
internal fun Modifier.tinted(tint: PageTint): Modifier {
    val filter = tint.filter ?: return this
    return drawWithContent {
        // The handles of a stamp can stick out over the edge.
        val around = 56.dp.toPx()
        drawIntoCanvas { it.saveLayer(Rect(-around, -around, size.width + around, size.height + around), Paint().apply { colorFilter = filter }) }
        drawContent()
        drawIntoCanvas { it.restore() }
    }
}
