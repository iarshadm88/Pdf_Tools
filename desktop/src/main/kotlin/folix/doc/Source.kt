package folix.doc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import folix.FileAnnotation
import folix.PageLink
import folix.PageSize
import folix.PageText
import folix.Pdfium
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** A PDF on the disk that pages come from. */
class Source(file: File, document: Pdfium.Document, val password: String?) {
    var file: File = file; private set
    var document by mutableStateOf(document); private set
    /** To notice when another app has changed it. */
    var stamp = stampOf(file); private set
    val sizes: List<PageSize> = List(document.pageCount) { document.size(it) }

    /** What Folix put on each page earlier, once that page has been looked at. */
    private val marks = mutableStateMapOf<Int, List<Mark>>()
    private val others = mutableStateMapOf<Int, List<FileAnnotation>>()
    private val own = HashMap<Int, Set<Int>>()

    fun marks(page: Int): List<Mark> = marks[page].orEmpty()
    fun others(page: Int): List<FileAnnotation> = others[page].orEmpty()
    fun isRead(page: Int) = page in marks

    /** Looks for marks on a page. Quick, but not for the thread that draws the window. */
    fun read(page: Int) {
        if (page in marks) return
        val found = document.annotations(page)
        val rotation = if (found.any { it.own != null }) document.rotation(page) else 0
        val size = sizes[page]
        val mine = found.mapNotNull { annotation ->
            annotation.own?.let(Mark::read)?.let { mark ->
                // The page may have been turned since, by Folix or by another app.
                val turns = rotation - mark.frame
                val flat = if (turns % 2 == 0) size else PageSize(size.height, size.width)
                annotation.index to mark.withPage(turns, flat.width, flat.height).copy(frame = 0)
            }
        }
        // A picture is drawn by PDFium until it has been taken out of the file.
        val pictures = mine.filter { it.second.kind == MarkKind.PICTURE && Pictures[it.second.picture] == null }
        if (pictures.isNotEmpty()) runCatching { MarkWriter.readPictures(file, password, page) }
        val usable = mine.filter { it.second.kind != MarkKind.PICTURE || Pictures[it.second.picture] != null }
        synchronized(own) { own[page] = usable.map { it.first }.toSet() }
        others[page] = found.filter { annotation -> usable.none { it.first == annotation.index } }
        document.hide(page, own[page].orEmpty())
        marks[page] = usable.map { it.second }
    }

    /** Leaves out [removed], annotations of other apps that were taken off the page. */
    fun hide(page: Int, removed: Set<Int>) = document.hide(page, synchronized(own) { own[page].orEmpty() } + removed)

    private val texts = object : LinkedHashMap<Int, PageText>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PageText>?) = size > 60
    }

    fun text(page: Int): PageText = synchronized(texts) { texts[page] } ?: document.text(page).also { synchronized(texts) { texts[page] = it } }

    private val links = HashMap<Int, List<PageLink>>()
    fun links(page: Int): List<PageLink> = synchronized(links) { links.getOrPut(page) { document.links(page) } }

    /** The files inside this PDF: those in its list, and those pinned to the pages looked at so far. */
    fun attachments(): List<folix.Attached> = document.attachments()

    /** Lets go of the file, so that it can be replaced. */
    fun release() = document.close()

    /** Goes on with [file], which has the same pages. */
    fun reopen(file: File = this.file, saved: Map<Int, List<Mark>> = emptyMap()) {
        this.file = file
        val next = Pdfium.open(file, password)
        document.close()
        synchronized(own) { own.clear() }
        others.clear()
        val read = marks.keys.toList()
        marks.clear()
        document = next
        stamp = stampOf(file)
        saved.keys.plus(read).forEach { read(it) }
    }

    companion object {
        fun open(file: File, password: String? = null) = Source(file.absoluteFile, Pdfium.open(file.absoluteFile, password), password)
        fun stampOf(file: File) = file.lastModified() to file.length()
    }
}

/**
 * A page of an open PDF: page [index] of [source], or an empty page if there is none.
 *
 * @property turn quarter turns clockwise made here, on top of what the file says
 */
class PageRef(val source: Source?, val index: Int, val turn: Int = 0, private val blank: PageSize = PageSize(595.28f, 841.89f), val id: Long = next.incrementAndGet()) {
    /** Before and after [turn]. */
    val flat: PageSize get() = source?.sizes?.get(index) ?: blank
    val size: PageSize get() = flat.let { if (turn % 2 == 0) it else PageSize(it.height, it.width) }

    fun turned(by: Int) = PageRef(source, index, ((turn + by) % 4 + 4) % 4, blank, id)
    fun copied() = PageRef(source, index, turn, blank)
    fun from(source: Source?, index: Int) = PageRef(source, index, turn, blank, id)

    /** From the turned page to the page as it lies in the file. */
    fun toFlat(at: Spot): Spot = when (turn) {
        1 -> Spot(at.y, flat.height - at.x)
        2 -> Spot(flat.width - at.x, flat.height - at.y)
        3 -> Spot(flat.width - at.y, at.x)
        else -> at
    }

    fun toShown(at: Spot): Spot = when (turn) {
        1 -> Spot(flat.height - at.y, at.x)
        2 -> Spot(flat.width - at.x, flat.height - at.y)
        3 -> Spot(at.y, flat.width - at.x)
        else -> at
    }

    fun toShown(box: Box): Box {
        val a = toShown(Spot(box.left, box.top))
        val b = toShown(Spot(box.right, box.bottom))
        return Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }

    private companion object { val next = AtomicLong() }
}

/** A PDF that the rest is built on, and what it says about itself once it was looked at. */
class Base(val source: Source) {
    var chapters by mutableStateOf(emptyList<folix.Chapter>())
    var attached by mutableStateOf(emptyList<folix.Attached>())
}

/** An annotation of another app that was taken off a page. */
data class Removed(val page: Long, val index: Int)

/**
 * Everything that can be changed about a PDF. It never changes itself: each step makes a new one, and undoing
 * goes back to an old one.
 *
 * @property marks of the pages on which something changed. All others have what their file says.
 * @property lines the contents list, once it was changed. Until then it is the one in the file.
 * @property base what a tool has made of the PDF. Null until one was used: then it is the file itself.
 * @property done what the tools did so far, in a few words each
 */
class Content(
    val pages: List<PageRef>, val marks: Map<Long, List<Mark>> = emptyMap(), val removed: Set<Removed> = emptySet(), val lines: List<ContentsLine>? = null,
    val base: Base? = null, val done: List<String> = emptyList()
) {
    fun marks(page: PageRef): List<Mark> = marks[page.id] ?: page.source?.marks(page.index).orEmpty()
    fun others(page: PageRef): List<FileAnnotation> = page.source?.others(page.index).orEmpty().filter { Removed(page.id, it.index) !in removed }
    fun with(page: PageRef, marks: List<Mark>) = Content(pages, this.marks + (page.id to marks), removed, lines, base, done)
    fun without(page: PageRef, annotation: Int) = Content(pages, marks, removed + Removed(page.id, annotation), lines, base, done)
    fun with(pages: List<PageRef>, marks: Map<Long, List<Mark>> = this.marks) = Content(pages, marks, removed, lines, base, done)
    fun with(lines: List<ContentsLine>) = Content(pages, marks, removed, lines, base, done)

    /** Whether the pages are those of [source], in its order and as it has them. */
    fun isWhole(source: Source) = pages.size == source.sizes.size && pages.indices.all { pages[it].source === source && pages[it].index == it && pages[it].turn == 0 }
}
