package folix.tools

import folix.Pdfium
import folix.edit.PageBox
import folix.edit.PageGeometry
import androidx.compose.ui.geometry.Offset
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.color.PDColor
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import java.io.File
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ChangeKind(val title: String) { CHANGED("Changed"), ADDED("Added"), REMOVED("Taken out"), LOOKS("Looks different") }

/** Boxes on one page, as shares of it. */
class Where(val page: Int, val boxes: List<PageBox>)

/** One difference. [before] and [after] are the words, [old] and [new] where they are. Without any, [oldAt] and [newAt] say where to look. */
class Change(val kind: ChangeKind, val before: String, val after: String, val old: List<Where>, val new: List<Where>, val oldAt: Pair<Int, Float>, val newAt: Pair<Int, Float>)

/** @property unread pages that are pictures of text, on which only the look was compared */
class Comparison(val changes: List<Change>, val oldPages: Int, val newPages: Int, val unread: Int)

/** Finds out what is different in two versions of a PDF. */
object Comparer {
    /** A word, and where it is: more than one box if it was cut at the end of a line. */
    internal class Word(val text: String, val page: Int, val boxes: List<PageBox>)

    fun compare(old: Pdfium.Document, new: Pdfium.Document, going: Going = Going()): Comparison {
        val a = Text(old, going.part(0f, 0.15f))
        val b = Text(new, going.part(0.15f, 0.3f))
        val same = match(a.words.map { it.text }, b.words.map { it.text })
        going.at(0.4f)
        val found = words(a, b, same).toMutableList()
        edges(a, b)?.let { found.add(0, it) }
        found += looks(a, b, same, going.part(0.4f, 1f))
        found.sortWith(compareBy({ it.newAt.first }, { it.newAt.second }))
        return Comparison(found, old.pageCount, new.pageCount, (0 until new.pageCount).count { b.isPicture(it) })
    }

    // region Reading both

    internal class Text(val drawn: Pdfium.Document, going: Going) {
        val words = ArrayList<Word>()
        /** Lines at the edges of most pages, with # for digits, and where the first of them stands. */
        val repeated = LinkedHashMap<String, Pair<String, Where>>()
        private val counts = IntArray(drawn.pageCount)
        fun isPicture(page: Int) = counts[page] == 0

        init {
            val pages = List(drawn.pageCount) { going.at(it / drawn.pageCount.toFloat()); read(it) }
            // A line that moves to the next page would otherwise look like a change around the number of the page.
            val at = HashMap<String, Int>()
            fun lines(all: List<Word>) = all.filter { it.boxes[0].let { box -> box.bottom < 0.09f || box.top > 0.91f } }.groupBy { (it.boxes[0].top * 60).roundToInt() }.values
            fun key(line: List<Word>) = line.joinToString(" ") { it.text }.replace(Regex("\\d+"), "#")
            pages.forEach { all -> lines(all).map(::key).toSet().forEach { at.merge(it, 1, Int::plus) } }
            val often = at.filter { it.value >= 3 && it.value >= pages.size * 0.4f }.keys
            pages.forEachIndexed { i, all ->
                counts[i] = all.size
                val gone = lines(all).filter { key(it) in often }.onEach { line -> repeated.putIfAbsent(key(line), line.joinToString(" ") { it.text } to Where(i, line.flatMap { it.boxes })) }.flatten().toSet()
                all.filterTo(words) { it !in gone }
            }
        }

        private fun read(page: Int): List<Word> {
            val size = drawn.size(page)
            val text = drawn.text(page)
            val made = ArrayList<Word>()
            val word = StringBuilder()
            var box: folix.doc.Box? = null
            var last: folix.doc.Box? = null
            var newLine = false
            fun end() {
                val b = box
                if (b != null && word.isNotEmpty()) {
                    val plain = Normalizer.normalize(word, Normalizer.Form.NFKC).replace("\u00AD", "")
                    val at = PageBox(b.left / size.width, b.top / size.height, b.right / size.width, b.bottom / size.height)
                    val before = made.lastOrNull()
                    // exam-  ple
                    if (before != null && newLine && before.text.length > 2 && before.text.endsWith("-") && before.text[before.text.length - 2].isLetter() && plain.first().isLowerCase()) made[made.lastIndex] = Word(before.text.dropLast(1) + plain, page, before.boxes + at)
                    else if (plain.isNotBlank()) made += Word(plain, page, listOf(at))
                }
                word.clear(); box = null
            }
            text.text.forEachIndexed { i, c ->
                // How PDFium marks a hyphen at the end of a line.
                if (c == '\u0002' || c == '\uFFFE') { word.append('-'); return@forEachIndexed }
                if (c.isWhitespace() || !text.isDrawn(i)) end() else {
                    val b = text.box(i)
                    if (box != null && !PageRebuild.goesOn(last!!, b)) end()
                    if (box == null) newLine = last != null && (b.top > last!!.bottom - last!!.height * 0.3f || b.left < last!!.left - size.width * 0.2f)
                    word.append(c)
                    last = b
                    box = box?.with(b) ?: b
                }
            }
            end()
            return made
        }
    }

    // endregion

    // region Words

    /** For each of [a] its place in [b], or -1. */
    internal fun match(a: List<String>, b: List<String>): IntArray {
        val numbers = HashMap<String, Int>()
        val x = IntArray(a.size) { numbers.getOrPut(a[it]) { numbers.size } }
        val y = IntArray(b.size) { numbers.getOrPut(b[it]) { numbers.size } }
        val out = IntArray(a.size) { -1 }
        // Part by part, without calling itself: documents can be long.
        val open = ArrayDeque<IntArray>()
        open += intArrayOf(0, x.size, 0, y.size)
        while (open.isNotEmpty()) {
            var (from, to, start, end) = open.removeLast()
            while (from < to && start < end && x[from] == y[start]) out[from++] = start++
            while (from < to && start < end && x[to - 1] == y[end - 1]) out[--to] = --end
            if (from == to || start == end) continue
            if ((to - from).toLong() * (end - start) <= 1_500_000) { longest(x, from, to, y, start, end, out); continue }
            // What is there once in both holds the rest in place: a few words in a row, or else a rare one.
            val anchors = listOf(5, 3, 1).firstNotNullOfOrNull { long -> anchors(x, from, to, y, start, end, long).ifEmpty { null } } ?: continue
            var i = from; var j = start
            for ((p, q) in anchors) { out[p] = q; if (p > i && q > j) open += intArrayOf(i, p, j, q); i = p + 1; j = q + 1 }
            if (i < to && j < end) open += intArrayOf(i, to, j, end)
        }
        return out
    }

    private fun anchors(x: IntArray, from: Int, to: Int, y: IntArray, start: Int, end: Int, long: Int): List<Pair<Int, Int>> {
        fun key(of: IntArray, at: Int): Long { var key = 0L; for (k in 0 until long) key = key * 1_000_003 + of[at + k] + 1; return key }
        val once = HashMap<Long, IntArray>()
        for (i in from..to - long) once.getOrPut(key(x, i)) { intArrayOf(0, 0, -1, -1) }.let { it[0]++; it[2] = i }
        for (i in start..end - long) once[key(y, i)]?.let { it[1]++; it[3] = i }
        return rising(once.values.filter { it[0] == 1 && it[1] == 1 && (0 until long).all { k -> x[it[2] + k] == y[it[3] + k] } }.map { it[2] to it[3] }.sortedBy { it.first })
    }

    private operator fun IntArray.component4() = this[3]

    /** The longest row in both. */
    private fun longest(x: IntArray, from: Int, to: Int, y: IntArray, start: Int, end: Int, out: IntArray) {
        val n = to - from; val m = end - start
        val best = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) best[i][j] = if (x[from + i] == y[start + j]) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
        var i = 0; var j = 0
        while (i < n && j < m) when { x[from + i] == y[start + j] -> { out[from + i] = start + j; i++; j++ }; best[i + 1][j] >= best[i][j + 1] -> i++; else -> j++ }
    }

    /** The longest part of [pairs] in which both numbers go up. */
    private fun rising(pairs: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val ends = ArrayList<Int>()
        val before = IntArray(pairs.size) { -1 }
        pairs.forEachIndexed { i, pair ->
            var low = 0; var high = ends.size
            while (low < high) { val middle = (low + high) / 2; if (pairs[ends[middle]].second < pair.second) low = middle + 1 else high = middle }
            if (low > 0) before[i] = ends[low - 1]
            if (low == ends.size) ends += i else ends[low] = i
        }
        val out = ArrayList<Pair<Int, Int>>()
        var at = ends.lastOrNull() ?: return out
        while (at >= 0) { out += pairs[at]; at = before[at] }
        return out.asReversed()
    }

    private fun words(a: Text, b: Text, same: IntArray): List<Change> {
        // Gaps between words that are the same.
        val gaps = ArrayList<IntArray>()
        var i = 0; var j = 0
        fun gap(to: Int, end: Int) { if (to > i || end > j) gaps += intArrayOf(i, to, j, end) }
        for (k in same.indices) if (same[k] >= 0) { gap(k, same[k]); i = k + 1; j = same[k] + 1 }
        gap(a.words.size, b.words.size)
        // One little word that stayed does not make two changes of one.
        val joined = ArrayList<IntArray>()
        for (gap in gaps) {
            val last = joined.lastOrNull()
            if (last != null && gap[0] - last[1] == 1 && gap[2] - last[3] == 1 && gap[1] > gap[0] == last[1] > last[0] && a.words[last[1]].text.length <= 3) { last[1] = gap[1]; last[3] = gap[3] } else joined += gap
        }
        fun place(words: List<Word>, at: Int): Pair<Int, Float> = (words.getOrNull(at) ?: words.getOrNull(at - 1))?.let { it.page to it.boxes[0].top } ?: (0 to 0f)
        return joined.map { (p, q, r, s) ->
            val old = a.words.subList(p, q); val new = b.words.subList(r, s)
            Change(
                if (old.isEmpty()) ChangeKind.ADDED else if (new.isEmpty()) ChangeKind.REMOVED else ChangeKind.CHANGED, old.joinToString(" ") { it.text }, new.joinToString(" ") { it.text }, spots(old), spots(new),
                place(a.words, if (old.isEmpty()) p - 1 else p), place(b.words, if (new.isEmpty()) r - 1 else r)
            )
        }
    }

    /** Page by page, one box for each line. */
    private fun spots(words: List<Word>): List<Where> = words.groupBy { it.page }.map { (page, all) ->
        val lines = ArrayList<PageBox>()
        all.flatMap { it.boxes }.forEach { box ->
            val last = lines.lastOrNull()
            if (last != null && minOf(last.bottom, box.bottom) - maxOf(last.top, box.top) > (box.bottom - box.top) * 0.5f && box.left >= last.left && box.left - last.right < 0.04f)
                lines[lines.lastIndex] = PageBox(last.left, minOf(last.top, box.top), maxOf(last.right, box.right), maxOf(last.bottom, box.bottom))
            else lines += box
        }
        Where(page, lines)
    }

    private fun edges(a: Text, b: Text): Change? {
        val gone = a.repeated.filter { it.key !in b.repeated }.values; val come = b.repeated.filter { it.key !in a.repeated }.values
        if (gone.isEmpty() && come.isEmpty()) return null
        return Change(
            if (gone.isEmpty()) ChangeKind.ADDED else if (come.isEmpty()) ChangeKind.REMOVED else ChangeKind.CHANGED, gone.joinToString(", ") { it.first } + if (gone.isEmpty()) "" else " (on most pages)", come.joinToString(", ") { it.first } + if (come.isEmpty()) "" else " (on most pages)",
            gone.map { it.second }, come.map { it.second }, (gone.firstOrNull()?.second?.page ?: 0) to 0f, (come.firstOrNull()?.second?.page ?: 0) to 0f
        )
    }

    // endregion

    // region Pictures and lines

    /** Pages with the same words, or without any, are looked at. */
    private fun looks(a: Text, b: Text, same: IntArray, going: Going): List<Change> {
        val votes = HashMap<Pair<Int, Int>, Int>()
        val counts = IntArray(a.drawn.pageCount); val news = IntArray(b.drawn.pageCount)
        a.words.forEach { counts[it.page]++ }; b.words.forEach { news[it.page]++ }
        same.forEachIndexed { i, j -> if (j >= 0) votes.merge(a.words[i].page to b.words[j].page, 1, Int::plus) }
        val pairs = votes.filter { (pair, count) -> count == counts[pair.first] && count == news[pair.second] }.keys.toMutableList()
        // Pages without words belong together in their order, between the pages that are sure.
        val sure = votes.entries.groupBy { it.key.second }.map { (page, all) -> all.maxBy { it.value }.key.first to page }.sortedBy { it.second }
        var from = -1; var start = -1
        for ((p, q) in sure + (a.drawn.pageCount to b.drawn.pageCount)) {
            if (p > from && q > start) (from + 1 until p).filter { counts[it] == 0 }.zip((start + 1 until q).filter { news[it] == 0 }).forEach { pairs += it }
            from = maxOf(from, p); start = maxOf(start, q)
        }
        return pairs.sortedBy { it.second }.flatMapIndexed { i, (p, q) ->
            going.at(i / pairs.size.toFloat())
            val boxes = different(a.drawn, p, b.drawn, q)
            if (boxes.isEmpty()) emptyList() else listOf(Change(ChangeKind.LOOKS, "", "", listOf(Where(p, boxes)), listOf(Where(q, boxes)), p to boxes.minOf { it.top }, q to boxes.minOf { it.top }))
        }
    }

    private const val WIDE = 620

    /** Each dot as the middle of those around it, so that thin edges do not stand out. */
    private fun soft(light: ByteArray, high: Int) = ByteArray(light.size) { i ->
        val cx = (i % WIDE).coerceIn(1, WIDE - 2); val cy = (i / WIDE).coerceIn(1, high - 2)
        var sum = 0
        for (v in -1..1) for (u in -1..1) sum += light[(cy + v) * WIDE + cx + u].toInt() and 255
        (sum / 9).toByte()
    }
    private const val PALE = 20
    private const val CELL = 10

    private fun different(old: Pdfium.Document, p: Int, new: Pdfium.Document, q: Int): List<PageBox> {
        val a = old.size(p); val b = new.size(q)
        val high = (WIDE * b.height / b.width).roundToInt().coerceIn(20, 2400)
        if (abs(a.width / a.height - b.width / b.height) > 0.03f) return listOf(PageBox(0f, 0f, 1f, 1f))
        var x = Straightener.light(old.image(p, WIDE, high, printing = true)); var y = Straightener.light(new.image(q, WIDE, high, printing = true))
        if (x.contentEquals(y)) return emptyList()
        // Paper is never scanned twice in the same way: grain, and lines that are a hair higher or lower, do not count.
        val isScan = old.words(p).isBlank() && new.words(q).isBlank()
        val reach = if (isScan) 2 else 1
        val least = if (isScan) 60 else 40
        if (isScan) { x = soft(x, high); y = soft(y, high) }
        fun dot(of: ByteArray, i: Int, j: Int) = if (i < 0 || j < 0 || i >= WIDE || j >= high) 255 else of[j * WIDE + i].toInt() and 255
        // A second scan never lies exactly like the first.
        var shiftX = 0; var shiftY = 0
        if (isScan) {
            var best = Long.MAX_VALUE
            for (dy in -8..8) for (dx in -8..8) { var sum = 0L; for (j in 12 until high - 12 step 7) for (i in 12 until WIDE - 12 step 7) sum += abs(dot(x, i + dx, j + dy) - dot(y, i, j)); if (sum < best || sum == best && abs(dx) + abs(dy) < abs(shiftX) + abs(shiftY)) { best = sum; shiftX = dx; shiftY = dy } }
        }
        /** How far a dot is from everything near its place in the other picture. */
        fun away(one: ByteArray, i: Int, j: Int, other: ByteArray, dx: Int, dy: Int, reach: Int): Int {
            val here = dot(one, i, j)
            var low = 255; var top = 0
            for (v in -reach..reach) for (u in -reach..reach) { val there = dot(other, i + dx + u, j + dy + v); if (there < low) low = there; if (there > top) top = there }
            return if (here < low) low - here else if (here > top) here - top else 0
        }
        val columns = WIDE / CELL; val rows = high / CELL
        val marked = BooleanArray(columns * rows) { cell ->
            val left = cell % columns * CELL; val top = cell / columns * CELL
            var sum = 0; var pale = 0
            for (j in top until top + CELL) for (i in left until left + CELL) {
                fun most(reach: Int) = maxOf(away(y, i, j, x, shiftX, shiftY, reach), away(x, i + shiftX, j + shiftY, y, -shiftX, -shiftY, reach))
                val near = most(reach)
                if (near > least) sum += near
                // Thin or pale writing where there was only paper: weak, but with nothing like it anywhere near.
                if (isScan && near > PALE) most(5).let { if (it > PALE) pale += it }
            }
            sum > least * (if (isScan) 14 else 9) || pale > PALE * 55
        }
        if (marked.count { it } > marked.size * 0.4f) return listOf(PageBox(0f, 0f, 1f, 1f))
        // Cells next to each other are one change.
        val seen = BooleanArray(marked.size)
        val boxes = ArrayList<PageBox>()
        for (cell in marked.indices) if (marked[cell] && !seen[cell]) {
            val open = ArrayDeque(listOf(cell)); seen[cell] = true
            var l = columns; var t = rows; var r = 0; var u = 0
            while (open.isNotEmpty()) {
                val at = open.removeLast(); val cx = at % columns; val cy = at / columns
                l = minOf(l, cx); t = minOf(t, cy); r = maxOf(r, cx + 1); u = maxOf(u, cy + 1)
                for (v in -2..2) for (h in -2..2) { val nx = cx + h; val ny = cy + v; if (nx in 0 until columns && ny in 0 until rows) { val n = ny * columns + nx; if (marked[n] && !seen[n]) { seen[n] = true; open += n } } }
            }
            boxes += PageBox(l * CELL / WIDE.toFloat(), t * CELL / high.toFloat(), r * CELL / WIDE.toFloat(), minOf(1f, u * CELL / high.toFloat()))
        }
        return boxes
    }

    // endregion

    /** A copy of the new version, with what changed marked on it. */
    fun mark(input: Input, target: File, changes: List<Change>, going: Going = Going()) = input.changed(target, going) { document ->
        changes.forEachIndexed { i, change ->
            going.at(0.9f * i / changes.size)
            val said = when (change.kind) { ChangeKind.ADDED -> "Added"; ChangeKind.REMOVED -> "Taken out here: ${change.before}"; ChangeKind.CHANGED -> "Before: ${change.before}"; ChangeKind.LOOKS -> "Looks different here" }.take(2000)
            if (change.new.isEmpty()) {
                val page = document.getPage(change.newAt.first.coerceIn(0, document.numberOfPages - 1))
                val (x, y) = PageGeometry.of(page).shownToPagePoint(Offset(0.02f, change.newAt.second))
                page.annotations = page.annotations + PDAnnotationText().apply { rectangle = PDRectangle(x, y - 18, 18f, 18f); contents = said; color = RED; name = PDAnnotationText.NAME_NOTE; constructAppearances() }
            } else change.new.forEach { spot ->
                val page = document.getPage(spot.page)
                val geometry = PageGeometry.of(page)
                val corners = spot.boxes.map { box -> listOf(Offset(box.left, box.top), Offset(box.right, box.top), Offset(box.left, box.bottom), Offset(box.right, box.bottom)).map(geometry::shownToPagePoint) }
                val all = corners.flatten()
                page.annotations = page.annotations + PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT).apply {
                    rectangle = PDRectangle(all.minOf { it.first }, all.minOf { it.second }, all.maxOf { it.first } - all.minOf { it.first }, all.maxOf { it.second } - all.minOf { it.second })
                    quadPoints = corners.flatten().flatMap { listOf(it.first, it.second) }.toFloatArray()
                    color = if (change.kind == ChangeKind.LOOKS) BLUE else GREEN
                    constantOpacity = 0.45f
                    contents = said
                    constructAppearances()
                }
            }
        }
    }

    private val GREEN = PDColor(floatArrayOf(0.55f, 0.9f, 0.5f), PDDeviceRGB.INSTANCE)
    private val RED = PDColor(floatArrayOf(0.95f, 0.45f, 0.4f), PDDeviceRGB.INSTANCE)
    private val BLUE = PDColor(floatArrayOf(0.55f, 0.75f, 1f), PDDeviceRGB.INSTANCE)
}
