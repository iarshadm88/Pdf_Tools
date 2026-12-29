package folix.tools

import folix.Ocr
import folix.Pdfium
import folix.edit.PageBox
import folix.edit.PageGeometry
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/** Reads scans, and takes text out of PDFs. */
object Reading {
    /** The words of one page, with places as shares of it. */
    class Page(val words: List<Word>) { class Word(val text: String, val box: PageBox, val line: String, val height: Float) }

    /** Whether there is next to no text on a page. */
    fun isScan(drawn: Pdfium.Document, page: Int) = drawn.words(page).count(Char::isLetterOrDigit) < 12

    /** Reads [pages], several at a time. */
    private fun read(drawn: Pdfium.Document, pages: List<Int>, going: Going, each: (Int, Page) -> Unit) {
        if (pages.isEmpty()) return
        val hands = minOf(4, (Runtime.getRuntime().availableProcessors() - 1).coerceAtLeast(1), pages.size)
        val readers = java.util.concurrent.ConcurrentLinkedQueue<Ocr>()
        val pool = Executors.newFixedThreadPool(hands) { run -> Thread(run, "reading").apply { isDaemon = true } }
        try {
            // Not more ahead than there are hands: pictures of pages are large.
            pages.chunked(hands * 2).forEachIndexed { part, some ->
                some.map { page -> page to pool.submit(Callable {
                    val size = drawn.size(page)
                    val dots = minOf(300f, 72f * 5000 / maxOf(size.width, size.height))
                    val image = drawn.image(page, (size.width * dots / 72).roundToInt().coerceAtLeast(1), (size.height * dots / 72).roundToInt().coerceAtLeast(1))
                    val reader = readers.poll() ?: Ocr()
                    try {
                        val words = reader.words(image, dots.roundToInt()).filter { it.sureness >= 35 && it.width > 2 && it.height > 2 }
                        Page(words.map { Page.Word(it.text, PageBox(it.left / image.width.toFloat(), it.top / image.height.toFloat(), (it.left + it.width) / image.width.toFloat(), (it.top + it.height) / image.height.toFloat()), it.line, it.height * 72 / dots) })
                    } finally { readers += reader }
                }) }.forEachIndexed { i, (page, work) ->
                    while (!work.isDone) { going.at((part * hands * 2 + i) / pages.size.toFloat()); Thread.sleep(30) }
                    each(page, try { work.get() } catch (e: ExecutionException) { throw e.cause ?: e })
                }
            }
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS)
            readers.forEach(Ocr::close)
        }
    }

    /** A copy that looks the same and can be searched. Returns how many pages were read, and how many words there were. */
    fun searchable(input: Input, target: File, everyPage: Boolean, going: Going = Going()): Pair<Int, Int> {
        var count = 0
        var words = 0
        input.changed(target, going) { document ->
            Pdfium.open(input.file, input.password).use { drawn ->
                val pages = (0 until document.numberOfPages).filter { everyPage || isScan(drawn, it) }
                read(drawn, pages, going.part(0f, 0.9f)) { index, read ->
                    count++
                    val page = document.getPage(index)
                    val geometry = PageGeometry.of(page)
                    // Where there is text already, it is better than what was read.
                    val size = drawn.size(index)
                    val there = drawn.text(index).let { text -> text.text.indices.filter { text.isDrawn(it) && !text.text[it].isWhitespace() }.map { i -> text.box(i).middle.let { it.x / size.width to it.y / size.height } } }
                    val missing = read.words.filter { word -> there.none { (x, y) -> x in word.box.left..word.box.right && y in word.box.top..word.box.bottom } }
                    words += missing.size
                    if (missing.isEmpty()) return@read
                    page.ownResources()
                    PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.transform(geometry.shownToPage())
                        cs.beginText()
                        cs.setRenderingMode(RenderingMode.NEITHER)
                        missing.forEach { PageRebuild.hidden(cs, it.text, it.box, geometry) }
                        cs.endText()
                    }
                }
            }
        }
        return count to words
    }

    class Text(val text: String, val pages: Int, val words: Int, /** Pages that are pictures and were not read. */ val scans: Int)

    /**
     * The text of [pages].
     * @param read reads pages that are only pictures
     * @param headings larger letters become headings, as Markdown has them
     */
    fun text(input: Input, pages: List<Int>, headings: Boolean, marks: Boolean, read: Boolean, going: Going = Going()): Text = Pdfium.open(input.file, input.password).use { drawn ->
        val scans = pages.filter { isScan(drawn, it) }
        val found = HashMap<Int, String>()
        if (read) read(drawn, scans, going.part(0f, 0.8f)) { page, words -> found[page] = lines(words.words.groupBy { it.line }.values.map { line -> Line(line.joinToString(" ") { it.text }, line.map { it.height }.sorted()[line.size / 2], line.minOf { it.box.top } * drawn.size(page).height, line.maxOf { it.box.bottom } * drawn.size(page).height) }, headings) }
        val out = StringBuilder()
        pages.forEachIndexed { i, page ->
            going.at((if (read) 0.8f else 0f) + (if (read) 0.2f else 1f) * i / pages.size)
            if (i > 0) out.append(if (!marks) "\n\n" else if (headings) "\n\n---\n\n" else "\n\n\u2014 Page ${page + 1} \u2014\n\n")
            out.append(found[page] ?: plain(drawn, page, headings))
        }
        val text = out.toString().trim() + "\n"
        Text(text, pages.size, text.split(Regex("\\s+")).count { word -> word.any(Char::isLetterOrDigit) }, if (read) 0 else scans.size)
    }

    private class Line(val text: String, val height: Float, val top: Float, val bottom: Float)

    private fun plain(drawn: Pdfium.Document, page: Int, headings: Boolean): String {
        val text = drawn.text(page)
        val lines = mutableListOf<Line>()
        var start = 0
        fun end(to: Int) {
            val letters = (start until to).filter { text.isDrawn(it) }
            val words = text.text.substring(start, to).replace("\u0002", "-").replace("\uFFFE", "-").replace(Regex("[\\p{Cntrl}]"), "").trimEnd()
            if (words.isNotBlank()) lines += Line(words, letters.map { text.box(it).height }.sorted().let { if (it.isEmpty()) 0f else it[it.size * 4 / 5] }, letters.minOfOrNull { text.box(it).top } ?: 0f, letters.maxOfOrNull { text.box(it).bottom } ?: 0f)
            start = to + 1
        }
        text.text.forEachIndexed { i, c -> if (c == '\n' || c == '\r') end(i) }
        end(text.text.length)
        return lines(lines, headings)
    }

    /** One line after the other, with room between paragraphs. */
    private fun lines(lines: List<Line>, headings: Boolean): String {
        val usual = lines.flatMap { line -> List(line.text.length.coerceAtMost(200)) { line.height } }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        val out = StringBuilder()
        lines.forEachIndexed { i, line ->
            val last = lines.getOrNull(i - 1)
            val title = headings && usual > 0 && line.height > usual * 1.18f && line.text.length < 120 && line.text.any(Char::isLetter)
            val gap = last != null && (line.top - last.bottom > maxOf(line.height, last.height) * 0.9f || line.top < last.top - last.height)
            if (last != null) out.append(if (gap || title) "\n\n" else "\n")
            val bullet = Regex("^[•●▪◦‣·*-]\\s+").find(line.text)
            out.append(when { title -> (if (line.height > usual * 1.6f) "# " else "## ") + line.text; headings && bullet != null -> "- " + line.text.substring(bullet.range.last + 1); else -> line.text })
            if (title && lines.getOrNull(i + 1) != null) out.append("\n")
        }
        return out.toString()
    }

    /** Writes [pages] as pictures into [folder]. */
    fun pictures(input: Input, pages: List<Int>, folder: File, name: String, kind: PictureKind, dots: Int, quality: Int, going: Going = Going()): List<File> {
        val made = mutableListOf<File>()
        try {
            Pdfium.open(input.file, input.password).use { drawn ->
                val digits = "${drawn.pageCount}".length
                pages.forEachIndexed { i, page ->
                    going.at(i / pages.size.toFloat())
                    val target = freeName(File(folder, tidyName(name + if (drawn.pageCount == 1) "" else ", page ${"${page + 1}".padStart(digits, '0')}") + "." + kind.extension))
                    Images.write(target, picture(drawn, page, kind, dots, quality))
                    made += target
                }
            }
        } catch (e: Throwable) { made.forEach { it.delete() }; throw e }
        going.at(1f)
        return made
    }

    fun picture(drawn: Pdfium.Document, page: Int, kind: PictureKind, dots: Int, quality: Int): ByteArray {
        val size = drawn.size(page)
        // More than this is more than most apps can open.
        val scale = minOf(dots / 72f, 16_000f / maxOf(size.width, size.height), kotlin.math.sqrt(120_000_000f / (size.width * size.height)))
        val width = (size.width * scale).roundToInt().coerceAtLeast(1)
        val height = (size.height * scale).roundToInt().coerceAtLeast(1)
        return drawn.draw(page, width, height) { dotsOf ->
            org.jetbrains.skia.Bitmap().use { bitmap ->
                bitmap.installPixels(org.jetbrains.skia.ImageInfo(width, height, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE, org.jetbrains.skia.ColorSpace.sRGB), dotsOf.getByteArray(0, width * height * 4), width * 4)
                org.jetbrains.skia.Image.makeFromBitmap(bitmap).use { (it.encodeToData(kind.format, quality) ?: throw java.io.IOException("Not enough memory for a picture this large")).bytes }
            }
        } ?: throw java.io.IOException("The PDF is closed")
    }
}
