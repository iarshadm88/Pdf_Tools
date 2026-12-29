package folix.doc

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix

/** The colour of pages while reading, as on Android. Everything saved, shared or printed keeps its own colours. */
enum class PageTint(val title: String, private val matrix: FloatArray?, val paper: Color) {
    WHITE("White pages", null, Color.White),
    WARM("Warm pages", floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0.95f, 0f, 0f, 0f, 0f, 0f, 0.73f, 0f, 0f, 0f, 0f, 0f, 1f, 0f), Color(1f, 0.95f, 0.73f)),
    DARK(
        "Dark pages", floatArrayOf(0.4535f, -1.1297f, -0.1138f, 0f, 229.5f, -0.3365f, -0.3397f, -0.1138f, 0f, 229.5f, -0.3365f, -1.1297f, 0.6762f, 0f, 229.5f, 0f, 0f, 0f, 1f, 0f),
        Color(0.11f, 0.11f, 0.1257f)
    );

    // Settings are read before there is a window, and colours need one.
    val filter: ColorFilter? by lazy { matrix?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
}
