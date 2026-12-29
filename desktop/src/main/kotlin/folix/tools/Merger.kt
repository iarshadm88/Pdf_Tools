package folix.tools

import folix.SafeSave
import folix.doc.Writer
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.multipdf.PDFMergerUtility
import org.apache.pdfbox.pdmodel.PDDocument
import java.io.File

/** Joins PDFs and pictures, in the order they are given. */
object Merger {
    fun merge(inputs: List<Input>, target: File, going: Going = Going()) = SafeSave.save(target) { temp ->
        val merger = PDFMergerUtility()
        // Pages of the added files lead back into them until everything is written.
        val open = mutableListOf<PDDocument>()
        try {
            PDDocument(MemoryUsageSetting.setupMixed(200_000_000)).use { all ->
                inputs.forEachIndexed { i, input ->
                    going.at(0.9f * i / inputs.size)
                    if (Images.isPicture(input.file)) Images.addPage(all, input.file) else {
                        val document = PDDocument.load(input.file, input.password.orEmpty(), MemoryUsageSetting.setupMixed(100_000_000)).also { open += it }
                        input.allowed(document)
                        val before = all.numberOfPages
                        try { merger.appendDocument(all, document) } catch (e: Exception) {
                            // Its inner order is broken. Its pages can still come along one by one.
                            while (all.numberOfPages > before) all.removePage(before)
                            document.pages.forEach { page -> Writer.settle(page); Writer.foreign(all, page) }
                        }
                    }
                }
                going.at(0.9f)
                all.save(temp)
            }
        } finally { open.forEach(PDDocument::close) }
        going.at(1f)
    }
}

/** A new PDF that some pages of another become. Pages count from 0. */
class Piece(val name: String, val pages: List<Int>)

/** How a PDF is taken apart. */
sealed interface Cut {
    object Each : Cut
    data class Every(val pages: Int) : Cut
    /** One PDF for each of them. */ data class Ranges(val ranges: List<List<Int>>) : Cut
    /** All of them into one PDF. */ data class Some(val pages: List<Int>) : Cut
    object Chapters : Cut
}

object Splitter {
    /** What comes out. [chapters] are titles and the pages they start on. */
    fun pieces(cut: Cut, name: String, count: Int, chapters: List<Pair<String, Int>> = emptyList()): List<Piece> {
        fun called(pages: List<Int>) = name + ", " + (if (pages.size == 1) "page " else "pages ") + folix.doc.PageRanges.format(pages.map { it + 1 }).take(60)
        return when (cut) {
            Cut.Each -> (0 until count).map { Piece(called(listOf(it)), listOf(it)) }
            is Cut.Every -> (0 until count).chunked(cut.pages.coerceAtLeast(1)).map { Piece(called(it), it) }
            is Cut.Ranges -> cut.ranges.filter { it.isNotEmpty() }.map { Piece(called(it), it) }
            is Cut.Some -> if (cut.pages.isEmpty()) emptyList() else listOf(Piece(called(cut.pages), cut.pages))
            Cut.Chapters -> {
                val starts = chapters.sortedBy { it.second }.distinctBy { it.second }.let { if (it.firstOrNull()?.second != 0 && it.isNotEmpty()) listOf("Beginning" to 0) + it else it }
                starts.mapIndexed { i, (title, from) -> Piece(tidyName("$name, " + (if (title.firstOrNull()?.isDigit() == true) "" else "${i + 1} ") + title), (from until (starts.getOrNull(i + 1)?.second ?: count)).toList()) }
            }
        }
    }

    /** Writes [pieces] of [input] into [folder] and returns the files. If it is stopped, those that are done stay away too. */
    fun split(input: Input, pieces: List<Piece>, folder: File, going: Going = Going()): List<File> {
        val made = mutableListOf<File>()
        try {
            input.opened { document ->
                input.allowed(document)
                val settled = HashSet<Int>()
                pieces.forEachIndexed { i, piece ->
                    going.at(i / pieces.size.toFloat())
                    val target = freeName(File(folder, tidyName(piece.name) + ".pdf"))
                    SafeSave.save(target, input.password) { temp ->
                        PDDocument(MemoryUsageSetting.setupMixed(100_000_000)).use { new ->
                            piece.pages.forEach { index -> val page = document.getPage(index); if (settled.add(index)) Writer.settle(page); Writer.foreign(new, page) }
                            if (i < pieces.lastIndex) Writer.saveApart(new, input.password, document.currentAccessPermission, temp)
                            else { Writer.lock(new, input.password, document.currentAccessPermission); new.save(temp) }
                        }
                    }
                    made += target
                }
            }
        } catch (e: Throwable) { made.forEach { it.delete() }; throw e }
        going.at(1f)
        return made
    }
}
