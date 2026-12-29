package folix.desk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import folix.Pdfium
import folix.doc.PageRanges
import folix.doc.Source
import folix.tools.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

enum class Takes { PDFS, PICTURES, BOTH }

/** @property suffix is added to the name of the file it was made from */
enum class Tool(val title: String, val action: String, val suffix: String, val takes: Takes = Takes.PDFS, val many: Boolean = true) {
    MERGE("Merge", "Merge", "joined", Takes.BOTH), SPLIT("Split", "Split", ""), CROP("Crop", "Crop", "cropped", many = false), COMPRESS("Compress", "Compress", "smaller"),
    SIGN("Sign", "Sign", "signed", many = false), FORM("Fill forms", "Save the form", "filled in", many = false), EDGES("Header and footer", "Add to", "numbered"), LOCK("Lock", "Lock", "locked"),
    UNLOCK("Unlock", "Unlock", "unlocked"), WATERMARK("Watermark", "Mark", "marked"),
    PICTURE_COMPRESS("Compress pictures", "Compress", "smaller", Takes.PICTURES), PICTURE_RESIZE("Resize pictures", "Resize", "resized", Takes.PICTURES),
    PICTURE_CONVERT("Convert pictures", "Convert", "", Takes.PICTURES), PICTURE_DETAILS("Remove details", "Clean", "clean", Takes.PICTURES);

    val isPictures get() = takes == Takes.PICTURES
}

/** A file in a tool. A PDF is open as [source]; a picture has none. [origin] is null for work that was never saved. */
class Item(val input: Input, val origin: File?, val source: Source?) {
    val name get() = input.name
    val size: Long = input.file.length()
    val pages get() = source?.sizes?.size ?: 1
    /** What the tool would make of it, for tools that work it out beforehand. */
    var ready by mutableStateOf<Ready?>(null)
    var share by mutableStateOf<Float?>(null)
    var problem by mutableStateOf<String?>(null)
    /** The page with the largest picture. */
    var picturePage: Int? = null
    var details by mutableStateOf<PictureDetails?>(null)

    fun close() { ready?.close(); ready = null; source?.release() }
}

/** The finished file for the settings [how], not saved anywhere yet. */
class Ready(val how: Any, val file: File, val note: String?, val source: Source?) {
    val size: Long = file.length()
    fun close() { source?.release(); file.delete() }
}

class Made(val file: File, val from: Long?)

class Outcome(val made: List<Made>, val problems: List<String>, val note: String? = null)

enum class CutKind(val title: String) { EACH("Every page on its own"), EVERY("Every few pages"), RANGES("At the pages I type"), CHAPTERS("At its chapters"), SOME("Take some pages into one PDF") }
enum class Pages { ALL, NOT_FIRST, THIS, SOME }

/** A tool, open in a tab of its own, with its files and everything that is set. */
class ToolTab(val tool: Tool) {
    val items = mutableStateListOf<Item>()
    var current by mutableStateOf<Item?>(null)
    var page by mutableIntStateOf(0)
    /** The name for the new file, if there will be only one. Null is the usual one. */
    var name by mutableStateOf<String?>(null)
    var going by mutableStateOf<Float?>(null)
    var outcome by mutableStateOf<Outcome?>(null)
    var job: Job? = null
    /** Where the page is in the window: left, top, and dots to its width. */
    var sheet: Triple<Float, Float, Float>? = null
    val isBusy get() = going != null

    // Split
    var cut by mutableStateOf(CutKind.EACH)
    var every by mutableIntStateOf(2)
    var ranges by mutableStateOf("")
    // Compress
    var level by mutableStateOf<Smallness?>(Smallness.BALANCED)
    var target by mutableStateOf("10")
    var inMb by mutableStateOf(true)
    var keepText by mutableStateOf(true)
    var grey by mutableStateOf(false)
    // Lock
    var password by mutableStateOf("")
    var again by mutableStateOf("")
    var master by mutableStateOf("")
    var rights by mutableStateOf(Rights())
    // Watermark, header and footer, sign: on which pages
    var which by mutableStateOf(Pages.ALL)
    var some by mutableStateOf("")
    var water by mutableStateOf(WaterSettings())
    var edges by mutableStateOf(EdgeSettings())
    var spot by mutableStateOf(EdgeSpot.BOTTOM_CENTER)
    var first by mutableStateOf("1")
    var clean by mutableStateOf(false)
    // Crop
    var crop by mutableStateOf<CropState?>(null)
    var hidden by mutableStateOf(emptySet<Int>())
    // Sign
    var signature by mutableStateOf<ByteArray?>(null)
    var place by mutableStateOf(SignPlace(0.75f, 0.85f, 170f, 60f))
    var signer by mutableStateOf("")
    var withDate by mutableStateOf(false)
    // Fill forms
    var form by mutableStateOf<Form?>(null)
    var blank by mutableStateOf<Source?>(null)
    val values = mutableStateMapOf<String, String>()
    var field by mutableStateOf<Int?>(null)
    var fix by mutableStateOf(false)
    val filled: Map<String, String> get() = form?.let { form -> values.filter { (name, value) -> form.values[name] != value } }.orEmpty()
    // Pictures
    var kind by mutableStateOf<PictureKind?>(null)
    var quality by mutableIntStateOf(75)
    var width by mutableStateOf("1920")
    var height by mutableStateOf("1080")
    var keepShape by mutableStateOf(true)

    val shrink: Any get() = level?.let { Shrink(it, grey, keepText) } ?: Triple(limit, grey, keepText)
    val limit: Long? get() = target.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * if (inMb) 1_000_000 else 1000).toLong() }

    val pictureJob: PictureJob? get() = when (tool) {
        Tool.PICTURE_COMPRESS -> PictureJob(kind, quality)
        Tool.PICTURE_CONVERT -> PictureJob(kind ?: PictureKind.JPEG, quality)
        Tool.PICTURE_DETAILS -> PictureJob(kind, onlyDetails = true)
        else -> { val w = width.toIntOrNull(); val h = height.toIntOrNull(); if (w != null && h != null && w in 1..20_000 && h in 1..20_000) PictureJob(kind, maxOf(quality, 85), w, h, keepShape) else null }
    }

    /** What is chosen for a PDF of [count] pages, from 0. Null if what was typed is not a list of its pages. */
    fun chosen(count: Int): Set<Int>? = when (which) {
        Pages.ALL -> (0 until count).toSet()
        Pages.NOT_FIRST -> (1 until count).toSet()
        Pages.THIS -> setOf(page)
        Pages.SOME -> (PageRanges.parse(some, count) as? PageRanges.Result.Pages)?.pages?.map { it - 1 }?.toSet()
    }

    /** The pieces a PDF would become. Null if what was typed does not fit it. */
    fun pieces(item: Item, chapters: List<Pair<String, Int>>): List<Piece>? {
        val count = item.pages
        val cut = when (cut) {
            CutKind.EACH -> Cut.Each
            CutKind.EVERY -> Cut.Every(every)
            CutKind.CHAPTERS -> Cut.Chapters
            CutKind.SOME -> Cut.Some((PageRanges.parse(ranges, count) as? PageRanges.Result.Pages)?.pages?.map { it - 1 } ?: return null)
            CutKind.RANGES -> Cut.Ranges(ranges.split(',', ';', '،', '、', '，').filter { it.isNotBlank() }.map { part -> (PageRanges.parse(part, count) as? PageRanges.Result.Pages)?.pages?.map { it - 1 } ?: return null })
        }
        return Splitter.pieces(cut, item.input.plainName, count, chapters).takeIf { it.isNotEmpty() }
    }

    fun edgesFor(name: String, count: Int): HeaderFooter = HeaderFooter(
        texts = edges.texts.mapNotNull { (spot, text) -> EdgeSpot.entries.firstOrNull { it.name == spot }?.let { it to text } }.toMap(), logo = edges.logo?.let(::File)?.takeIf { it.exists() },
        logoSpot = EdgeSpot.entries.firstOrNull { it.name == edges.logoSpot } ?: EdgeSpot.TOP_LEFT, logoHeight = edges.logoHeight, fontSize = edges.size, color = edges.color, bold = edges.bold, marginY = edges.edge, line = edges.line,
        pages = if (which == Pages.ALL) null else chosen(count), firstNumber = first.toIntOrNull() ?: 1, style = NumberStyle.entries.firstOrNull { it.name == edges.style } ?: NumberStyle.DIGITS,
        mirror = edges.mirror, makeRoom = edges.room, date = today(), fileName = name
    )

    fun waterFor(count: Int) = Watermark(
        water.text, water.picture?.let(::File)?.takeIf { it.exists() }, if (water.picture != null) water.width else water.size, water.turn, water.strength, water.color,
        WaterSpot.entries.firstOrNull { it.name == water.spot } ?: WaterSpot.CENTER, if (which == Pages.ALL) null else chosen(count)
    )

    /** What is still missing before it can start. Empty if nothing is. */
    val missing: String? get() = when {
        items.isEmpty() -> ""
        tool == Tool.MERGE && items.size < 2 -> "Add at least one more file."
        tool == Tool.SPLIT && (cut == CutKind.RANGES || cut == CutKind.SOME) && items.all { pieces(it, emptyList()) == null } -> if (ranges.isBlank()) "" else "Type page numbers like 1-3, 4-10."
        tool == Tool.COMPRESS && level == null && limit == null -> "Type a size above 0."
        tool == Tool.LOCK && password.isEmpty() -> ""
        tool == Tool.LOCK && password != again -> if (again.isEmpty()) "" else "The two passwords are not the same."
        tool == Tool.LOCK && !rights.isAll && master == password -> "The second password has to be another one."
        which == Pages.SOME && (tool == Tool.WATERMARK || tool == Tool.EDGES || tool == Tool.SIGN) && items.all { chosen(it.pages).isNullOrEmpty() } -> if (some.isBlank()) "" else "Type page numbers like 1-3, 7."
        tool == Tool.WATERMARK && waterFor(1).isEmpty -> "Type some words, or choose a picture."
        tool == Tool.EDGES && !clean && edgesFor("", 1).isEmpty -> "Choose a place on the left or right, and type something."
        tool == Tool.CROP && crop?.isOwnSizeWrong == true -> "Type a width and a height in mm."
        tool == Tool.CROP && crop?.chosen() == null -> if (crop?.some.isNullOrBlank()) "" else "Type page numbers like 1-3, 7."
        tool == Tool.CROP && crop?.result().isNullOrEmpty() -> "Pull the edges of the frame."
        tool == Tool.SIGN && signature == null -> ""
        tool == Tool.FORM && filled.isEmpty() && !fix -> ""
        tool.isPictures && pictureJob == null -> "Type a width and a height."
        else -> null
    }

    fun closeFiles() { items.forEach { it.close() }; blank?.release() }
}

/** Opens tools, gives them files and runs them. */
class Toolbox(private val desk: Desk) {
    val open = mutableStateListOf<ToolTab>()
    private val temps get() = desk.copies

    /** Opens [tool], with the PDF of [tab] as it is shown now. */
    fun start(tool: Tool, tab: Tab? = null, files: List<File> = emptyList()): ToolTab {
        val found = open.firstOrNull { it.tool == tool && !it.isBusy } ?: ToolTab(tool).also {
            it.edges = desk.store.settings.edges
            it.water = desk.store.settings.water
            it.signer = desk.store.settings.signer
            open += it
        }
        found.outcome = null
        desk.showTool(found)
        if (tab != null) addTab(found, tab)
        if (files.isNotEmpty()) add(found, files)
        return found
    }

    private fun addTab(tool: ToolTab, tab: Tab) = desk.work("Opening") {
        val source = tab.source
        val content = tab.content
        val input = if (source != null && !tab.isChanged) Input(source.file, tab.name, source.password) else {
            val file = File(temps, "tool-${System.nanoTime()}.pdf")
            withContext(Dispatchers.IO) { folix.doc.Writer.save(source, content, file) }
            Input(file, tab.name, source?.password)
        }
        // Only what was put in for this tab before: it may look different now.
        val opened = withContext(Dispatchers.IO) { Source.open(input.file, input.password) }
        tool.items.firstOrNull { it.origin != null && it.origin == tab.file }?.let { remove(tool, it) }
        tool.page = tab.page
        put(tool, Item(input, tab.file, opened), keepPage = true)
    }

    fun pick(tool: ToolTab) = desk.scope.launch {
        val kinds = when (tool.tool.takes) { Takes.PDFS -> listOf("pdf"); Takes.PICTURES -> Images.KINDS; Takes.BOTH -> listOf("pdf") + Images.KINDS }
        desk.chooser.open(if (tool.tool.isPictures) "Choose pictures" else "Choose files", kinds, many = tool.tool.many)?.let { add(tool, it) }
    }

    fun add(tool: ToolTab, files: List<File>) = desk.work("Opening") {
        tool.outcome = null
        val takes = tool.tool.takes
        for (file in (if (tool.tool.many) files else files.take(1)).map { it.absoluteFile }) {
            if (tool.items.any { it.origin == file } && tool.tool != Tool.MERGE) continue
            when {
                file.extension.equals("pdf", true) && takes != Takes.PICTURES -> {
                    val source = desk.load(file) ?: continue
                    if (source.sizes.isEmpty()) { source.release(); desk.message = "${file.name} has no pages"; continue }
                    put(tool, Item(Input(file, password = source.password), file, source))
                }
                Images.isPicture(file) && takes != Takes.PDFS -> {
                    val item = Item(Input(file), file, null)
                    val good = withContext(Dispatchers.IO) { runCatching { val bytes = file.readBytes(); Images.read(bytes, file.name).close(); item.details = PictureDetails.of(bytes) }.isSuccess }
                    if (good) put(tool, item) else desk.message = "${file.name} is not a picture that Folix can read"
                }
                else -> desk.message = "${file.name} is not something this tool can use"
            }
        }
    }

    private suspend fun put(tool: ToolTab, item: Item, keepPage: Boolean = false) {
        if (!tool.tool.many) tool.items.toList().forEach { remove(tool, it) }
        tool.items += item
        if (tool.current == null || !tool.tool.many || keepPage) { tool.current = item; if (!keepPage) tool.page = 0 }
        tool.page = tool.page.coerceIn(0, item.pages - 1)
        val source = item.source ?: return
        if (tool.tool == Tool.CROP) {
            tool.crop = CropState(source.sizes.map { Size(it.width, it.height) }, tool.page)
            tool.hidden = withContext(Dispatchers.IO) { item.input.opened(Cropper::hidden) }
        }
        if (tool.tool == Tool.FORM) {
            val file = File(temps, "blank-${System.nanoTime()}.pdf")
            val (form, blank) = withContext(Dispatchers.IO) { Forms.open(item.input, file) to Source.open(file, item.input.password) }
            tool.values.clear()
            tool.values.putAll(form.values)
            tool.form = form
            tool.blank = blank
            tool.field = null
            form.places.firstOrNull { it.page >= tool.page }?.let { tool.page = it.page }
        }
    }

    fun remove(tool: ToolTab, item: Item) {
        val at = tool.items.indexOf(item)
        tool.items.remove(item)
        if (tool.current === item) { tool.current = tool.items.getOrNull(at) ?: tool.items.lastOrNull(); tool.page = 0 }
        if (tool.tool == Tool.CROP) tool.crop = null
        if (tool.tool == Tool.FORM) { tool.form = null; tool.values.clear(); tool.blank?.let { blank -> desk.scope.launch(Dispatchers.IO) { blank.release(); blank.file.delete() } }; tool.blank = null }
        desk.scope.launch(Dispatchers.IO) { item.close() }
    }

    /** False if the person wants to stay. */
    suspend fun close(tool: ToolTab): Boolean {
        if (tool.isBusy) {
            if (desk.choose("Stop “${tool.tool.title}”?", "What is not finished is thrown away. Your files stay as they are.", "Stop it", "Go on")?.first != 0) return false
            tool.job?.cancel()
        } else if (tool.tool == Tool.FORM && tool.filled.isNotEmpty() && tool.outcome == null) {
            desk.showTool(tool)
            when (desk.choose("Save the form?", "What you filled in is lost otherwise.", "Save the form", "Do not save")?.first) {
                0 -> { run(tool)?.join(); if (tool.outcome?.made.isNullOrEmpty()) return false }
                1 -> Unit
                else -> return false
            }
        }
        val at = open.indexOf(tool)
        open.remove(tool)
        if (desk.toolTab === tool) desk.show(desk.lastTab?.takeIf { it in desk.tabs } ?: if (open.isEmpty()) desk.tabs.lastOrNull() else null)
        if (at >= 0) desk.scope.launch(Dispatchers.IO) { tool.closeFiles() }
        return true
    }

    // region Working it out beforehand

    /** Makes what the tool would make for every file, so that its size and its look are real. Stops when it is cancelled. */
    suspend fun prepare(tool: ToolTab) {
        val how: Any = if (tool.tool.isPictures) tool.pictureJob ?: return else tool.shrink
        if (how is Triple<*, *, *> && how.first == null) return
        val first = tool.current
        for (item in (listOfNotNull(first) + tool.items).distinct()) if (item in tool.items && item.ready?.how != how) try { ready(tool, item, how) } catch (e: CancellationException) { throw e } catch (e: Throwable) { item.problem = e.message ?: "It cannot be read" }
    }

    private suspend fun ready(tool: ToolTab, item: Item, how: Any): Ready {
        item.ready?.takeIf { it.how == how }?.let { return it }
        item.problem = null
        item.share = 0f
        try {
            val made = withContext(Dispatchers.IO) {
                val scope = this
                val going = Going(alive = { scope.isActive }) { share -> item.share = share }
                if (item.source == null) {
                    val file = File(temps, "ready-${System.nanoTime()}.img")
                    file.writeBytes(Images.changed(item.input.file.readBytes(), item.name, how as PictureJob))
                    Ready(how, file, null, null)
                } else {
                    val file = File(temps, "ready-${System.nanoTime()}.pdf")
                    var page = -1
                    val note = try {
                        if (how is Shrink) { if (Shrinker.shrink(item.input, file, how, going) { page = it }) null else "It does not get smaller" }
                        else if (Shrinker.shrinkTo(item.input, file, tool.limit!!, tool.grey, tool.keepText, going) { page = it }) null else "It does not get this small"
                    } catch (e: Throwable) { file.delete(); throw e }
                    if (page >= 0) item.picturePage = page
                    Ready(how, file, note, Source.open(file, item.input.password))
                }
            }
            if (!coroutineContext.isActive || item !in tool.items) { made.close(); coroutineContext.ensureActive() }
            val old = item.ready
            val isFirst = old == null
            item.ready = made
            if (isFirst && item === tool.current && tool.page == 0) item.picturePage?.let { tool.page = it }
            old?.let { desk.scope.launch(Dispatchers.IO) { kotlinx.coroutines.delay(500); it.close() } }
            return made
        } finally { item.share = null }
    }

    // endregion

    // region Doing it

    fun folder(item: Item?): File {
        val settings = desk.store.settings
        if (settings.outBeside) item?.origin?.parentFile?.let { return it }
        if (settings.outFolder.isNotEmpty() && !settings.outBeside) return File(settings.outFolder)
        return File(desk.documents(), "Folix")
    }

    /** The usual name, without its ending. */
    fun nameFor(tool: ToolTab, item: Item): String {
        val suffix = if (tool.tool == Tool.EDGES) (if (tool.clean) "without header" else if (tool.edges.texts.values.any { "[page]" in it }) "numbered" else "with header") else tool.tool.suffix
        return item.input.plainName + if (suffix.isEmpty()) "" else ", $suffix"
    }

    private fun endingFor(tool: ToolTab, item: Item): String = if (!tool.tool.isPictures) "pdf" else {
        val job = tool.pictureJob
        (job?.kind ?: Images.kindOf(item.input.file.inputStream().use { it.readNBytes(32) }) ?: PictureKind.PNG).extension
    }

    private fun target(tool: ToolTab, item: Item): File {
        val folder = folder(item).apply { mkdirs() }
        val single = tool.items.size == 1 || tool.tool == Tool.MERGE
        return freeName(File(folder, (tidyName(tool.name.takeIf { single && !it.isNullOrBlank() } ?: nameFor(tool, item)).ifEmpty { "Folix" }) + "." + endingFor(tool, item)))
    }

    fun run(tool: ToolTab): Job? {
        if (tool.isBusy || tool.missing != null) return null
        tool.outcome = null
        tool.going = 0f
        val store = desk.store
        if (tool.tool == Tool.EDGES && !tool.clean) store.change { it.copy(edges = tool.edges) }
        if (tool.tool == Tool.WATERMARK) store.change { it.copy(water = tool.water) }
        if (tool.tool == Tool.SIGN) store.change { it.copy(signer = tool.signer) }
        return desk.scope.launch {
            val made = mutableListOf<Made>()
            val problems = mutableListOf<String>()
            var note: String? = null
            try {
                if (tool.tool == Tool.MERGE) {
                    val target = withContext(Dispatchers.IO) { target(tool, tool.items.first()) }
                    withContext(Dispatchers.IO) { Merger.merge(tool.items.map { it.input }, target, going(tool, 0, 1)) }
                    if (tool.items.any { it.input.password != null }) note = "It opens without a password, also the pages of the files that had one."
                    made += Made(target, null)
                } else tool.items.toList().forEachIndexed { i, item ->
                    try {
                        val (files, said) = one(tool, item, i)
                        made += files.map { Made(it, item.size.takeIf { tool.tool == Tool.COMPRESS || tool.tool == Tool.PICTURE_COMPRESS || tool.tool == Tool.PICTURE_CONVERT || tool.tool == Tool.PICTURE_RESIZE }) }
                        if (said != null) note = if (tool.items.size > 1) "${item.name}: $said" else said
                    } catch (e: CancellationException) { throw e } catch (e: Throwable) { problems += "${item.name}: ${e.message ?: "It did not work (${e.javaClass.simpleName})"}" }
                }
                tool.outcome = Outcome(made, problems, note)
                made.forEach { if (it.file.extension == "pdf") desk.made(it.file) }
                tool.password = ""; tool.again = ""; tool.master = ""
            } catch (e: CancellationException) {
                if (made.isNotEmpty()) tool.outcome = Outcome(made, listOf("Stopped. The other files were not made."))
            } catch (e: Throwable) {
                tool.outcome = Outcome(made, listOf(e.message ?: "It did not work (${e.javaClass.simpleName})"))
            } finally { tool.going = null }
        }.also { tool.job = it }
    }

    private fun kotlinx.coroutines.CoroutineScope.going(tool: ToolTab, at: Int, of: Int) = Going(at.toFloat() / of, (at + 1f) / of, { isActive }) { tool.going = it }

    /** Works on one file. Returns what it became, and something to say about it. */
    private suspend fun one(tool: ToolTab, item: Item, at: Int): Pair<List<File>, String?> {
        if (tool.tool == Tool.COMPRESS || tool.tool.isPictures) {
            val ready = ready(tool, item, if (tool.tool.isPictures) tool.pictureJob!! else tool.shrink)
            return withContext(Dispatchers.IO) {
                val target = target(tool, item)
                if (item.source == null) Images.write(target, ready.file.readBytes()) else folix.SafeSave.save(target, item.input.password) { ready.file.copyTo(it, overwrite = true) }
                tool.going = (at + 1f) / tool.items.size
                listOf(target) to ready.note
            }
        }
        val chapters = if (tool.tool == Tool.EDGES || tool.tool == Tool.SPLIT) chapters(item) else emptyList()
        return withContext(Dispatchers.IO) {
            val going = going(tool, at, tool.items.size)
            val input = item.input
            if (tool.tool == Tool.SPLIT) {
                val pieces = tool.pieces(item, chapters) ?: throw java.io.IOException(if (tool.cut == CutKind.CHAPTERS) "It has no chapters" else "It does not have these pages")
                val folder = folder(item)
                // More than a few would make a mess of the folder.
                val into = if (pieces.size > 1) freeName(File(folder, tidyName(input.plainName + ", split"))) else folder
                val isNew = !into.exists()
                into.mkdirs()
                try { return@withContext Splitter.split(input, pieces, into, going) to null } catch (e: Throwable) { if (isNew) into.delete(); throw e }
            }
            val target = target(tool, item)
            var note: String? = null
            when (tool.tool) {
                Tool.WATERMARK -> Watermarks.write(input, target, tool.waterFor(item.pages), going)
                Tool.EDGES -> if (tool.clean) { if (PdfHeaderFooter.clean(input, target, going) == 0) note = "There was no header or footer from Folix in it." }
                    else PdfHeaderFooter.write(input, target, tool.edgesFor(input.plainName, item.pages), going) { index, count -> PageFacts(index, count, chapterOn(chapters, index)) }
                Tool.LOCK -> Locks.lock(input, target, tool.password, tool.rights, tool.master, going)
                Tool.UNLOCK -> note = Locks.unlock(input, target, going).takeIf { it.isNotEmpty() }?.let { "Now also allowed: ${it.joinToString(", ")}." }
                Tool.CROP -> { val rebuilt = Cropper.crop(input, target, tool.crop!!.result()!!, tool.crop!!.forGood, going); if (rebuilt > 0) note = if (rebuilt == 1) "One page became a picture, because something was on the part that is gone." else "$rebuilt pages became pictures, because something was on the parts that are gone." }
                Tool.SIGN -> Signing.sign(input, target, tool.signature!!, tool.place, tool.chosen(item.pages)!!, tool.below, going)
                Tool.FORM -> { val left = Forms.fill(input, target, tool.filled, tool.fix, going); if (left.isNotEmpty()) note = "The font of this form does not have the letters for: ${left.joinToString(", ") { name -> tool.form?.places?.firstOrNull { it.field == name }?.label ?: name }}. These stayed as they were." }
                else -> error("No such tool")
            }
            listOf(target) to note
        }
    }

    suspend fun chapters(item: Item): List<Pair<String, Int>> = withContext(Dispatchers.IO) { item.source?.document?.chapters().orEmpty().filter { it.depth == 0 && it.page != null }.map { it.title to it.page!! } }

    fun chapterOn(chapters: List<Pair<String, Int>>, page: Int): String? = chapters.filter { it.second <= page }.maxByOrNull { it.second }?.first

    /** Shows all that cropping has hidden before. */
    fun uncover(tool: ToolTab) {
        val item = tool.current ?: return
        tool.going = 0f
        tool.job = desk.scope.launch {
            try {
                val target = withContext(Dispatchers.IO) { freeName(File(folder(item).apply { mkdirs() }, "${item.input.plainName}, whole pages.pdf")).also { Cropper.uncover(item.input, it, going(tool, 0, 1)) } }
                tool.outcome = Outcome(listOf(Made(target, null)), emptyList(), "The hidden edges are back.")
                desk.made(target)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { desk.message = e.message } finally { tool.going = null }
        }
    }

    fun fit(tool: ToolTab) {
        val item = tool.current ?: return
        val crop = tool.crop ?: return
        tool.going = 0f
        tool.job = desk.scope.launch {
            try {
                val all = crop.chosen().orEmpty().size.coerceAtLeast(1)
                var done = 0
                var found = false
                crop.fit { page -> withContext(Dispatchers.IO) { Cropper.content(item.source!!.document, page) }.also { if (it != null) found = true; tool.going = ++done / all.toFloat() } }
                if (!found) desk.message = "There is nothing on these pages to fit to"
            } finally { tool.going = null }
        }
    }

    /** One page of [item] as the tool would make it. The caller closes it. */
    suspend fun trial(tool: ToolTab, item: Item, page: Int): Source = withContext(Dispatchers.IO) {
        val plain = synchronized(pages) { pages[item to page] } ?: Splitter.split(item.input, listOf(Piece("page-${System.nanoTime()}", listOf(page))), temps).single().also { synchronized(pages) { if (pages.size > 40) pages.clear(); pages[item to page] = it } }
        val input = Input(plain, item.name, item.input.password)
        val out = File(temps, "trial-${System.nanoTime()}.pdf")
        try {
            if (tool.tool == Tool.WATERMARK) { val mark = tool.waterFor(item.pages); Watermarks.write(input, out, mark.copy(pages = if (mark.pages == null || page in mark.pages) null else emptySet())) }
            else if (tool.clean) PdfHeaderFooter.clean(input, out)
            else { val chapters = chapters(item); PdfHeaderFooter.write(input, out, tool.edgesFor(item.input.plainName, item.pages)) { _, _ -> PageFacts(page, item.pages, chapterOn(chapters, page)) } }
            Source.open(out, item.input.password)
        } catch (e: Throwable) { out.delete(); throw e }
    }

    private val pages = HashMap<Pair<Item, Int>, File>()

    // endregion

    // region Signatures

    private val signatures get() = File(desk.store.folder, "signatures")
    val kept = mutableStateListOf<File>()

    fun readSignatures() { kept.clear(); kept.addAll(signatures.listFiles { file -> file.extension == "png" }.orEmpty().sortedByDescending { it.name }) }

    fun useSignature(tool: ToolTab, png: ByteArray, keep: Boolean) {
        if (keep) runCatching { signatures.mkdirs(); File(signatures, "${System.currentTimeMillis()}.png").writeBytes(png); readSignatures() }.onFailure { desk.message = "The signature could not be kept" }
        val size = org.jetbrains.skia.Image.makeFromEncoded(png).use { it.width.toFloat() to it.height.toFloat() }
        val scale = minOf(180f / size.first, 80f / size.second)
        tool.signature = png
        tool.place = tool.place.copy(width = size.first * scale, height = size.second * scale)
    }

    fun forget(file: File) { file.delete(); readSignatures() }

    // endregion
}

val ToolTab.below: List<String> get() = listOfNotNull(signer.trim().ifEmpty { null }, today().takeIf { withDate })

/** The day first, unless this is a computer in the United States. */
fun today(): String = SimpleDateFormat(if (Locale.getDefault().country == "US") "MMMM d, yyyy" else "d MMMM yyyy", Locale.ENGLISH).format(Date())
