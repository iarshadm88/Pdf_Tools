package folix

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import folix.edit.PageBox
import kotlinx.coroutines.*
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.awt.FileDialog
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A line that is being changed. */
internal class Changing(val page: Int, val number: Int, val old: String, val box: PageBox)

/** What the window shows. */
internal class Reader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** The file being read, and the copy with changes, if there are any. The first is never written to. */
    private var source: File? = null
    private var shown: File? = null
    private val folder by lazy { kotlin.io.path.createTempDirectory("folix-window").toFile() }
    private var copies = 0

    var document by mutableStateOf<Pdfium.Document?>(null); private set
    var sizes by mutableStateOf(emptyList<PageSize>()); private set
    var name by mutableStateOf<String?>(null); private set
    var page by mutableStateOf(0)
    /** The whole page in the window. The arrow keys go from page to page, and nothing scrolls. */
    var fit by mutableStateOf(false)
    var zoom by mutableStateOf(1f)
    var dark by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var changing by mutableStateOf<Changing?>(null)
    var changed by mutableStateOf(false); private set
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var readText by mutableStateOf<String?>(null)
    val list = LazyListState()

    private fun work(what: String, job: () -> Unit) {
        if (busy != null) return
        busy = what
        scope.launch {
            try { job() } catch (e: Throwable) { message = e.message ?: e.toString() } finally { busy = null }
        }
    }

    private fun show(file: File) {
        val next = Pdfium.open(file)
        val all = List(next.pageCount) { next.size(it) }
        val old = document
        sizes = all
        document = next
        shown = file
        page = page.coerceIn(0, all.lastIndex.coerceAtLeast(0))
        old?.close()
    }

    fun open(file: File) = work("Opening") {
        val start = System.nanoTime()
        page = 0
        show(file)
        scope.launch(Dispatchers.Main) { list.scrollToItem(0) }
        source = file
        name = file.name
        changed = false
        changing = null
        message = "${sizes.size} pages, ${file.length() / 1_000_000} MB, opened in ${(System.nanoTime() - start) / 1_000_000} ms"
    }

    fun turn(by: Int) {
        page = (page + by).coerceIn(0, sizes.lastIndex.coerceAtLeast(0))
    }

    fun pick(page: Int, x: Float, y: Float) {
        val file = shown ?: return
        work("Looking for the line") {
            val lines = TextEdit.lines(file, page)
            val number = lines.indices.filter { lines[it].box.let { b -> x in b.left - 0.005f..b.right + 0.005f && y in b.top - 0.004f..b.bottom + 0.004f } }
                .minByOrNull { lines[it].box.let { b -> (b.right - b.left) * (b.bottom - b.top) } }
            if (number == null) message = "There is no text there" else changing = Changing(page, number, lines[number].text, lines[number].box)
        }
    }

    fun change(typed: String) {
        val file = shown ?: return
        val line = changing ?: return
        changing = null
        if (typed == line.old) return
        work("Changing the line") {
            val target = File(folder, "${++copies}.pdf")
            TextEdit.replace(file, target, line.page, line.number, line.old, typed)
            show(target)
            changed = true
            message = "Changed. Save a copy to keep it."
        }
    }

    fun saveCopy(target: File) = work("Saving") {
        if (target.absoluteFile == source?.absoluteFile) error("Choose another name. This first version never replaces the original.")
        val file = shown ?: return@work
        SafeSave.save(target) { file.copyTo(it, overwrite = true) }
        changed = false
        message = "Saved as ${target.name}"
    }

    fun readPage() = work("Reading the page") {
        val document = document ?: return@work
        val size = sizes[page]
        val start = System.nanoTime()
        val dots = min(300 / 72f, 5000 / max(size.width, size.height))
        val result = Ocr().use { it.read(document.image(page, (size.width * dots).roundToInt(), (size.height * dots).roundToInt()), (dots * 72).roundToInt()) }
        readText = result.text.trim().ifEmpty { "No words were found." }
        message = "Page ${page + 1} read in ${(System.nanoTime() - start) / 1_000_000} ms, ${result.sureness}% sure"
    }

    fun convertWord(word: File, target: File) = work("Converting") {
        val start = System.nanoTime()
        val count = WordToPdf.convert(word, target)
        page = 0
        show(target)
        source = target
        name = target.name
        changed = false
        message = "$count pages made in ${(System.nanoTime() - start) / 1_000_000} ms"
    }

    fun print() = work("Printing") { document?.let { if (Printing.ask(it, name ?: "Folix")) message = "Sent to the printer" } }

    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || document == null) return false
        if (changing != null) return if (event.key == Key.Escape) { changing = null; true } else false
        if (event.isCtrlPressed) return when (event.key) {
            Key.Equals, Key.Plus, Key.NumPadAdd -> { zoom = min(zoom * 1.2f, 4f); true }
            Key.Minus, Key.NumPadSubtract -> { zoom = max(zoom / 1.2f, 0.25f); true }
            Key.P -> { print(); true }
            else -> false
        }
        val step = when (event.key) {
            Key.DirectionRight, Key.PageDown -> 1
            Key.DirectionLeft, Key.PageUp -> -1
            Key.DirectionDown, Key.Spacebar -> if (fit) 1 else 0
            Key.DirectionUp -> if (fit) -1 else 0
            Key.MoveHome -> -sizes.size
            Key.MoveEnd -> sizes.size
            else -> 0
        }
        if (step != 0) {
            turn(step)
            if (!fit) scope.launch(Dispatchers.Main) { list.scrollToItem(page) }
            return true
        }
        if (!fit && (event.key == Key.DirectionDown || event.key == Key.DirectionUp)) {
            scope.launch(Dispatchers.Main) { list.dispatchRawDelta(if (event.key == Key.DirectionDown) 90f else -90f) }
            return true
        }
        return false
    }

    fun close() {
        scope.cancel()
        document?.close()
        document = null
        if (copies > 0) folder.deleteRecursively()
    }
}

private fun ask(window: ComposeWindow, title: String, ending: String, save: String? = null): File? {
    val dialog = FileDialog(window, title, if (save != null) FileDialog.SAVE else FileDialog.LOAD)
    dialog.file = save ?: "*.$ending"
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, if (name.endsWith(".$ending", true)) name else "$name.$ending")
}

@Composable
internal fun ReaderWindow(reader: Reader, window: ComposeWindow) {
    CompositionLocalProvider(LocalColours provides if (reader.dark) Dark else Light) {
        val colours = LocalColours.current
        // The keyboard belongs to the pages, unless a line is being typed.
        val keyboard = remember { FocusRequester() }
        LaunchedEffect(reader.changing, reader.fit, reader.document) { if (reader.changing == null) keyboard.requestFocus() }
        Column(Modifier.fillMaxSize().background(colours.ground).focusRequester(keyboard).focusable()) {
            Row(Modifier.fillMaxWidth().background(colours.surface).padding(8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                val ready = reader.document != null && reader.busy == null
                Press("Open", if (reader.document == null) Kind.MAIN else Kind.PLAIN, reader.busy == null) { ask(window, "Open a PDF", "pdf")?.let(reader::open) }
                Press("Word to PDF", enabled = reader.busy == null) {
                    ask(window, "Choose a Word file", "docx")?.let { word ->
                        ask(window, "Save the PDF", "pdf", word.nameWithoutExtension + ".pdf")?.let { reader.convertWord(word, it) }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Press("Scroll", if (reader.fit) Kind.PLAIN else Kind.CHOSEN, reader.document != null) { reader.fit = false }
                Press("Fit page", if (reader.fit) Kind.CHOSEN else Kind.PLAIN, reader.document != null) { reader.fit = true }
                Spacer(Modifier.width(14.dp))
                Press("Edit text", if (reader.editing) Kind.CHOSEN else Kind.PLAIN, ready) { reader.editing = !reader.editing; reader.changing = null }
                Press("Read this page", enabled = ready) { reader.readPage() }
                Press("Print", enabled = ready) { reader.print() }
                Spacer(Modifier.weight(1f))
                Press(if (reader.dark) "Light" else "Dark") { reader.dark = !reader.dark }
                Press("Save a copy", if (reader.changed) Kind.MAIN else Kind.PLAIN, ready) {
                    ask(window, "Save a copy", "pdf", reader.name.orEmpty().removeSuffix(".pdf") + " edited.pdf")?.let(reader::saveCopy)
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when {
                        reader.document == null -> Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                            Words("Open a PDF to begin", size = 22, weight = FontWeight.Bold)
                            Words("This is a test version. It never changes your files, it only makes copies.", color = colours.muted)
                        }
                        reader.fit -> FitPage(reader)
                        else -> Scrolling(reader)
                    }
                }
                reader.readText?.let { text ->
                    Column(Modifier.width(340.dp).fillMaxHeight().background(colours.surface).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Words("Text on the page", Modifier.weight(1f), size = 18, weight = FontWeight.SemiBold)
                            Press("Close") { reader.readText = null }
                        }
                        SelectionContainer { Words(text, size = 14, lines = 200) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(colours.surface).height(34.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                if (reader.document != null) Words("Page ${reader.page + 1} of ${reader.sizes.size}", weight = FontWeight.SemiBold)
                Words(reader.busy?.let { "$it…" } ?: reader.message.orEmpty(), Modifier.weight(1f), color = colours.muted)
                if (reader.document != null && !reader.fit) Words("${(reader.zoom * 100).roundToInt()}%")
            }
        }
    }
}

@Composable
private fun FitPage(reader: Reader) = BoxWithConstraints(Modifier.fillMaxSize().pointerInput(reader) {
    // One notch of the wheel is one page, too.
    var last = 0L
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val turned = event.changes.first().scrollDelta.y
            val now = event.changes.first().uptimeMillis
            if (event.type == PointerEventType.Scroll && turned != 0f && now - last > 120) { last = now; reader.turn(if (turned > 0) 1 else -1) }
        }
    }
}.padding(12.dp), Alignment.Center) {
    val size = reader.sizes.getOrNull(reader.page) ?: return@BoxWithConstraints
    val scale = min(maxWidth.value / size.width, maxHeight.value / size.height)
    Page(reader, reader.page, size.width * scale)
}

@Composable
private fun Scrolling(reader: Reader) {
    LaunchedEffect(reader) { reader.list.scrollToItem(reader.page) }
    LaunchedEffect(reader) {
        snapshotFlow { reader.list.layoutInfo.let { info -> info.visibleItemsInfo.lastOrNull { it.offset < info.viewportEndOffset / 2 }?.index ?: 0 } }.collect { reader.page = it }
    }
    Box(Modifier.fillMaxSize().pointerInput(reader) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                    val turned = event.changes.first().scrollDelta.y
                    reader.zoom = (reader.zoom * if (turned > 0) 1 / 1.1f else 1.1f).coerceIn(0.25f, 4f)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), reader.list, PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            items(reader.sizes.size) { index -> Page(reader, index, reader.sizes[index].width * reader.zoom * 96 / 72) }
        }
        VerticalScrollbar(rememberScrollbarAdapter(reader.list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** One page, [width] wide in dp, drawn in the screen's own dots. The last drawing stays until the next is ready. */
@Composable
private fun Page(reader: Reader, index: Int, width: Float) {
    val size = reader.sizes.getOrNull(index) ?: return
    val height = width * size.height / size.width
    val density = LocalDensity.current.density
    val document = reader.document
    var picture by remember(reader.fit, if (reader.fit) 0 else index) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(document, index, width, density) {
        if (picture != null) delay(15)
        val dots = min(width * density, 6000f)
        picture = withContext(Dispatchers.IO) { document?.bitmap(index, dots.roundToInt(), (dots * size.height / size.width).roundToInt()) } ?: picture
    }
    BoxWithConstraints(
        Modifier.size(width.dp, height.dp).background(Color.White).semantics { contentDescription = "Page ${index + 1}" }
            .pointerInput(index, reader.editing, width) { if (reader.editing) detectTapGestures { reader.pick(index, it.x / this.size.width, it.y / this.size.height) } }
    ) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        reader.changing?.takeIf { it.page == index }?.let { line ->
            var typed by remember(line) { mutableStateOf(line.old) }
            val focus = remember { FocusRequester() }
            LaunchedEffect(line) { focus.requestFocus() }
            BasicTextField(
                typed, { typed = it.replace("\n", "") },
                Modifier.offset((line.box.left * width).dp, (line.box.top * height).dp).background(Color.White).border(1.5.dp, LocalColours.current.accent)
                    .defaultMinSize(minWidth = ((line.box.right - line.box.left) * width).dp).focusRequester(focus)
                    .onPreviewKeyEvent { if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) { reader.change(typed); true } else false },
                singleLine = true, cursorBrush = SolidColor(LocalColours.current.accent),
                textStyle = TextStyle(Color.Black, ((line.box.bottom - line.box.top) * height * 0.93f).sp, fontFamily = Onest)
            )
        }
    }
}

private fun Pdfium.Document.bitmap(index: Int, width: Int, height: Int): ImageBitmap? = draw(index, width, height) { pixels ->
    val bitmap = Bitmap()
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
    bitmap.installPixels(info, pixels.getByteArray(0, width * height * 4), width * 4)
    bitmap.setImmutable()
    bitmap.asComposeImageBitmap()
}
