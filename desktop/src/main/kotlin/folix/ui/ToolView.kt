package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import folix.desk.*
import folix.doc.Source
import folix.tools.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Cursor
import kotlin.math.roundToInt

private val drawing = Dispatchers.IO.limitedParallelism(2)

/** A page of any PDF, to look at. The last drawing stays until the next is ready. */
@Composable
fun SheetPicture(source: Source, page: Int, width: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val size = source.sizes.getOrNull(page) ?: return
    LaunchedEffect(source, page, width, density) {
        delay(20)
        val wide = (width.value * density).coerceAtMost(5000f)
        withContext(drawing) { runCatching { source.document.image(page, wide.roundToInt().coerceAtLeast(1), (wide * size.height / size.width).roundToInt().coerceIn(1, 8000)).toComposeImageBitmap() }.getOrNull() }?.let { picture = it }
    }
    Box(modifier.size(width, width * (size.height / size.width)).background(Color.White)) { picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) } }
}

/** A tool in its own tab: the files, what will become of them, and how. */
@Composable
fun ToolView(desk: Desk, tool: ToolTab) = BoxWithConstraints { val low = maxHeight < 640.dp; Tool(desk, tool, low) }

@Composable
private fun Tool(desk: Desk, tool: ToolTab, low: Boolean) = Row(Modifier.fillMaxSize()) {
    val colours = LocalColours.current
    if (tool.tool == Tool.WEB) WebPage(desk, tool, Modifier.weight(1f))
    else if (tool.tool == Tool.COMPARE && tool.items.isNotEmpty()) Box(Modifier.weight(1f).fillMaxHeight()) { ComparePages(desk, tool) }
    else if (tool.items.isEmpty()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp).border(2.dp, colours.line, RoundedCornerShape(12.dp)), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Sign(signOf(tool.tool), 40.dp, colours.muted)
            Words(when (tool.tool.takes) { Takes.PDFS -> if (tool.tool == Tool.COMPARE) "Drop both versions here" else if (tool.tool.many) "Drop PDFs here" else "Drop a PDF here"; Takes.PICTURES -> "Drop pictures here"; Takes.BOTH -> if (tool.tool.many) "Drop PDFs and pictures here" else "Drop a PDF or a picture here" }, size = 18, weight = FontWeight.SemiBold)
            Press(if (tool.tool.isPictures) "Choose pictures" else if (tool.tool.many) "Choose files" else "Choose a PDF", Kind.MAIN) { desk.tools.pick(tool) }
        }
    } else {
        if (tool.tool.many && !tool.applies) FileList(desk, tool) else PageStrip(desk, tool)
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) { Middle(desk, tool) }
    }
    Column(Modifier.width(316.dp * (1 + (desk.store.settings.letters - 1) * 0.6f)).fillMaxHeight().background(colours.surface).padding(horizontal = 20.dp, vertical = 20.dp)) {
        Words(tool.tool.title, size = 22, weight = FontWeight.Bold)
        if (tool.tool == Tool.PICTURE) return@Column PictureTools(desk, tool)
        val outcome = tool.outcome
        if (outcome != null) Results(desk, tool, outcome) else {
            val scroll = rememberScrollState()
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 10.dp, bottom = 10.dp, end = 2.dp), Arrangement.spacedBy(14.dp)) { ToolSettings(desk, tool); if (low && !tool.isBusy && !tool.applies) (tool.current ?: tool.items.firstOrNull())?.let { SaveIn(desk, tool, it) } }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().offset(x = 14.dp), style = bars())
            }
            if (scroll.canScrollForward) Box(Modifier.fillMaxWidth().padding(bottom = 10.dp).height(1.dp).background(colours.line))
            Start(desk, tool, low)
        }
    }
    if (tool.tool == Tool.COMPRESS || tool.tool.isPictures) LaunchedEffect(tool.items.toList(), tool.shrink, tool.pictureJob, tool.isBusy, tool.outcome) {
        if (tool.isBusy || tool.outcome != null) return@LaunchedEffect
        delay(400)
        desk.tools.prepare(tool)
    }
}

// region Files

@Composable
private fun FileList(desk: Desk, tool: ToolTab) = Column(Modifier.width(256.dp).fillMaxHeight().padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 14.dp)) {
    val colours = LocalColours.current
    val count = tool.items.size
    Words(if (tool.tool.isPictures) (if (count == 1) "1 picture" else "$count pictures") else if (count == 1) "1 file" else "$count files", Modifier.padding(start = 10.dp, bottom = 10.dp), size = 18, weight = FontWeight.SemiBold)
    val state = rememberLazyListState()
    // Files change places while one is pulled over the others.
    var pulled by remember { mutableStateOf<Item?>(null) }
    var off by remember { mutableFloatStateOf(0f) }
    var high by remember { mutableIntStateOf(1) }
    val canMove = tool.tool == Tool.MERGE && !tool.isBusy
    Box(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(tool.items, key = { System.identityHashCode(it) }) { item ->
                val on = tool.current === item
                Row(
                    Modifier.zIndex(if (pulled === item) 1f else 0f).graphicsLayer { translationY = if (pulled === item) off else 0f }.onSizeChanged { high = it.height }.fillMaxWidth()
                        .then(if (canMove) Modifier.pointerInput(item) {
                            detectPull({ pulled = item; off = 0f }, { pulled = null; off = 0f }) { by ->
                                off += by
                                val at = tool.items.indexOf(item)
                                val step = high + 4 * density
                                if (off > step / 2 && at < tool.items.lastIndex) { tool.items.add(at + 1, tool.items.removeAt(at)); off -= step }
                                if (off < -step / 2 && at > 0) { tool.items.add(at - 1, tool.items.removeAt(at)); off += step }
                            }
                        } else Modifier)
                        .clip(RoundedCornerShape(10.dp)).background(if (on) colours.surface else Color.Transparent).pressable(radius = 10.dp) { if (tool.current !== item) { tool.current = item; tool.page = item.picturePage?.takeIf { tool.tool == Tool.COMPRESS } ?: 0 } }.padding(9.dp),
                    Arrangement.spacedBy(11.dp), Alignment.CenterVertically
                ) {
                    Box(Modifier.size(42.dp, 56.dp), Alignment.Center) {
                        val source = item.source
                        if (source != null) source.sizes.first().let { SheetPicture(source, 0, minOf(42f, 56f * it.width / it.height).dp, Modifier.border(1.dp, colours.line)) } else ItemPicture(item, Modifier.clip(RoundedCornerShape(3.dp)))
                    }
                    Column(Modifier.weight(1f)) {
                        Words(item.name, weight = FontWeight.SemiBold)
                        val ready = item.ready?.takeIf { it.how == tool.shrink || it.how == tool.pictureJob }
                        Words(
                            when {
                                item.problem != null -> item.problem!!
                                item.share != null -> "Working it out, ${(item.share!! * 100).roundToInt()}%"
                                tool.tool == Tool.PICTURE_DETAILS -> item.details?.text ?: size(item.size)
                                ready?.note != null -> "${size(item.size)}. ${ready.note}"
                                ready != null -> "${size(item.size)} to ${size(ready.size)}"
                                tool.tool == Tool.MERGE || tool.tool == Tool.SPLIT -> if (item.source == null) "Picture" else if (item.pages == 1) "1 page" else "${item.pages} pages"
                                else -> size(item.size)
                            }, color = if (item.problem != null) colours.danger else colours.muted, lines = 2
                        )
                    }
                    if (on && !tool.isBusy) IconPress(LightboxIcons.Close, "Take ${item.name} out", width = 24.dp, height = 24.dp, sign = 11.dp) { desk.tools.remove(tool, item) }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().pressable(enabled = !tool.isBusy, radius = 10.dp) { desk.tools.pick(tool) }.padding(9.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
                    Box(Modifier.width(42.dp), Alignment.Center) { Sign(LightboxIcons.Plus, 15.dp, colours.accentLine) }
                    Words(if (tool.tool.isPictures) "Add pictures" else "Add files", color = colours.accentLine, weight = FontWeight.SemiBold)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().offset(x = 9.dp), style = bars())
    }
    Words(if (tool.tool == Tool.MERGE) "Pull a file up or down to change the order." else "Drop more here. The same settings are used for all of them.", Modifier.padding(start = 10.dp, top = 8.dp), colours.muted, lines = 3)
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectPull(onStart: () -> Unit, onEnd: () -> Unit, onPull: (Float) -> Unit) =
    detectVerticalDragGestures({ onStart() }, onEnd, onEnd) { change, by -> change.consume(); onPull(by) }

/** The pages of the one file that this tool works on. */
@Composable
private fun PageStrip(desk: Desk, tool: ToolTab) = Column(Modifier.width(172.dp).fillMaxHeight().padding(start = 10.dp, end = 4.dp, top = 14.dp)) {
    val colours = LocalColours.current
    val item = tool.current ?: return@Column
    val source = tool.blank ?: item.source ?: return@Column
    Hint(item.name) { Words(item.name, Modifier.padding(horizontal = 6.dp), weight = FontWeight.SemiBold) }
    if (tool.on == null) Press("Another PDF", enabled = !tool.isBusy, height = 28.dp) { desk.tools.pick(tool) }
    else if (tool.tool.many) Hint("Uses the same settings for several files and makes new ones") { Press("Add more files", enabled = !tool.isBusy, height = 28.dp) { desk.tools.pick(tool) } }
    val state = rememberLazyListState()
    LaunchedEffect(tool.page) { if (state.layoutInfo.visibleItemsInfo.none { it.index == tool.page && it.offset >= 0 && it.offset + it.size <= state.layoutInfo.viewportEndOffset }) state.scrollToItem((tool.page - 1).coerceAtLeast(0)) }
    Box(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            itemsIndexed(source.sizes) { i, _ ->
                val on = tool.page == i
                val inUse = when (tool.tool) { Tool.EDIT, Tool.UNMARK, Tool.STUDIO, Tool.DETAILS -> true; Tool.REDACT -> true; Tool.CROP -> tool.crop?.chosen()?.contains(i) == true; Tool.STRAIGHT -> !tool.cornersOf(i).isWhole; Tool.HALVE -> i in tool.cuts; Tool.SIGN, Tool.WATERMARK -> tool.chosen(item.pages)?.contains(i) == true; Tool.EDGES -> tool.clean || tool.chosen(item.pages)?.contains(i) == true; Tool.FORM -> tool.form?.places?.any { it.page == i } == true; else -> true }
                Column(Modifier.pressable(radius = 6.dp) { tool.page = i }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SheetPicture(source, i, 104.dp, Modifier.border(if (on) 2.dp else 1.dp, if (on) colours.accentLine else colours.line).graphicsLayer { alpha = if (inUse) 1f else 0.55f })
                    Words("${i + 1}", Modifier.padding(top = 3.dp), if (on) colours.ink else colours.muted, if (on) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

@Composable
private fun rememberFilePicture(file: java.io.File, key: Any?): ImageBitmap? = produceState<ImageBitmap?>(null, file, key) {
    withContext(Dispatchers.IO) {
        runCatching {
            Images.read(file.readBytes(), "").use { image ->
                val scale = minOf(1f, 2400f / maxOf(image.width, image.height))
                org.jetbrains.skia.Bitmap().also { bitmap ->
                    bitmap.allocN32Pixels((image.width * scale).roundToInt().coerceAtLeast(1), (image.height * scale).roundToInt().coerceAtLeast(1))
                    bitmap.erase(0)
                    org.jetbrains.skia.Canvas(bitmap).use { it.drawImageRect(image, org.jetbrains.skia.Rect.makeWH(image.width.toFloat(), image.height.toFloat()), org.jetbrains.skia.Rect.makeWH(bitmap.width.toFloat(), bitmap.height.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true) }
                    bitmap.setImmutable()
                }.asComposeImageBitmap()
            }
        }.getOrNull()
    }?.let { value = it }
}.value

@Composable
private fun ItemPicture(item: Item, modifier: Modifier = Modifier) { rememberFilePicture(item.input.file, item)?.let { Image(it, null, modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) } }

// endregion

// region What will become of them

@Composable
private fun Middle(desk: Desk, tool: ToolTab) {
    val item = tool.current ?: return
    when {
        tool.tool == Tool.MERGE -> MergePages(tool)
        tool.tool == Tool.PICTURE -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) { key(item) { ItemPicture(item) } }
        tool.tool == Tool.SPLIT -> SplitPages(desk, tool, item)
        tool.tool == Tool.REPAIR && item.source == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Quiet("${item.name} does not open. That is what this tool is for.") }
        item.source == null -> Compared(item, tool)
        tool.tool == Tool.COMPRESS -> Compared(item, tool)
        else -> key(item) { OnePage(desk, tool, item) }
    }
}

/** Before on the left of a line, and after on its right. The line can be pulled. */
@Composable
private fun Compared(item: Item, tool: ToolTab) = Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val colours = LocalColours.current
    val ready = item.ready
    val source = item.source
    var close by remember { mutableStateOf(true) }
    var at by remember { mutableFloatStateOf(0.5f) }
    val picture = if (source == null) rememberFilePicture(item.input.file, item) else null
    val after = if (source == null && ready != null) rememberFilePicture(ready.file, ready) else null
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
        val page = tool.page.coerceIn(0, item.pages - 1)
        val shape = if (source != null) source.sizes[page].let { it.width / it.height } else picture?.let { it.width.toFloat() / it.height } ?: 1.4f
        val room = maxHeight - 34.dp
        val whole = minOf(maxWidth, room * shape)
        val width = if (close && source != null) minOf(maxWidth, maxOf(whole, 620.dp)) else whole
        val across = rememberScrollState()
        Column(Modifier.width(width)) {
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Words("Before", weight = FontWeight.SemiBold)
                Words(if (item.share != null) "Working it out…" else size(item.size) + (ready?.let { " to " + size(it.size) } ?: ""), Modifier.weight(1f), colours.muted, align = androidx.compose.ui.text.style.TextAlign.Center)
                Words("After", weight = FontWeight.SemiBold)
            }
            Box(Modifier.width(width).heightIn(max = room).then(if (source != null && close) Modifier.verticalScroll(across) else Modifier)) {
                var wide by remember { mutableIntStateOf(1) }
                Box(Modifier.width(width).aspectRatio(shape).background(if (source == null) colours.surface else Color.White).onSizeChanged { wide = it.width }.pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))).semantics { contentDescription = "Before and after" }
                    .pointerInput(Unit) { detectHorizontalDragGestures({ at = (it.x / wide).coerceIn(0f, 1f) }) { change, _ -> change.consume(); at = (change.position.x / wide).coerceIn(0f, 1f) } }) {
                    if (source != null) SheetPicture(source, page, width) else picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) }
                    Box(Modifier.fillMaxSize().drawWithContent { clipRect(left = size.width * at) { this@drawWithContent.drawContent() } }) {
                        if (ready?.source != null) SheetPicture(ready.source, page, width)
                        else after?.let { Box(Modifier.fillMaxSize().background(if (source == null) colours.surface else Color.White)) { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) } }
                    }
                    if (ready != null) Canvas(Modifier.matchParentSize()) {
                        val x = size.width * at
                        val y = minOf(size.height / 2, across.value + room.toPx() / 2)
                        drawLine(colours.accent, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
                        drawCircle(colours.accent, 20.dp.toPx(), Offset(x, y))
                        for (side in listOf(-1, 1)) {
                            val tip = Offset(x + side * 9.dp.toPx(), y)
                            for (up in listOf(-1, 1)) drawLine(Color.White, tip, tip + Offset(-side * 5.dp.toPx(), up * 5.dp.toPx()), 2.dp.toPx())
                        }
                    }
                }
            }
        }
    }
    if (source != null) Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Pager(tool, item.pages); Press(if (close) "Whole page" else "Closer", height = 28.dp) { close = !close } }
}

@Composable
private fun Pager(tool: ToolTab, count: Int) = Row(Modifier.semantics { contentDescription = "Page ${tool.page + 1} of $count" }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    IconPress(LightboxIcons.Previous, "Page before", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = tool.page > 0) { tool.page-- }
    Words("Page ${tool.page + 1} of $count", weight = FontWeight.SemiBold)
    IconPress(LightboxIcons.Next, "Next page", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = tool.page < count - 1) { tool.page++ }
}

/** All pages of the new PDF, in their order. */
@Composable
private fun MergePages(tool: ToolTab) {
    val colours = LocalColours.current
    val all = tool.items.toList().flatMap { item -> List(item.pages) { item to it } }
    val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    LaunchedEffect(tool.current) { val at = all.indexOfFirst { it.first === tool.current }; if (at >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == at }) state.scrollToItem(at) }
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(132.dp), Modifier.fillMaxSize(), state, PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(all.size) { i ->
                val (item, page) = all[i]
                val on = tool.current === item
                Column(Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) colours.surface else Color.Transparent).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(112.dp, 150.dp), Alignment.Center) {
                        val source = item.source
                        if (source != null) source.sizes[page].let { SheetPicture(source, page, minOf(112f, 150f * it.width / it.height).dp, Modifier.shadow(2.dp)) } else ItemPicture(item)
                    }
                    Words("${i + 1}", Modifier.padding(top = 6.dp), weight = FontWeight.SemiBold)
                    if (page == 0) Words(item.name, color = colours.muted)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

/** The pages, each PDF that comes out in a frame of its own. */
@Composable
private fun SplitPages(desk: Desk, tool: ToolTab, item: Item) {
    val colours = LocalColours.current
    val source = item.source ?: return
    val chapters by produceState(emptyList<Pair<String, Int>>(), item) { value = desk.tools.chapters(item) }
    val pieces = tool.pieces(item, chapters)
    val state = rememberLazyListState()
    if (tool.cut == CutKind.SOME) {
        val chosen = pieces?.firstOrNull()?.pages?.toSet().orEmpty()
        val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(126.dp), Modifier.fillMaxSize(), grid, PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(item.pages) { page ->
                    val on = page in chosen
                    Column(Modifier.pressable(radius = 10.dp) { tool.ranges = folix.doc.PageRanges.format((if (on) chosen - page else chosen + page).map { it + 1 }) }.background(if (on) colours.surface else Color.Transparent).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(104.dp, 140.dp), Alignment.Center) { source.sizes[page].let { SheetPicture(source, page, minOf(104f, 140f * it.width / it.height).dp, Modifier.border(if (on) 3.dp else 1.dp, if (on) colours.accentLine else colours.line)) } }
                        Words("${page + 1}", Modifier.padding(top = 5.dp), if (on) colours.ink else colours.muted, if (on) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
        }
        return
    }
    if (pieces == null) return Box(Modifier.fillMaxSize(), Alignment.Center) { Quiet(if (tool.cut == CutKind.CHAPTERS) "${item.name} has no chapters to split at." else "Type where each new PDF begins and ends, like 1-3, 4-10.") }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pieces) { piece ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colours.surface).padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Row(Modifier.width(210.dp).clipToBounds(), Arrangement.spacedBy(6.dp)) { piece.pages.take(4).forEach { page -> source.sizes[page].let { SheetPicture(source, page, minOf(46f, 62f * it.width / it.height).dp, Modifier.border(1.dp, colours.line)) } } }
                    Column(Modifier.weight(1f)) {
                        Words(tidyName(piece.name) + ".pdf", weight = FontWeight.SemiBold, lines = 2)
                        Words(if (piece.pages.size == 1) "1 page" else "${piece.pages.size} pages", color = colours.muted)
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
}

/** The page as large as fits, with what belongs on it. */
@Composable
private fun OnePage(desk: Desk, tool: ToolTab, item: Item) = Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val plain = item.source ?: return@Column
    val page = tool.page.coerceIn(0, item.pages - 1)
    // What the tool makes of this page, not a drawing of what it should look like.
    var trial by remember { mutableStateOf<Pair<Source, Int>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    if (tool.tool == Tool.WATERMARK || tool.tool == Tool.EDGES || tool.tool == Tool.INVERT || tool.tool == Tool.GREY || tool.tool == Tool.FLATTEN || tool.tool == Tool.UNMARK && tool.marks.isNotEmpty()) {
        LaunchedEffect(page, tool.water, tool.edges, tool.which, tool.some, tool.first, tool.clean, tool.flat, tool.marks) {
            if (trial != null) delay(120)
            try {
                val next = desk.tools.trial(tool, item, page)
                val old = trial
                trial = next to page
                problem = null
                if (old != null) { delay(400); withContext(Dispatchers.IO) { old.first.release(); old.first.file.delete() } }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = e.message }
        }
        DisposableEffect(Unit) { onDispose { trial?.first?.let { it.release(); it.file.delete() } } }
    }
    if (tool.tool == Tool.STUDIO) {
        LaunchedEffect(tool.studio, tool.shownSheet) {
            if (trial != null) delay(150)
            try {
                val count = withContext(Dispatchers.IO) { folix.tools.studio.StudioWriter.count(item.input, tool.studio) }
                tool.sheets = count
                val next = desk.tools.sheet(tool, item, tool.shownSheet.coerceIn(0, count - 1))
                val old = trial
                trial = next to 0
                problem = null
                if (old != null) { delay(400); withContext(Dispatchers.IO) { old.first.release(); old.first.file.delete() } }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = e.message }
        }
        DisposableEffect(Unit) { onDispose { trial?.first?.let { it.release(); it.file.delete() } } }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
        if (tool.tool == Tool.STUDIO) {
            trial?.first?.let { sheet -> val size = sheet.sizes[0]; SheetPicture(sheet, 0, minOf(maxWidth.value, maxHeight.value * size.width / size.height).dp, Modifier.shadow(4.dp)) }
            return@BoxWithConstraints
        }
        val shown = trial?.takeIf { it.second == page }?.first
        val source = shown ?: plain
        val at = if (shown != null) 0 else page
        val size = source.sizes[at]
        val whole = minOf(maxWidth.value, maxHeight.value * size.width / size.height)
        when (tool.tool) {
            Tool.CROP -> CropPage(tool, plain, page, whole.dp)
            Tool.SIGN -> SignPage(tool, plain, page, whole.dp)
            Tool.FORM -> FormPage(desk, tool, page, maxWidth, maxHeight)
            Tool.EDIT -> EditPage(desk, tool, item, page, maxWidth, maxHeight)
            Tool.REDACT -> RedactPage(desk, tool, plain, page, maxWidth, maxHeight)
            Tool.UNMARK -> UnmarkPage(desk, tool, item, page, shown, maxWidth, maxHeight)
            Tool.TEXT -> TextPage(tool, item, page)
            Tool.STRAIGHT -> StraightPage(desk, tool, item, page, maxWidth, maxHeight)
            Tool.HALVE -> HalvePage(tool, plain, page, whole.dp)
            else -> SheetPicture(source, at, whole.dp, Modifier.shadow(4.dp))
        }
    }
    problem?.let { Words(it, Modifier.padding(top = 8.dp), LocalColours.current.danger, lines = 2) }
    if (tool.tool == Tool.STUDIO) Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        IconPress(LightboxIcons.Previous, "Sheet before", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = tool.shownSheet > 0) { tool.shownSheet-- }
        Words("Side ${tool.shownSheet + 1} of ${tool.sheets}", weight = FontWeight.SemiBold)
        IconPress(LightboxIcons.Next, "Next sheet", width = 28.dp, height = 28.dp, sign = 14.dp, enabled = tool.shownSheet < tool.sheets - 1) { tool.shownSheet++ }
    } else if (item.pages > 1) Box(Modifier.padding(top = 10.dp)) { Pager(tool, item.pages) }
}

// endregion

/** What can be done with pictures that were just opened. */
@Composable
private fun ColumnScope.PictureTools(desk: Desk, tool: ToolTab) {
    val colours = LocalColours.current
    val item = tool.current ?: tool.items.firstOrNull() ?: return Words("Drop pictures here, or add them on the left.", Modifier.padding(top = 10.dp), colours.muted, lines = 3)
    Words(item.name, Modifier.padding(top = 10.dp), weight = FontWeight.SemiBold, lines = 2)
    Words(size(item.size) + (item.details?.text?.let { ". $it" } ?: ""), color = colours.muted, lines = 4)
    Spacer(Modifier.height(18.dp))
    Press(if (tool.items.size == 1) "Make a PDF" else "Make one PDF of all", Kind.MAIN, icon = LightboxIcons.Merge, height = 44.dp, modifier = Modifier.fillMaxWidth()) { desk.tools.turnInto(tool, Tool.MERGE) }
    Spacer(Modifier.height(8.dp))
    listOf(Tool.PICTURE_COMPRESS to "Compress", Tool.PICTURE_RESIZE to "Resize", Tool.PICTURE_CONVERT to "Convert", Tool.PICTURE_DETAILS to "Remove details", Tool.OCR to "Read the words").forEach { (what, name) ->
        Press(name, icon = signOf(what), height = 40.dp, modifier = Modifier.fillMaxWidth()) { desk.tools.turnInto(tool, what) }
    }
}

// region Starting, and what came out

@Composable
private fun Start(desk: Desk, tool: ToolTab, low: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val colours = LocalColours.current
    val item = tool.current ?: tool.items.firstOrNull()
    val going = tool.going
    if (going != null) {
        Words("Working, ${(going * 100).roundToInt()}%", weight = FontWeight.SemiBold)
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colours.line)) { Box(Modifier.fillMaxWidth(going.coerceIn(0.01f, 1f)).fillMaxHeight().background(colours.accentLine)) }
        Press("Stop", modifier = Modifier.fillMaxWidth(), height = 44.dp) { tool.job?.cancel() }
        return@Column
    }
    if (tool.tool == Tool.WEB) {
        SaveIn(desk, tool, null)
        tool.missing?.takeIf { it.isNotEmpty() }?.let { Words(it, color = colours.danger, lines = 2) }
        Press(tool.tool.action, Kind.MAIN, tool.missing == null, height = 44.dp, modifier = Modifier.fillMaxWidth()) { desk.tools.run(tool) }
        return@Column
    }
    if (item == null) return@Column
    if (tool.applies) return@Column Applying(desk, tool)
    if (!low) SaveIn(desk, tool, item)
    if (tool.items.any { it.source?.document?.isSigned == true }) Words("A signed PDF keeps its digital signature only as it is. It will not be valid in the copy.", color = colours.muted, lines = 3)
    val missing = tool.missing
    if (!missing.isNullOrEmpty()) Words(missing, color = colours.danger, lines = 3)
    else Words(when { tool.tool == Tool.MERGE || tool.tool == Tool.COMPARE -> "Your files stay as they are."; tool.items.size == 1 -> "A new copy is made. Your file stays as it is."; else -> "New copies are made. Your ${tool.items.size} files stay as they are." }, color = colours.muted, lines = 2)
    val what = if (tool.tool.isPictures) "picture" else "file"
    val action = when {
        tool.tool == Tool.FORM || tool.tool == Tool.SIGN || tool.tool == Tool.CROP || tool.tool in setOf(Tool.EDIT, Tool.REDACT, Tool.UNMARK, Tool.STUDIO, Tool.DETAILS, Tool.HALVE, Tool.STRAIGHT, Tool.COMPARE) -> if (tool.tool == Tool.STRAIGHT) "Save the straight pages" else tool.tool.action
        tool.tool == Tool.GREY -> if (tool.items.size == 1) "Take the colours out" else "Take the colours out of ${tool.items.size} files"
        tool.tool == Tool.EDGES && tool.clean -> if (tool.items.size == 1) "Take it out" else "Take it out of ${tool.items.size} files"
        tool.tool == Tool.MERGE && tool.items.all { it.source == null } -> "Make the PDF"
        tool.items.size == 1 -> if (tool.tool == Tool.EDGES) "Add it" else if (tool.tool == Tool.TEXT) "Extract the text" else "${tool.tool.action} it"
        else -> "${tool.tool.action} ${tool.items.size} ${what}s"
    }
    Press(action, Kind.MAIN, missing == null && desk.busy == null, height = 44.dp, modifier = Modifier.fillMaxWidth()) { desk.tools.run(tool) }
    if (tool.on != null && tool.items.size == 1 && tool.tool.done != null) Press("Change the open PDF instead", modifier = Modifier.fillMaxWidth()) { tool.apart = false }
}

/** For a tool that changes the open PDF. Nothing is written over yet. */
@Composable
private fun Applying(desk: Desk, tool: ToolTab) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val colours = LocalColours.current
    val missing = tool.missing
    if (!missing.isNullOrEmpty()) Words(missing, color = colours.danger, lines = 3)
    val redacted = tool.on?.content?.done.orEmpty().contains(Tool.REDACT.done)
    if (redacted && (tool.tool == Tool.EDIT || tool.tool == Tool.UNMARK)) Words("Pages you have redacted are pictures now, and nothing in them can be changed. To do that, undo the redacting under “Changes”, do this first, and redact again.", color = colours.danger, lines = 6)
    else if (tool.tool == Tool.REDACT) Words("Edit text and remove watermarks before this: redacted pages become pictures. Your file stays as it is until you save.", color = colours.muted, lines = 4)
    else if (missing.isNullOrEmpty()) Words("This changes the PDF in your tab. The file itself stays as it is until you save.", color = colours.muted, lines = 3)
    Press("Apply", Kind.MAIN, missing == null && desk.busy == null, height = 44.dp, modifier = Modifier.fillMaxWidth()) { desk.tools.run(tool) }
    Press("Save as a new file", modifier = Modifier.fillMaxWidth(), height = 34.dp) { tool.apart = true }
    Press("Back without changing", modifier = Modifier.fillMaxWidth(), height = 34.dp) { desk.close(tool) }
}

@Composable
private fun SaveIn(desk: Desk, tool: ToolTab, item: Item?) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val colours = LocalColours.current
    if (item == null) {
        Words("Name", weight = FontWeight.SemiBold)
        Field(tool.name.orEmpty(), { tool.name = it }, "The title of the page", Modifier.fillMaxWidth())
    } else if ((tool.items.size == 1 || tool.tool == Tool.MERGE || tool.tool == Tool.COMPARE) && tool.tool != Tool.SPLIT && tool.tool != Tool.IMAGES) {
        Words("Name", weight = FontWeight.SemiBold)
        Field(tool.name ?: desk.tools.nameFor(tool, if (tool.tool == Tool.MERGE) tool.items.first() else if (tool.tool == Tool.COMPARE) tool.items.last() else item), { tool.name = it }, "Name of the new file", Modifier.fillMaxWidth())
    }
    Words("Save in", weight = FontWeight.SemiBold)
    var open by remember { mutableStateOf(false) }
    val settings = desk.store.settings
    Box {
        Row(Modifier.fillMaxWidth().border(1.dp, colours.line, RoundedCornerShape(8.dp)).pressable { open = true }.height(38.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Sign(LightboxIcons.Folder)
            Words(if (settings.isBeside && item != null) desk.tools.beside(tool) else desk.tools.folder(null).let { listOfNotNull(it.parentFile?.name, it.name).joinToString(", ") }, Modifier.weight(1f))
            Words("Change", color = colours.accentLine, weight = FontWeight.SemiBold)
        }
        if (open) Popover({ open = false }) {
            Card(Modifier.width(260.dp)) {
                MenuItem("Documents, Folix", icon = LightboxIcons.Check.takeIf { !settings.isBeside && settings.outFolder.isEmpty() }) { open = false; desk.store.change { it.copy(outBeside = false, outFolder = "") } }
                MenuItem("Next to the original", icon = LightboxIcons.Check.takeIf { settings.isBeside }) { open = false; desk.store.change { it.copy(outBeside = true) } }
                MenuItem("Choose a folder", icon = LightboxIcons.Check.takeIf { !settings.isBeside && settings.outFolder.isNotEmpty() }) { open = false; desk.pickOutFolder() }
            }
        }
    }
}

@Composable
private fun ColumnScope.Results(desk: Desk, tool: ToolTab, outcome: Outcome) {
    val colours = LocalColours.current
    val made = outcome.made
    val before = made.sumOf { it.from ?: 0 }
    val after = made.sumOf { it.file.length() }
    Words(if (made.isEmpty()) "It did not work" else if (made.size == 1) "Done" else "${made.size} files made", Modifier.padding(top = 14.dp), if (made.isEmpty()) colours.danger else colours.ink, FontWeight.SemiBold, 18)
    if (before > 0 && made.isNotEmpty()) Words("${size(before)} to ${size(after)}" + if (after < before) ", ${100 - after * 100 / before}% smaller" else "", color = colours.muted)
    outcome.note?.let { Words(it, Modifier.padding(top = 8.dp), colours.muted, lines = 6) }
    outcome.problems.forEach { Words(it, Modifier.padding(top = 8.dp), colours.danger, lines = 5) }
    val state = rememberLazyListState()
    Box(Modifier.weight(1f).padding(top = 12.dp)) {
        LazyColumn(Modifier.fillMaxSize(), state) {
            items(made) { one ->
                val isPdf = one.file.extension == "pdf"
                Row(Modifier.fillMaxWidth().pulledOut(one.file).pressable { if (isPdf) desk.open(one.file) else Sharing.show(desk, one.file) }.padding(horizontal = 6.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Sign(if (isPdf) LightboxIcons.Document else LightboxIcons.Image, color = colours.muted)
                    Column(Modifier.weight(1f)) { Words(one.file.name, weight = FontWeight.SemiBold, lines = 2); Words(size(one.file.length()), color = colours.muted) }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val first = made.firstOrNull()
        if (first != null) {
            if (made.size == 1 && first.file.extension == "pdf") Press("Open", Kind.MAIN, height = 44.dp, modifier = Modifier.fillMaxWidth()) { desk.open(first.file) }
            Press("Show in the folder", if (made.size == 1 && first.file.extension == "pdf") Kind.PLAIN else Kind.MAIN, height = 40.dp, modifier = Modifier.fillMaxWidth()) { Sharing.show(desk, first.file) }
            Press(if (made.size == 1) "Copy the file" else "Copy the files", modifier = Modifier.fillMaxWidth()) { Sharing.copy(desk, made.map { it.file }) }
        }
        Press("Change something", modifier = Modifier.fillMaxWidth()) { tool.outcome = null }
    }
}

// endregion

fun signOf(tool: Tool) = when (tool) {
    Tool.MERGE -> LightboxIcons.Merge; Tool.SPLIT -> LightboxIcons.Split; Tool.CROP -> LightboxIcons.Crop; Tool.COMPRESS, Tool.PICTURE_COMPRESS -> LightboxIcons.Compress; Tool.SIGN -> LightboxIcons.Sign; Tool.FORM -> LightboxIcons.Form
    Tool.EDGES -> LightboxIcons.PageNumbers; Tool.LOCK -> LightboxIcons.Lock; Tool.UNLOCK -> LightboxIcons.Unlock; Tool.WATERMARK -> LightboxIcons.Watermark; Tool.PICTURE_RESIZE -> LightboxIcons.Resize
    Tool.PICTURE -> LightboxIcons.Image; Tool.PICTURE_CONVERT -> LightboxIcons.Swap; Tool.PICTURE_DETAILS, Tool.CLEAN -> LightboxIcons.Hide
    Tool.EDIT -> LightboxIcons.EditText; Tool.REDACT -> LightboxIcons.Redact; Tool.UNMARK -> LightboxIcons.Eraser; Tool.OCR -> LightboxIcons.Ocr; Tool.TEXT -> LightboxIcons.Text; Tool.IMAGES -> LightboxIcons.Image; Tool.WEB -> LightboxIcons.Web
    Tool.GREY -> GreyIcon; Tool.STRAIGHT -> StraightIcon; Tool.HALVE -> HalveIcon; Tool.COMPARE -> CompareIcon
    Tool.STUDIO -> LightboxIcons.Print; Tool.REPAIR -> LightboxIcons.Repair; Tool.FLATTEN -> LightboxIcons.Flatten; Tool.INVERT -> LightboxIcons.Invert; Tool.DETAILS -> LightboxIcons.Info
}
