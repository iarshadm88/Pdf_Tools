package com.yourname.pdftoolkit.ui.crop

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.components.CropMargins.Side
import com.yourname.pdftoolkit.ui.viewer.PageRanges

/** Which pages share a frame. */
enum class CropShare { SAME, SIDES, EACH }

/** Which pages are cropped. */
enum class CropWhich { ALL, THIS, SOME }

/** What shape the frame keeps. */
enum class CropShape { FREE, PAGE, A4, SQUARE, OWN }

/** What is chosen while cropping. Pages count from 0. */
@Stable
class CropState(private val sizes: List<Size>, start: Int = 0) {
    val pageCount = sizes.size
    var page by mutableIntStateOf(start.coerceIn(0, pageCount - 1))
    var share by mutableStateOf(CropShare.SAME)
    var which by mutableStateOf(CropWhich.ALL)
    /** Page numbers as typed, for [CropWhich.SOME]. */
    var some by mutableStateOf("")
    var shape by mutableStateOf(CropShape.FREE)
    /** In millimetres, for [CropShape.OWN]. */
    var ownWidth by mutableStateOf("100")
    var ownHeight by mutableStateOf("150")
    var forGood by mutableStateOf(false)

    private val frames = mutableStateMapOf<Int, CropMargins>()

    private fun key(page: Int) = when (share) {
        CropShare.SAME -> SAME
        CropShare.SIDES -> if (page % 2 == 0) ODD else EVEN
        CropShare.EACH -> page
    }

    /** What is cut off [page]. */
    fun frame(page: Int): CropMargins = shaped(frames[key(page)] ?: frames[SAME] ?: CropMargins(), page)

    fun change(frame: CropMargins) {
        frames[key(page)] = frame.limited()
    }

    fun drag(held: Set<Side>, x: Float, y: Float) {
        val now = frame(page)
        change(
            when (val ratio = ratio(page)) {
                null -> if (shape == CropShape.OWN) now.dragged(Side.entries.toSet(), x, y) else now.dragged(held, x, y)
                else -> now.dragged(held, x, y).locked(held, ratio)
            }
        )
    }

    /** Width through height of the frame, both as shares of the page. Null if it is free, or of a fixed size. */
    private fun ratio(page: Int): Float? = sizes[page].let { size ->
        val wide = size.width > size.height
        when (shape) {
            CropShape.PAGE -> 1f
            CropShape.A4 -> (if (wide) 297f / 210f else 210f / 297f) * size.height / size.width
            CropShape.SQUARE -> size.height / size.width
            CropShape.FREE, CropShape.OWN -> null
        }
    }

    private fun shaped(frame: CropMargins, page: Int): CropMargins {
        if (shape == CropShape.OWN) {
            val (width, height) = ownSize() ?: return frame
            return frame.sized((width / sizes[page].width).coerceAtMost(1f), (height / sizes[page].height).coerceAtMost(1f))
        }
        return ratio(page)?.let(frame::within) ?: frame
    }

    /** In points. Null if it is not a size. */
    private fun ownSize(): Pair<Float, Float>? {
        fun points(text: String) = text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it >= 5f && it <= 5000f }?.let { it * 72f / 25.4f }
        return points(ownWidth)?.let { width -> points(ownHeight)?.let { width to it } }
    }

    val isOwnSizeWrong get() = shape == CropShape.OWN && ownSize() == null

    /** The pages that are cropped. Null if what was typed is not a list of pages. */
    fun chosen(): Set<Int>? = when (which) {
        CropWhich.ALL -> (0 until pageCount).toSet()
        CropWhich.THIS -> setOf(page)
        CropWhich.SOME -> (PageRanges.parse(some, pageCount) as? PageRanges.Result.Pages)?.pages?.map { it - 1 }?.toSet()
    }

    /** What to cut off which pages. Null if something is not right yet, empty if nothing would change. */
    fun result(): Map<Int, CropMargins>? {
        if (isOwnSizeWrong) return null
        return chosen()?.associateWith(::frame)?.filterValues { !it.isNothing }
    }

    /**
     * Sets the frames around what is on the pages. Pages that share a frame get one that fits all of them.
     * [content] says what is empty around a page, or null if all of it is.
     */
    suspend fun fit(content: suspend (Int) -> CropMargins?) {
        val found = HashMap<Int, CropMargins>()
        chosen().orEmpty().sorted().forEach { index ->
            val own = content(index) ?: return@forEach
            val key = key(index)
            found[key] = found[key]?.let { CropMargins(minOf(it.left, own.left), minOf(it.top, own.top), minOf(it.right, own.right), minOf(it.bottom, own.bottom)) } ?: own
        }
        found.forEach { (key, frame) ->
            val example = when (key) { SAME, ODD -> 0; EVEN -> 1; else -> key }.coerceAtMost(pageCount - 1)
            frames[key] = ratio(example)?.let(frame::around) ?: frame
        }
    }

    private companion object {
        const val SAME = -1
        const val ODD = -2
        const val EVEN = -3
    }
}
