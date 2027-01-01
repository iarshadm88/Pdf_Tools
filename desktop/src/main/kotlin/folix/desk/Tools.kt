package folix.desk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import folix.AppFiles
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
    PICTURE("Pictures", "", "", Takes.PICTURES),
    PICTURE_COMPRESS("Compress pictures", "Compress", "smaller", Takes.PICTURES), PICTURE_RESIZE("Resize pictures", "Resize", "resized", Takes.PICTURES),
    PICTURE_CONVERT("Convert pictures", "Convert", "", Takes.PICTURES), PICTURE_DETAILS("Remove details", "Clean", "clean", Takes.PICTURES),
    EDIT("Edit text", "Save the PDF", "edited", many = false), REDACT("Redact", "Black it out", "redacted", many = false), UNMARK("Remove watermark", "Take it off", "without watermark", many = false),
    OCR("Read scans", "Read", "searchable", Takes.BOTH), TEXT("Extract text", "Extract from", ""), IMAGES("PDF to images", "Convert", ""), WEB("Web page to PDF", "Make the PDF", "", many = false),
    STUDIO("Print studio", "Make the sheets", "for printing", many = false), REPAIR("Repair", "Repair", "repaired"), FLATTEN("Flatten", "Flatten", "flattened"), INVERT("Invert colours", "Invert", "inverted"), GREY("Black and white", "Take the colours out of", "black and white"),
    STRAIGHT("Straighten scans", "Straighten", "straight", Takes.BOTH, many = false), HALVE("Halve pages", "Cut the pages", "halved", Takes.BOTH, many = false), COMPARE("Compare", "Save the new one with marks", "compared", many = true),
    DETAILS("File details", "Save the details", "", many = false), CLEAN("Remove PDF details", "Clean", "clean");

    val isPictures get() = takes == Takes.PICTURES

    /** What is said about a PDF once this was done to it. Null for tools that make other files of it. */
    val done: String? get() = when (this) {
        EDIT -> "Text edited"; REDACT -> "Redacted"; UNMARK -> "Watermark removed"; WATERMARK -> "Watermark added"; CROP -> "Cropped"; COMPRESS -> "Compressed"; SIGN -> "Signed"; FORM -> "Form filled in"
        EDGES -> "Header and footer"; LOCK -> "Locked"; UNLOCK -> "Unlocked"; OCR -> "Scans read"; FLATTEN -> "Flattened"; INVERT -> "Colours inverted"; GREY -> "Black and white"; STRAIGHT -> "Straightened"
        HALVE -> "Pages halved"; DETAILS -> "File details changed"; CLEAN -> "Details removed"; REPAIR -> "Repaired"; else -> null
    }
}

/** A file in a tool. A PDF is open as [source]; a picture has none. [origin] is null for work that was never saved. */
class Item(val input: Input, val origin: File?, val source: Source?, val size: Long = input.file.length()) {
    val name get() = input.name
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
    internal var seat by androidx.compose.runtime.mutableLongStateOf(0L)
    val title: String get() = if (tool == Tool.PICTURE) items.singleOrNull()?.name ?: tool.title else tool.title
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
    /** The open PDF this was started for. Null if it works on files. */
    var on by mutableStateOf<Tab?>(null)
    /** How [on] looked when it was brought in here. */
    internal var seen: folix.doc.Content? = null
    /** Whether a new file is wanted all the same. */
    var apart by mutableStateOf(false)
    /** Whether what it does goes into the open PDF, which is saved later. */
    val applies: Boolean get() = on != null && !apart && items.size == 1 && tool.done != null
    internal var isApplied = false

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

    // Edit text
    internal var edit by mutableStateOf<EditSession?>(null)
    internal var typing by mutableStateOf<folix.edit.Typing?>(null)
    /** Goes up with every change, so that the page is drawn again. */
    var edits by mutableIntStateOf(0)
    // Redact
    var boxes by mutableStateOf(emptyMap<Int, List<folix.edit.PageBox>>())
    var box by mutableStateOf<Int?>(null)
    /** Boxes to begin with, once the PDF is there. */
    internal var wish: Map<Int, List<folix.edit.PageBox>>? = null
    var find by mutableStateOf("")
    // Remove watermark
    var finding by mutableStateOf<Finding?>(null)
    var marks by mutableStateOf(emptySet<String>())
    /** Those that were not found by themselves but clicked. */
    val clicked = mutableStateListOf<Repeated>()
    // Read scans, extract text
    var everyPage by mutableStateOf(false)
    var headings by mutableStateOf(false)
    var between by mutableStateOf(false)
    var read by mutableStateOf(false)
    // PDF to images
    var dots by mutableIntStateOf(150)
    // Web page
    var address by mutableStateOf("")
    var html by mutableStateOf("")
    var fromHtml by mutableStateOf(false)
    var paper by mutableStateOf(folix.WebToPdf.Paper())
    // Print studio
    var studio by mutableStateOf(folix.tools.studio.ImpositionConfig(showCropMarks = false))
    var sheets by mutableIntStateOf(1)
    var shownSheet by mutableIntStateOf(0)
    // Straighten scans
    /** What was found on each page so far. Null for one that is not a scan. */
    val found = mutableStateMapOf<Int, Found?>()
    val byHand = mutableStateMapOf<Int, Corners>()
    var asIs by mutableStateOf(emptySet<Int>())
    var cutEdges by mutableStateOf(true)
    /** What becomes page [index]. */
    fun cornersOf(index: Int): Corners {
        if (index in asIs) return Corners.WHOLE
        byHand[index]?.let { return it }
        val found = found[index] ?: return Corners.WHOLE
        val size = current?.source?.sizes?.getOrNull(index) ?: return Corners.WHOLE
        return if (cutEdges || !found.hasEdges) found.corners else if (kotlin.math.abs(found.degrees) < 0.05f) Corners.WHOLE else Corners.turned(size.width, size.height, found.degrees)
    }
    // Halve pages
    var cuts by mutableStateOf(emptyMap<Int, Halving>())
    var otherFirst by mutableStateOf(false)
    // Compare
    var comparison by mutableStateOf<Comparison?>(null)
    var change by mutableIntStateOf(0)
    var problem by mutableStateOf<String?>(null)
    // Flatten, details
    var flat by mutableStateOf(Flat())
    var cleaning by mutableStateOf(Cleaning())
    var about by mutableStateOf(About())
    var aboutBefore by mutableStateOf(About())
    var facts by mutableStateOf(emptyList<Pair<String, String>>())

    /** Something was done that is lost if the tool is closed. */
    val isDirty: Boolean get() = outcome == null && when (tool) {
        Tool.FORM -> filled.isNotEmpty(); Tool.EDIT -> edits > 0 && edit?.canUndo == true; Tool.REDACT -> boxes.values.any { it.isNotEmpty() }; Tool.DETAILS -> about != aboutBefore; else -> false
    }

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
        font = edges.font, mirror = edges.mirror, makeRoom = edges.room, date = today(), fileName = name
    )

    fun waterFor(count: Int) = Watermark(
        water.text, water.picture?.let(::File)?.takeIf { it.exists() }, if (water.picture != null) water.width else water.size, water.turn, water.strength, water.color,
        WaterSpot.entries.firstOrNull { it.name == water.spot } ?: WaterSpot.CENTER, if (which == Pages.ALL) null else chosen(count), water.font, water.bold
    )

    /** What is still missing before it can start. Empty if nothing is. */
    val missing: String? get() = when {
        tool == Tool.WEB -> if (fromHtml) (if (html.isBlank()) "" else null) else if (address.isBlank()) "" else if (folix.WebToPdf.address(address) == null) "That is not a web address." else null
        items.isEmpty() -> ""
        tool == Tool.EDIT && (edits == 0 || typing != null || edit?.canUndo != true) -> ""
        tool == Tool.REDACT && boxes.values.all { it.isEmpty() } -> ""
        tool == Tool.UNMARK && marks.isEmpty() -> ""
        tool == Tool.DETAILS && about == aboutBefore -> ""
        tool == Tool.STRAIGHT -> (current?.pages ?: 0).let { count -> if ((0 until count).any { !cornersOf(it).isWhole }) null else if (found.size < count) "" else if (found.values.all { it == null }) "None of these pages is a scan." else "" }
        tool == Tool.HALVE -> if (cuts.isEmpty()) "" else null
        tool == Tool.COMPARE -> if (items.size < 2) "" else if (comparison?.changes?.isNotEmpty() == true) null else ""
        tool == Tool.CLEAN && cleaning == Cleaning(false, false, false, false) || tool == Tool.FLATTEN && flat == Flat(false, false, false, false, false) -> "Choose what to do."
        which == Pages.SOME && (tool == Tool.TEXT || tool == Tool.IMAGES) && items.all { chosen(it.pages).isNullOrEmpty() } -> if (some.isBlank()) "" else "Type page numbers like 1-3, 7."
        tool == Tool.PICTURE -> ""
        tool == Tool.MERGE && items.size < 2 && items[0].source != null -> "Add at least one more file."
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

    fun closeFiles() { edit?.close(); items.forEach { it.close() }; blank?.release() }
}

/** Opens tools, gives them files and runs them. */
class Toolbox(private val desk: Desk) {
    val open = mutableStateListOf<ToolTab>()
    internal val fonts by lazy { Fonts(File(desk.store.folder, "fonts")) }
    private val temps get() = desk.copies

    /** Opens [tool], with the PDF of [tab] as it is shown now. */
    fun start(tool: Tool, tab: Tab? = null, files: List<File> = emptyList()): ToolTab {
        val on = tab?.takeIf { tool.done != null }
        // One for each PDF, and one for files.
        val found = open.firstOrNull { it.tool == tool && !it.isBusy && it.on === on && !it.apart } ?: ToolTab(tool).also {
            it.edges = desk.store.settings.edges
            it.water = desk.store.settings.water
            it.signer = desk.store.settings.signer
            it.seat = on?.let(desk::seatAfter) ?: desk.seat()
            it.on = on
            open += it
        }
        found.outcome = null
        if (desk.onNewTab) desk.closeNewTab()
        // Coming back to it takes the PDF in again by itself, unless something would be lost.
        desk.showTool(found)
        if (tab != null && (on == null || found.items.isEmpty())) addTab(found, tab)
        if (files.isNotEmpty()) add(found, files)
        return found
    }

    /** The same, but not together with files that are there from before. */
    fun startNew(tool: Tool, files: List<File>): ToolTab {
        val opened = ToolTab(tool).also { it.seat = desk.seat(); open += it }
        desk.showTool(opened)
        add(opened, files)
        return opened
    }

    /** From looking at pictures to doing something with them, in the same place. */
    fun turnInto(from: ToolTab, tool: Tool) {
        val files = from.items.mapNotNull { it.origin }.distinct()
        val next = ToolTab(tool).also { it.seat = from.seat }
        open[open.indexOf(from)] = next
        desk.showTool(next)
        add(next, files)
        desk.scope.launch(Dispatchers.IO) { from.closeFiles() }
    }

    /** Takes the PDF in again as it is now. What was set stays. */
    internal fun renew(tool: ToolTab) { tool.on?.let { tab -> tool.seen = tab.content; addTab(tool, tab) } }

    private fun addTab(tool: ToolTab, tab: Tab) = desk.work("Opening") { addTabNow(tool, tab) }

    private suspend fun addTabNow(tool: ToolTab, tab: Tab) {
        val source = tab.base
        val content = tab.content
        tool.seen = content
        val input = if (source != null && content.isWhole(source) && folix.doc.Writer.isUntouched(content)) Input(source.file, tab.name, source.password) else {
            val file = File(temps, "tool-${System.nanoTime()}.pdf")
            withContext(Dispatchers.IO) { folix.doc.Writer.save(source, content, file) }
            Input(file, tab.name, source?.password)
        }
        // Only what was put in for this tab before: it may look different now.
        val opened = withContext(Dispatchers.IO) { Source.open(input.file, input.password) }
        if (tool.on != null) tool.items.toList().forEach { remove(tool, it) } else tool.items.firstOrNull { it.origin != null && it.origin == tab.file }?.let { remove(tool, it) }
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
        // A tool for one PDF works on it where it is open. Several files, or a picture, become new files.
        val only = files.firstOrNull()?.takeIf { it.extension.equals("pdf", true) && !tool.tool.many && tool.tool.done != null && !tool.apart }
        if (only != null) {
            val tab = desk.openNow(only, front = false) ?: return@work
            if (tool.on !== tab) tool.seat = desk.seatAfter(tab)
            tool.on = tab
            addTabNow(tool, tab)
            return@work
        }
        tool.on = null
        for (file in (if (tool.tool.many) files else files.take(1)).map { it.absoluteFile }) {
            if (tool.items.any { it.origin == file } && tool.tool != Tool.MERGE) continue
            when {
                file.extension.equals("pdf", true) && takes != Takes.PICTURES -> {
                    val source = try { desk.load(file) ?: continue } catch (e: java.io.IOException) {
                        if (tool.tool != Tool.REPAIR || !file.exists()) throw e
                        put(tool, Item(Input(file), file, null))
                        continue
                    }
                    if (source.sizes.isEmpty()) { source.release(); desk.message = "${file.name} has no pages"; continue }
                    put(tool, Item(Input(file, password = source.password), file, source))
                }
                Tiffs.isOne(file) && takes == Takes.BOTH -> {
                    val pages = File(temps, "tiff-${System.nanoTime()}.pdf")
                    val source = withContext(Dispatchers.IO) { Tiffs.toPdf(file, pages, Going(alive = { true })); Source.open(pages) }
                    put(tool, Item(Input(pages, file.name), file, source, file.length()))
                }
                Tiffs.isOne(file) && takes == Takes.PICTURES -> {
                    // Each of its pages is a picture for these tools.
                    val pages = withContext(Dispatchers.IO) { Tiffs.toPictures(file, temps) }
                    pages.forEachIndexed { i, page -> put(tool, Item(Input(page, if (pages.size == 1) file.name else "${file.nameWithoutExtension}, page ${i + 1}.${file.extension}"), file, null, file.length() / pages.size)) }
                }
                Images.isPicture(file) && takes == Takes.BOTH && !tool.tool.many || Images.isPicture(file) && tool.tool == Tool.OCR -> {
                    // A picture gets a page first, and is a scan like any other then.
                    val page = File(temps, "scan-${System.nanoTime()}.pdf")
                    val source = withContext(Dispatchers.IO) { org.apache.pdfbox.pdmodel.PDDocument().use { Images.addPage(it, file); it.save(page) }; Source.open(page) }
                    put(tool, Item(Input(page, file.name), file, source))
                }
                Images.isPicture(file) && takes != Takes.PDFS -> {
                    val item = Item(Input(file), file, null)
                    val good = withContext(Dispatchers.IO) { runCatching { val bytes = file.readBytes(); Images.read(bytes, file.name).close(); item.details = PictureDetails.of(bytes) }.isSuccess }
                    if (good) put(tool, item) else desk.message = "${file.name} is not a picture that Folix can read"
                }
                else -> desk.message = if (file.extension.lowercase() in Desk.KINDS) "${file.name} is not something this tool can use" else Desk.refusal(file)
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
        when (tool.tool) {
            Tool.EDIT -> { tool.edit = withContext(Dispatchers.IO) { EditSession(item.input, fonts) }; tool.typing = null; tool.edits = 0 }
            Tool.REDACT -> { tool.boxes = tool.wish.orEmpty(); tool.wish = null; tool.box = null }
            Tool.DETAILS -> withContext(Dispatchers.IO) { Fixer.about(item.input) }.let { (about, facts) -> tool.about = about; tool.aboutBefore = about; tool.facts = facts }
            Tool.UNMARK -> { tool.finding = null; tool.marks = emptySet(); tool.clicked.clear(); look(tool, item) }
            Tool.STRAIGHT -> { tool.found.clear(); tool.byHand.clear(); tool.asIs = emptySet(); lookAtScans(tool, item) }
            Tool.HALVE -> { tool.cuts = emptyMap(); lookForFolds(tool, item) }
            Tool.COMPARE -> { while (tool.items.size > 2) remove(tool, tool.items[1].takeIf { it !== item } ?: tool.items[0]); compare(tool) }
            else -> Unit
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
        if (tool.tool == Tool.EDIT) { tool.edit?.let { edit -> desk.scope.launch(Dispatchers.IO) { edit.close() } }; tool.edit = null; tool.typing = null }
        if (tool.tool == Tool.FORM) { tool.form = null; tool.values.clear(); tool.blank?.let { blank -> desk.scope.launch(Dispatchers.IO) { blank.release(); blank.file.delete() } }; tool.blank = null }
        desk.scope.launch(Dispatchers.IO) { item.close() }
    }

    /** False if the person wants to stay. */
    suspend fun close(tool: ToolTab): Boolean = closeNow(tool).also { if (it) rescueFile(tool).delete() }

    // region After a crash

    private val names = HashMap<ToolTab, String>()
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private fun rescueFile(tool: ToolTab) = File(desk.store.recovery, names.getOrPut(tool) { java.util.UUID.randomUUID().toString() } + ".tool")

    /** Keeps what was done and is not saved yet. Call now and then. */
    fun rescue(tool: ToolTab) {
        val file = rescueFile(tool)
        val item = tool.current
        if (!tool.isDirty || item == null || !folix.Vault.canSeal && item.input.password != null) { file.delete(); return }
        val from = item.input.file.let { Rescue.From(it.path, it.lastModified(), it.length(), item.input.password != null) }
        val edits = tool.edit?.done.orEmpty().map { step -> ToolRescue.Edit(step.page, step.changes.map { ToolRescue.Line(it.number, it.expected, it.typed) }, step.more, step.hold?.name) }
        val rescue = ToolRescue(
            tool.tool, from, item.name, item.origin?.path, tool.page, edits, tool.boxes.mapValues { (_, boxes) -> boxes.map { listOf(it.left, it.top, it.right, it.bottom) } }, tool.filled, tool.about.takeIf { it != tool.aboutBefore }
        )
        desk.scope.launch(Dispatchers.IO) {
            runCatching {
                desk.store.recovery.mkdirs()
                val temp = File(file.path + ".new")
                temp.writeBytes(folix.Vault.sealed(json.encodeToString(ToolRescue.serializer(), rescue).toByteArray()))
                java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    suspend fun bringBack(rescue: ToolRescue) {
        desk.check(rescue.from)
        val file = File(rescue.from.path)
        val source = desk.load(file) ?: error("it needs its password")
        val tool = ToolTab(rescue.tool).also { it.seat = desk.seat(); open += it }
        desk.showTool(tool)
        put(tool, Item(Input(file, rescue.name, source.password), rescue.origin?.let(::File), source))
        tool.page = rescue.page.coerceIn(0, source.sizes.lastIndex)
        when (rescue.tool) {
            Tool.EDIT -> withContext(Dispatchers.IO) {
                rescue.edits.forEach { step -> tool.edit!!.change(EditSession.Step(step.page, step.lines.map { folix.edit.LineChange(it.number, it.before, it.after) }, step.more, step.hold?.let(folix.edit.Hold::valueOf))) }
            }.also { tool.edits = rescue.edits.size }
            Tool.REDACT -> tool.boxes = rescue.boxes.mapValues { (_, boxes) -> boxes.map { folix.edit.PageBox(it[0], it[1], it[2], it[3]) } }
            Tool.FORM -> tool.values.putAll(rescue.values)
            Tool.DETAILS -> rescue.about?.let { tool.about = it }
            else -> Unit
        }
    }

    // endregion

    private suspend fun closeNow(tool: ToolTab): Boolean {
        if (tool.isBusy) {
            if (desk.choose("Stop “${tool.tool.title}”?", "What is not finished is thrown away. Your files stay as they are.", "Stop it", "Go on")?.first != 0) return false
            tool.job?.cancel()
        } else if (tool.isDirty) {
            desk.showTool(tool)
            val answer = if (tool.applies) desk.choose("Apply what you did in “${tool.tool.title}”?", "It goes into ${tool.on!!.name}, which you can save afterwards. It is lost otherwise.", "Apply", "Do not apply")
            else desk.choose(if (tool.tool == Tool.FORM) "Save the form?" else "Save what you did in “${tool.tool.title}”?", "It is lost otherwise. Your own file stays as it is either way.", tool.tool.action, "Do not save")
            when (answer?.first) {
                0 -> { run(tool)?.join(); if (tool.isApplied) return true; if (tool.outcome?.made.isNullOrEmpty()) return false }
                1 -> Unit
                else -> return false
            }
        }
        val was = open.remove(tool)
        if (desk.toolTab === tool) desk.front(tool.on?.takeIf { it in desk.tabs } ?: desk.lastTab?.takeIf { it in desk.tabs } ?: desk.row.lastOrNull())
        if (was) desk.scope.launch(Dispatchers.IO) { tool.closeFiles() }
        return true
    }

    // region Working it out beforehand

    /** Makes what the tool would make for every file, so that its size and its look are real. Stops when it is cancelled. */
    suspend fun prepare(tool: ToolTab) {
        if (tool.tool == Tool.PICTURE) return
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
        if (settings.isBeside) homeOf(item)?.let { return it }
        if (settings.outFolder.isNotEmpty() && !settings.isBeside) return File(settings.outFolder)
        return File(desk.documents(), "Folix")
    }

    /** The folder of the original, if new files can stay there. Mail programs open things in folders that are emptied later. */
    private fun homeOf(item: Item?): File? {
        val folder = item?.origin?.parentFile ?: return null
        val path = folder.path + File.separator
        val passing = listOfNotNull(System.getProperty("java.io.tmpdir"), System.getenv("TEMP")).map { File(it).absolutePath + File.separator } + desk.copies.path
        if (AppFiles.isWindows && passing.any { path.startsWith(it, true) } || PASSING.any { path.contains(it, true) }) return null
        return homes.getOrPut(folder) { try { File.createTempFile(".folix-", ".tmp", folder).delete(); folder } catch (e: java.io.IOException) { NOWHERE } }.takeIf { it !== NOWHERE }
    }
    private val homes = HashMap<File, File>()
    private val NOWHERE = File("")
    private val PASSING = listOf("\\INetCache\\", "Content.Outlook", "\\\$RECYCLE.BIN")

    /** What to call the place where new files go. */
    fun beside(tool: ToolTab): String {
        val items = if (tool.tool == Tool.MERGE) tool.items.take(1) else if (tool.tool == Tool.COMPARE) tool.items.takeLast(1) else tool.items.toList()
        val homes = items.map(::homeOf).distinct()
        return if (homes.size > 1) "Next to each original" else homes.firstOrNull()?.let { "Next to the original, ${it.name.ifEmpty { it.path }}" } ?: folder(items.firstOrNull()).let { listOfNotNull(it.parentFile?.name, it.name).joinToString(", ") }
    }

    /** The usual name, without its ending. */
    fun nameFor(tool: ToolTab, item: Item): String {
        val suffix = if (tool.tool == Tool.EDGES) (if (tool.clean) "without header" else if (tool.edges.texts.values.any { "[page]" in it }) "numbered" else "with header") else tool.tool.suffix
        return item.input.plainName + if (suffix.isEmpty()) "" else ", $suffix"
    }

    private fun endingFor(tool: ToolTab, item: Item): String = if (tool.tool == Tool.TEXT) (if (tool.headings) "md" else "txt") else if (!tool.tool.isPictures) "pdf" else {
        val job = tool.pictureJob
        (job?.kind ?: Images.kindOf(item.input.file.inputStream().use { it.readNBytes(32) }) ?: PictureKind.PNG).extension
    }

    private fun target(tool: ToolTab, item: Item): File {
        if (tool.applies) return File(temps, "step-${System.nanoTime()}.pdf")
        val folder = folder(item).apply { mkdirs() }
        val single = tool.items.size == 1 || tool.tool == Tool.MERGE || tool.tool == Tool.COMPARE
        return freeName(File(folder, (tidyName(tool.name.takeIf { single && !it.isNullOrBlank() } ?: nameFor(tool, item)).ifEmpty { "Folix" }) + "." + endingFor(tool, item)))
    }

    fun run(tool: ToolTab): Job? {
        if (tool.isBusy || tool.missing != null) return null
        if (tool.applies) return apply(tool)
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
                } else if (tool.tool == Tool.COMPARE) {
                    val new = tool.items.last()
                    val target = withContext(Dispatchers.IO) { target(tool, new) }
                    withContext(Dispatchers.IO) { Comparer.mark(new.input, target, tool.comparison!!.changes, going(tool, 0, 1)) }
                    note = "The new version, with ${if (tool.comparison!!.changes.size == 1) "1 change" else "${tool.comparison!!.changes.size} changes"} marked. Each mark says how it was before."
                    made += Made(target, null)
                } else if (tool.tool == Tool.WEB) {
                    val going = going(tool, 0, 1)
                    val (target, title) = withContext(Dispatchers.IO) {
                        val temp = File(temps, "web-${System.nanoTime()}.pdf")
                        val title = if (tool.fromHtml) {
                            val page = File(temps, "page-${System.nanoTime()}.html").apply { writeText(if (Regex("<html|<!doctype", RegexOption.IGNORE_CASE).containsMatchIn(tool.html)) tool.html else "<!doctype html><meta charset=utf-8><body style=\"font-family:Segoe UI,sans-serif\">${tool.html}</body>") }
                            folix.WebToPdf.ofHtml(page, temp, tool.paper, going)
                        } else folix.WebToPdf.ofPage(folix.WebToPdf.address(tool.address)!!, temp, tool.paper, going)
                        val target = freeName(File(folder(null).apply { mkdirs() }, tidyName(tool.name?.ifBlank { null } ?: title).ifEmpty { "Web page" } + ".pdf"))
                        folix.SafeSave.save(target) { temp.copyTo(it, overwrite = true) }
                        temp.delete()
                        target to title
                    }
                    made += Made(target, null)
                    if (title.isNotEmpty()) note = title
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

    /** Does it to the open PDF itself, and goes back to it. */
    private fun apply(tool: ToolTab): Job {
        val tab = tool.on!!
        val item = tool.items.single()
        tool.outcome = null
        return desk.scope.launch {
            if (tab.content !== tool.seen) {
                val answer = desk.choose("${tab.name} was changed meanwhile", "This tool still has it as it was before. If you apply it, those changes are gone, but you can undo it.", "Apply it", "Cancel")
                if (answer?.first != 0) return@launch
            }
            val last = tab.content.done.lastOrNull { it == Tool.SIGN.done || it == Tool.LOCK.done }
            if (last != null && !(last == Tool.LOCK.done && tool.tool == Tool.UNLOCK)) {
                val answer = if (last == Tool.SIGN.done) desk.choose("You have signed this PDF", "It is better to sign last, when nothing changes any more.", "Go on", "Cancel")
                else desk.choose("You have locked this PDF", "It stays locked with the same password. A second password for changing it has to be set again, so it is better to lock last.", "Go on", "Cancel")
                if (answer?.first != 0) return@launch
            }
            tool.going = 0f
            val store = desk.store
            if (tool.tool == Tool.EDGES && !tool.clean) store.change { it.copy(edges = tool.edges) }
            if (tool.tool == Tool.WATERMARK) store.change { it.copy(water = tool.water) }
            if (tool.tool == Tool.SIGN) store.change { it.copy(signer = tool.signer) }
            try {
                val before = item.size
                val (files, note) = one(tool, item, 0)
                val file = files.single()
                val password = when (tool.tool) { Tool.LOCK -> tool.password; Tool.UNLOCK -> null; else -> item.input.password }
                val done = when {
                    tool.tool == Tool.COMPRESS -> "Compressed, ${folix.ui.size(before)} to ${folix.ui.size(file.length())}"
                    tool.tool == Tool.EDGES -> if (tool.clean) "Header and footer removed" else "Header and footer added"
                    else -> tool.tool.done!!
                }
                desk.apply(tab, file, password, done)
                tool.isApplied = true
                val at = tool.page
                val same = tab.content.pages.size == item.pages
                rescueFile(tool).delete()
                open.remove(tool)
                if (desk.toolTab === tool) desk.show(tab)
                if (same) tab.go(at, jump = false)
                desk.message = listOfNotNull("$done.", note, "Not saved yet.").joinToString(" ")
                withContext(Dispatchers.IO) { tool.closeFiles() }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                tool.outcome = Outcome(emptyList(), listOf(e.message ?: "It did not work (${e.javaClass.simpleName})"))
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
            if (tool.tool == Tool.IMAGES) {
                val pages = (tool.chosen(item.pages) ?: throw java.io.IOException("It does not have these pages")).sorted()
                val folder = folder(item)
                val into = if (pages.size > 1) freeName(File(folder, tidyName(input.plainName + ", pictures"))) else folder
                val isNew = !into.exists()
                into.mkdirs()
                try { return@withContext Reading.pictures(input, pages, into, input.plainName, tool.kind ?: PictureKind.JPEG, tool.dots, tool.quality, going) to null } catch (e: Throwable) { if (isNew) into.delete(); throw e }
            }
            val target = target(tool, item)
            var note: String? = null
            when (tool.tool) {
                Tool.TEXT -> {
                    val pages = (tool.chosen(item.pages) ?: throw java.io.IOException("It does not have these pages")).sorted()
                    val text = Reading.text(input, pages, tool.headings, tool.between, tool.read, going)
                    if (text.words == 0) throw java.io.IOException(if (text.scans > 0) "There is only a picture of the text in it. Tick “Read scanned pages too”." else "There is no text in it")
                    target.writeText(text.text)
                    note = "${text.pages} ${if (text.pages == 1) "page" else "pages"}, ${text.words} words." + if (text.scans > 0) " ${text.scans} of them ${if (text.scans == 1) "is a picture and was" else "are pictures and were"} not read." else ""
                }
                Tool.OCR -> { val (pages, words) = Reading.searchable(input, target, tool.everyPage, going); note = if (pages == 0) "All of its pages have text already. Nothing was read." else "${if (pages == 1) "1 page" else "$pages pages"} read, $words words found." }
                Tool.EDIT -> tool.edit!!.save(target, going)
                Tool.REDACT -> { Redactor.redact(input, target, tool.boxes, going); note = "What was under the boxes is not in the new file. Send this one, not the original." }
                Tool.UNMARK -> { val count = Unmark.remove(input, target, tool.marks, going); note = if (count == 1) "Taken off 1 page." else "Taken off $count pages." }
                Tool.STUDIO -> folix.tools.studio.StudioWriter.write(input, target, tool.studio, going = going).let { note = if (it == 1) "1 side of paper." else "$it sides of paper." }
                Tool.REPAIR -> note = Fixer.repair(input, target, going).joinToString(" ")
                Tool.FLATTEN -> Fixer.flatten(input, target, tool.flat, going)
                Tool.INVERT -> Fixer.invert(input, target, going)
                Tool.GREY -> { val count = Grey.write(input, target, going); note = if (count == 0) "There were no colours in it." else if (count == 1) "1 page had colours." else "$count pages had colours." }
                Tool.STRAIGHT -> {
                    val all = (0 until item.pages).associateWith(tool::cornersOf).filter { !it.value.isWhole }
                    Straightener.write(input, target, all, going)
                    note = if (all.size == 1) "1 page straightened." else "${all.size} pages straightened."
                    if (all.size < item.pages) note += " The others stayed as they were."
                }
                Tool.HALVE -> note = "${item.pages} pages became ${Halver.write(input, target, tool.cuts, tool.otherFirst, going)}."
                Tool.DETAILS -> Fixer.describe(input, target, tool.about, going)
                Tool.CLEAN -> Fixer.clean(input, target, tool.cleaning, going)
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
            if (tool.tool == Tool.INVERT) Fixer.invert(input, out)
            else if (tool.tool == Tool.GREY) Grey.write(input, out)
            else if (tool.tool == Tool.STRAIGHT) Straightener.write(input, out, mapOf(0 to tool.cornersOf(page)))
            else if (tool.tool == Tool.FLATTEN) Fixer.flatten(input, out, tool.flat.copy(pictures = false))
            else if (tool.tool == Tool.UNMARK) Unmark.remove(input, out, tool.marks)
            else if (tool.tool == Tool.WATERMARK) { val mark = tool.waterFor(item.pages); Watermarks.write(input, out, mark.copy(pages = if (mark.pages == null || page in mark.pages) null else emptySet())) }
            else if (tool.clean) PdfHeaderFooter.clean(input, out)
            else { val chapters = chapters(item); PdfHeaderFooter.write(input, out, tool.edgesFor(item.input.plainName, item.pages)) { _, _ -> PageFacts(page, item.pages, chapterOn(chapters, page)) } }
            Source.open(out, item.input.password)
        } catch (e: Throwable) { out.delete(); throw e }
    }

    private val pages = HashMap<Pair<Item, Int>, File>()

    /** A sheet of the print studio as it would be printed. The caller closes it. */
    suspend fun sheet(tool: ToolTab, item: Item, sheet: Int): Source = withContext(Dispatchers.IO) {
        val out = File(temps, "sheet-${System.nanoTime()}.pdf")
        folix.tools.studio.StudioWriter.write(item.input, out, tool.studio, only = sheet)
        Source.open(out, item.input.password)
    }

    /** Finds the paper on every page, in the background, beginning with the one that is seen. */
    private fun lookAtScans(tool: ToolTab, item: Item) = background(item) { alive ->
        item.input.opened { document ->
            Pdfium.open(item.input.file, item.input.password).use { drawn ->
                val first = tool.page
                (0 until item.pages).sortedBy { if (it >= first) it - first else it + item.pages }.forEachIndexed { i, page ->
                    if (!alive() || item !in tool.items) return@use
                    val found = runCatching { Straightener.find(document, drawn, page) }.getOrNull()
                    desk.scope.launch { if (item in tool.items) { tool.found[page] = found; item.share = (i + 1f) / item.pages } }
                }
            }
        }
    }

    private fun lookForFolds(tool: ToolTab, item: Item) = background(item) { alive ->
        val wide = item.source!!.sizes.indices.filter { page -> item.source.sizes[page].let { Halver.isWide(it.width, it.height) } }
        desk.scope.launch { tool.cuts = wide.associateWith { Halving() }; if (wide.isNotEmpty() && tool.page !in wide) tool.page = wide.first() }
        Pdfium.open(item.input.file, item.input.password).use { drawn ->
            wide.forEachIndexed { i, page ->
                if (!alive() || item !in tool.items) return@use
                val at = runCatching { Halver.fold(drawn, page) }.getOrDefault(0.5f)
                desk.scope.launch { if (item in tool.items) { if (tool.cuts[page] == Halving()) tool.cuts += page to Halving(at); item.share = (i + 1f) / wide.size } }
            }
        }
    }

    private fun background(item: Item, look: (alive: () -> Boolean) -> Unit) {
        desk.scope.launch {
            item.share = 0f
            try { withContext(Dispatchers.IO) { val scope = this; look { scope.isActive } } } catch (e: CancellationException) { throw e } catch (e: Throwable) { item.problem = e.message } finally { desk.scope.launch { item.share = null } }
        }
    }

    private var comparing: Job? = null
    fun compare(tool: ToolTab) {
        comparing?.cancel()
        tool.comparison = null
        tool.change = 0
        val (old, new) = if (tool.items.size == 2) tool.items[0] to tool.items[1] else return
        comparing = desk.scope.launch {
            tool.problem = null
            new.share = 0f
            try {
                tool.comparison = withContext(Dispatchers.IO) { val scope = this; Comparer.compare(old.source!!.document, new.source!!.document, Going(alive = { scope.isActive }) { new.share = it }) }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { tool.problem = e.message ?: "These two cannot be compared" } finally { new.share = null }
        }
    }

    fun swap(tool: ToolTab) { if (tool.items.size == 2) { tool.items.add(tool.items.removeAt(0)); compare(tool) } }

    /** Looks for what repeats, in the background. */
    private fun look(tool: ToolTab, item: Item) {
        desk.scope.launch {
            item.share = 0f
            try {
                val found = withContext(Dispatchers.IO) { val scope = this; Unmark.find(item.input, going = Going(alive = { scope.isActive && item in tool.items }) { item.share = it }) }
                if (item in tool.items) { tool.finding = found; found.items.firstOrNull { Unmark.isWorthy(it, found.looked) }?.let { first -> if (tool.page !in first.pages) tool.page = first.pages.min() } }
            } catch (e: CancellationException) { /* The file was taken out. */ } catch (e: Throwable) { item.problem = e.message } finally { item.share = null }
        }
    }

    /** Everything on one page that could be taken off, whether it repeats or not. */
    suspend fun marksOn(item: Item, page: Int): List<Repeated> = withContext(Dispatchers.IO) {
        val plain = synchronized(pages) { pages[item to page] } ?: Splitter.split(item.input, listOf(Piece("page-${System.nanoTime()}", listOf(page))), temps).single().also { synchronized(pages) { pages[item to page] = it } }
        Unmark.find(Input(plain, password = item.input.password)).items
    }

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
