package folix.tools

import folix.AppFiles
import folix.edit.Glyph
import folix.edit.LineEditor
import folix.edit.LineReader
import folix.edit.PageBox
import folix.edit.PageGeometry
import org.apache.pdfbox.contentstream.operator.Operator
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSNumber
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.cos.COSString
import org.apache.pdfbox.pdfparser.PDFStreamParser
import org.apache.pdfbox.pdfwriter.ContentStreamWriter
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDStream
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import org.apache.pdfbox.util.Matrix
import java.io.File
import java.security.MessageDigest
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Something that stands on a page in the same way as on others.
 *
 * @property pages of the PDF it is on, counted from 0, as far as they were looked at
 * @property most how often it is on one page
 * @property marked an app has called it a watermark in the file itself
 * @property chance how much it looks like a watermark. Only for the order: nothing is taken off by itself.
 */
class Repeated(val key: String, val title: String, val kind: String, val pages: Set<Int>, val most: Int, val marked: Boolean, val chance: Int, val places: Map<Int, List<PageBox>>)

/** @property looked how many pages were looked at. Of a long PDF that is a part. */
class Finding(val items: List<Repeated>, val looked: Int, val count: Int)

/**
 * Finds what repeats on the pages of a PDF, and takes off what was chosen. Watermarks are put on in many ways: as text,
 * as a picture, as a drawing kept once and shown on each page, as a note, or between marks that say what they are.
 */
object Unmark {
    /** One place on a page, and how to take it off. */
    private class Spot(val key: String, val title: String, val kind: String, val box: PageBox?, val marked: Boolean, val chance: Int, val glyphs: List<Glyph> = emptyList(), val tokens: IntRange? = null, val note: COSDictionary? = null)

    private val WORDS = Regex("trial|evaluat|unregist|unlicen|demo|watermark|created (with|by|using)|edited (with|by|using)|converted (with|by|using)|produced (with|by)|generated (with|by)|www\\.|https?://|\\.com|draft|sample|confidential|specimen|do not copy|copy only", RegexOption.IGNORE_CASE)

    /** Looks at up to [most] pages, spread over the PDF, and always at [also]. */
    fun find(input: Input, most: Int = 60, also: Int = 0, going: Going = Going()): Finding = input.opened { document ->
        val count = document.numberOfPages
        val looked = (if (count <= most) (0 until count).toList() else (0 until most).map { (it.toLong() * (count - 1) / (most - 1)).toInt() } + also).filter { it in 0 until count }.toSortedSet()
        val digests = Digests()
        val found = LinkedHashMap<String, MutableMap<Int, MutableList<Spot>>>()
        looked.forEachIndexed { i, index ->
            going.at(i / looked.size.toFloat())
            try { spots(document, index, digests) } catch (e: Exception) { emptyList() }.forEach { found.getOrPut(it.key) { LinkedHashMap() }.getOrPut(index) { mutableListOf() } += it }
        }
        Finding(found.map { (key, pages) ->
            val first = pages.values.first().first()
            val many = pages.values.maxOf { it.size }
            val share = pages.size / looked.size.toFloat()
            val chance = pages.values.flatten().maxOf { it.chance } + (if (many >= 3) 3 else 0) + (if (looked.size > 2 && share > 0.9f) 1 else 0)
            Repeated(key, first.title, first.kind, pages.keys, many, first.marked, chance, pages.mapValues { (_, spots) -> spots.mapNotNull { it.box } })
        }.sortedWith(compareByDescending<Repeated> { it.marked }.thenByDescending { it.chance }.thenByDescending { it.pages.size * it.most }), looked.size, count)
    }

    /** Whether [item] is worth showing without being asked for. */
    fun isWorthy(item: Repeated, looked: Int) = item.marked || item.most >= 3 && item.chance >= 3 || looked > 1 && item.pages.size >= maxOf(2, (looked * 0.4f).roundToInt()) || item.chance >= 5

    /** Takes everything with one of these [keys] off all pages. Returns from how many pages something was taken. */
    fun remove(input: Input, target: File, keys: Set<String>, going: Going = Going()): Int = input.changed(target, going) { document ->
        val digests = Digests()
        val count = document.numberOfPages
        (0 until count).count { index ->
            going.at(0.9f * index / count)
            remove(document, index, keys, digests)
        }
    }

    private fun remove(document: PDDocument, index: Int, keys: Set<String>, digests: Digests): Boolean {
        val page = document.getPage(index)
        val gone = spots(document, index, digests).filter { it.key in keys }
        if (gone.isEmpty()) return false
        val notes = gone.mapNotNull { it.note }
        if (notes.isNotEmpty()) (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.let { all ->
            page.cosObject.setItem(COSName.ANNOTS, COSArray().apply { for (i in 0 until all.size()) if (notes.none { it === all.getObject(i) }) add(all.get(i)) })
        }
        // Letters first: their numbers count the instructions as they are now.
        val ranges = gone.mapNotNull { it.tokens }
        val glyphs = gone.flatMap { it.glyphs }
        if (ranges.isNotEmpty()) {
            // Removing whole parts moves the numbers of the letters, so those in the rest are found again by where they are.
            val tokens = PDFStreamParser(page).apply { parse() }.tokens
            val drop = BooleanArray(tokens.size)
            ranges.forEach { range -> for (i in range) drop[i] = true }
            if (glyphs.isNotEmpty()) {
                var op = -1
                val ops = HashMap<Int, Int>()
                var now = -1
                tokens.forEachIndexed { i, token -> if (token is Operator && token.name in LineReader.SHOWS) { op++; if (!drop[i]) { now++; ops[op] = now } } }
                write(document, page, tokens.filterIndexed { i, _ -> !drop[i] })
                val wanted = glyphs.mapNotNull { glyph -> ops[glyph.op]?.let { it to glyph.at } }.toSet()
                LineEditor(document, AppFiles::face).erase(page, LineReader.glyphs(page).filter { it.op to it.at in wanted })
            } else write(document, page, tokens.filterIndexed { i, _ -> !drop[i] })
        } else if (glyphs.isNotEmpty()) LineEditor(document, AppFiles::face).erase(page, glyphs)
        if (ranges.isNotEmpty()) forget(page)
        return true
    }

    private fun write(document: PDDocument, page: PDPage, tokens: List<Any>) {
        val stream = PDStream(document)
        stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(tokens) }
        page.setContents(stream)
    }

    /** What is not drawn any more has to leave the file too. */
    private fun forget(page: PDPage) {
        val own = page.ownResources().cosObject
        val drawn = page.cosObject
        val used = HashSet<COSName>()
        var last: Any? = null
        PDFStreamParser(page).apply { parse() }.tokens.forEach { token -> if (token is Operator && token.name == "Do") (last as? COSName)?.let(used::add); last = token }
        (own.getDictionaryObject(COSName.XOBJECT) as? COSDictionary)?.let { all -> all.keySet().toList().filter { it !in used }.forEach(all::removeItem) }
        drawn.setItem(COSName.RESOURCES, own)
    }

    // region What is on a page

    /** What a drawing or picture is, whatever object it is kept in: some apps store it anew for every page. */
    private class Digests {
        private val known = IdentityHashMap<COSStream, String>()

        fun of(stream: COSStream): String = known.getOrPut(stream) {
            val digest = MessageDigest.getInstance("SHA-256")
            for (name in listOf(COSName.WIDTH, COSName.HEIGHT, COSName.BBOX)) digest.update(text(stream.getDictionaryObject(name)).toByteArray())
            try { stream.createRawInputStream().use { input -> val part = ByteArray(65536); while (true) { val read = input.read(part); if (read < 0) break; digest.update(part, 0, read) } } } catch (e: java.io.IOException) { digest.update(System.identityHashCode(stream).toString().toByteArray()) }
            java.util.HexFormat.of().formatHex(digest.digest(), 0, 10)
        }

        private fun text(item: COSBase?): String = when (item) { is COSArray -> (0 until item.size()).joinToString { text(item.getObject(it)) }; is COSNumber -> "${item.floatValue().roundToInt()}"; else -> "" }
    }

    /** A part of the page's instructions between q and Q, or between marks. */
    private class Part(val start: Int, val opener: String, val name: String?, val before: Matrix)

    private fun spots(document: PDDocument, index: Int, digests: Digests): List<Spot> {
        val page = document.getPage(index)
        val geometry = PageGeometry.of(page)
        val tokens = PDFStreamParser(page).apply { parse() }.tokens
        val resources = page.resources
        val found = mutableListOf<Spot>()
        /** The instructions that a marked part covers: what is in them is not looked at again. */
        val covered = mutableListOf<IntRange>()

        fun shown(box: java.awt.geom.Rectangle2D) = geometry.boxFromPage(box.minX.toFloat(), box.minY.toFloat(), box.maxX.toFloat(), box.maxY.toFloat())
        fun with(a: PageBox?, b: PageBox) = if (a == null) b else PageBox(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

        val glyphs = LineReader.glyphs(page)
        /** Which text instruction each token is. */
        val numbers = HashMap<Int, Int>().also { map -> var op = -1; tokens.forEachIndexed { i, token -> if (token is Operator && token.name in LineReader.SHOWS) map[i] = ++op } }
        fun boxOf(glyph: Glyph): PageBox {
            val ux = glyph.alongX / glyph.along.coerceAtLeast(0.001f); val uy = glyph.alongY / glyph.along.coerceAtLeast(0.001f)
            val length = glyph.length
            val points = listOf(0f to -0.2f, length to -0.2f, 0f to 0.8f, length to 0.8f).map { (along, up) -> geometry.pageToShown(glyph.x + ux * along - uy * up * glyph.size, glyph.y + uy * along + ux * up * glyph.size) }
            return PageBox(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
        }

        // First: what the file itself calls a watermark, and pictures and drawings.
        val open = ArrayDeque<Part>()
        val states = ArrayDeque<Matrix>()
        var now = Matrix()
        val operands = mutableListOf<COSBase>()
        var from = 0
        class Drawn(val at: Int, val from: Int, val spot: Spot)
        val drawn = mutableListOf<Drawn>()
        for (i in tokens.indices) {
            val token = tokens[i]
            if (token !is Operator) { if (operands.isEmpty()) from = i; (token as? COSBase)?.let(operands::add); continue }
            if (operands.isEmpty()) from = i
            when (token.name) {
                "q" -> { states.addLast(now.clone()); open.addLast(Part(from, "q", null, now.clone())) }
                "Q" -> { states.removeLastOrNull()?.let { now = it }; if (open.lastOrNull()?.opener == "q") open.removeLast() }
                "cm" -> operands.map { (it as? COSNumber)?.floatValue() ?: 0f }.takeIf { it.size == 6 }?.let { now = Matrix(it[0], it[1], it[2], it[3], it[4], it[5]).multiply(now) }
                "BMC", "BDC" -> open.addLast(Part(from, "B", nameOf(operands, resources), now.clone()))
                "EMC" -> {
                    val at = open.indexOfLast { it.opener == "B" }
                    if (at >= 0) {
                        val part = open.removeAt(at)
                        // Only whole parts can go: with a q inside that is closed outside, the rest of the page would shift.
                        val inside = tokens.subList(part.start, i + 1).filterIsInstance<Operator>()
                        val even = inside.count { it.name == "q" } == inside.count { it.name == "Q" } && inside.count { it.name == "BT" } == inside.count { it.name == "ET" }
                        if (part.name != null && even) {
                            val range = part.start..i
                            val words = glyphs.filter { glyph -> numbers.entries.any { (token, op) -> op == glyph.op && token in range } }
                            var box: PageBox? = null
                            words.forEach { box = with(box, boxOf(it)) }
                            drawn.filter { it.at in range }.forEach { inner -> inner.spot.box?.let { box = with(box, it) } }
                            val text = words.joinToString("") { it.text }.trim().take(60)
                            val pictures = drawn.filter { it.at in range }.joinToString { it.spot.key }
                            found += Spot("mark:${part.name}:${text.filterNot(Char::isDigit)}:$pictures", if (text.isNotEmpty()) "“$text”" else part.name.replaceFirstChar(Char::uppercase), "Marked as a watermark in the file", box, true, 9, tokens = range)
                            covered += range
                        }
                    }
                }
                "Do" -> (operands.lastOrNull() as? COSName)?.let { name ->
                    val item = try { resources?.getXObject(name) } catch (e: Exception) { null } ?: return@let
                    val stream = item.cosObject
                    val isPicture = item is PDImageXObject
                    val place = if (item is PDFormXObject) item.bBox?.transform(item.matrix.clone().multiply(now))?.bounds2D else java.awt.geom.Rectangle2D.Float(0f, 0f, 1f, 1f).let { unit -> folix.tools.Unmark.corners(now) }
                    val box = place?.let(::shown)
                    val size = box?.let { (it.right - it.left) * (it.bottom - it.top) } ?: 0f
                    val slanted = abs(now.shearX) > 0.05f * hypot(now) && abs(now.scaleX) > 0.05f * hypot(now)
                    val text = if (item is PDFormXObject) wordsIn(item) else ""
                    val chance = (if (slanted) 3 else 0) + (if (size > 0.2f) 2 else 0) + (if (text.isNotEmpty() && WORDS.containsMatchIn(text)) 3 else 0) + (if (box != null && (box.bottom < 0.12f || box.top > 0.88f)) -1 else 0)
                    // The whole of q cm Do Q goes, if there is nothing else in it.
                    val range = alone(tokens, from, i)
                    drawn += Drawn(i, from, Spot("do:" + digests.of(stream), if (text.isNotEmpty()) "“${text.take(60)}”" else if (isPicture) "A picture" else "A drawing", if (isPicture) "Picture" else "Drawing", box, false, chance, tokens = range))
                }
            }
            operands.clear()
        }
        drawn.filter { item -> covered.none { item.at in it } }.forEach { found += it.spot }

        // Then the words, one instruction after the other as long as they go on with each other.
        val hidden = numbers.filter { (token, _) -> covered.any { token in it } }.values.toSet()
        runs(glyphs.filter { it.op >= 0 && it.op !in hidden }).forEach { run ->
            val text = run.joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()
            if (text.count(Char::isLetterOrDigit) < 3) return@forEach
            val first = run.first()
            val angle = Math.toDegrees(atan2(first.alongY, first.alongX).toDouble()).roundToInt()
            val shownAngle = ((angle + page.rotation) % 360 + 360) % 360
            var box: PageBox? = null
            run.forEach { box = with(box, boxOf(it)) }
            val slanted = shownAngle % 90 !in listOf(0, 1, 89)
            val chance = (if (slanted) 4 else 0) + (if (WORDS.containsMatchIn(text)) 3 else 0) + (if (first.size > 36) 1 else 0) + (if (first.invisible) -3 else 0)
            // Page numbers differ from page to page, and their line is the same one.
            found += Spot("text:$angle:${first.size.roundToInt()}:${text.lowercase().replace(Regex("\\d+"), "#")}", "“${text.take(60)}”", if (slanted) "Slanted text" else "Text", box, false, chance, run)
        }

        // And notes that hang on the page.
        val notes = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        if (notes != null) notes.dictionaries().forEach { note ->
            val type = note.getNameAsString(COSName.SUBTYPE) ?: return@forEach
            if (type == "Widget" || type == "Popup" || note.containsKey(COSName.getPDFName(folix.Pdfium.OWN_KEY))) return@forEach
            val rect = PDAnnotation.createAnnotation(note).rectangle ?: return@forEach
            val address = (note.getDictionaryObject(COSName.A) as? COSDictionary)?.getString(COSName.URI)
            if (type == "Link" && address == null) return@forEach
            val look = ((note.getDictionaryObject(COSName.AP) as? COSDictionary)?.getDictionaryObject(COSName.N) as? COSStream)?.let(digests::of)
            val words = note.getString(COSName.CONTENTS).orEmpty().trim()
            val isMark = type == "Watermark"
            found += Spot("note:$type:${address ?: ""}:${look ?: words}:${rect.width.roundToInt()}x${rect.height.roundToInt()}", address?.let { "A link to $it" } ?: if (words.isNotEmpty()) "“${words.take(60)}”" else "A stamp or note", if (type == "Link") "Link" else "Note", geometry.boxFromPage(rect.lowerLeftX, rect.lowerLeftY, rect.upperRightX, rect.upperRightY), isMark, if (isMark) 9 else if (type == "Link") 1 else 2, note = note)
        }
        return found
    }

    private fun hypot(m: Matrix) = kotlin.math.hypot(m.scaleX, m.shearY).coerceAtLeast(0.0001f)
    internal fun corners(m: Matrix): java.awt.geom.Rectangle2D { val points = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).map { (x, y) -> m.transformPoint(x, y) }; val x = points.minOf { it.x }; val y = points.minOf { it.y }; return java.awt.geom.Rectangle2D.Float(x, y, points.maxOf { it.x } - x, points.maxOf { it.y } - y) }

    /** The name of a watermark's marks: the kind Word and Acrobat write, or a layer that is called so. */
    private fun nameOf(operands: List<COSBase>, resources: org.apache.pdfbox.pdmodel.PDResources?): String? {
        val tag = (operands.firstOrNull() as? COSName)?.name ?: return null
        val about = when (val item = operands.getOrNull(1)) { is COSDictionary -> item; is COSName -> (resources?.cosObject?.getDictionaryObject(COSName.PROPERTIES) as? COSDictionary)?.getDictionaryObject(item) as? COSDictionary; else -> null }
        if (tag.equals("Watermark", true)) return "watermark"
        if (about?.getNameAsString(COSName.SUBTYPE) == "Watermark") return "watermark"
        if (tag == "OC") about?.getString(COSName.NAME)?.takeIf { it.contains("watermark", true) }?.let { return "the layer “$it”" }
        return null
    }

    private fun wordsIn(form: PDFormXObject): String = try {
        LineReader.glyphs(PDPage().apply { resources = form.resources; setContents(PDStream(form.cosObject)) }).joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()
    } catch (e: Exception) { "" }

    /** The tokens from [from] to [to], with the q and Q around them if nothing else is drawn there. */
    private fun alone(tokens: List<Any>, from: Int, to: Int): IntRange {
        var start = from
        var end = to
        val quiet = setOf("cm", "gs", "w", "J", "j", "M", "d", "ri", "i", "g", "G", "rg", "RG", "k", "K", "cs", "CS", "sc", "SC", "scn", "SCN", "W", "W*", "n", "re")
        while (true) {
            var first = start - 1
            while (first >= 0 && (tokens[first] !is Operator || (tokens[first] as Operator).name in quiet)) first--
            var last = end + 1
            while (last < tokens.size && (tokens[last] !is Operator || (tokens[last] as Operator).name in quiet)) last++
            if (first < 0 || last >= tokens.size || (tokens[first] as Operator).name != "q" || (tokens[last] as Operator).name != "Q") return start..end
            start = first
            end = last
        }
    }

    /** Letters that go on with each other: the same line, size and colour, one after the other in the file. */
    private fun runs(glyphs: List<Glyph>): List<List<Glyph>> {
        val runs = mutableListOf<MutableList<Glyph>>()
        glyphs.forEach { glyph ->
            val last = runs.lastOrNull()?.last()
            val goesOn = last != null && last.ink == glyph.ink && abs(last.size - glyph.size) < 0.1f && last.along > 0 && glyph.along > 0 &&
                abs(last.alongX / last.along - glyph.alongX / glyph.along) < 0.01f && abs(last.alongY / last.along - glyph.alongY / glyph.along) < 0.01f && run {
                    val ux = last.alongX / last.along; val uy = last.alongY / last.along
                    val dx = glyph.x - last.x; val dy = glyph.y - last.y
                    abs(dy * ux - dx * uy) < last.size * 0.3f && dx * ux + dy * uy in -0.2f * last.size..last.length + last.size * 1.2f
                }
            if (goesOn) runs.last() += glyph else runs += mutableListOf(glyph)
        }
        return runs
    }

    // endregion
}
