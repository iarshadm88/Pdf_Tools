package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import folix.desk.*
import folix.tools.*
import java.io.File
import kotlin.math.roundToInt

private val INKS = listOf("Black" to 0x000000, "Grey" to 0x5F6368, "Blue" to 0x1B3FE0, "Red" to 0xB3261E, "Green" to 0x1E7B34)

@Composable
private fun Part(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) { if (title != null) Words(title, weight = FontWeight.SemiBold); content() }

/** One of several, each with a word about it. */
@Composable
internal fun Option(title: String, note: String?, on: Boolean, onChoose: () -> Unit) {
    val colours = LocalColours.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) colours.hover else Color.Transparent).pressable(role = Role.RadioButton, onClick = onChoose).semantics { selected = on }.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(16.dp).border(if (on) 5.dp else 1.5.dp, if (on) colours.accentLine else colours.muted, androidx.compose.foundation.shape.CircleShape))
        Column(Modifier.weight(1f)) { Words(title, weight = FontWeight.SemiBold); if (note != null) Words(note, color = colours.muted, lines = 2) }
    }
}

@Composable
private fun Range(title: String, value: String, share: Float, onChange: (Float) -> Unit) = Part {
    Row(verticalAlignment = Alignment.CenterVertically) { Words(title, Modifier.weight(1f), weight = FontWeight.SemiBold); Words(value, color = LocalColours.current.muted) }
    Slide(share, title, Modifier.fillMaxWidth(), onChange = onChange)
}

@Composable
private fun Ink(desk: Desk, chosen: Int, onChoose: (Int) -> Unit) = Row { INKS.forEach { (name, color) -> InkDot(name, color or -0x1000000, chosen == color) { onChoose(color) } }; AnyColour(desk, chosen, INKS.none { it.second == chosen }, onChoose = onChoose) }

@Composable
private fun WhichPages(tool: ToolTab, kinds: List<Pair<Pages, String>>) = Part("Pages") {
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow { kinds.forEach { (value, text) -> Press(text, if (tool.which == value) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { tool.which = value } } }
    if (tool.which == Pages.SOME) Field(tool.some, { tool.some = it }, "1-3, 7, 10-12", Modifier.fillMaxWidth())
}

@Composable
fun ToolSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    if (tool.tool == Tool.WEB) return MoreSettings(desk, tool)
    if (tool.items.isEmpty()) return Words(
        when (tool.tool) {
            Tool.MERGE -> "Joins PDFs and pictures into one PDF, in the order you choose."
            Tool.SPLIT -> "Takes a PDF apart: page by page, at certain pages, or at its chapters."
            Tool.CROP -> "Cuts off the edges of pages, or keeps just one part."
            Tool.COMPRESS -> "Makes PDFs smaller. You see the real size and the real pages before anything is saved."
            Tool.SIGN -> "Puts your signature on a page. It is a picture of it, not a digital certificate."
            Tool.FORM -> "Fills in a form right on its pages."
            Tool.EDGES -> "Puts page numbers, words, dates or a logo at the edges of pages."
            Tool.LOCK -> "Asks for a password whenever the PDF is opened."
            Tool.UNLOCK -> "Makes a copy that opens without a password. You need the password once."
            Tool.WATERMARK -> "Puts words or a picture across pages."
            Tool.PICTURE_COMPRESS -> "Makes pictures take up less room."
            Tool.PICTURE_RESIZE -> "Gives pictures another size."
            Tool.PICTURE_CONVERT -> "Turns pictures into JPG, PNG or WebP."
            Tool.EDIT -> "Changes the words of a PDF right on its page."
            Tool.REDACT -> "Blacks out names, numbers or anything else, so that nobody can get it back."
            Tool.UNMARK -> "Finds text, pictures and links that repeat on the pages, and takes off what you choose."
            Tool.OCR -> "Makes scans and photos of pages searchable."
            Tool.TEXT -> "Saves the words of a PDF as a text file."
            Tool.IMAGES -> "Saves pages as pictures."
            Tool.WEB, Tool.PICTURE -> ""
            Tool.STUDIO -> "Lays pages out for paper: several on a sheet, booklets, cards and more."
            Tool.REPAIR -> "Tries to save a PDF that is damaged."
            Tool.FLATTEN -> "Makes marks and form fields a fixed part of the page."
            Tool.INVERT -> "Swaps light and dark."
            Tool.GREY -> "Turns every colour into a shade of grey, for printing without coloured ink."
            Tool.STRAIGHT -> "Turns crooked scans level, and cuts off the lid, the table and dark borders around the paper."
            Tool.HALVE -> "Cuts pages in two, such as scans of an open book."
            Tool.COMPARE -> "Shows what is different in two versions of a PDF."
            Tool.DETAILS -> "Shows and changes what a PDF says about itself."
            Tool.CLEAN -> "Takes out what a PDF tells about you: author, dates, apps."
            Tool.PICTURE_DETAILS -> "Takes out what pictures say about you: the place, the camera, the date."
        }, color = colours.muted, lines = 4
    )
    when (tool.tool) {
        Tool.MERGE -> { val count = tool.items.sumOf { it.pages }; Words(if (count == 1) "1 page" else "$count pages", size = 28, weight = FontWeight.Bold); Words("Pictures get a page each. Contents lists and forms come along.", color = colours.muted, lines = 3) }
        Tool.SPLIT -> SplitSettings(desk, tool)
        Tool.COMPRESS -> CompressSettings(tool)
        Tool.WATERMARK -> WaterSettings(desk, tool)
        Tool.EDGES -> EdgeSettings(desk, tool)
        Tool.LOCK -> LockSettings(tool)
        Tool.UNLOCK -> Words("The copy opens without a password, and everything is allowed in it: printing, copying and changing.", color = colours.muted, lines = 4)
        Tool.CROP -> CropSettings(desk, tool)
        Tool.SIGN -> SignSettings(desk, tool)
        Tool.FORM -> FormSettings(desk, tool)
        Tool.PICTURE_COMPRESS, Tool.PICTURE_RESIZE, Tool.PICTURE_CONVERT, Tool.PICTURE_DETAILS -> PictureSettings(tool)
        else -> MoreSettings(desk, tool)
    }
}

@Composable
private fun SplitSettings(desk: Desk, tool: ToolTab) {
    Part { CutKind.entries.forEach { kind -> Option(kind.title, null, tool.cut == kind) { tool.cut = kind } } }
    when (tool.cut) {
        CutKind.EVERY -> Part("Pages in each PDF") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconPress(LightboxIcons.Minus, "One page less", width = 32.dp, height = 32.dp, sign = 14.dp, enabled = tool.every > 1) { tool.every-- }
                Words("${tool.every}", Modifier.width(36.dp), weight = FontWeight.SemiBold, align = androidx.compose.ui.text.style.TextAlign.Center)
                IconPress(LightboxIcons.Plus, "One page more", width = 32.dp, height = 32.dp, sign = 14.dp) { tool.every++ }
            }
        }
        CutKind.RANGES -> Part("One PDF for each of these") { Field(tool.ranges, { tool.ranges = it }, "1-3, 4-10, 11", Modifier.fillMaxWidth()) }
        CutKind.SOME -> Part("Pages") {
            Field(tool.ranges, { tool.ranges = it }, "1-3, 7, 10-12", Modifier.fillMaxWidth())
            val count = tool.current?.pages ?: 0
            Row {
                Press("Odd", height = 28.dp) { tool.ranges = folix.doc.PageRanges.format((1..count step 2).toList()) }
                Press("Even", height = 28.dp, enabled = count > 1) { tool.ranges = folix.doc.PageRanges.format((2..count step 2).toList()) }
                Press("None", height = 28.dp) { tool.ranges = "" }
            }
            Words("Or click the pages you want.", color = LocalColours.current.muted)
        }
        else -> Unit
    }
}

@Composable
private fun CompressSettings(tool: ToolTab) {
    val colours = LocalColours.current
    val ready = tool.items.mapNotNull { item -> item.ready?.takeIf { it.how == tool.shrink }?.let { item to it } }
    val isDone = ready.size == tool.items.size
    Part {
        Words(if (isDone) size(ready.sumOf { it.second.size }) else "…", size = 34, weight = FontWeight.Bold)
        val before = tool.items.sumOf { it.size }
        val after = ready.sumOf { it.second.size }
        Words(if (!isDone) "Working it out. ${size(before)} now." else if (after < before) "${100 - after * 100 / before}% smaller than ${size(before)}" else "It does not get smaller than ${size(before)}", color = colours.muted, lines = 2)
    }
    Part("How small") {
        Smallness.entries.forEach { level -> Option(level.title, level.note, tool.level == level) { tool.level = level } }
        Option("Under a size", "As good as it can be below it", tool.level == null) { tool.level = null }
        if (tool.level == null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Field(tool.target, { tool.target = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(7) }, "Largest size", Modifier.weight(1f))
            Choose(listOf(true to "MB", false to "KB"), tool.inMb) { tool.inMb = it }
        }
    }
    Column {
        Tick("Keep text sharp", tool.keepText) { tool.keepText = it }
        if (!tool.keepText) Words("Every page becomes a picture. That helps with crowded drawings. Words can still be found, but forms and links are gone.", Modifier.padding(start = 34.dp), colours.muted, lines = 5)
        Tick("Make pictures black and white", tool.grey) { tool.grey = it }
    }
}

@Composable
private fun LockSettings(tool: ToolTab) {
    val colours = LocalColours.current
    Part("Password") {
        Field(tool.password, { tool.password = it }, "Password", Modifier.fillMaxWidth(), LightboxIcons.Lock, secret = true)
        Field(tool.again, { tool.again = it }, "The same again", Modifier.fillMaxWidth(), LightboxIcons.Lock, secret = true)
        Words("Folix does not keep it. If you forget it, the locked copy cannot be opened again.", color = colours.muted, lines = 3)
    }
    Column {
        Words("Whoever opens it may", Modifier.padding(bottom = 3.dp), weight = FontWeight.SemiBold)
        Tick("Print", tool.rights.print) { tool.rights = tool.rights.copy(print = it) }
        Tick("Copy text", tool.rights.copy) { tool.rights = tool.rights.copy(copy = it) }
        Tick("Change it", tool.rights.edit) { tool.rights = tool.rights.copy(edit = it) }
        Tick("Add notes and fill in forms", tool.rights.notes) { tool.rights = tool.rights.copy(notes = it) }
    }
    if (!tool.rights.isAll) Part("Password for everything else") {
        Field(tool.master, { tool.master = it }, "Can stay empty", Modifier.fillMaxWidth(), LightboxIcons.Lock, secret = true)
        Words("PDF apps are asked to follow these rules, and most do. They are not as strong as the password itself.", color = colours.muted, lines = 4)
    }
}

@Composable
private fun WaterSettings(desk: Desk, tool: ToolTab) {
    val water = tool.water
    val isPicture = water.picture != null
    Part {
        Choose(listOf(false to "Words", true to "Picture"), isPicture) { if (it) desk.pickFor("Choose a picture") { file -> tool.water = tool.water.copy(picture = file.path) } else tool.water = water.copy(picture = null) }
        if (isPicture) Row(verticalAlignment = Alignment.CenterVertically) { Words(File(water.picture!!).name, Modifier.weight(1f)); Press("Another", height = 28.dp) { desk.pickFor("Choose a picture") { file -> tool.water = tool.water.copy(picture = file.path) } } }
        else Field(water.text, { tool.water = water.copy(text = it) }, "Words", Modifier.fillMaxWidth())
    }
    if (!isPicture) Part("Font") { FontChoice(desk, water.font) { tool.water = tool.water.copy(font = it) }; Tick("Bold", water.bold) { tool.water = tool.water.copy(bold = it) } }
    if (!isPicture) Part("Colour") { Ink(desk, water.color) { tool.water = tool.water.copy(color = it) } }
    if (isPicture) Range("Width", "${water.width.roundToInt()} points", (water.width - 40) / 560) { tool.water = tool.water.copy(width = 40 + (it * 56).roundToInt() * 10f) }
    else Range("Size", "${water.size.roundToInt()}", (water.size - 10) / 140) { tool.water = tool.water.copy(size = 10f + (it * 140).roundToInt()) }
    Range("Turned", "${water.turn.roundToInt()}°", (water.turn + 90) / 180) { tool.water = tool.water.copy(turn = -90f + (it * 36).roundToInt() * 5) }
    Range("How strong", "${(water.strength * 100).roundToInt()}%", (water.strength - 0.05f) / 0.95f) { tool.water = tool.water.copy(strength = 0.05f + (it * 19).roundToInt() * 0.05f) }
    Pick("Where", WaterSpot.entries.map { it.name to it.title }, water.spot) { tool.water = water.copy(spot = it) }
    WhichPages(tool, listOf(Pages.ALL to "All", Pages.NOT_FIRST to "Not the first", Pages.SOME to "Some"))
}

private fun nameOf(spot: EdgeSpot) = (if (spot.isTop) "Header, " else "Footer, ") + listOf("left", "middle", "right")[spot.column]

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EdgeSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    val edges = tool.edges
    fun change(how: (folix.desk.EdgeSettings) -> folix.desk.EdgeSettings) { tool.edges = how(tool.edges) }
    val had = remember(tool.items.toList()) { mutableStateOf(false) }
    LaunchedEffect(tool.items.toList()) { had.value = desk.hasEdges(tool.items) }
    if (had.value || tool.clean) Part {
        Words("Folix has put a header or footer in before. The new one takes its place.", color = colours.muted, lines = 3)
        Tick("Only take the old one out", tool.clean) { tool.clean = it }
    }
    if (tool.clean) return
    // The page in small, with its six places.
    Part {
        for (top in listOf(true, false)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            EdgeSpot.entries.filter { it.isTop == top }.forEach { spot ->
                val on = tool.spot == spot
                val text = edges.texts[spot.name].orEmpty()
                val logo = edges.logo != null && edges.logoSpot == spot.name
                Box(Modifier.weight(1f).border(if (on) 2.dp else 1.dp, if (on) colours.accentLine else colours.line, RoundedCornerShape(8.dp)).pressable { tool.spot = spot }.height(40.dp).padding(horizontal = 6.dp).semantics { contentDescription = nameOf(spot); selected = on }, Alignment.Center) {
                    if (logo && text.isEmpty()) Sign(LightboxIcons.Image, 16.dp) else Words(text.ifEmpty { "Empty" }, color = if (text.isEmpty()) colours.muted else colours.ink)
                }
            }
        }
    }
    val text = edges.texts[tool.spot.name].orEmpty()
    fun type(text: String) = change { it.copy(texts = it.texts + (tool.spot.name to text)) }
    Part(nameOf(tool.spot)) {
        Field(text, ::type, "Type, or add a part", Modifier.fillMaxWidth()) { if (text.isNotEmpty()) IconPress(LightboxIcons.Close, "Empty it", width = 24.dp, height = 24.dp, sign = 11.dp) { type("") } }
        FlowRow { listOf(PdfHeaderFooter.PAGE to "Page number", PdfHeaderFooter.PAGES to "Total pages", PdfHeaderFooter.DATE to "Date", PdfHeaderFooter.FILE to "File name", PdfHeaderFooter.CHAPTER to "Chapter").forEach { (part, name) ->
            Press(name, icon = LightboxIcons.Plus, height = 28.dp) { type(if (text.isEmpty() || text.endsWith(" ")) text + part else "$text $part") }
        } }
        Words("Ready-made", color = colours.muted)
        FlowRow { listOf("[page]" to "3", "Page [page] of [pages]" to "Page 3 of 9", "- [page] -" to "- 3 -", "[page] / [pages]" to "3 / 9").forEach { (part, name) -> Press(name, height = 28.dp) { type(part) } } }
    }
    Part("Logo") {
        if (edges.logo == null) Press("Add a logo", icon = LightboxIcons.Image, height = 32.dp) { desk.pickFor("Choose a logo") { file -> change { it.copy(logo = file.path, logoSpot = tool.spot.name) } } }
        else {
            Words(File(edges.logo).name + if (File(edges.logo).exists()) "" else " is not there any more", color = colours.muted)
            Row { if (edges.logoSpot != tool.spot.name) Press("Put it here", height = 28.dp) { change { it.copy(logoSpot = tool.spot.name) } }; Press("Another", height = 28.dp) { desk.pickFor("Choose a logo") { file -> change { it.copy(logo = file.path) } } }; Press("Take it out", height = 28.dp) { change { it.copy(logo = null) } } }
            Range("Logo height", "${(edges.logoHeight * 25.4f / 72).roundToInt()} mm", (edges.logoHeight - 11.34f) / 102) { share -> change { it.copy(logoHeight = (4 + (share * 36).roundToInt()) * 72 / 25.4f) } }
        }
    }
    Part("Look") {
        FontChoice(desk, edges.font) { font -> change { it.copy(font = font) } }
        Ink(desk, edges.color) { color -> change { it.copy(color = color) } }
        Range("Size", "${edges.size.roundToInt()}", (edges.size - 6) / 18) { share -> change { it.copy(size = 6f + (share * 18).roundToInt()) } }
        Range("From the edge", "${(edges.edge * 25.4f / 72).roundToInt()} mm", (edges.edge * 25.4f / 72 - 3) / 27) { share -> change { it.copy(edge = (3 + (share * 27).roundToInt()) * 72 / 25.4f) } }
        Tick("Bold", edges.bold) { on -> change { it.copy(bold = on) } }
        Tick("Thin line", edges.line) { on -> change { it.copy(line = on) } }
        Tick("Make room for it", edges.room) { on -> change { it.copy(room = on) } }
        if (edges.room) Words("Pages become a little taller. Nothing on them moves.", Modifier.padding(start = 34.dp), colours.muted, lines = 2)
        Tick("Swap left and right on even pages", edges.mirror) { on -> change { it.copy(mirror = on) } }
    }
    WhichPages(tool, listOf(Pages.ALL to "All", Pages.NOT_FIRST to "Not the first", Pages.SOME to "Some"))
    if (edges.texts.values.any { PdfHeaderFooter.PAGE in it || PdfHeaderFooter.PAGES in it }) Part("Page numbers") {
        Choose(listOf("DIGITS" to "1, 2, 3", "ROMAN" to "i, ii, iii", "LETTERS" to "A, B, C"), edges.style) { style -> change { it.copy(style = style) } }
        Row(verticalAlignment = Alignment.CenterVertically) { Words("Start with", Modifier.weight(1f)); Field(tool.first, { tool.first = it.filter(Char::isDigit).take(5) }, "1", Modifier.width(80.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CropSettings(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    val crop = tool.crop ?: return
    LaunchedEffect(tool.page) { crop.page = tool.page }
    Press("Fit to the content", icon = LightboxIcons.Crop, height = 32.dp, enabled = !tool.isBusy) { desk.tools.fit(tool) }
    Part("Pages to crop") {
        Choose(listOf(CropWhich.ALL to "All", CropWhich.THIS to "This page", CropWhich.SOME to "Some"), crop.which) { crop.which = it }
        if (crop.which == CropWhich.SOME) Field(crop.some, { crop.some = it }, "1-3, 7, 10-12", Modifier.fillMaxWidth())
    }
    if (crop.pageCount > 1) Part("Frame") {
        FlowRow { listOf(CropShare.SAME to "Same on all", CropShare.SIDES to "Odd and even apart", CropShare.EACH to "One for each").forEach { (value, text) -> Press(text, if (crop.share == value) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { crop.share = value } } }
        when (crop.share) {
            CropShare.SAME -> Unit
            CropShare.SIDES -> Words(if (tool.page % 2 == 0) "This frame is for pages 1, 3, 5 and so on. Go to the next page to set the other." else "This frame is for pages 2, 4, 6 and so on. Go to the next page to set the other.", color = colours.muted, lines = 3)
            CropShare.EACH -> Words("Every page has a frame of its own. Go through the pages to set them.", color = colours.muted, lines = 3)
        }
    }
    Part("Shape") {
        FlowRow { listOf(CropShape.FREE to "Any", CropShape.PAGE to "Like the page", CropShape.A4 to "Like A4", CropShape.SQUARE to "Square", CropShape.OWN to "Exact size").forEach { (value, text) -> Press(text, if (crop.shape == value) Kind.CHOSEN else Kind.PLAIN, height = 32.dp) { crop.shape = value } } }
        if (crop.shape == CropShape.OWN) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(crop.ownWidth, { crop.ownWidth = it }, "Width in mm", Modifier.weight(1f)); Words("by"); Field(crop.ownHeight, { crop.ownHeight = it }, "Height in mm", Modifier.weight(1f)); Words("mm")
        }
    }
    Part {
        Tick("Delete what is cut off", crop.forGood) { crop.forGood = it }
        Words(if (crop.forGood) "It is gone for good. Pages with something in that part become pictures, a little less sharp when enlarged." else "The edges are only hidden. Anyone with a PDF editor can bring them back.", Modifier.padding(start = 34.dp), colours.muted, lines = 5)
    }
    if (tool.hidden.isNotEmpty()) Part("Cropped before") { Words(if (tool.hidden.size == 1) "One page has hidden edges." else "${tool.hidden.size} pages have hidden edges.", color = colours.muted); Press("Bring the edges back", height = 32.dp, enabled = !tool.isBusy) { desk.tools.uncover(tool) } }
}

@Composable
private fun PictureSettings(tool: ToolTab) {
    val colours = LocalColours.current
    if (tool.tool == Tool.PICTURE_DETAILS) Words("Cameras and apps leave notes in pictures: where they were taken, when, and with what. The picture itself stays the same, dot for dot, unless you choose another kind.", color = colours.muted, lines = 6)
    if (tool.tool == Tool.PICTURE_RESIZE) Part("At most") {
        listOf(1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160).forEach { (w, h) -> Option("$w × $h", null, tool.width == "$w" && tool.height == "$h") { tool.width = "$w"; tool.height = "$h" } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(tool.width, { tool.width = it.filter(Char::isDigit).take(5) }, "Width", Modifier.weight(1f)); Words("×"); Field(tool.height, { tool.height = it.filter(Char::isDigit).take(5) }, "Height", Modifier.weight(1f))
        }
        Tick("Keep the shape", tool.keepShape) { tool.keepShape = it }
        if (tool.keepShape) Words("Pictures are never made larger than they are.", Modifier.padding(start = 34.dp), colours.muted, lines = 2)
    }
    Part("Kind") {
        val same = if (tool.tool == Tool.PICTURE_CONVERT) emptyList() else listOf<Pair<PictureKind?, String>>(null to "As it is")
        Choose(same + PictureKind.entries.map { it to it.title }, if (tool.tool == Tool.PICTURE_CONVERT) tool.kind ?: PictureKind.JPEG else tool.kind) { tool.kind = it }
    }
    if ((tool.tool == Tool.PICTURE_COMPRESS || tool.tool == Tool.PICTURE_CONVERT) && tool.kind != PictureKind.PNG) {
        Range("Quality", "${tool.quality}%", (tool.quality - 10) / 90f) { tool.quality = 10 + (it * 18).roundToInt() * 5 }
        if (tool.tool == Tool.PICTURE_COMPRESS && tool.kind == null) Words("PNG pictures do not get smaller this way. WebP helps with them.", color = colours.muted, lines = 2)
    }
}
