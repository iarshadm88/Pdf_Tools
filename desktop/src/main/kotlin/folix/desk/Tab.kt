package folix.desk

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import folix.Chapter
import folix.doc.Box
import folix.doc.Base
import folix.doc.Content
import folix.doc.Mark
import folix.doc.MarkKind
import folix.doc.PageRef
import folix.doc.Source
import folix.doc.Spot
import java.io.File

enum class Mode(val title: String) { READ("Read"), ANNOTATE("Annotate"), PAGES("Pages") }

/** One line that fits an open PDF, and can be sent away. */
enum class Idea(val tool: Tool, val text: String, val action: String) {
    FORM(Tool.FORM, "There are fields to fill in here.", "Fill them in"), SCAN(Tool.OCR, "This looks like a scan, so there is nothing to search or copy.", "Make it searchable"),
    LARGE(Tool.COMPRESS, "This is a large file.", "Make it smaller");

    companion object {
        /** Sent away this often in a row, a kind is not wanted at all. */
        private const val ENOUGH = 3

        fun of(source: Source): Idea? {
            val document = source.document
            val pages = source.sizes.size
            if (document.hasForm) return FORM
            if (document.isSigned || pages == 0) return null
            if (listOf(0, pages / 2, pages - 1).distinct().all { folix.tools.Reading.isScan(document, it) && document.hasPicture(it) }) return SCAN
            val size = source.file.length()
            return if (size > 15_000_000 && size / pages > 250_000) LARGE else null
        }

        fun isWanted(store: Store, file: File?, idea: Idea) = store.settings.suggests && (store.settings.refused[idea.name] ?: 0) < ENOUGH && file?.let(store::recent)?.settled != true

        fun settle(store: Store, tab: Tab, refused: Boolean) {
            val idea = tab.idea ?: return
            tab.idea = null
            store.change { it.copy(refused = it.refused + (idea.name to if (refused) (it.refused[idea.name] ?: 0) + 1 else 0)) }
            tab.file?.let { file -> store.remember(file) { it.copy(settled = true) } }
        }
    }
}

/** What the mouse does on a page while annotating. Null picks marks. */
data class Pen(val kind: MarkKind?, val color: Int, val width: Float)

/** Chosen letters, from [from] on [page] up to [to], which may be on another page: [end]. */
data class Chosen(val page: Long, val from: Int, val to: Int, val end: Long = page) {
    /** Only for what is on one page. */
    val range get() = minOf(from, to) until maxOf(from, to)
}

/** A place where the searched words are. */
class Hit(val page: Long, val range: IntRange, val before: String, val words: String, val after: String)

class Search(val words: String) {
    val hits = mutableStateListOf<Hit>()
    var current by mutableIntStateOf(-1)
    /** The share of pages looked at. */
    var done by mutableStateOf(0f)
}

/** One open PDF. [source] is the file it is saved to, or null for one put together here and not saved yet. */
class Tab(source: Source?, content: Content, name: String) {
    var source by mutableStateOf(source); private set
    private var own by mutableStateOf(source?.let(::Base))
    var name by mutableStateOf(name)
    val file: File? get() = source?.file
    /** Its place in the row of tabs. */
    internal var seat by androidx.compose.runtime.mutableLongStateOf(0L)

    // region Changes

    private val steps = mutableStateListOf(content)
    private var at by mutableIntStateOf(0)
    private var saved by mutableStateOf<Content?>(content)
    val content: Content get() = steps[at]
    /** What the pages stand on now: the file, or what the last tool has made of it. */
    val based: Base? get() = content.base ?: own
    val base: Source? get() = based?.source
    val isChanged by derivedStateOf { steps[at] !== saved }
    val canUndo by derivedStateOf { at > 0 }
    val canRedo by derivedStateOf { at < steps.lastIndex }

    fun change(next: Content) {
        while (steps.size > at + 1) steps.removeAt(steps.lastIndex)
        steps += next
        if (steps.size > 300) steps.removeAt(0) else at++
        refresh()
    }

    /** What a tool has made of all this takes its place, as one step. */
    fun apply(next: Source, done: String) {
        val old = content
        // The same pages keep their numbers, so that nothing jumps.
        val same = old.pages.size == next.sizes.size
        change(Content(List(next.sizes.size) { PageRef(next, it, id = if (same) old.pages[it].id else PageRef(null, 0).id) }, base = Base(next), done = old.done + done))
    }

    /** What the tools did, each with the step before it, or -1 if that is not kept any more. */
    val done: List<Pair<String, Int>> get() {
        val said = content.done
        return said.mapIndexed { i, what -> what to ((at downTo 0).firstOrNull { steps[it].done.size <= i } ?: -1) }
    }

    /** As it was at an earlier [step]. Everything after it can be brought back. */
    fun backTo(step: Int) { at = step.coerceIn(0, at); refresh() }

    /** Lets go of the oldest steps while there are more than [most] versions of the whole PDF, or they are larger than [bytes] together. */
    fun thin(most: Int = 12, bytes: Long = 3_000_000_000) {
        while (at > 0) {
            val versions = steps.mapNotNull { it.base?.source }.distinct()
            if (versions.size <= most && versions.sumOf { it.file.length() } <= bytes || versions.size < 2) return
            steps.removeAt(0); at--
        }
    }

    /** For what goes on while the mouse is held down: only the end of it is a step. */
    fun adjust(next: Content) { steps[at] = next; refresh() }

    fun undo() { if (canUndo) { at--; picked = null; refresh() } }
    fun redo() { if (canRedo) { at++; picked = null; refresh() } }

    /** A PDF that was never saved, or was brought back, counts as changed. */
    fun markUnsaved() { saved = null }

    private var stood = own

    private fun refresh() {
        if (based !== stood) {
            // Letters and marks have other numbers in another version.
            stood = based
            chosen = null; picked = null; typing = null; search = null; spoken = null
            wanted = page.coerceIn(0, content.pages.lastIndex)
        }
        content.pages.forEach { page ->
            val removed = content.removed.filter { it.page == page.id }.map { it.index }.toSet()
            if (removed.isNotEmpty() || page.id in hidden) {
                page.source?.hide(page.index, removed)
                if (removed.isEmpty()) hidden -= page.id else hidden += page.id
                redraw++
            }
        }
        page = page.coerceIn(0, content.pages.lastIndex)
    }

    private val hidden = HashSet<Long>()
    /** Goes up when the pages have to be drawn again. */
    var redraw by mutableIntStateOf(0)

    /** After saving marks, with the same pages: the steps before it stay, each knowing what the file said then. */
    fun savedInPlace(before: Map<Long, List<Mark>>) {
        val now = content
        for (i in steps.indices) steps[i] = steps[i].let { old -> if (old === now) now else Content(old.pages, before + old.marks, old.removed, old.lines, old.base, old.done) }
        saved = steps[at]
        redraw++
    }

    /** After saving other pages: a new beginning. */
    fun startOver(source: Source, content: Content, name: String) {
        this.source = source
        own = Base(source)
        stood = own
        this.name = name
        steps.clear()
        steps += content
        at = 0
        saved = content
        hidden.clear()
        picked = null
        chosen = null
        search = null
        redraw++
    }

    /** Points every page of [old] to [next] instead, in all steps. */
    fun replaceSource(old: Source, next: Source) {
        val made = HashMap<Long, PageRef>()
        for (i in steps.indices) {
            val step = steps[i]
            if (step.pages.none { it.source === old } && step.base?.source !== old) continue
            val swapped = Content(step.pages.map { if (it.source === old) it.from(next, it.index) else it }, step.marks, step.removed, step.lines, step.base?.let { if (it.source === old) Base(next).also { new -> new.chapters = it.chapters; new.attached = it.attached } else it }, step.done)
            if (saved === step) saved = swapped
            steps[i] = swapped
        }
        made.clear()
        redraw++
    }

    fun uses(source: Source) = steps.any { step -> step.base?.source === source || step.pages.any { it.source === source } }
    fun sources(): Set<Source> = steps.flatMap { step -> step.pages.mapNotNull { it.source } + listOfNotNull(step.base?.source) }.toSet() + setOfNotNull(source)

    fun marks(page: PageRef) = content.marks(page)

    fun add(page: PageRef, mark: Mark) = change(content.with(page, marks(page) + mark))
    fun remove(page: PageRef, id: String) = change(content.with(page, marks(page).filter { it.id != id }))
    fun replace(page: PageRef, mark: Mark, step: Boolean = true) =
        content.with(page, marks(page).map { if (it.id == mark.id) mark else it }).let { if (step) change(it) else adjust(it) }

    // endregion

    // region What is shown

    var mode by mutableStateOf(Mode.READ)
    /** A tool that fits it, and the version that was looked at for it. */
    var idea by mutableStateOf<Idea?>(null)
    internal var ideaFor: Source? = null
    /** Where the mouse let go of chosen words: the page, and the place in its dots. */
    var chosenAt by mutableStateOf<Pair<Long, androidx.compose.ui.geometry.Offset>?>(null)

    /** The page of the file that is now at [index], with what was drawn on it there. Null without a file. */
    fun original(index: Int): Pair<PageRef, List<Mark>>? {
        val file = source ?: return null
        val now = content.pages.getOrNull(index) ?: return null
        val then = saved?.takeIf { old -> old.pages.all { it.source === file } }
        val pages = then?.pages ?: List(file.sizes.size) { PageRef(file, it) }
        val page = pages.firstOrNull { it.id == now.id } ?: pages.getOrNull(now.index.takeIf { now.source === file } ?: (index.toLong() * pages.size / content.pages.size).toInt()) ?: return null
        return page to then?.marks(page).orEmpty()
    }
    var page by mutableIntStateOf(0)
    val list = LazyListState()
    /** Where pages are in the window: left, top, and dots to a point. Pages of the organiser have their middle here. */
    /** The part of the window that pages are seen through. */
    var view: androidx.compose.ui.geometry.Rect? = null
    val places = HashMap<Long, Triple<Float, Float, Float>>()
    /** The page to go to next, in a window that has not been laid out yet or shows another. */
    var wanted by mutableStateOf<Int?>(null)
    /** Where the pages stand after going to one, until somebody scrolls. */
    var settled: Pair<Int, Int>? = null
    /** Pages looked at before a jump. */
    val back = mutableStateListOf<Int>()
    var chapters: List<Chapter> get() = based?.chapters.orEmpty(); set(all) { based?.chapters = all }
    /** The files inside it. */
    val attached: List<folix.Attached> get() = based?.attached.orEmpty()

    private var made: Triple<Content, List<Chapter>, List<folix.doc.ContentsLine>>? = null

    /** The contents list as it is now, changed or not. */
    val lines: List<folix.doc.ContentsLine> get() {
        val now = content
        now.lines?.let { return it }
        val all = chapters
        made?.let { (content, chapters, lines) -> if (content === now && chapters === all) return lines }
        val ids = HashMap<Int, Long>()
        now.pages.forEach { if (it.source === base) ids.putIfAbsent(it.index, it.id) }
        return all.mapIndexed { i, chapter -> folix.doc.ContentsLine(chapter.title, chapter.page?.let(ids::get), chapter.depth, i) }.also { made = Triple(now, all, it) }
    }

    fun changeLines(next: List<folix.doc.ContentsLine>) = change(content.with(next))
    var chosen by mutableStateOf<Chosen?>(null)
    /** The mark that is picked, by page and id. */
    var picked by mutableStateOf<Pair<Long, String>?>(null)
    /** The note whose words are open, or the text that is being typed. */
    var typing by mutableStateOf<Pair<Long, String>?>(null)
    var search by mutableStateOf<Search?>(null)
    var spoken by mutableStateOf<Chosen?>(null)
    /** Pages picked in the organiser, by id. */
    var pages by mutableStateOf(emptySet<Long>())
    /** How many stand next to each other there. */
    var columns = 4

    fun find(page: Long): PageRef? = content.pages.firstOrNull { it.id == page }

    fun pickedMark(): Pair<PageRef, Mark>? = picked?.let { (page, id) -> find(page)?.let { ref -> marks(ref).firstOrNull { it.id == id }?.let { ref to it } } }

    fun go(to: Int, jump: Boolean = true) {
        val target = to.coerceIn(0, content.pages.lastIndex)
        if (jump && kotlin.math.abs(target - page) > 1) { back += page; if (back.size > 50) back.removeAt(0) }
        page = target
        wanted = target
    }

    // endregion

    // region Text

    /** What is chosen, page by page and in their order. */
    fun parts(chosen: Chosen): List<Pair<PageRef, IntRange>> {
        if (chosen.page == chosen.end) return listOfNotNull(find(chosen.page)?.let { it to chosen.range })
        val from = content.pages.indexOfFirst { it.id == chosen.page }
        val to = content.pages.indexOfFirst { it.id == chosen.end }
        if (from < 0 || to < 0) return emptyList()
        val (first, last) = if (from < to) chosen.from to chosen.to else chosen.to to chosen.from
        return (minOf(from, to)..maxOf(from, to)).map { i ->
            val page = content.pages[i]
            page to ((if (i == minOf(from, to)) first else 0) until (if (i == maxOf(from, to)) last else page.source?.text(page.index)?.text?.length ?: 0))
        }
    }

    /** The same for one page only, without reading the others. Null if nothing on it is chosen. */
    fun chosenOn(page: PageRef): IntRange? {
        val now = chosen ?: return null
        if (now.page == now.end) return now.range.takeIf { now.page == page.id }
        val from = content.pages.indexOfFirst { it.id == now.page }
        val to = content.pages.indexOfFirst { it.id == now.end }
        val at = content.pages.indexOfFirst { it.id == page.id }
        if (from < 0 || to < 0 || at !in minOf(from, to)..maxOf(from, to)) return null
        val (first, last) = if (from < to) now.from to now.to else now.to to now.from
        return (if (at == minOf(from, to)) first else 0) until (if (at == maxOf(from, to)) last else page.source?.text(page.index)?.text?.length ?: 0)
    }

    /** Puts a mark on everything that is chosen, as one step. */
    fun markChosen(kind: MarkKind, color: Int) {
        val now = chosen ?: return
        var next = content
        parts(now).forEach { (page, range) -> lines(page, range).takeIf { it.isNotEmpty() }?.let { next = next.with(page, next.marks(page) + Mark(kind, color, boxes = it)) } }
        if (next !== content) change(next)
        chosen = null
    }

    fun text(chosen: Chosen): String = parts(chosen).joinToString("\n") { (page, range) -> text(page, range) }

    private fun text(page: PageRef, range: IntRange): String {
        val text = page.source?.text(page.index)?.text ?: return ""
        return text.substring(range.first.coerceIn(0, text.length), (range.last + 1).coerceIn(0, text.length))
            .replace("\uFFFE", "").replace("\u0002", "").replace("\r\n", "\n").replace('\r', '\n').trim('\n')
    }

    companion object {
        /** One box for each line of the letters in [range]. */
        fun lines(page: PageRef, range: IntRange): List<Box> {
            val text = page.source?.text(page.index) ?: return emptyList()
            val lines = mutableListOf<Box>()
            for (i in range) {
                if (i !in text.text.indices || !text.isDrawn(i)) continue
                val box = text.box(i)
                val last = lines.lastOrNull()
                val overlap = if (last == null) 0f else minOf(last.bottom, box.bottom) - maxOf(last.top, box.top)
                val upright = box.height > box.width * 4 && last != null && kotlin.math.abs(last.middle.x - box.middle.x) < 2f
                if (last != null && !upright && overlap > minOf(last.height, box.height) * 0.35f && box.left > last.left - box.width && box.left - last.right < maxOf(last.height, box.height) * 3f) lines[lines.lastIndex] = last with box
                else lines += box
            }
            return lines
        }

        /** The letter under the mouse, or the nearest one within [reach]. A place after a letter's middle means the next. */
        fun letterAt(page: PageRef, at: Spot, reach: Float): Int? {
            val text = page.source?.text(page.index) ?: return null
            var best = -1
            var least = reach
            for (i in text.text.indices) {
                if (!text.isDrawn(i)) continue
                val box = text.box(i)
                val dx = maxOf(box.left - at.x, at.x - box.right, 0f)
                val dy = maxOf(box.top - at.y, at.y - box.bottom, 0f)
                val away = kotlin.math.hypot(dx, dy * 1.6f)
                if (away < least || best < 0 && away <= reach) { least = away; best = i }
                if (away == 0f) break
            }
            return best.takeIf { it >= 0 }
        }

        fun caretAt(page: PageRef, at: Spot, reach: Float): Int? = letterAt(page, at, reach)?.let { i -> page.source!!.text(page.index).box(i).let { if (at.x > it.middle.x) i + 1 else i } }

        fun wordAt(page: PageRef, letter: Int): IntRange {
            val text = page.source?.text(page.index)?.text ?: return letter..letter
            fun part(i: Int) = i in text.indices && !text[i].isWhitespace() && (text[i].isLetterOrDigit() || text[i] in "'’-_")
            if (!part(letter)) return letter..letter
            var from = letter
            while (part(from - 1)) from--
            var to = letter
            while (part(to + 1)) to++
            return from..to
        }

        fun lineAt(page: PageRef, letter: Int): IntRange {
            val text = page.source?.text(page.index)?.text ?: return letter..letter
            var from = letter
            while (from > 0 && text[from - 1] !in "\r\n") from--
            var to = letter
            while (to < text.lastIndex && text[to + 1] !in "\r\n") to++
            return from..to
        }
    }

    // endregion
}
