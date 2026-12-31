package folix.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import folix.desk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/** What the list on the home page shows. */
internal sealed interface Shelf {
    object Recents : Shelf
    object Pinned : Shelf
    object Made : Shelf
    data class Folder(val path: String) : Shelf
}

internal class Entry(val file: File, val opened: Long, val size: Long, val pinned: Boolean, val recent: Recent?)

private fun Recent.entry() = Entry(file, opened, size, pinned, this)

/** What the home page shows and how far down, kept while something else is in front. */
class HomeLook {
    internal var shelf by mutableStateOf<Shelf>(Shelf.Recents); private set
    internal var words by mutableStateOf(""); private set
    internal var entries by mutableStateOf(emptyList<Entry>())
    /** The shelf and the words that [entries] are for, also when the search was not over yet. */
    internal var foundFor: Pair<Shelf, String>? = null
    /** Whether all of them were found. */
    internal var complete = false
    /** Another list begins at its top. */
    internal var list by mutableStateOf(LazyListState()); private set
    internal val folders = ScrollState(0)
    internal val tools = ScrollState(0)

    internal fun show(next: Shelf) { if (next != shelf) { shelf = next; list = LazyListState() } }
    internal fun search(next: String) { if (next != words) { words = next; list = LazyListState() } }
}

@Composable
fun Home(desk: Desk, look: HomeLook) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val colours = LocalColours.current
    val big = maxWidth > 1500.dp
    val shelf = look.shelf
    val words = look.words
    val entries = look.entries
    val recents = desk.store.settings.recents.filter { !it.left }
    LaunchedEffect(shelf, words, desk.store.settings.recents, desk.filesChanged) {
        look.complete = false
        val wanted = words.trim().lowercase()
        if (wanted.isNotEmpty()) delay(200)
        val first = when (val now = shelf) {
            Shelf.Recents -> recents
            Shelf.Pinned -> recents.filter { it.pinned }
            Shelf.Made -> desk.store.settings.recents.filter { it.made }
            is Shelf.Folder -> emptyList()
        }.map { it.entry() }
        if (wanted.isEmpty() && shelf !is Shelf.Folder) look.entries = first.sortedWith(compareByDescending<Entry> { it.pinned && shelf == Shelf.Recents }.thenByDescending { it.opened })
        val folder = shelf as? Shelf.Folder
        // Looking again must not make the list shorter meanwhile, or it loses its place.
        val again = look.foundFor == shelf to wanted
        look.foundFor = shelf to wanted
        if (wanted.isEmpty() && folder == null) { look.complete = true; return@LaunchedEffect }
        if (!again && folder != null) look.entries = emptyList()
        val known = desk.store.settings.recents.associateBy { it.path }
        withContext(Dispatchers.IO) {
            val found = mutableListOf<Entry>()
            val places = if (folder != null) listOf(File(folder.path)) else folders(desk.store.settings).map(::File)
            fun publish() { look.entries = found.sortedByDescending { it.opened }.toList() }
            if (wanted.isNotEmpty() && folder == null) found += known.values.filter { wanted in it.name.lowercase() && !it.left }.map { it.entry() }
            val seen = found.map { it.file.path }.toHashSet()
            places.forEach { place ->
                place.walkTopDown().maxDepth(if (folder != null && wanted.isEmpty()) 1 else 9).onEnter { ensureActive(); !it.name.startsWith(".") && it.name != "AppData" && it.name != "node_modules" }.forEach { file ->
                    if (file.isFile && file.extension.equals("pdf", true) && (wanted.isEmpty() || wanted in file.name.lowercase()) && seen.add(file.path)) {
                        val recent = known[file.path]
                        found += Entry(file, file.lastModified(), file.length(), recent?.pinned == true, recent)
                        if (found.size % 50 == 0 && (!again || found.size > look.entries.size)) publish()
                    }
                }
            }
            publish()
        }
        look.complete = true
    }
    Row(Modifier.fillMaxSize()) {
        // Where to look.
        Column(Modifier.width(216.dp).fillMaxHeight().padding(12.dp, 20.dp, 12.dp, 12.dp), Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().pressable(Kind.MAIN) { desk.pickAndOpen() }.height(42.dp).padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Words("Open", color = Color.White, weight = FontWeight.SemiBold, size = 14); Words("Ctrl O", color = Color.White) }
            Spacer(Modifier.height(14.dp))
            Place(LightboxIcons.Document, "Recent", recents.size, shelf == Shelf.Recents) { look.show(Shelf.Recents) }
            Place(LightboxIcons.Pin, "Pinned", recents.count { it.pinned }, shelf == Shelf.Pinned) { look.show(Shelf.Pinned) }
            Place(LightboxIcons.Check, "Made by Folix", desk.store.settings.recents.count { it.made }, shelf == Shelf.Made) { look.show(Shelf.Made) }
            Words("Folders", Modifier.padding(start = 10.dp, top = 18.dp, bottom = 4.dp), colours.muted, FontWeight.SemiBold)
            Column(Modifier.weight(1f).verticalScroll(look.folders), Arrangement.spacedBy(2.dp)) {
                folders(desk.store.settings).forEach { path ->
                    val own = path in desk.store.settings.folders
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Place(LightboxIcons.Folder, File(path).name, null, shelf == Shelf.Folder(path)) { look.show(Shelf.Folder(path)) } }
                        if (own) IconPress(LightboxIcons.Close, "Take ${File(path).name} off this list", width = 26.dp, height = 26.dp, sign = 11.dp) { desk.store.change { it.copy(folders = it.folders - path) }; look.show(Shelf.Recents) }
                    }
                }
                Place(LightboxIcons.Plus, "Add a folder", null, false) { desk.addFolder() }
            }
            Place(LightboxIcons.Settings, "Settings", null, false) { desk.settingsOpen = true }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = if (big) 32.dp else 20.dp, end = if (big) 32.dp else 20.dp, top = 20.dp)) {
            val reading = recents.filter { it.pages > 1 && it.page > 0 && it.page < it.pages - 1 }.sortedWith(compareByDescending<Recent> { it.pinned }.thenByDescending { it.opened })
            val strip = shelf == Shelf.Recents && words.isBlank() && reading.isNotEmpty() && this@BoxWithConstraints.maxHeight > 620.dp
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Words(if (strip) "Keep reading" else when (val now = shelf) { Shelf.Recents -> "Recent"; Shelf.Pinned -> "Pinned"; Shelf.Made -> "Made by Folix"; is Shelf.Folder -> File(now.path).name }, Modifier.weight(1f), size = 22, weight = FontWeight.Bold)
                Field(words, look::search, "Search your PDFs", Modifier.width(if (big) 360.dp else 260.dp), LightboxIcons.Search, back = colours.surface) { if (words.isNotEmpty()) IconPress(LightboxIcons.Close, "Clear", width = 24.dp, height = 24.dp, sign = 11.dp) { look.search("") } }
            }
            if (desk.lastSession.isNotEmpty()) LastSession(desk)
            if (strip) KeepReading(desk, reading, if (big) 7 else 4)
            FileTable(desk, entries, look.list, Modifier.weight(1f), if (words.isNotBlank()) "No PDF of that name was found in your folders." else when (shelf) {
                Shelf.Recents -> "PDFs you open show up here. Drop one anywhere in this window to begin."
                Shelf.Pinned -> "Right-click a file to pin it. Pinned files stay here."
                Shelf.Made -> "Files that Folix saves for you show up here."
                is Shelf.Folder -> "There are no PDFs in this folder."
            })
        }
        if (this@BoxWithConstraints.maxWidth > 1000.dp) Column(Modifier.width(324.dp * (1 + (desk.store.settings.letters - 1) * 0.8f)).fillMaxHeight().background(colours.surface).padding(12.dp, 20.dp, 12.dp, 12.dp)) { ToolList(desk, null, scroll = look.tools) }
    }
}

private fun folders(settings: Settings): List<String> {
    val home = System.getProperty("user.home")
    // OneDrive likes to move these.
    val drive = System.getenv("OneDrive")
    return listOf("Desktop", "Documents", "Downloads").mapNotNull { name -> listOfNotNull(drive?.let { "$it${File.separator}$name" }, "$home${File.separator}$name").firstOrNull { File(it).isDirectory } } + settings.folders
}

@Composable
private fun Place(icon: ImageVector, text: String, count: Int?, on: Boolean, onClick: () -> Unit) {
    val ink = if (on) LocalColours.current.surface else LocalColours.current.ink
    Row(Modifier.fillMaxWidth().pressable(if (on) Kind.CHOSEN else Kind.PLAIN, onClick = onClick).height(36.dp).padding(horizontal = 10.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
        Sign(icon, color = ink)
        Words(text, Modifier.weight(1f), ink, if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (count != null && count > 0) Words("$count", color = ink.copy(alpha = 0.75f))
    }
}

@Composable
private fun Cover(desk: Desk, recent: Recent, width: Dp) {
    val picture by produceState<ImageBitmap?>(null, recent.path, recent.size) {
        withContext(Dispatchers.IO) { repeat(12) { runCatching { ImageIO.read(desk.store.cover(recent)) }.getOrNull()?.let { value = it.toComposeImageBitmap(); return@withContext }; delay(400) } }
    }
    Box(Modifier.size(width, width * 1.414f).clip(RoundedCornerShape(3.dp)).background(if (picture == null) LocalColours.current.surface else Color.White), Alignment.Center) {
        val image = picture
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Sign(if (recent.locked) LightboxIcons.Lock else LightboxIcons.Document, 28.dp, LocalColours.current.muted)
    }
}

/** The way back to what was open when Folix was closed. */
@Composable
private fun LastSession(desk: Desk) = Row(
    Modifier.fillMaxWidth().padding(bottom = 18.dp).background(LocalColours.current.surface, RoundedCornerShape(10.dp)).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically
) {
    val files = desk.lastSession
    Column(Modifier.weight(1f)) {
        Words(if (files.size == 1) "One PDF was open last time" else "${files.size} PDFs were open last time", weight = FontWeight.SemiBold)
        Words(files.joinToString(", ") { File(it).name.removeSuffix(".pdf") }, color = LocalColours.current.muted)
    }
    Press(if (files.size == 1) "Open it again" else "Open them again", Kind.MAIN) { desk.openLastSession() }
    IconPress(LightboxIcons.Close, "Not now", width = 32.dp, height = 32.dp, sign = 12.dp) { desk.lastSession = emptyList() }
}

@Composable
private fun KeepReading(desk: Desk, reading: List<Recent>, most: Int) = BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
    val gap = if (most > 4) 24.dp else 18.dp
    val width = minOf((maxWidth - gap * (most - 1)) / most, 190.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        reading.take(most).forEach { recent ->
            var menu by remember { mutableStateOf<Offset?>(null) }
            Box {
                Column(Modifier.width(width).onRightClick(recent) { menu = it }.pressable(radius = 4.dp) { desk.open(recent.file) }) {
                    Cover(desk, recent, width)
                    Box(Modifier.padding(top = 9.dp, bottom = 8.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(LocalColours.current.line)) { Box(Modifier.fillMaxWidth((recent.page + 1f) / recent.pages).height(3.dp).background(LocalColours.current.accentLine)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Words(recent.name.removeSuffix(".pdf"), Modifier.weight(1f, false), weight = FontWeight.SemiBold)
                        if (recent.pinned) Sign(LightboxIcons.Pinned, 13.dp, LocalColours.current.accentLine)
                    }
                    Words("Page ${recent.page + 1} of ${recent.pages}", color = LocalColours.current.muted)
                }
                menu?.let { FileMenu(desk, recent.entry(), it) { menu = null } }
            }
        }
    }
}

@Composable
private fun FileTable(desk: Desk, entries: List<Entry>, state: LazyListState, modifier: Modifier, empty: String) {
    val colours = LocalColours.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)).background(colours.surface).padding(start = 8.dp, end = 8.dp, top = 8.dp)) {
        if (entries.isEmpty()) return@Column Quiet(empty)
        Row(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Spacer(Modifier.width(18.dp))
            Words("Name", Modifier.weight(2.2f), colours.muted); Words("Folder", Modifier.weight(1.5f), colours.muted); Words("Opened", Modifier.weight(1f), colours.muted); Words("Size", Modifier.width(70.dp), colours.muted, align = TextAlign.End); Spacer(Modifier.width(24.dp))
        }
        // A list that is only handed another state never hears that it is in place, and then does not scroll.
        key(state) { Box {
            LazyColumn(Modifier.fillMaxSize(), state) {
                // No keys for the list: it would follow a file that moves to the top because it was opened.
                items(entries) { entry -> key(entry.file.path) {
                    var menu by remember { mutableStateOf<Offset?>(null) }
                    Box {
                        Row(Modifier.fillMaxWidth().pulledOut(entry.file).onRightClick(entry.file) { menu = it }.pressable { desk.open(entry.file) }.height(40.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Sign(LightboxIcons.Document, color = colours.muted)
                            Words(entry.file.name, Modifier.weight(2.2f), weight = FontWeight.SemiBold)
                            Words(folder(entry.file), Modifier.weight(1.5f), colours.muted)
                            Words(day(entry.opened), Modifier.weight(1f), colours.muted)
                            Words(size(entry.size), Modifier.width(70.dp), colours.muted, align = TextAlign.End)
                            Box(Modifier.width(24.dp), Alignment.Center) { if (entry.pinned) Sign(LightboxIcons.Pin, 16.dp, colours.accentLine) }
                        }
                        menu?.let { FileMenu(desk, entry, it) { menu = null } }
                    }
                } }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
        } }
    }
}

@Composable
private fun FileMenu(desk: Desk, entry: Entry, at: Offset, onClose: () -> Unit) = Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
    Popover(onClose) {
        Card(Modifier.width(230.dp)) {
            MenuItem("Open") { onClose(); desk.open(entry.file) }
            MenuItem("Show it in its folder") { onClose(); Sharing.show(desk, entry.file) }
            MenuItem(if (entry.pinned) "Take the pin out" else "Pin") { onClose(); desk.store.remember(entry.file) { it.copy(pinned = !it.pinned, left = false, size = entry.size, opened = if (it.opened == 0L) entry.opened else it.opened) } }
            MenuItem("Rename") { onClose(); desk.rename(entry.file) }
            if (entry.recent != null && !entry.recent.left) MenuItem("Take off this list") { onClose(); desk.store.remember(entry.file) { it.copy(left = true, pinned = false, made = false) } }
            MenuLine()
            MenuItem("Delete", danger = true) { onClose(); desk.throwAway(entry.file) }
        }
    }
}

private fun folder(file: File): String {
    val home = File(System.getProperty("user.home")).path
    val path = file.parent.orEmpty()
    return if (path.startsWith(home) && path.length > home.length) path.substring(home.length + 1).split(File.separatorChar).takeLast(2).joinToString(", ") else path
}

fun size(bytes: Long): String = when {
    bytes < 1000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1000} KB"
    bytes < 1_000_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1e6)
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / 1e9)
}

private fun day(time: Long): String {
    if (time == 0L) return ""
    val then = Calendar.getInstance().apply { timeInMillis = time }
    val today = Calendar.getInstance().apply { listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND).forEach { set(it, 0) } }
    val days = if (then >= today) 0 else ((today.timeInMillis - time) / 86_400_000).toInt() + 1
    return when {
        days == 0 -> "Today, " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))
        days == 1 -> "Yesterday"
        days < 7 -> then.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.ENGLISH).orEmpty()
        else -> "${then.get(Calendar.DAY_OF_MONTH)} ${then.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.ENGLISH)}" + if (then.get(Calendar.YEAR) != today.get(Calendar.YEAR)) " ${then.get(Calendar.YEAR)}" else ""
    }
}

/** Every tool, where it will be. Those of the next phase wait. Files can be dropped on them. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ToolList(desk: Desk, tab: Tab?, small: Boolean = false, scroll: ScrollState = rememberScrollState()) = Column(Modifier.fillMaxSize().verticalScroll(scroll), Arrangement.spacedBy(if (small) 8.dp else 12.dp)) {
    val colours = LocalColours.current
    Words("Tools", Modifier.padding(start = 8.dp), size = 22, weight = FontWeight.Bold)
    fun withPdf(then: (Tab) -> Unit): () -> Unit = { if (tab != null) then(tab) else desk.openThen(then) }
    fun use(tool: Tool): () -> Unit = { desk.tools.start(tool, tab.takeIf { !tool.isPictures && tool != Tool.WEB }) }
    @Composable fun group(title: String, tools: List<Triple<ImageVector, String, Any?>>) = Column {
        Words(title, Modifier.padding(start = 8.dp, bottom = 3.dp), colours.muted, FontWeight.SemiBold)
        tools.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { (icon, name, what) ->
                    @Suppress("UNCHECKED_CAST") val run = if (what is Tool) use(what) else what as (() -> Unit)?
                    var over by remember { mutableStateOf(false) }
                    val drop = remember(what) { object : androidx.compose.ui.draganddrop.DragAndDropTarget {
                        override fun onEntered(event: androidx.compose.ui.draganddrop.DragAndDropEvent) { over = true }
                        override fun onExited(event: androidx.compose.ui.draganddrop.DragAndDropEvent) { over = false }
                        override fun onEnded(event: androidx.compose.ui.draganddrop.DragAndDropEvent) { over = false }
                        override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
                            over = false
                            val files = event.files() ?: return false
                            desk.tools.start(what as Tool, files = files)
                            return true
                        }
                    } }
                    Row(Modifier.weight(1f).then(if (what is Tool && what != Tool.WEB) Modifier.dragAndDropTarget({ it.isFiles }, drop) else Modifier).background(if (over) colours.hover else Color.Transparent, RoundedCornerShape(7.dp)).pressable(enabled = run != null, radius = 7.dp) { run?.invoke() }.height(31.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { Sign(icon, 17.dp); Words(name) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    val i = LightboxIcons
    group("Pages", listOf(
        Triple(i.Pages, "Organise pages", withPdf { it.mode = Mode.PAGES; desk.toolsOpen = false }), Triple(i.Print, "Print", withPdf { desk.ask = Ask.Print(it) }),
        Triple(i.Extract, "Extract pages", withPdf { it.mode = Mode.PAGES; desk.toolsOpen = false; desk.message = "Pick the pages, then press Extract" }),
        Triple(i.Merge, "Merge", Tool.MERGE), Triple(i.Split, "Split", Tool.SPLIT), Triple(i.Crop, "Crop", Tool.CROP), Triple(HalveIcon, "Halve pages", Tool.HALVE), Triple(i.Print, "Print studio, posters", Tool.STUDIO)
    ))
    group("Convert", listOf(Triple(i.Word, "Word to PDF", { desk.pickWord() }), Triple(i.Ocr, "Read scans", Tool.OCR), Triple(StraightIcon, "Straighten scans", Tool.STRAIGHT), Triple(i.Image, "PDF to images", Tool.IMAGES), Triple(i.Image, "Images to PDF", Tool.MERGE), Triple(i.Web, "Web to PDF", Tool.WEB), Triple(i.Text, "Extract text", Tool.TEXT)))
    group("Document", listOf(
        Triple(i.EditText, "Edit text", Tool.EDIT), Triple(i.Redact, "Redact", Tool.REDACT), Triple(i.Compress, "Compress", Tool.COMPRESS), Triple(i.Sign, "Sign", Tool.SIGN), Triple(i.Form, "Fill forms", Tool.FORM), Triple(i.PageNumbers, "Header, footer", Tool.EDGES), Triple(i.Lock, "Lock", Tool.LOCK),
        Triple(i.Unlock, "Unlock", Tool.UNLOCK), Triple(i.Watermark, "Watermark", Tool.WATERMARK), Triple(i.Eraser, "Unwatermark", Tool.UNMARK), Triple(i.Flatten, "Flatten", Tool.FLATTEN), Triple(i.Invert, "Invert colours", Tool.INVERT), Triple(GreyIcon, "Black and white", Tool.GREY), Triple(CompareIcon, "Compare two", Tool.COMPARE), Triple(i.Repair, "Repair", Tool.REPAIR), Triple(i.Info, "File details", Tool.DETAILS), Triple(i.Hide, "Remove details", Tool.CLEAN)
    ))
    group("Images", listOf(Triple(i.Compress, "Compress", Tool.PICTURE_COMPRESS), Triple(i.Resize, "Resize", Tool.PICTURE_RESIZE), Triple(i.Swap, "Convert", Tool.PICTURE_CONVERT), Triple(i.Hide, "Remove details", Tool.PICTURE_DETAILS)))
    if (!small) Words("Drop files on a tool to use it on all of them.", Modifier.padding(horizontal = 8.dp), colours.muted, lines = 2)
}
