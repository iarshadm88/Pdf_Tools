package folix.doc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** In points from the top left of the shown page. */
@Serializable
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val middle get() = Spot((left + right) / 2, (top + bottom) / 2)
    fun grown(by: Float) = Box(left - by, top - by, right + by, bottom + by)
    operator fun contains(at: Spot) = at.x in left..right && at.y in top..bottom
    infix fun with(other: Box) = Box(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
}

@Serializable
data class Spot(val x: Float, val y: Float) {
    operator fun plus(o: Spot) = Spot(x + o.x, y + o.y)
    operator fun minus(o: Spot) = Spot(x - o.x, y - o.y)
    fun turned(degrees: Float, around: Spot): Spot {
        if (degrees == 0f) return this
        val angle = Math.toRadians(degrees.toDouble())
        val dx = x - around.x
        val dy = y - around.y
        return Spot((around.x + dx * cos(angle) - dy * sin(angle)).toFloat(), (around.y + dx * sin(angle) + dy * cos(angle)).toFloat())
    }
}

enum class MarkKind(val title: String) {
    PEN("Drawing"), HIGHLIGHTER("Highlighter"), HIGHLIGHT("Highlight"), UNDERLINE("Underline"), STRIKE("Strikethrough"),
    RECTANGLE("Rectangle"), ELLIPSE("Circle"), ARROW("Arrow"), LINE("Line"), TEXT("Text"), STAMP("Stamp"), NOTE("Note"), PICTURE("Picture");

    val isDrawn get() = this == PEN || this == HIGHLIGHTER
    val isOnText get() = this == HIGHLIGHT || this == UNDERLINE || this == STRIKE
    val isShape get() = this == RECTANGLE || this == ELLIPSE || this == ARROW || this == LINE
    /** Has a frame that can be moved, sized and turned. */
    val isItem get() = this == TEXT || this == STAMP || this == PICTURE
}

/**
 * Something put on a page. Lengths are points on the page as the file shows it, before any turn made here.
 *
 * @property points of a drawing, or the two corners of a shape
 * @property boxes the words of marked text, one for each line
 * @property box the frame of text, a stamp, a picture or a note
 * @property turn in degrees clockwise around the middle of [box]
 * @property picture names a picture in [Pictures]
 * @property side which way marked text runs, in quarter turns clockwise
 * @property frame only in files: how far the page was turned when this was written, in quarter turns
 */
@Serializable
data class Mark(
    val kind: MarkKind, val color: Int, val width: Float = 2f, val points: List<Spot> = emptyList(), val boxes: List<Box> = emptyList(),
    val box: Box? = null, val turn: Float = 0f, val text: String = "", val size: Float = 14f, val picture: String? = null, val side: Int = 0, val frame: Int = 0,
    val id: String = UUID.randomUUID().toString()
) {
    /** What it covers, before turning. */
    val extent: Box by lazy {
        when {
            boxes.isNotEmpty() -> boxes.reduce { a, b -> a with b }
            points.isNotEmpty() -> Box(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y }).let { if (kind == MarkKind.ARROW) it.grown(arrowHead() * 0.5f) else it }
            else -> box ?: Box(0f, 0f, 0f, 0f)
        }
    }

    /** The four corners after turning. */
    fun corners(): List<Spot> = extent.run { listOf(Spot(left, top), Spot(right, top), Spot(right, bottom), Spot(left, bottom)).map { it.turned(turn, middle) } }

    /** The upright box around all of it, ink included. */
    fun outside(): Box = corners().let { c -> Box(c.minOf { it.x }, c.minOf { it.y }, c.maxOf { it.x }, c.maxOf { it.y }) }.grown(if (kind.isItem) 1f else width / 2 + 1f)

    fun moved(by: Spot) = copy(
        points = points.map { it + by }, boxes = boxes.map { Box(it.left + by.x, it.top + by.y, it.right + by.x, it.bottom + by.y) },
        box = box?.run { Box(left + by.x, top + by.y, right + by.x, bottom + by.y) }
    )

    /** The same after the page, [width] by [height], was turned [quarters] clockwise. */
    fun withPage(quarters: Int, width: Float, height: Float): Mark {
        val turns = (quarters % 4 + 4) % 4
        if (turns == 0) return this
        fun at(s: Spot) = when (turns) { 1 -> Spot(height - s.y, s.x); 2 -> Spot(width - s.x, height - s.y); else -> Spot(s.y, width - s.x) }
        fun box(b: Box) = at(Spot(b.left, b.top)).let { p -> at(Spot(b.right, b.bottom)).let { q -> Box(minOf(p.x, q.x), minOf(p.y, q.y), maxOf(p.x, q.x), maxOf(p.y, q.y)) } }
        return copy(
            points = points.map(::at), boxes = boxes.map(::box), side = if (kind.isOnText) (side + turns) % 4 else side, turn = if (kind.isItem) turn + 90f * turns else turn,
            // A frame keeps its own width and height, and turns around its middle.
            box = box?.let { b -> at(b.middle).let { m -> Box(m.x - b.width / 2, m.y - b.height / 2, m.x + b.width / 2, m.y + b.height / 2) } }
        )
    }

    /** How high the letters of marked text are. */
    val letterHeight get() = boxes.first().let { if (side % 2 == 0) it.height else it.width }

    /** A line along marked text, [share] of its height from the top. */
    private fun along(share: Float) = boxes.map { b ->
        when (side) {
            1 -> (b.right - b.width * share).let { listOf(Spot(it, b.top), Spot(it, b.bottom)) }
            2 -> (b.bottom - b.height * share).let { listOf(Spot(b.right, it), Spot(b.left, it)) }
            3 -> (b.left + b.width * share).let { listOf(Spot(it, b.bottom), Spot(it, b.top)) }
            else -> (b.top + b.height * share).let { listOf(Spot(b.left, it), Spot(b.right, it)) }
        }
    }

    /** The same in the frame [to]. */
    fun fitted(to: Box): Mark {
        val from = extent
        val x = if (from.width > 0.01f) to.width / from.width else 1f
        val y = if (from.height > 0.01f) to.height / from.height else 1f
        return copy(points = points.map { Spot(to.left + (it.x - from.left) * x, to.top + (it.y - from.top) * y) }, box = box?.let { to }, size = if (kind == MarkKind.STAMP) size * y else size)
    }

    fun arrowHead(): Float = hypot(points.last().x - points.first().x, points.last().y - points.first().y).let { minOf(maxOf(width * 4f, it * 0.16f), it * 0.5f) }

    /** The lines that are drawn: one path each. */
    fun paths(): List<List<Spot>> = when (kind) {
        MarkKind.RECTANGLE -> extentOfPoints().run { listOf(listOf(Spot(left, top), Spot(right, top), Spot(right, bottom), Spot(left, bottom), Spot(left, top))) }
        MarkKind.ELLIPSE -> extentOfPoints().run {
            listOf((0..72).map { step -> (2 * PI * step / 72).let { Spot(middle.x + width / 2 * cos(it).toFloat(), middle.y + height / 2 * sin(it).toFloat()) } })
        }
        MarkKind.ARROW -> {
            val from = points.first()
            val to = points.last()
            val direction = atan2(to.y - from.y, to.x - from.x)
            fun side(turn: Float) = arrowHead().let { Spot(to.x - it * cos(direction + turn), to.y - it * sin(direction + turn)) }
            listOf(listOf(from, to), listOf(side(0.5f), to, side(-0.5f)))
        }
        MarkKind.UNDERLINE -> along(0.96f)
        MarkKind.STRIKE -> along(0.56f)
        else -> if (points.isEmpty()) emptyList() else listOf(points)
    }

    private fun extentOfPoints() = Box(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })

    /** Whether a click or the eraser at [at] means this, with [reach] to spare. */
    fun isAt(at: Spot, reach: Float): Boolean = when {
        kind == MarkKind.HIGHLIGHT -> boxes.any { at in it.grown(reach / 2) }
        kind.isOnText -> boxes.any { at in it.grown(reach / 2) }
        kind.isItem || kind == MarkKind.NOTE -> at.turned(-turn, extent.middle) in extent.grown(reach / 2)
        else -> paths().any { distance(at, it) <= width / 2 + reach }
    }

    companion object {
        private fun distance(at: Spot, path: List<Spot>): Float {
            if (path.size < 2) return path.firstOrNull()?.let { hypot(it.x - at.x, it.y - at.y) } ?: Float.MAX_VALUE
            return path.zipWithNext().minOf { (a, b) ->
                val dx = b.x - a.x
                val dy = b.y - a.y
                val length = dx * dx + dy * dy
                val t = if (length == 0f) 0f else (((at.x - a.x) * dx + (at.y - a.y) * dy) / length).coerceIn(0f, 1f)
                hypot(at.x - a.x - dx * t, at.y - a.y - dy * t)
            }
        }

        const val NOTE = 20f
        const val LINE_HEIGHT = 1.28f
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun read(text: String): Mark? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
        fun write(mark: Mark): String = json.encodeToString(serializer(), mark)
    }
}

/** What a stamp says, and in which ink. The same as on Android. */
val STAMPS = listOf(
    "APPROVED" to 0xFF1B8A3A.toInt(), "REJECTED" to 0xFFC62828.toInt(), "DRAFT" to 0xFF5F6368.toInt(), "CONFIDENTIAL" to 0xFFC62828.toInt(),
    "FINAL" to 0xFF1B3FE0.toInt(), "FOR REVIEW" to 0xFFB26A00.toInt(), "VOID" to 0xFFC62828.toInt()
)

/** A stamp's frame, in shares of its letter size. The same as on Android. */
object StampFrame {
    const val SIDE = 0.55f
    const val TOP = 0.32f
    const val LINE = 0.11f
    const val HEIGHT = 1f + 2 * TOP
    const val BASELINE = (HEIGHT + 0.72f) / 2
}

/** Pen lines without needless points. */
fun simplified(points: List<Spot>, by: Float = 0.25f): List<Spot> {
    if (points.size < 3) return points
    val keep = BooleanArray(points.size).also { it[0] = true; it[points.lastIndex] = true }
    val work = ArrayDeque(listOf(0 to points.lastIndex))
    while (work.isNotEmpty()) {
        val (from, to) = work.removeLast()
        val a = points[from]
        val b = points[to]
        val length = hypot(b.x - a.x, b.y - a.y)
        var worst = by
        var at = -1
        for (i in from + 1 until to) {
            val p = points[i]
            val away = if (length < 0.001f) hypot(p.x - a.x, p.y - a.y) else abs((b.x - a.x) * (a.y - p.y) - (a.x - p.x) * (b.y - a.y)) / length
            if (away > worst) { worst = away; at = i }
        }
        if (at > 0) { keep[at] = true; work += from to at; work += at to to }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}
