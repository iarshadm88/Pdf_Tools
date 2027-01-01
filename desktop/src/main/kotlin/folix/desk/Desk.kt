package folix.desk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import folix.ui.HomeLook
import folix.Ocr
import folix.Pdfium
import folix.WordToPdf
import folix.WrongPasswordException
import folix.doc.Base
import folix.doc.Content
import folix.doc.Mark
import folix.doc.MarkKind
import folix.doc.PageRef
import folix.doc.Pictures
import folix.doc.Source
import folix.doc.Writer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.min
import kotlin.math.roundToInt

/** A question in the middle of the window. */
sealed interface Ask {
    class Password(val name: String, val wrong: Boolean, val answer: CompletableDeferred<String?>) : Ask
    /** Answers with the number of the button, or null if it was closed. The first button is the main one. */
    class Choice(val title: String, val text: String, val buttons: List<String>, val remember: String? = null, val answer: CompletableDeferred<Pair<Int, Boolean>?>) : Ask
    class Print(val tab: Tab) : Ask
    /** A name to type. [problem] says what is wrong with one, or null. */
    class Name(val title: String, val text: String, val first: String, val hint: String, val button: String, val problem: (String) -> String?, val answer: CompletableDeferred<String?>) : Ask
    /** To draw a signature, or to type it. */
    class Pad(val tool: ToolTab, val draws: Boolean) : Ask
    class Text(val title: String, val text: String) : Ask
    /** What the keyboard can do. */
    object Keys : Ask
}

/** Everything the window shows, and what can be done with it. Lives on the thread of the window. */
class Desk(val store: Store) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val tabs = mutableStateListOf<Tab>()
    /** Null is the home page. */
    var tab by mutableStateOf<Tab?>(null)
    /** The tool that is shown instead of a PDF. */
    var toolTab by mutableStateOf<ToolTab?>(null)
    var lastTab: Tab? = null
    /** A home page in a tab of its own, until something is opened in it. There is never more than one. Its place in the row, or null. */
    var newTab by mutableStateOf<Long?>(null); private set
    var onNewTab by mutableStateOf(false); private set
    private var seats = 0L
    /** Where the home page behind the icon was left, and the one in the empty tab, which starts afresh each time. */
    internal val homeLook = HomeLook()
    internal var newTabLook by mutableStateOf(HomeLook()); private set

    /** Whether the home page is in front, in either place. */
    val isHome get() = tab == null && toolTab == null

    /** The place for something new: that of the empty tab, if it was opened from there. */
    internal fun seat(): Long {
        val empty = newTab.takeIf { onNewTab && isHome } ?: return ++seats
        newTab = null
        onNewTab = false
        return empty
    }

    /** A place right after [it], where all others make room. */
    internal fun seatAfter(it: Tab): Long {
        val from = it.seat
        tabs.forEach { one -> if (one.seat > from) one.seat++ }
        tools.open.forEach { one -> if (one.seat > from) one.seat++ }
        newTab?.let { if (it > from) newTab = it + 1 }
        seats++
        return from + 1
    }

    fun openNewTab() {
        show(null)
        if (newTab == null) { newTab = ++seats; newTabLook = HomeLook() }
        onNewTab = true
    }

    fun closeNewTab() {
        val was = onNewTab && isHome
        val at = newTab
        newTab = null
        onNewTab = false
        if (was) row.lastOrNull { seatOf(it) < (at ?: 0) }.let { it ?: row.firstOrNull() }?.let(::front)
    }

    private fun seatOf(it: Any) = if (it is Tab) it.seat else if (it is ToolTab) it.seat else newTab ?: 0
    /** Everything in the row, from left to right. The empty tab is [NewTab]. */
    val row: List<Any> get() = (tabs + tools.open + listOfNotNull(NewTab.takeIf { newTab != null })).sortedBy(::seatOf)
    /** What is in front, or null for the home page behind the icon. */
    val front: Any? get() = toolTab ?: tab ?: NewTab.takeIf { onNewTab && newTab != null }
    fun front(it: Any?) = when (it) { is Tab -> show(it); is ToolTab -> showTool(it); NewTab -> openNewTab(); else -> show(null) }
    object NewTab

    /** The list of all tabs is shown. */
    var tabsOpen by mutableStateOf(false)
    /** Where the last thing in the tab strip ends, in dots. After it the bar is empty, to hold the window by. */
    internal var stripEnd = 0f

    /** Goes to a tab by its place in the row, from 0. */
    fun frontAt(at: Int) { row.getOrNull(at)?.let(::front) }

    /** A PDF that was closed. Never its password, which is asked for again. */
    class Closed(val file: File, val page: Int, val seat: Long)

    private val closed = mutableStateListOf<Closed>()
    val lastClosed: Closed? get() = closed.lastOrNull()

    /** Puts the PDF that was closed last back into its place, at its page. */
    fun reopen(): Job? = closed.removeLastOrNull()?.let { open(it.file, it.page, it.seat) }

    /** Closes [these], one after the other, until the person wants to stay with one of them. [stay] is in front afterwards. */
    fun close(these: List<Any>, stay: Any): Job = scope.launch {
        if (front in these) front(stay)
        for (one in these) {
            val gone = when (one) { is Tab -> one !in tabs || closeNow(one); is ToolTab -> one !in tools.open || tools.close(one); else -> { closeNewTab(); true } }
            if (!gone) return@launch
        }
        if (stay in row && front !== stay) front(stay)
    }
    val tools = Toolbox(this)
    var ask by mutableStateOf<Ask?>(null)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    /** Next to the pages in the organiser. */
    var beside by mutableStateOf<Tab?>(null)
    var toolsOpen by mutableStateOf(false)
    /** What is typed to find a tool. */
    var toolWords by mutableStateOf("")
    /** Goes up when the field for it should be ready to type in. */
    var findTool by androidx.compose.runtime.mutableIntStateOf(0)
    /** While it is held, every page shows how it is in the file. */
    var looksBack by mutableStateOf(false)

    fun used(tool: String) = store.change { old -> old.copy(usedTools = (listOf(tool) + old.usedTools.filter { it != tool }).take(4)) }

    /** Covers the chosen words with boxes in the tool for that. Nothing is gone before somebody applies it. */
    fun redactChosen(tab: Tab) {
        val chosen = tab.chosen ?: return
        val pages = tab.content.pages
        val boxes = HashMap<Int, List<folix.edit.PageBox>>()
        tab.parts(chosen).forEach { (page, range) ->
            val size = page.size
            Tab.lines(page, range).map(page::toShown).map { folix.edit.PageBox((it.left - 1) / size.width, (it.top - 1) / size.height, (it.right + 1) / size.width, (it.bottom + 1) / size.height) }
                .takeIf { it.isNotEmpty() }?.let { boxes[pages.indexOfFirst { one -> one.id == page.id }] = it }
        }
        if (boxes.isEmpty()) return
        tab.chosen = null
        val waiting = tools.open.firstOrNull { it.tool == Tool.REDACT && it.on === tab && !it.isBusy && !it.apart }?.takeIf { it.items.isNotEmpty() && (it.seen === tab.content || it.isDirty) }
        if (waiting == null) tools.start(Tool.REDACT, tab).wish = boxes
        else {
            waiting.boxes = (waiting.boxes.keys + boxes.keys).associateWith { (waiting.boxes[it].orEmpty() + boxes[it].orEmpty()).distinct() }
            waiting.page = boxes.keys.min()
            showTool(waiting)
        }
    }
    var marksOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var settingsPart by mutableStateOf(folix.ui.SettingsPart.LOOK)
    var window: androidx.compose.ui.awt.ComposeWindow? = null
    var tabsInTitle = false
    /** A field in the bars has the keyboard. */
    var fieldFocused = false
    /** Menus that are open. They have the keyboard first. */
    var menus = 0
    /** Goes up when the pages should have the keyboard again. */
    var refocus by mutableStateOf(0)
    /** Dots of this screen to a dp. */
    var density = 1f
    private val copyFolder: File by lazy { kotlin.io.path.createTempDirectory("folix-open").toFile() }
    /** For files that are only needed while Folix is open. Programs that tidy up may have taken it away. */
    internal val copies: File get() = copyFolder.apply { if (!exists()) mkdirs() }

    val pens = mutableStateOf(
        mapOf<MarkKind?, Pen>(
            null to Pen(null, RED, 2f), MarkKind.PEN to Pen(MarkKind.PEN, RED, 2f), MarkKind.HIGHLIGHT to Pen(MarkKind.HIGHLIGHT, YELLOW, 12f),
            MarkKind.UNDERLINE to Pen(MarkKind.UNDERLINE, RED, 2f), MarkKind.STRIKE to Pen(MarkKind.STRIKE, RED, 2f),
            MarkKind.TEXT to Pen(MarkKind.TEXT, BLACK, 14f), MarkKind.NOTE to Pen(MarkKind.NOTE, YELLOW, 2f)
        )
    )
    var tool by mutableStateOf<MarkKind?>(MarkKind.HIGHLIGHT)
    var erasing by mutableStateOf(false)
    /** The stamp or picture that the next click puts down. */
    var stamp by mutableStateOf<Mark?>(null)
    val pen: Pen get() = pens.value[tool] ?: Pen(tool, RED, 2f)

    fun changePen(color: Int = pen.color, width: Float = pen.width) { pens.value = pens.value + (tool to Pen(tool, color, width)) }

    fun pickPicture() = scope.launch {
        val file = chooser.open("Choose a picture", listOf("png", "jpg", "jpeg", "webp", "bmp", "gif"))?.firstOrNull() ?: return@launch
        try {
            val name = withContext(Dispatchers.IO) { Pictures.add(file) }
            val image = Pictures[name]!!.image
            val scale = min(220f / image.width, 220f / image.height)
            stamp = Mark(MarkKind.PICTURE, 0, box = folix.doc.Box(0f, 0f, image.width * scale, image.height * scale), picture = name)
            erasing = false
            message = "Click where the picture should be"
        } catch (e: Exception) { message = "${file.name} is not a picture that Folix can read" }
    }

    private fun fail(what: String, e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        message = e.message ?: "$what did not work (${e.javaClass.simpleName})"
    }

    /** One after the other, in the order they were asked for. */
    private val turns = kotlinx.coroutines.sync.Mutex()

    internal fun work(what: String, job: suspend () -> Unit): Job = scope.launch {
        turns.lock()
        busy = what
        try { job() } catch (e: Throwable) { fail(what, e) } finally { busy = null; turns.unlock() }
    }

    // region Questions

    suspend fun choose(title: String, text: String, vararg buttons: String, remember: String? = null): Pair<Int, Boolean>? {
        val answer = CompletableDeferred<Pair<Int, Boolean>?>()
        val before = ask
        ask = Ask.Choice(title, text, buttons.toList(), remember, answer)
        return try { answer.await() } finally { ask = before }
    }

    private suspend fun name(title: String, text: String, first: String, hint: String, button: String, problem: (String) -> String? = { null }): String? {
        val answer = CompletableDeferred<String?>()
        ask = Ask.Name(title, text, first, hint, button, problem, answer)
        return try { answer.await() } finally { ask = null }
    }

    private suspend fun password(name: String, wrong: Boolean): String? {
        val answer = CompletableDeferred<String?>()
        ask = Ask.Password(name, wrong, answer)
        return try { answer.await() } finally { ask = null }
    }

    // endregion

    // region Opening

    /** Opens [file], asking for its password as often as needed. Null if the person gave up. */
    internal suspend fun load(file: File): Source? {
        var password: String? = null
        var tries = 0
        while (true) {
            try { return withContext(Dispatchers.IO) { Source.open(file, password) } } catch (e: WrongPasswordException) {
                password = password(file.name, tries++ > 0) ?: return null
            }
        }
    }

    /** Every file goes where it can be used: PDFs and Word files into tabs, pictures together into one, web pages into their tool. */
    fun open(files: List<File>) {
        val (pictures, others) = files.partition { folix.tools.Images.isPicture(it) || folix.tools.Tiffs.isOne(it) }
        val (pages, documents) = others.partition { it.extension.lowercase() in listOf("html", "htm") }
        documents.forEach { open(it) }
        if (pages.isNotEmpty()) openPage(pages.first(), pages.size > 1)
        if (pictures.size == 1) tools.startNew(Tool.PICTURE, pictures)
        else if (pictures.isNotEmpty()) scope.launch {
            when (choose("${pictures.size} pictures", "What should become of them?", "One PDF of all", "Work on the pictures")?.first) { 0 -> tools.startNew(Tool.MERGE, pictures); 1 -> tools.startNew(Tool.PICTURE, pictures) }
        }
    }

    private fun openPage(file: File, more: Boolean) = work("Opening") {
        if (file.length() > 20_000_000) { message = "${file.name} is too large"; return@work }
        val text = withContext(Dispatchers.IO) { file.readText() }
        tools.start(Tool.WEB).apply { fromHtml = true; html = text; name = file.nameWithoutExtension }
        if (more) message = "One web page at a time. ${file.name} was opened."
    }

    fun pickAndOpen() { scope.launch { chooser.open("Open", KINDS, many = true)?.let(::open) } }

    /** For tools chosen on the home page: they need a PDF first. */
    fun openThen(then: (Tab) -> Unit) = scope.launch {
        val file = chooser.open("Choose a PDF", listOf("pdf"))?.firstOrNull() ?: return@launch
        open(file).join()
        tab?.takeIf { it.file == file.absoluteFile }?.let(then)
    }

    fun pickWord() = scope.launch { chooser.open("Choose a Word file", listOf("docx"))?.firstOrNull()?.let(::convert) }

    fun addFolder() = scope.launch { chooser.folder("Add a folder")?.let { folder -> store.change { it.copy(folders = (it.folders + folder.absolutePath).distinct()) } } }

    fun open(file: File, at: Int? = null, seat: Long? = null): Job = work("Opening") { openNow(file, at, seat) }

    /** The tab with [file] in it, or null if it did not open. */
    internal suspend fun openNow(file: File, at: Int? = null, seat: Long? = null, front: Boolean = true): Tab? {
        when (file.extension.lowercase()) {
            "docx" -> { convertWord(file); return null }
            "pdf" -> Unit
            else -> if (!looksLikePdf(file)) { message = refusal(file); return null }
        }
        val path = file.absoluteFile
        tabs.firstOrNull { it.file == path }?.let { if (front) { if (onNewTab) closeNewTab(); show(it) }; if (at != null) it.go(at); return it }
        if (!path.exists()) {
            message = "${file.name} is not there any more"
            return null
        }
        val source = load(path) ?: return null
        if (source.sizes.isEmpty()) { source.release(); message = "${file.name} has no pages"; return null }
        val recent = store.recent(path)
        val made = Tab(source, Content(List(source.sizes.size) { PageRef(source, it) }), path.name)
        made.go(at ?: recent?.page ?: 0, jump = false)
        made.seat = seat ?: seat()
        closed.removeAll { it.file == path }
        tabs += made
        if (front) show(made)
        if (!isCopy(path)) store.remember(path) { it.copy(opened = System.currentTimeMillis(), pages = source.sizes.size, size = path.length(), locked = source.password != null, left = false) }
        look(made)
        return made
    }

    private fun looksLikePdf(file: File) = runCatching { file.inputStream().use { it.readNBytes(1024) }.toString(Charsets.ISO_8859_1).contains("%PDF-") }.getOrDefault(false)

    /** Reads what the sidebar needs, and keeps a small picture for the home page. */
    internal fun look(tab: Tab) = scope.launch {
        val base = tab.based ?: return@launch
        val source = base.source
        base.chapters = withContext(Dispatchers.IO) { runCatching { source.document.chapters() }.getOrDefault(emptyList()) }
        // Those pinned to pages come when all pages have been looked at.
        base.attached = withContext(Dispatchers.IO) { runCatching { source.attachments() }.getOrDefault(emptyList()) }
        withContext(Dispatchers.IO) {
            val recent = store.recent(source.file) ?: return@withContext
            val cover = store.cover(recent)
            if (source.password == null && !cover.exists()) runCatching {
                val size = source.sizes.first()
                val width = 360
                store.coverFolder()
                val temp = File(cover.path + ".new")
                ImageIO.write(source.document.image(0, width, (width * size.height / size.width).roundToInt().coerceIn(1, 1200)), "png", temp)
                temp.renameTo(cover)
            }
        }
        // All marks are wanted for the list and for searching notes. It gives way to everything else.
        withContext(Dispatchers.IO) {
            for (i in source.sizes.indices) {
                if (!isActive || tab !in tabs || tab.base !== source) break
                runCatching { source.read(i) }
                if (i % 8 == 7) delay(4)
            }
        }
        if (tab in tabs && tab.base === source) base.attached = withContext(Dispatchers.IO) { runCatching { source.attachments() }.getOrDefault(emptyList()) }
    }

    fun showTool(to: ToolTab) {
        onNewTab = false
        lastTab = tab ?: lastTab
        tab = null
        toolTab = to
        toolsOpen = false
        message = null
        // The PDF may have been changed since.
        to.on?.let { if (it.content !== to.seen && !to.isDirty && !to.isBusy && to.items.isNotEmpty()) tools.renew(to) }
    }

    fun close(tool: ToolTab) = scope.launch { tools.close(tool) }

    /** OneDrive likes to move this one. */
    fun documents(): File = listOfNotNull(System.getenv("OneDrive"), System.getProperty("user.home")).map { File(it, "Documents") }.firstOrNull { it.isDirectory } ?: File(System.getProperty("user.home"))

    fun show(to: Tab?) {
        tab = to
        toolTab = null
        onNewTab = false
        toolsOpen = false
        if (beside === to) beside = null
    }

    private suspend fun convertWord(word: File) {
        val target = freeName(File(word.parentFile, word.nameWithoutExtension + ".pdf"))
        busy = "Converting"
        withContext(Dispatchers.IO) { WordToPdf.convert(word, target) }
        made(target)
        message = "Saved as ${target.name}, next to the Word file"
        open(target)
    }

    fun convert(word: File) = work("Converting") { convertWord(word) }

    private fun freeName(wanted: File) = folix.tools.freeName(wanted)

    internal fun made(file: File) = store.remember(file) { it.copy(opened = System.currentTimeMillis(), size = file.length(), made = true, left = false) }

    // endregion

    // region Tools change the open PDF

    /** Puts [file], which a tool has made of what is in [tab], in its place. It is only saved when the person says so. */
    internal suspend fun apply(tab: Tab, file: File, password: String?, done: String) {
        val next = withContext(Dispatchers.IO) { Source.open(file, password) }
        versions += next
        tab.apply(next, done)
        tab.thin()
        tidy()
        look(tab)
        rescue(tab)
    }

    // endregion

    // region Saving

    private val dialogs get() = chooser
    var chooser: Chooser = Chooser.None

    fun save(tab: Tab): Job = work("Saving") { saveNow(tab) }
    fun saveAs(tab: Tab): Job = work("Saving") { saveAsNow(tab) }

    /** True if everything is saved now. */
    private suspend fun saveNow(tab: Tab): Boolean {
        val source = tab.source ?: return saveAsNow(tab)
        if (!tab.isChanged) { message = "There is nothing new to save"; return true }
        val file = source.file
        if (isCopy(file)) return saveAsNow(tab)
        if (file.exists() && Source.stampOf(file) != source.stamp) {
            val answer = choose("${file.name} was changed by another app", "If you replace it, what the other app did is lost.", "Save a copy", "Replace it")
            when (answer?.first) { 0 -> return saveAsNow(tab); 1 -> Unit; else -> return false }
        }
        if (source.document.isSigned) {
            val answer = choose("This PDF is signed", "Changing it makes its digital signature invalid. You can keep the signed file and save the changes as a copy.", "Save a copy", "Save anyway")
            when (answer?.first) { 0 -> return saveAsNow(tab); 1 -> Unit; else -> return false }
        } else if (!store.settings.replaceQuietly) {
            val answer = choose("Replace ${file.name}?", "Your changes go into the file itself. The old version stays until the new one has been written and checked.", "Replace", "Save a copy", remember = "Do not ask again")
            when (answer?.first) { 0 -> if (answer.second) store.change { it.copy(replaceQuietly = true) }; 1 -> return saveAsNow(tab); else -> return false }
        }
        val content = tab.content
        // Another contents list numbers its lines anew, so this too is a new beginning.
        val same = content.base == null && content.isWhole(source) && content.removed.isEmpty() && content.lines == null
        letGo(source, except = tab)
        val base = tab.base ?: source
        val before = tab.sources()
        try {
            withContext(Dispatchers.IO) { Writer.save(base, content, file, before = source::release) }
        } catch (e: Throwable) {
            // The old file is still there. Go on with it.
            withContext(Dispatchers.IO) { runCatching { source.reopen() } }
            tab.redraw++
            throw e
        }
        finish(tab, source, file, content, same, base.password)
        tidy(before - source)
        message = "Saved"
        return true
    }

    private suspend fun saveAsNow(tab: Tab): Boolean {
        val suggestion = tab.file?.takeIf { !isCopy(it) } ?: File(System.getProperty("user.home") + "/Documents", tab.name.removeSuffix(".pdf") + ".pdf")
        val target = dialogs.save("Save a copy", suggestion.parentFile, if (tab.file == null || isCopy(tab.file!!)) suggestion.name else suggestion.nameWithoutExtension + " copy.pdf") ?: return false
        if (tab.source?.file == target.absoluteFile) return saveNow(tab)
        if (tabs.any { it.file == target.absoluteFile }) { message = "${target.name} is open. Choose another name."; return false }
        val base = tab.base
        val content = tab.content
        val before = tab.sources()
        withContext(Dispatchers.IO) { Writer.save(base, content, target) }
        made(target)
        val next = withContext(Dispatchers.IO) { Source.open(target, base?.password) }
        begin(tab, next)
        tidy(before)
        message = "Saved as ${target.name}"
        return true
    }

    /** Pages of [source] that were put into other tabs stay as they are, whatever happens to its file. */
    private suspend fun letGo(source: Source, except: Tab) {
        val others = tabs.filter { it !== except && it.uses(source) }
        if (others.isEmpty()) return
        val old = withContext(Dispatchers.IO) {
            val copy = File(copies, "${System.nanoTime()}.pdf")
            source.file.copyTo(copy)
            Source.open(copy, source.password).also { copied -> source.sizes.indices.filter(source::isRead).forEach(copied::read) }
        }
        others.forEach { it.replaceSource(source, old) }
    }

    private suspend fun finish(tab: Tab, source: Source, file: File, content: Content, same: Boolean, password: String?) {
        if (same) {
            val before = content.pages.filter { it.id in content.marks }.associate { it.id to source.marks(it.index) }
            withContext(Dispatchers.IO) { source.reopen(file, content.pages.filter { it.id in content.marks }.associate { it.index to content.marks(it) }) }
            tab.savedInPlace(before)
        } else {
            val next = withContext(Dispatchers.IO) { Source.open(file, password) }
            begin(tab, next)
        }
        store.remember(file) { it.copy(pages = content.pages.size, size = file.length()) }
        rescue(tab)
    }

    /** What tools have made and is not saved. Some of it can only be reached by undoing. */
    private val versions = mutableSetOf<Source>()

    /** Lets go of the PDFs in [these] that no tab needs any more. Versions that only Folix has are deleted. */
    internal suspend fun tidy(these: Collection<Source> = emptyList()) {
        val gone = (these + versions).distinct().filter { source -> tabs.none { it.uses(source) || it.source === source } && tools.open.none { tool -> tool.items.any { it.input.file == source.file } } }
        versions -= gone.toSet()
        withContext(Dispatchers.IO) { gone.forEach { it.release(); if (isCopy(it.file)) it.file.delete() } }
    }

    private fun begin(tab: Tab, next: Source) {
        val page = tab.page
        tab.startOver(next, Content(List(next.sizes.size) { PageRef(next, it) }), next.file.name)
        tab.pages = emptySet()
        tab.go(page, jump = false)
        store.remember(next.file) { it.copy(opened = System.currentTimeMillis(), pages = next.sizes.size, size = next.file.length(), locked = next.password != null, left = false) }
        look(tab)
        rescue(tab)
    }

    fun close(tab: Tab): Job = scope.launch { closeNow(tab) }

    /** False if the person wants to stay. */
    suspend fun closeNow(tab: Tab): Boolean {
        for (tool in tools.open.filter { it.on === tab }) if (!tools.close(tool)) return false
        if (tab.isChanged) {
            show(tab)
            val answer = choose("Save the changes to ${tab.name}?", "If you do not save, they are lost.", "Save", "Do not save")
            when (answer?.first) {
                0 -> { val done = CompletableDeferred<Boolean>(); work("Saving") { var good = false; try { good = saveNow(tab) } finally { done.complete(good) } }; if (!done.await()) return false }
                1 -> Unit
                else -> return false
            }
        }
        remember(tab)
        tab.file?.takeIf { tab.source != null && !isCopy(it) }?.let { file ->
            closed += Closed(file.absoluteFile, tab.page, tab.seat)
            if (closed.size > 30) closed.removeAt(0)
        }
        tabs.remove(tab)
        if (beside === tab) beside = null
        if (this.tab === tab) front(row.firstOrNull { seatOf(it) > tab.seat } ?: row.lastOrNull())
        tidy(tab.sources())
        rescueFile(tab).delete()
        return true
    }

    /** A PDF out of another PDF is only a copy of ours, and goes when Folix does. */
    private fun isCopy(file: File) = file.path.startsWith(copies.path + File.separator)

    private fun remember(tab: Tab) { tab.file?.let { file -> if (tab.source != null && !isCopy(file)) store.remember(file) { it.copy(page = tab.page) } } }

    /** True once every tab may be closed. */
    suspend fun closeAll(): Boolean {
        while (busy != null) delay(20)
        rememberSession()
        leaving = true
        // What is done in a tool goes into a tab, so tools come first.
        for (tool in tools.open.toList()) if (!tools.close(tool)) { leaving = false; return false }
        for (tab in tabs.toList()) if (!closeNow(tab)) { leaving = false; return false }
        copyFolder.deleteRecursively()
        return true
    }

    // endregion

    // region After a crash

    private val json = Json { ignoreUnknownKeys = true }
    private val names = HashMap<Tab, String>()
    private fun rescueFile(tab: Tab) = File(store.recovery, names.getOrPut(tab) { java.util.UUID.randomUUID().toString() } + ".json")

    /** Keeps unsaved work on the disk. Call now and then. */
    fun rescue(tab: Tab) {
        val file = rescueFile(tab)
        if (!tab.isChanged) { file.delete(); return }
        val content = tab.content
        val source = tab.source
        val base = tab.base
        val name = tab.name
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (!folix.Vault.canSeal && (listOfNotNull(source, base) + content.pages.mapNotNull { it.source }).any { it.password != null }) return@runCatching
                val sources = (listOfNotNull(source, base) + content.pages.mapNotNull { it.source }).distinct()
                val pages = content.pages.map { page ->
                    Rescue.Page(page.source?.let(sources::indexOf), page.index, page.turn, page.flat.width, page.flat.height, content.marks[page.id], content.removed.filter { it.page == page.id }.map { it.index })
                }
                val places = content.pages.withIndex().associate { it.value.id to it.index }
                val lines = content.lines?.map { Rescue.Line(it.title, it.page?.let(places::get), it.depth, it.was) }
                val pictures = content.marks.values.flatten().mapNotNull { it.picture }.distinct()
                store.recovery.mkdirs()
                pictures.forEach { picture -> File(store.recovery, "$picture.picture").let { if (!it.exists()) it.writeBytes(folix.Vault.sealed(Pictures[picture]!!.bytes)) } }
                val from = sources.map { Rescue.From(it.file.path, it.stamp.first, it.stamp.second, it.password != null) }
                val temp = File(file.path + ".new")
                temp.writeBytes(folix.Vault.sealed(json.encodeToString(Rescue.serializer(), Rescue(name, base?.let(sources::indexOf), from, pages, pictures, System.currentTimeMillis(), lines, source?.let(sources::indexOf), content.done)).toByteArray()))
                java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    /** Offers what was left behind when the app stopped without closing its files. */
    fun recover() = scope.launch {
        val left = withContext(Dispatchers.IO) {
            store.recovery.listFiles { file -> file.extension == "json" }.orEmpty().mapNotNull { file -> runCatching { file to json.decodeFromString(Rescue.serializer(), String(folix.Vault.opened(file.readBytes()))) }.getOrNull() }
        }
        val leftTools = withContext(Dispatchers.IO) {
            store.recovery.listFiles { file -> file.extension == "tool" }.orEmpty().mapNotNull { file -> runCatching { file to json.decodeFromString(ToolRescue.serializer(), String(folix.Vault.opened(file.readBytes()))) }.getOrNull() }
        }
        if (left.isEmpty() && leftTools.isEmpty()) { clearRecovery(); clearCopies(); return@launch }
        val names = (left.map { it.second.name } + leftTools.map { "${it.second.name} (${it.second.tool.title})" }).joinToString(", ")
        val answer = choose("Folix did not close properly", "There are changes to $names that were not saved. Bring them back?", "Bring them back", "Throw them away")
        if (answer == null) return@launch
        if (answer.first == 0) left.forEach { (_, rescue) -> runCatching { bringBack(rescue) }.onFailure { message = "${rescue.name} could not be brought back: ${it.message}" } }
        if (answer.first == 0) leftTools.forEach { (_, rescue) -> runCatching { tools.bringBack(rescue) }.onFailure { message = "${rescue.name} could not be brought back: ${it.message}" } }
        left.forEach { it.first.delete() }
        leftTools.forEach { it.first.delete() }
        clearRecovery()
        clearCopies()
        tabs.forEach(::rescue)
        tools.open.forEach(tools::rescue)
    }

    private fun isLeft(file: File) = file.path.startsWith(copies.parentFile.path + File.separator + "folix-open")

    /** Copies that a stopped app has left behind. Not before it is clear that nobody wants them back. */
    private fun clearCopies() = scope.launch(Dispatchers.IO) { runCatching { copies.parentFile.listFiles { file -> file.name.startsWith("folix-open") && file != copies && System.currentTimeMillis() - file.lastModified() > 86_400_000 }?.forEach { it.deleteRecursively() } } }

    private fun clearRecovery() { if (tabs.none { it.isChanged } && tools.open.none { it.isDirty }) store.recovery.listFiles().orEmpty().forEach { it.delete() } }

    internal fun check(from: Rescue.From) {
        val file = File(from.path)
        if (!file.exists()) error("${file.name} is not there any more")
        if (file.lastModified() != from.changed || file.length() != from.size) error("${file.name} has changed since")
    }

    private suspend fun bringBack(rescue: Rescue) {
        rescue.pictures.forEach { name -> if (Pictures[name] == null) Pictures.add(folix.Vault.opened(File(store.recovery, "$name.picture").readBytes()), name) }
        val sources = rescue.sources.map { from ->
            check(from)
            val file = File(from.path)
            // What a tool had made was only in a folder that is emptied.
            load(if (isLeft(file)) withContext(Dispatchers.IO) { File(copies, "back-${System.nanoTime()}.pdf").also { file.copyTo(it) } } else file) ?: error("it needs its password")
        }
        val marks = HashMap<Long, List<Mark>>()
        val removed = HashSet<folix.doc.Removed>()
        val pages = rescue.pages.map { page ->
            PageRef(page.source?.let(sources::get), page.index, page.turn, folix.PageSize(page.width, page.height)).also { ref ->
                page.marks?.let { marks[ref.id] = it }
                page.removed.forEach { removed += folix.doc.Removed(ref.id, it) }
            }
        }
        val base = rescue.base?.let(sources::get)
        val file = if (rescue.file != null) sources[rescue.file] else base.takeIf { rescue.done.isEmpty() }
        val first = if (file != null) Content(List(file.sizes.size) { PageRef(file, it) }) else Content(pages, base = base?.let(::Base))
        val tab = Tab(file, first, rescue.name)
        tab.change(Content(pages, marks, removed, rescue.lines?.map { folix.doc.ContentsLine(it.title, it.page?.let(pages::getOrNull)?.id, it.depth, it.was) }, base?.takeIf { it !== file }?.let(::Base), rescue.done))
        tab.markUnsaved()
        tab.seat = seat()
        tabs += tab
        show(tab)
        look(tab)
    }

    // endregion

    // region Searching

    private var searching: Job? = null

    fun search(tab: Tab, words: String) {
        searching?.cancel()
        val wanted = folded(words).first.trim()
        if (wanted.isEmpty()) { tab.search = null; return }
        val search = Search(words)
        tab.search = search
        val pages = tab.content.pages
        val from = tab.page
        searching = scope.launch(kotlinx.coroutines.CoroutineExceptionHandler { _, e -> message = "The search stopped: ${e.message}"; search.done = 1f }) {
            delay(150)
            val found = java.util.TreeMap<Int, List<Hit>>()
            // From the page on the screen to the end, and then from the beginning.
            pages.indices.map { (it + from) % pages.size }.chunked(12).forEach { part ->
                val hits = withContext(Dispatchers.IO) {
                    part.associateWith { i -> ensureActive(); hits(pages[i], wanted) }.filterValues { it.isNotEmpty() }
                }
                if (hits.isNotEmpty()) {
                    val current = search.hits.getOrNull(search.current)
                    found.putAll(hits)
                    // Beyond this nobody clicks through them one by one.
                    val all = found.values.flatten().take(5000)
                    search.hits.clear()
                    search.hits.addAll(all)
                    search.current = if (current != null) all.indexOf(current) else all.indexOfFirst { hit -> pages.indexOfFirst { it.id == hit.page } >= from }.coerceAtLeast(0)
                    if (current == null) reveal(tab)
                }
                search.done += part.size / pages.size.toFloat()
            }
            search.done = 1f
        }
    }

    private fun hits(page: PageRef, wanted: String): List<Hit> {
        val source = page.source ?: return emptyList()
        if (wanted !in folded(source.document.words(page.index)).first) return emptyList()
        val text = source.text(page.index).text
        val (plain, places) = folded(text)
        val hits = mutableListOf<Hit>()
        var at = plain.indexOf(wanted)
        while (at >= 0) {
            val from = places[at]
            val to = places[at + wanted.length - 1]
            fun part(a: Int, b: Int) = text.substring(a.coerceIn(0, text.length), b.coerceIn(0, text.length)).replace(Regex("\\s+"), " ")
            hits += Hit(page.id, from..to, part(from - 24, from).trimStart(), part(from, to + 1), part(to + 1, to + 50))
            at = plain.indexOf(wanted, at + wanted.length)
        }
        return hits
    }

    fun next(tab: Tab, by: Int) {
        val search = tab.search ?: return
        if (search.hits.isEmpty()) return
        search.current = (search.current + by + search.hits.size) % search.hits.size
        reveal(tab)
    }

    fun reveal(tab: Tab) {
        val hit = tab.search?.let { it.hits.getOrNull(it.current) } ?: return
        val page = tab.content.pages.indexOfFirst { it.id == hit.page }
        if (page >= 0) tab.go(page)
    }

    // endregion

    /** Goes where a link leads. Addresses open in the browser: Folix itself never goes online. */
    fun follow(tab: Tab, page: PageRef, link: folix.PageLink) {
        if (link.page != null) {
            val to = tab.content.pages.indexOfFirst { it.source === page.source && it.index == link.page }
            if (to >= 0) tab.go(to) else message = "That page is not here any more"
            return
        }
        val address = link.address ?: return
        val safe = address.startsWith("https://", true) || address.startsWith("http://", true) || address.startsWith("mailto:", true)
        if (!safe) { message = "This link was not opened: $address"; return }
        browse(address)
    }

    /** Opens [address] in the browser, after asking. */
    fun browse(address: String) = scope.launch {
        val answer = choose("Open this link in your browser?", address, "Open it", "Cancel")
        if (answer?.first == 0) withContext(Dispatchers.IO) { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(address)) } }.onFailure { message = "The browser could not be opened" }
    }

    // region The contents list, notes and attached files

    fun addLine(tab: Tab) = scope.launch {
        val page = tab.content.pages[tab.page]
        val title = name("Add page ${tab.page + 1} to the contents", "The list is saved in the PDF.", "", "Chapter title", "Add") ?: return@launch
        val places = tab.content.pages.withIndex().associate { it.value.id to it.index }
        tab.changeLines(folix.doc.Contents.with(tab.lines, folix.doc.Contents.clean(title), page.id) { places[it] ?: -1 })
    }

    fun renameLine(tab: Tab, at: Int) = scope.launch {
        val line = tab.lines.getOrNull(at) ?: return@launch
        val title = folix.doc.Contents.clean(name("Rename this chapter", "The new name is saved in the PDF.", line.title, "Chapter title", "Rename") ?: return@launch)
        if (title != line.title) tab.changeLines(tab.lines.toMutableList().also { it[at] = line.copy(title = title) })
    }

    fun removeLine(tab: Tab, at: Int) = tab.changeLines(folix.doc.Contents.without(tab.lines, at))

    /** Everything that is marked, as text to keep or send. */
    fun saveNotes(tab: Tab) = work("Saving") {
        val target = dialogs.saveAny("Save the notes", tab.file?.parentFile, tab.name.removeSuffix(".pdf") + ", notes.txt") ?: return@work
        withContext(Dispatchers.IO) {
            tab.content.pages.forEach { page -> page.source?.read(page.index) }
            replaceWith(target, Notes.text(tab).toByteArray())
        }
        message = "Saved as ${target.name}"
    }

    private fun replaceWith(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.new")
        try {
            temp.writeBytes(bytes)
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    private suspend fun bytesOf(tab: Tab, file: folix.Attached) = withContext(Dispatchers.IO) { tab.base?.document?.attachment(file) } ?: throw java.io.IOException("${file.name} could not be read from the PDF")

    /** Windows warns about files from outside. One from a PDF is no better than one from a mail. */
    private fun fromOutside(file: File) { if (folix.AppFiles.isWindows) runCatching { folix.AppFiles.beside(file, "Zone.Identifier", "[ZoneTransfer]\r\nZoneId=3\r\n") } }

    fun saveAttached(tab: Tab, file: folix.Attached) = work("Saving") {
        val target = dialogs.saveAny("Save the attached file", tab.file?.parentFile, file.name) ?: return@work
        if (tabs.any { it.file == target.absoluteFile }) { message = "${target.name} is open. Choose another name."; return@work }
        val bytes = bytesOf(tab, file)
        withContext(Dispatchers.IO) { replaceWith(target, bytes); fromOutside(target) }
        message = "Saved as ${target.name}"
    }

    /** Opens it here if it is a PDF or a picture, or in the app for it. Programs and the like are only ever saved. */
    fun openAttached(tab: Tab, file: folix.Attached) = scope.launch {
        val kind = file.name.substringAfterLast('.', "").lowercase()
        if (kind != "pdf" && kind !in OPENED_ELSEWHERE) {
            val answer = choose("Folix does not open this kind of file", "${file.name} could do something on your computer. Save it only if you trust where the PDF came from.", "Save it", "Cancel")
            if (answer?.first == 0) saveAttached(tab, file)
            return@launch
        }
        try {
            val bytes = bytesOf(tab, file)
            val copy = withContext(Dispatchers.IO) { File(copies, "attached-${System.nanoTime()}").apply { mkdirs() }.let { File(it, file.name) }.apply { writeBytes(bytes); fromOutside(this) } }
            if (kind == "pdf") open(copy) else withContext(Dispatchers.IO) { java.awt.Desktop.getDesktop().open(copy) }
        } catch (e: Exception) { fail("Opening ${file.name}", e) }
    }

    // endregion

    // region Files on the disk

    /** Goes up when files were renamed or thrown away, for lists that look at folders. */
    var filesChanged by mutableStateOf(0); private set

    fun rename(file: File) = scope.launch {
        val ending = file.extension.let { if (it.isEmpty()) "" else ".$it" }
        fun full(typed: String) = File(file.parentFile, typed.trim().let { if (ending.isNotEmpty() && it.endsWith(ending, true)) it.dropLast(ending.length).trim() else it } + ending)
        val typed = name("Rename this file", "In the folder “${file.parentFile?.name}”", file.nameWithoutExtension, "File name", "Rename") { typed ->
            val base = full(typed).name.removeSuffix(ending)
            when {
                typed.any { it in "\\/:*?\"<>|" || it.isISOControl() } -> "A name cannot contain \\ / : * ? \" < > or |"
                base.isBlank() || base.endsWith(".") || folix.Attached.plain(base + ending) != base + ending -> "Windows does not take this name"
                full(typed).exists() && !full(typed).name.equals(file.name, true) -> "There is already a file of this name"
                else -> null
            }
        } ?: return@launch
        val target = full(typed)
        if (target.name == file.name) return@launch
        work("Renaming") {
            // An open PDF is held by Folix itself.
            val mine = (tabs.flatMap { it.sources() }).filter { it.file == file.absoluteFile }.toSet()
            val done = withContext(Dispatchers.IO) {
                mine.forEach { it.release() }
                val done = !(target.exists() && !target.name.equals(file.name, true)) && folix.AppFiles.rename(file, target)
                mine.forEach { source -> runCatching { source.reopen((if (done) target else file).absoluteFile) } }
                done
            }
            tabs.forEach { tab -> if (tab.source in mine) { if (done) tab.name = target.name; tab.redraw++ } }
            if (!done) throw java.io.IOException("${file.name} could not be renamed. Another app may be using it.")
            store.moved(file, target)
            for (i in closed.indices) if (closed[i].file == file.absoluteFile) closed[i] = Closed(target.absoluteFile, closed[i].page, closed[i].seat)
            filesChanged++
        }
    }

    /** Puts a file into the Recycle Bin. Replaced for trying it out. */
    internal var bin: (File) -> Boolean = { java.awt.Desktop.getDesktop().moveToTrash(it) }

    fun throwAway(file: File) = scope.launch {
        val hasBin = withContext(Dispatchers.IO) { folix.AppFiles.hasBin(file) }
        val answer = if (hasBin) choose("Move ${file.name} to the Recycle Bin?", "It is in the folder “${file.parentFile?.name}”. You can get it back from the Recycle Bin.", "Move it there", "Cancel")
        else choose("Delete ${file.name} for good?", "It is on a drive without a Recycle Bin, so it cannot be brought back.", "Delete it", "Cancel")
        if (answer?.first != 0) return@launch
        tabs.filter { it.file == file.absoluteFile }.forEach { if (!closeNow(it)) return@launch }
        work("Deleting") {
            letGoOf(file)
            val done = withContext(Dispatchers.IO) { runCatching { if (hasBin) bin(file) else file.delete() }.getOrDefault(false) && !file.exists() }
            if (!done) throw java.io.IOException("${file.name} could not be deleted. Another app may be using it.")
            store.gone(file)
            closed.removeAll { it.file == file.absoluteFile }
            filesChanged++
            message = if (hasBin) "${file.name} is in the Recycle Bin" else "${file.name} was deleted"
        }
    }

    /** Pages of [file] that were put into other PDFs go on from a copy. */
    private suspend fun letGoOf(file: File) {
        val source = tabs.flatMap { it.sources() }.firstOrNull { it.file == file.absoluteFile } ?: return
        val copy = withContext(Dispatchers.IO) { File(copies, "${System.nanoTime()}.pdf").let { file.copyTo(it); Source.open(it, source.password) } }
        tabs.filter { it.uses(source) }.forEach { it.replaceSource(source, copy) }
        withContext(Dispatchers.IO) { source.release() }
    }

    // endregion

    // region The tabs of last time

    /** What was open when Folix was closed, until it is opened again or waved away. */
    var lastSession by mutableStateOf(store.settings.session)
    private val lastFront = store.settings.sessionFront
    /** Everything is being closed. That is not what should be remembered. */
    private var leaving = false

    fun rememberSession() {
        if (leaving) return
        val open = row.filterIsInstance<Tab>().mapNotNull { it.file?.path }.filter { !isCopy(File(it)) }
        store.change { it.copy(session = open, sessionFront = tab?.file?.path ?: it.sessionFront?.takeIf(open::contains)) }
    }

    fun openLastSession() = scope.launch {
        val files = lastSession.map(::File)
        lastSession = emptyList()
        val (there, gone) = files.partition { it.exists() }
        there.forEach { open(it).join() }
        tabs.firstOrNull { it.file?.path == lastFront }?.let(::show)
        if (gone.isNotEmpty()) message = if (gone.size == 1) "${gone[0].name} is not there any more" else "${gone.size} of the files are not there any more"
    }

    // endregion

    /** Only the page, without anything around it. */
    var full by mutableStateOf(false)
    fun fullScreen(on: Boolean) {
        val now = tab
        if (on && now == null) return
        if (on && now!!.mode != Mode.READ) now.mode = Mode.READ
        full = on
    }

    // region Pages

    /** Copies [pages] of [from] into [to], before the page at [at]. */
    fun put(from: Tab, pages: List<PageRef>, to: Tab, at: Int, move: Boolean) {
        val copies = pages.map { it.copied() }
        val marks = to.content.marks + copies.zip(pages).mapNotNull { (copy, page) -> from.content.marks[page.id]?.let { copy.id to it } }
        val removed = to.content.removed + copies.zip(pages).flatMap { (copy, page) -> from.content.removed.filter { it.page == page.id }.map { folix.doc.Removed(copy.id, it.index) } }
        to.change(Content(to.content.pages.toMutableList().apply { addAll(at.coerceIn(0, size), copies) }, marks, removed, to.content.lines, to.content.base, to.content.done))
        to.pages = copies.map { it.id }.toSet()
        if (move) drop(from, pages.map { it.id }.toSet())
    }

    /** Moves the pages with these [ids] in front of the page that is at [at] now. */
    fun move(tab: Tab, ids: Set<Long>, at: Int) {
        val pages = tab.content.pages
        val moving = pages.filter { it.id in ids }
        val before = pages.take(at).filter { it.id !in ids }
        val next = before + moving + pages.drop(at).filter { it.id !in ids }
        if (next.map { it.id } != pages.map { it.id }) tab.change(tab.content.with(next))
    }

    fun drop(tab: Tab, ids: Set<Long>): Boolean {
        val left = tab.content.pages.filter { it.id !in ids }
        if (left.isEmpty()) { message = "A PDF needs at least one page"; return false }
        tab.change(tab.content.with(left))
        tab.pages = emptySet()
        return true
    }

    fun turn(tab: Tab, ids: Set<Long>, by: Int) = tab.change(tab.content.with(tab.content.pages.map { if (it.id in ids) it.turned(by) else it }))

    fun insertBlank(tab: Tab, at: Int) {
        val size = tab.content.pages.getOrNull((at - 1).coerceAtLeast(0))?.size ?: folix.PageSize(595.28f, 841.89f)
        val page = PageRef(null, 0, 0, size)
        tab.change(tab.content.with(tab.content.pages.toMutableList().apply { add(at.coerceIn(0, this.size), page) }))
        tab.pages = setOf(page.id)
    }

    fun insertFile(tab: Tab, at: Int) = scope.launch {
        val file = dialogs.open("Insert a PDF", listOf("pdf"))?.firstOrNull() ?: return@launch
        work("Opening") {
            val source = load(file) ?: return@work
            val pages = List(source.sizes.size) { PageRef(source, it) }
            tab.change(tab.content.with(tab.content.pages.toMutableList().apply { addAll(at.coerceIn(0, size), pages) }))
            tab.pages = pages.map { it.id }.toSet()
        }
    }

    /** A page as a PDF of its own on the clipboard, to be pasted into a mail or a folder. */
    fun copyPage(tab: Tab, page: PageRef, index: Int) = work("Copying") {
        val folder = File(copies, "page-${System.nanoTime()}")
        val file = File(folder, folix.tools.tidyName("${tab.name.removeSuffix(".pdf")}, page ${index + 1}") + ".pdf")
        withContext(Dispatchers.IO) { folder.mkdirs(); Writer.save(null, Content(listOf(page), tab.content.marks, tab.content.removed), file) }
        folix.ui.Sharing.copy(this, listOf(file))
    }

    /** Saves some pages as a PDF of their own. */
    fun extract(tab: Tab, ids: Set<Long>) = work("Saving") {
        val pages = tab.content.pages.filter { it.id in ids }
        val name = tab.name.removeSuffix(".pdf")
        val target = dialogs.save("Save the pages", tab.file?.parentFile, "$name, ${pages.size} pages.pdf".replace(", 1 pages", ", 1 page")) ?: return@work
        if (tabs.any { it.file == target.absoluteFile }) { message = "${target.name} is open. Choose another name."; return@work }
        // Not based on the whole file: its contents list and form say things about pages that are not here.
        val content = Content(pages, tab.content.marks, tab.content.removed)
        withContext(Dispatchers.IO) { Writer.save(null, content, target) }
        made(target)
        message = "Saved as ${target.name}"
    }

    // endregion

    // region Other tools

    fun pickOutFolder() = scope.launch { chooser.folder("Where new files go")?.let { folder -> store.change { it.copy(outBeside = false, outFolder = folder.absolutePath) } } }
    fun pickFor(title: String, then: (File) -> Unit) = scope.launch { chooser.open(title, folix.tools.Images.PLAIN)?.firstOrNull()?.let { file ->
        val good = withContext(Dispatchers.IO) { runCatching { folix.tools.Images.read(file.readBytes(), file.name).close() }.isSuccess }
        if (good) then(file.absoluteFile) else message = "${file.name} is not a picture that Folix can read"
    } }
    fun pickSignature(tool: ToolTab) = pickFor("Choose a picture of your signature") { file ->
        work("Reading the picture") { val png = withContext(Dispatchers.IO) { folix.tools.Signing.withoutPaper(file.readBytes(), file.name) }; tools.useSignature(tool, png, true) }
    }

    /** Whether Folix has put a header or footer into one of these before. */
    suspend fun hasEdges(items: List<Item>) = withContext(Dispatchers.IO) { items.any { item -> runCatching { item.input.opened(folix.tools.PdfHeaderFooter::isIn) }.getOrDefault(false) } }

    /** What is printed is what would be saved, without saving it. */
    fun print(tab: Tab, printer: javax.print.PrintService?, plan: folix.PrintPlan) = work("Printing") {
        val content = tab.content
        val source = tab.base
        withContext(Dispatchers.IO) {
            val isPlain = source != null && content.isWhole(source) && Writer.isUntouched(content) && source.sizes.indices.all { source.marks(it).isEmpty() }
            if (isPlain) folix.Printing.print(source!!.document, printer, plan, tab.name) else {
                val file = File(copies, "print-${System.nanoTime()}.pdf")
                Writer.save(source, content, file)
                try { Pdfium.open(file, source?.password).use { folix.Printing.print(it, printer, plan, tab.name) } } finally { file.delete() }
            }
        }
        message = "Sent to ${printer?.name ?: "the printer"}"
    }

    fun openBeside(tab: Tab) = scope.launch {
        val file = chooser.open("Open a PDF beside this one", listOf("pdf"))?.firstOrNull() ?: return@launch
        open(file).join()
        val other = tabs.firstOrNull { it.file == file.absoluteFile } ?: return@launch
        show(tab)
        if (other !== tab) beside = other
    }

    fun forgetFiles() = scope.launch {
        val answer = choose("Forget all files?", "The list of files, pins, bookmarks and the pages you were on are cleared. The PDFs themselves stay.", "Forget them", "Cancel")
        if (answer?.first == 0) { store.change { it.copy(recents = emptyList(), session = emptyList(), sessionFront = null) }; lastSession = emptyList(); withContext(Dispatchers.IO) { store.coverFolder().listFiles().orEmpty().forEach { it.delete() } } }
    }

    fun showLicences() = scope.launch {
        val text = withContext(Dispatchers.IO) { listOf("NOTICE.md", "THIRD-PARTY.md", "PDFium.txt", "Onest-OFL.txt", "TextFaces-OFL.txt", "LICENSE").mapNotNull { name -> File(folix.AppFiles.installed, "licenses/$name").takeIf { it.exists() }?.readText() }.joinToString("\n\n\n") }
        ask = Ask.Text("Licences", text)
    }

    fun readPage(tab: Tab) = work("Reading the page") {
        val page = tab.content.pages.getOrNull(tab.page) ?: return@work
        val source = page.source ?: return@work
        val text = withContext(Dispatchers.IO) {
            val dots = min(300 / 72f, 5000 / maxOf(page.size.width, page.size.height))
            val image = source.document.image(page.index, (page.size.width * dots).roundToInt(), (page.size.height * dots).roundToInt(), turn = page.turn)
            Ocr().use { it.read(image, (dots * 72).roundToInt()) }.text.trim()
        }
        ask = Ask.Text("Text on page ${tab.page + 1}", text.ifEmpty { "No words were found." })
    }

    fun bookmark(tab: Tab, page: Int) {
        val file = tab.file ?: run { message = "Save the PDF first. Bookmarks belong to a file."; return }
        store.remember(file) { it.copy(bookmarks = if (page in it.bookmarks) it.bookmarks - page else (it.bookmarks + page).sorted()) }
    }

    fun bookmarks(tab: Tab): List<Int> = tab.file?.let(store::recent)?.bookmarks.orEmpty()

    // endregion

    companion object {
        /** Kinds of attached files that other apps may open. Nothing that can run by itself. */
        val OPENED_ELSEWHERE = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "tif", "tiff", "txt", "csv", "xml", "json", "docx", "xlsx", "pptx", "odt", "ods", "odp", "rtf", "mp3", "wav", "mp4", "zip")

        /** What can be opened. */
        val KINDS = listOf("pdf", "docx") + folix.tools.Images.KINDS + listOf("html", "htm")

        /** Why a file cannot be used, and what may help. */
        fun refusal(file: File) = "${file.name}: " + when (file.extension.lowercase()) {
            "doc" -> "Folix cannot read the old Word format. Save it as .docx in Word first."
            "heic", "heif" -> "Folix cannot read iPhone photos of this kind. Save it as JPG in Photos first."
            "xls", "xlsx", "ods", "csv" -> "Folix cannot read spreadsheets. Excel can save it as a PDF."
            "ppt", "pptx", "odp" -> "Folix cannot read presentations. PowerPoint can save it as a PDF."
            "odt", "rtf", "txt" -> "Folix cannot read this kind of document. Word can save it as a PDF."
            else -> "This is not a file that Folix can use."
        }

        const val RED = 0xFFD32F2F.toInt()
        const val YELLOW = 0xFFFFE14D.toInt()
        const val BLACK = 0xFF0A0B0C.toInt()
        val INKS = listOf("Black" to BLACK, "Yellow" to YELLOW, "Green" to 0xFF63C77C.toInt(), "Blue" to 0xFF4F8DF5.toInt(), "Red" to RED)

        /** Small letters, single spaces and no accents to speak of, and where each letter was. */
        fun folded(text: String): Pair<String, IntArray> {
            val out = StringBuilder(text.length)
            val places = IntArray(text.length)
            var space = true
            text.forEachIndexed { i, c ->
                val letter = when {
                    c == '\uFFFE' || c == '\u0002' || c == '\u00AD' -> return@forEachIndexed
                    c.isWhitespace() || c == '\u00A0' -> ' '
                    c == '’' -> '\''
                    else -> c.lowercaseChar()
                }
                if (letter == ' ' && space) return@forEachIndexed
                space = letter == ' '
                places[out.length] = i
                out.append(letter)
            }
            return out.toString() to places
        }
    }
}

/** Windows' own windows for choosing files. Tests answer by themselves. */
interface Chooser {
    suspend fun open(title: String, kinds: List<String>, many: Boolean = false): List<File>?
    /** A name that is taken has been asked about already. */
    suspend fun save(title: String, folder: File?, name: String): File?
    /** The same for a file that is no PDF. */
    suspend fun saveAny(title: String, folder: File?, name: String): File? = null
    suspend fun folder(title: String): File?

    object None : Chooser {
        override suspend fun open(title: String, kinds: List<String>, many: Boolean): List<File>? = null
        override suspend fun save(title: String, folder: File?, name: String): File? = null
        override suspend fun folder(title: String): File? = null
    }
}

