package com.yourname.pdftoolkit.domain.operations

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A place on a page, from 0 to 1 from its left and top. It may lie a little outside. */
data class At(val x: Float, val y: Float)

/** Four corners of the paper, or of what is to become the page. */
data class Corners(val topLeft: At, val topRight: At, val bottomRight: At, val bottomLeft: At) {
    val all get() = listOf(topLeft, topRight, bottomRight, bottomLeft)
    fun with(index: Int, at: At) = when (index) { 0 -> copy(topLeft = at); 1 -> copy(topRight = at); 2 -> copy(bottomRight = at); else -> copy(bottomLeft = at) }

    /** The same in the dots or points of a page of [width] by [height]. */
    fun on(width: Float, height: Float) = Corners(At(topLeft.x * width, topLeft.y * height), At(topRight.x * width, topRight.y * height), At(bottomRight.x * width, bottomRight.y * height), At(bottomLeft.x * width, bottomLeft.y * height))

    val isWhole get() = all.zip(WHOLE.all).all { (a, b) -> abs(a.x - b.x) < 0.002f && abs(a.y - b.y) < 0.002f }

    /** Whether it could be a sheet of paper: no corner turned in, and not next to nothing. */
    val isSound: Boolean get() {
        val p = all
        val turns = (0..3).map { i -> val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]; (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) }
        return turns.all { it > 0.0005f } && (0..3).sumOf { i -> val a = p[i]; val b = p[(i + 1) % 4]; (a.x * b.y - b.x * a.y).toDouble() } / 2 > 0.02
    }

    companion object {
        val WHOLE = Corners(At(0f, 0f), At(1f, 0f), At(1f, 1f), At(0f, 1f))

        /** The whole page of [width] by [height], turned by [degrees] around its middle. */
        fun turned(width: Float, height: Float, degrees: Float): Corners {
            val angle = Math.toRadians(degrees.toDouble())
            fun at(x: Float, y: Float): At { val dx = (x - 0.5f) * width; val dy = (y - 0.5f) * height; return At((0.5 + (dx * cos(angle) - dy * sin(angle)) / width).toFloat(), (0.5 + (dx * sin(angle) + dy * cos(angle)) / height).toFloat()) }
            return Corners(at(0f, 0f), at(1f, 0f), at(1f, 1f), at(0f, 1f))
        }
    }
}

/**
 * What was found out about a scanned page.
 *
 * @property corners the paper if its edges were found, else the page turned so that its lines are level
 * @property degrees how far it was turned, clockwise
 */
data class FoundSheet(val corners: Corners, val degrees: Float, val hasEdges: Boolean, val hasLines: Boolean) { val isNothing get() = !hasEdges && abs(degrees) < 0.05f }

/** Finds the paper and its lines in a picture of a page. Knows nothing of PDFs or of the system it runs on. */
object Straight {
    /** Longer pictures than this tell no more. */
    const val LONGEST = 1100

    /** [light] has one byte for each dot, dark to light, row by row. */
    fun find(light: ByteArray, width: Int, height: Int): FoundSheet {
        val lines = lines(light, width, height)
        val paper = paper(light, width, height)
        if (paper == null) return FoundSheet(if (lines == null || abs(lines) < 0.05f) Corners.WHOLE else Corners.turned(width.toFloat(), height.toFloat(), lines), lines ?: 0f, false, lines != null)
        val on = paper.on(width.toFloat(), height.toFloat())
        val edges = edgesAngle(on)
        // On a desk scanner the paper is only turned: then its lines tell the angle better than its edges.
        if (isFlat(on)) {
            val angle = if (lines != null && abs(lines - edges) < 1.5f) lines else edges
            return FoundSheet(upright(on, angle, width, height), angle, true, lines != null)
        }
        return FoundSheet(paper, edges, true, lines != null)
    }

    // region The angle of the lines

    private const val STEEPEST = 12f

    /** How far the lines are turned, in degrees clockwise. Null if there are none to go by. */
    internal fun lines(light: ByteArray, width: Int, height: Int): Float? {
        val ink = ink(light, width, height)
        // Not the edges of the scan: they are straight whatever the paper is.
        val dots = ArrayList<Int>()
        val x0 = width / 25; val y0 = height / 25
        for (y in y0 until height - y0) for (x in x0 until width - x0) if (ink[y * width + x]) dots += y * width + x
        if (dots.size < 400 || dots.size > width.toLong() * height * 0.35) return null
        val step = max(1, dots.size / 60_000)
        val xs = FloatArray(dots.size / step) { (dots[it * step] % width).toFloat() }
        val ys = FloatArray(dots.size / step) { (dots[it * step] / width).toFloat() }
        // Lines of text are thin and far apart when looked at along them, and a grey blur from anywhere else.
        fun sharpness(degrees: Float, upright: Boolean): Double {
            val slope = tan(Math.toRadians(degrees.toDouble())).toFloat()
            val length = if (upright) width else height
            val across = if (upright) height else width
            val shift = abs(slope) * across
            val rows = IntArray((length + shift * 2).toInt() + 3)
            for (i in xs.indices) { val at = if (upright) xs[i] + slope * ys[i] else ys[i] - slope * xs[i]; rows[(at + shift).roundToInt().coerceIn(0, rows.lastIndex)]++ }
            var sum = 0.0
            for (i in 1 until rows.size) { val d = (rows[i] - rows[i - 1]).toDouble(); sum += d * d }
            return sum
        }
        fun best(upright: Boolean): Pair<Float, Double> {
            var at = 0f
            var most = 0.0
            var all = 0.0
            var count = 0
            var degrees = -STEEPEST
            while (degrees <= STEEPEST) { val s = sharpness(degrees, upright); all += s; count++; if (s > most) { most = s; at = degrees }; degrees += 0.5f }
            for (fine in listOf(0.1f, 0.02f)) { val middle = at; for (i in -6..6) { val d = middle + i * fine; val s = sharpness(d, upright); if (s > most) { most = s; at = d } } }
            return at to most / (all / count)
        }
        val (level, sure) = best(false)
        val (upright, surer) = best(true)
        val (angle, how) = if (sure >= surer * 0.8) level to sure else upright to surer
        return if (how > 1.35 && abs(angle) < STEEPEST - 0.4f) angle else null
    }

    /** Dots clearly darker than what is around them. */
    private fun ink(light: ByteArray, width: Int, height: Int): BooleanArray {
        val sums = sums(light, width, height)
        val reach = max(8, width / 40)
        return BooleanArray(width * height) { i ->
            val x = i % width; val y = i / width
            val l = max(0, x - reach); val r = min(width, x + reach + 1); val t = max(0, y - reach); val b = min(height, y + reach + 1)
            val around = (sums[b * (width + 1) + r] - sums[t * (width + 1) + r] - sums[b * (width + 1) + l] + sums[t * (width + 1) + l]).toFloat() / ((r - l) * (b - t))
            (light[i].toInt() and 255) < around - 22
        }
    }

    private fun sums(light: ByteArray, width: Int, height: Int): LongArray {
        val sums = LongArray((width + 1) * (height + 1))
        for (y in 0 until height) { var row = 0L; for (x in 0 until width) { row += light[y * width + x].toInt() and 255; sums[(y + 1) * (width + 1) + x + 1] = sums[y * (width + 1) + x + 1] + row } }
        return sums
    }

    // endregion

    // region The edges of the paper

    /** The corners of the paper, or null if it fills the picture or cannot be told from what is around it. */
    internal fun paper(light: ByteArray, width: Int, height: Int): Corners? {
        if (width < 60 || height < 60) return null
        val sums = sums(light, width, height)
        // Letters and grain disappear in a blur; the edge of the paper does not.
        val reach = max(2, min(width, height) / 180)
        val soft = IntArray(width * height) { i ->
            val x = i % width; val y = i / width
            val l = max(0, x - reach); val r = min(width, x + reach + 1); val t = max(0, y - reach); val b = min(height, y + reach + 1)
            ((sums[b * (width + 1) + r] - sums[t * (width + 1) + r] - sums[b * (width + 1) + l] + sums[t * (width + 1) + l]) / ((r - l) * (b - t))).toInt()
        }
        val counts = IntArray(256)
        for (y in height / 5 until height * 4 / 5) for (x in width / 5 until width * 4 / 5) counts[soft[y * width + x]]++
        // Paper is most of what is light in the middle.
        val total = counts.sum()
        var sum = 0
        var bright = 255
        while (bright > 0 && sum < total * 0.3) sum += counts[bright--]
        if (bright < 90) return null
        // From each side inwards: where paper begins.
        val sides = listOf(
            side(soft, width, height, bright, false, false), side(soft, width, height, bright, false, true),
            side(soft, width, height, bright, true, false), side(soft, width, height, bright, true, true)
        )
        if (sides.all { it.isBorder }) return null
        val (left, right, top, bottom) = sides.map { it.line }
        fun meet(upright: Line, level: Line): At {
            // x = a y + b, and y = c x + d
            val y = (level.slope * upright.start + level.start) / (1 - level.slope * upright.slope)
            return At((upright.slope * y + upright.start) / width, y / height)
        }
        val corners = Corners(meet(left, top), meet(right, top), meet(right, bottom), meet(left, bottom))
        if (!corners.isSound || corners.all.any { it.x !in -0.12f..1.12f || it.y !in -0.12f..1.12f }) return null
        val on = corners.on(width.toFloat(), height.toFloat())
        val area = (0..3).sumOf { i -> val a = on.all[i]; val b = on.all[(i + 1) % 4]; (a.x * b.y - b.x * a.y).toDouble() } / 2
        if (area < width.toDouble() * height * 0.25) return null
        // Each corner of a sheet is about a right angle, also in a photo of it.
        for (i in 0..3) {
            val a = on.all[(i + 3) % 4]; val b = on.all[i]; val c = on.all[(i + 1) % 4]
            val angle = Math.toDegrees(abs(atan2((a.x - b.x) * (c.y - b.y) - (a.y - b.y) * (c.x - b.x), (a.x - b.x) * (c.x - b.x) + (a.y - b.y) * (c.y - b.y))).toDouble())
            if (angle !in 62.0..118.0) return null
        }
        return corners
    }

    /** x = [slope] y + [start] for the left and right edge, y = [slope] x + [start] for the others. */
    internal class Line(val slope: Float, val start: Float)
    /** [isBorder] means that the paper reaches the edge of the picture there, or that nobody can tell. */
    private class Side(val line: Line, val isBorder: Boolean)

    private fun side(soft: IntArray, width: Int, height: Int, bright: Int, level: Boolean, far: Boolean): Side {
        val along = if (level) width else height
        val depth = if (level) height else width
        val border = Side(Line(0f, if (far) depth.toFloat() else 0f), true)
        fun dot(a: Int, d: Int): Int { val at = if (far) depth - 1 - d else d; return if (level) soft[at * width + a] else soft[a * width + at] }
        val step = max(1, along / 240)
        val run = max(4, depth / 60)
        val from = along / 16
        val places = ArrayList<FloatArray>()
        var open = 0
        var tried = 0
        var dark = 0L
        var darks = 0
        for (a in from until along - from step step) {
            tried++
            // How light it is right at the edge of the picture. A thin line there is only the glass.
            var d = 0
            val outer = (1..min(6, depth - 1)).minOf { dot(a, it) }
            if (outer > bright - 26) { open++; continue }
            // Halfway between there and paper is the edge.
            val between = (outer + bright) / 2
            var length = 0
            var found = -1
            while (d < depth * 0.42f) { if (dot(a, d) >= between) { if (++length >= run) { found = d - run + 1; break } } else length = 0; d++ }
            if (found < 0) continue
            for (k in 0 until found step 2) { dark += dot(a, k); darks++ }
            places += floatArrayOf(a.toFloat(), (if (far) depth - found else found).toFloat())
        }
        if (open > tried * 0.45f || places.size < tried * 0.3f || places.size < 12) return border
        val line = fit(places, max(1.5f, depth / 260f)) ?: return border
        // What would go away has to be plain, like a lid or a table, and not a dark picture with something in it.
        val near = places.count { abs(line.slope * it[0] + line.start - it[1]) <= max(2f, depth / 200f) }
        if (near < places.size * 0.55f || near < tried * 0.3f) return border
        if (isBusy(soft, width, height, line, level, far)) return border
        return Side(line, false)
    }

    /** Whether there is a lot to see beyond [line]. */
    private fun isBusy(soft: IntArray, width: Int, height: Int, line: Line, level: Boolean, far: Boolean): Boolean {
        val along = if (level) width else height
        val depth = if (level) height else width
        val gap = max(4, depth / 90)
        var changes = 0
        var all = 0
        for (a in 1 until along - 1 step 2) {
            val at = (line.slope * a + line.start).toInt()
            val range = if (far) at + gap until depth - 3 else 3 until at - gap
            for (d in range step 2) {
                fun dot(a: Int, d: Int) = if (level) soft[d * width + a] else soft[a * width + d]
                all++
                if (abs(dot(a + 1, d) - dot(a - 1, d)) > 14 || abs(dot(a, min(depth - 1, d + 1)) - dot(a, d - 1)) > 14) changes++
            }
        }
        return all > along / 2 && changes > all * 0.12
    }

    /** The line that most of [places] lie on. Folded corners, fingers and staples are left out. */
    private fun fit(places: List<FloatArray>, near: Float): Line? {
        var best: Line? = null
        var most = 0
        val random = java.util.Random(7)
        repeat(260) {
            val p = places[random.nextInt(places.size)]; val q = places[random.nextInt(places.size)]
            if (abs(p[0] - q[0]) < places.size * 0.3f) return@repeat
            val slope = (q[1] - p[1]) / (q[0] - p[0])
            if (abs(slope) > 0.45f) return@repeat
            val start = p[1] - slope * p[0]
            val count = places.count { abs(slope * it[0] + start - it[1]) <= near }
            if (count > most) { most = count; best = Line(slope, start) }
        }
        var line = best ?: return null
        repeat(3) {
            val on = places.filter { abs(line.slope * it[0] + line.start - it[1]) <= near }
            if (on.size < 6) return null
            val mx = on.sumOf { it[0].toDouble() } / on.size; val my = on.sumOf { it[1].toDouble() } / on.size
            var a = 0.0; var b = 0.0
            on.forEach { a += (it[0] - mx) * (it[1] - my); b += (it[0] - mx) * (it[0] - mx) }
            val slope = if (b == 0.0) 0.0 else a / b
            line = Line(slope.toFloat(), (my - slope * mx).toFloat())
        }
        return line
    }

    // endregion

    /** How far the sheet with these corners is turned, in degrees clockwise. */
    fun edgesAngle(on: Corners): Float {
        fun angle(a: At, b: At) = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble()))
        val top = angle(on.topLeft, on.topRight); val bottom = angle(on.bottomLeft, on.bottomRight)
        val left = angle(on.topLeft, on.bottomLeft) - 90; val right = angle(on.topRight, on.bottomRight) - 90
        // An edge of the picture says nothing about the paper.
        val said = listOf(top, bottom, left, right).filter { abs(it) > 0.001 }
        return if (said.isEmpty()) 0f else said.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }.toFloat()
    }

    /** Whether these are the corners of a sheet that was only turned, as on a desk scanner, and not seen from the side. */
    fun isFlat(on: Corners): Boolean {
        val top = hypot(on.topRight.x - on.topLeft.x, on.topRight.y - on.topLeft.y); val bottom = hypot(on.bottomRight.x - on.bottomLeft.x, on.bottomRight.y - on.bottomLeft.y)
        val left = hypot(on.bottomLeft.x - on.topLeft.x, on.bottomLeft.y - on.topLeft.y); val right = hypot(on.bottomRight.x - on.topRight.x, on.bottomRight.y - on.topRight.y)
        val a = on.topLeft; val b = on.topRight; val c = on.bottomLeft
        val lean = abs((b.x - a.x) * (c.x - a.x) + (b.y - a.y) * (c.y - a.y)) / (top * left)
        return abs(top - bottom) / max(top, bottom) < 0.022f && abs(left - right) / max(left, right) < 0.022f && lean < 0.03f
    }

    /** The largest upright sheet inside [on] once it is turned back by [degrees]. */
    private fun upright(on: Corners, degrees: Float, width: Int, height: Int): Corners {
        val angle = Math.toRadians(degrees.toDouble())
        val cos = cos(angle).toFloat(); val sin = sin(angle).toFloat()
        fun back(p: At) = At(p.x * cos + p.y * sin, -p.x * sin + p.y * cos)
        fun forth(x: Float, y: Float) = At((x * cos - y * sin) / width, (x * sin + y * cos) / height)
        val (a, b, c, d) = on.all.map(::back)
        // Halfway between the two ends of an edge: what little is left of the background there is too thin to see.
        val left = (a.x + d.x) / 2; val right = (b.x + c.x) / 2; val top = (a.y + b.y) / 2; val bottom = (c.y + d.y) / 2
        val inset = max(width, height) / 700f
        return Corners(forth(left + inset, top + inset), forth(right - inset, top + inset), forth(right - inset, bottom - inset), forth(left + inset, bottom - inset))
    }
}

/** Leads from places in an upright picture to places in a slanted one. */
class Slant(from: Corners, to: Corners) {
    private val h = solve(from.all, to.all)
    fun at(x: Float, y: Float): At { val w = h[6] * x + h[7] * y + 1; return At(((h[0] * x + h[1] * y + h[2]) / w).toFloat(), ((h[3] * x + h[4] * y + h[5]) / w).toFloat()) }

    private fun solve(from: List<At>, to: List<At>): DoubleArray {
        val m = Array(8) { DoubleArray(9) }
        for (i in 0..3) {
            val (x, y) = from[i]; val (u, v) = to[i]
            m[i * 2] = doubleArrayOf(x.toDouble(), y.toDouble(), 1.0, 0.0, 0.0, 0.0, -x.toDouble() * u, -y.toDouble() * u, u.toDouble())
            m[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x.toDouble(), y.toDouble(), 1.0, -x.toDouble() * v, -y.toDouble() * v, v.toDouble())
        }
        for (c in 0..7) {
            val pivot = (c..7).maxByOrNull { abs(m[it][c]) }!!
            val row = m[pivot]; m[pivot] = m[c]; m[c] = row
            require(abs(m[c][c]) > 1e-12) { "These corners are on one line" }
            for (r in 0..7) if (r != c) { val f = m[r][c] / m[c][c]; for (k in c..8) m[r][k] -= f * m[c][k] }
        }
        return DoubleArray(8) { m[it][8] / m[it][it] }
    }

    companion object {
        /**
         * The part of a picture between [corners], given in its dots, as a picture of [width] by [height]. Colours as 0xRRGGBB.
         * What lies outside the picture becomes white.
         */
        fun flat(dots: IntArray, wide: Int, high: Int, corners: Corners, width: Int, height: Int, each: (Float) -> Unit = {}): IntArray {
            val out = IntArray(width * height)
            val slant = Slant(Corners(At(0f, 0f), At(width.toFloat(), 0f), At(width.toFloat(), height.toFloat()), At(0f, height.toFloat())), corners)
            fun dot(x: Int, y: Int) = if (x < 0 || y < 0 || x >= wide || y >= high) 0xFFFFFF else dots[y * wide + x]
            for (y in 0 until height) {
                if (y % 64 == 0) each(y / height.toFloat())
                for (x in 0 until width) {
                    val at = slant.at(x + 0.5f, y + 0.5f)
                    val fx = at.x - 0.5f; val fy = at.y - 0.5f
                    val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt()
                    val ax = fx - x0; val ay = fy - y0
                    val a = dot(x0, y0); val b = dot(x0 + 1, y0); val c = dot(x0, y0 + 1); val d = dot(x0 + 1, y0 + 1)
                    var made = 0
                    for (shift in intArrayOf(16, 8, 0)) {
                        val value = ((a shr shift and 255) * (1 - ax) + (b shr shift and 255) * ax) * (1 - ay) + ((c shr shift and 255) * (1 - ax) + (d shr shift and 255) * ax) * ay
                        made = made or (value.roundToInt().coerceIn(0, 255) shl shift)
                    }
                    out[y * width + x] = made
                }
            }
            return out
        }

        /** How large the sheet between [on] really is, seen from the front. */
        fun size(on: Corners): Pair<Float, Float> {
            fun far(a: At, b: At) = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))
            return max(far(on.topLeft, on.topRight), far(on.bottomLeft, on.bottomRight)) to max(far(on.topLeft, on.bottomLeft), far(on.topRight, on.bottomRight))
        }
    }
}
