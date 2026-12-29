package folix.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/** The icon of Folix, made anew for each size in the screen's own dots. */
object Logo {
    private val large by lazy { ImageIO.read(Logo::class.java.getResource("/folix.png"))!! }
    private val made = ConcurrentHashMap<Int, BufferedImage>()

    fun picture(size: Int): BufferedImage = made.getOrPut(size) {
        // Half as large each time: every dot of the large one counts then.
        var now: BufferedImage = large
        while (now.width >= size * 2) now = scaled(now, now.width / 2)
        if (now.width == size) now else scaled(now, size)
    }

    private fun scaled(from: BufferedImage, size: Int) = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB_PRE).also { to ->
        to.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, if (from.width == size * 2) RenderingHints.VALUE_INTERPOLATION_BILINEAR else RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            drawImage(from, 0, 0, size, size, null)
            dispose()
        }
    }
}

@Composable
fun Logo(size: Dp) {
    val dots = with(LocalDensity.current) { size.toPx().roundToInt() }
    val picture = remember(dots) { Logo.picture(dots).toComposeImageBitmap() }
    // Dot for dot. Half a dot aside would blur it again.
    Canvas(Modifier.size(size)) { drawImage(picture, dstOffset = IntOffset.Zero, dstSize = IntSize(dots, dots), filterQuality = FilterQuality.None) }
}
