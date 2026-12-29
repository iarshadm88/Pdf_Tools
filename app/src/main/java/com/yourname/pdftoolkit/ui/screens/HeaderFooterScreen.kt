/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.ui.viewer.Chapter
import com.yourname.pdftoolkit.ui.viewer.Chapters
import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageRanges
import com.yourname.pdftoolkit.util.ToolSettingsStore
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class Which { ALL, NOT_FIRST, SOME }

private val INKS = listOf(
    0x000000 to R.string.color_black, 0x5F6368 to R.string.edge_grey, 0x1B3FE0 to R.string.edge_blue, 0xB3261E to R.string.edge_red, 0x1E7B34 to R.string.edge_green
)

private fun nameOf(spot: EdgeSpot) = when (spot) {
    EdgeSpot.TOP_LEFT -> R.string.edge_top_left
    EdgeSpot.TOP_CENTER -> R.string.edge_top_middle
    EdgeSpot.TOP_RIGHT -> R.string.edge_top_right
    EdgeSpot.BOTTOM_LEFT -> R.string.edge_bottom_left
    EdgeSpot.BOTTOM_CENTER -> R.string.edge_bottom_middle
    EdgeSpot.BOTTOM_RIGHT -> R.string.edge_bottom_right
}

/** The PDF without an earlier header and footer: the new ones take their place. */
private class Opened(val pages: CropPages, val chapters: List<Chapter>, val hadOne: Boolean, private val clean: File) {
    suspend fun close() {
        pages.close()
        clean.delete()
    }

    companion object {
        suspend fun open(context: Context, uri: Uri): Opened = withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "header_footer").apply { mkdirs() }
            folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60_000 }?.forEach { it.delete() }
            val file = File.createTempFile("source_", ".pdf", folder)
            try {
                (context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Nothing to read")).use { input -> file.outputStream().use { input.copyTo(it) } }
                var hadOne = false
                val chapters = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    hadOne = PdfHeaderFooter.isIn(document)
                    Chapters.read(document)
                }
                if (hadOne) {
                    val clean = File.createTempFile("clean_", ".pdf", folder)
                    PdfHeaderFooter.clean(file, clean)
                    clean.copyTo(file, overwrite = true)
                    clean.delete()
                }
                Opened(CropPages.open(file, emptyMap()), chapters, hadOne, file)
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
    }
}

/** Text, page numbers, dates and a logo at the top and the bottom of pages. */
@Composable
fun HeaderFooterScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_page_numbers)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    var opened by remember(file) { mutableStateOf<Opened?>(null) }
    var problem by remember(file) { mutableStateOf<Int?>(null) }
    LaunchedEffect(file) {
        if (file == null) return@LaunchedEffect
        var made: Opened? = null
        try {
            made = Opened.open(context, file.uri)
            opened = made
            kotlinx.coroutines.awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidPasswordException) {
            problem = R.string.crop_locked
        } catch (e: Throwable) {
            android.util.Log.w("HeaderFooter", "The PDF cannot be opened: ${e.javaClass.simpleName}")
            problem = R.string.crop_unreadable
        } finally {
            withContext(NonCancellable) { made?.close() }
        }
    }
    val settings = rememberEdgeSettings()
    val now = opened
    if (file == null || now == null || !settings.isLoaded) ToolStart(title, onNavigateBack, LightboxIcons.PageNumbers, stringResource(R.string.edge_no_pdf), picked, problem)
    else key(now) { Editor(title, onNavigateBack, file.name, file.formattedSize, picked, now, settings, run) }
    ToolOutcome(run, stringResource(R.string.edge_done))
}

@Composable
private fun Editor(
    title: String, onBack: () -> Unit, name: String, detail: String, picked: PickedPdf, opened: Opened, settings: EdgeSettings, run: ToolRun
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val count = opened.pages.sizes.size
    var which by remember { mutableStateOf(Which.ALL) }
    var some by remember { mutableStateOf("") }
    var room by remember { mutableStateOf(false) }
    var spot by remember { mutableStateOf(EdgeSpot.entries.firstOrNull { !settings.texts[it]?.text.isNullOrBlank() } ?: EdgeSpot.BOTTOM_RIGHT) }
    val parsed = if (which == Which.SOME) (PageRanges.parse(some, count) as? PageRanges.Result.Pages)?.pages?.map { it - 1 }?.toSet() else null
    val isWrong = which == Which.SOME && parsed == null
    val pages = when (which) {
        Which.ALL -> null
        Which.NOT_FIRST -> (1 until count).toSet()
        Which.SOME -> parsed
    }
    val today = remember { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date()) }
    val what = settings.asked(pages, room, today, name.substringBeforeLast("."))
    fun facts(index: Int) = PageFacts(index, count, Chapters.at(opened.chapters, index)?.title)
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(pages) { if (pages != null && pages.isNotEmpty() && shown !in pages) shown = pages.min() }

    val pick = rememberLauncherForActivityResult(PickFile()) { uri -> if (uri != null) scope.launch { settings.useLogo(context, uri, spot) } }
    fun pickLogo() = pick.safeLaunch(arrayOf("image/*"), context)
    val taken by produceState<List<Int>>(emptyList(), what, opened) {
        delay(400)
        value = if (what.isEmpty || what.makeRoom || isWrong) emptyList() else crowded(opened.pages, what, settings.logoShape, ::facts)
    }

    val preview: @Composable (Modifier) -> Unit = { place -> Edges(opened, what, shown, facts(shown), spot, { spot = it }, place) }
    ToolPage(title, onBack, preview = preview, previewHeight = 292.dp, bottom = {
        ToolAction(run, stringResource(R.string.edge_save), stringResource(R.string.edge_working), enabled = !what.isEmpty && !isWrong && (pages == null || pages.isNotEmpty())) {
            run.save(FileManager.keepName(name), name, OperationType.PAGE_NUMBER) { output, onProgress ->
                val done = PdfHeaderFooter.write(opened.pages.file, output, what, { index, _ -> facts(index) }, onProgress)
                context.resources.getQuantityString(R.plurals.edge_done_note, done, done)
            }
        }
    }) {
        ToolFile(name, detail, picked::pick)
        if (opened.hadOne) ToolCard(stringResource(R.string.edge_has_one)) {
            Text(stringResource(R.string.edge_has_one_note), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
            QuietButton(stringResource(R.string.edge_remove), {
                run.save(FileManager.keepName(name), name, OperationType.PAGE_NUMBER) { output, onProgress ->
                    onProgress(0.4f)
                    // It was taken out when the PDF was opened.
                    withContext(Dispatchers.IO) { opened.pages.file.copyTo(output, overwrite = true) }
                    context.getString(R.string.edge_removed)
                }
            }, danger = true)
        }
        ToolCard(stringResource(nameOf(spot))) {
            EdgeText(settings, spot, opened.chapters.isNotEmpty())
            val hasLogo = settings.logo != null && settings.logoSpot == spot
            if (!hasLogo) PillButton(
                LightboxIcons.Image, stringResource(if (settings.logo == null) R.string.edge_add_logo else R.string.edge_logo_here),
                { if (settings.logo == null) pickLogo() else settings.logoSpot = spot }, Modifier.fillMaxWidth()
            ) else {
                ToolSlider(
                    stringResource(R.string.edge_logo_size), stringResource(R.string.edge_mm, (settings.logoHeight * 25.4f / 72f).toInt()), settings.logoHeight, 14f..86f,
                    { settings.logoHeight = it }
                )
                Row {
                    QuietButton(stringResource(R.string.edge_other_logo), ::pickLogo)
                    QuietButton(stringResource(R.string.edge_no_logo), { settings.forgetLogo(context) }, danger = true)
                }
            }
        }
        if (taken.isNotEmpty() || room) ToolCard {
            if (taken.isNotEmpty()) Text(
                pluralStringResource(R.plurals.edge_taken, taken.size, PageRanges.format(taken.take(12).map { it + 1 }) + if (taken.size > 12) "\u2026" else ""),
                style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.danger
            )
            ToolSwitch(stringResource(R.string.edge_room), room, stringResource(R.string.edge_room_note)) { room = it }
        }
        if (count > 1) ToolCard(stringResource(R.string.edge_pages)) {
            ChoicePills(
                listOf(Which.ALL to stringResource(R.string.crop_which_all), Which.NOT_FIRST to stringResource(R.string.edge_not_first), Which.SOME to stringResource(R.string.crop_which_some)),
                which, { which = it }
            )
            if (which == Which.SOME) OutlinedTextField(
                some, { some = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.crop_pages_label)) }, isError = some.isNotBlank() && isWrong,
                supportingText = if (some.isNotBlank() && isWrong) ({ Text(stringResource(R.string.crop_pages_wrong, count)) }) else null, shape = RoundedCornerShape(16.dp)
            )
            ToolStepper(stringResource(R.string.edge_shown, count), shown + 1, 1..count) { shown = it - 1 }
            ToolSwitch(stringResource(R.string.edge_mirror), settings.mirror, stringResource(R.string.edge_mirror_note)) { settings.mirror = it }
        }
        if (settings.texts.values.any { PdfHeaderFooter.PAGE in it.text || PdfHeaderFooter.PAGES in it.text }) ToolCard(stringResource(R.string.edge_numbers)) {
            ToolStepper(stringResource(R.string.edge_start), settings.firstNumber, 0..99_999) { settings.firstNumber = it }
            ChoicePills(listOf(NumberStyle.DIGITS to "1, 2, 3", NumberStyle.ROMAN to "i, ii, iii", NumberStyle.LETTERS to "A, B, C"), settings.style, { settings.style = it })
        }
        ToolCard(stringResource(R.string.tool_look)) {
            ToolSlider(stringResource(R.string.tool_text_size), stringResource(R.string.tool_points, settings.fontSize.toInt()), settings.fontSize, 6f..24f, { settings.fontSize = it })
            ToolSlider(
                stringResource(R.string.edge_distance), stringResource(R.string.edge_mm, (settings.marginY * 25.4f / 72f).toInt()), settings.marginY, 12f..86f, { settings.marginY = it }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                INKS.forEach { (ink, label) ->
                    val called = stringResource(label)
                    val on = ink == settings.color
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton) { settings.color = ink }.semantics { contentDescription = called }
                            .border(if (on) 3.dp else 0.dp, if (on) Lightbox.colors.accentLine else Color.Transparent, CircleShape).padding(7.dp)
                            .background(Color(0xFF000000 or ink.toLong()), CircleShape).border(1.dp, Lightbox.colors.outline, CircleShape),
                        Alignment.Center
                    ) { if (on) Icon(LightboxIcons.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                }
            }
            ToolSwitch(stringResource(R.string.edge_bold), settings.bold) { settings.bold = it }
            ToolSwitch(stringResource(R.string.edge_line), settings.line) { settings.line = it }
        }
    }
}

/** What is written in one place, with the parts that fill themselves in. */
@Composable
private fun EdgeText(settings: EdgeSettings, spot: EdgeSpot, hasChapters: Boolean) {
    val value = settings.texts[spot] ?: TextFieldValue()
    fun put(next: TextFieldValue) { settings.texts[spot] = next }
    OutlinedTextField(
        value, { put(withoutTornParts(value, it)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.edge_text)) }, maxLines = 3,
        visualTransformation = PartsInColor(Lightbox.colors.accentLine), shape = RoundedCornerShape(16.dp)
    )
    Chips(
        listOf(
            PdfHeaderFooter.PAGE to stringResource(R.string.edge_part_page), PdfHeaderFooter.PAGES to stringResource(R.string.edge_part_pages),
            PdfHeaderFooter.DATE to stringResource(R.string.edge_part_date), PdfHeaderFooter.FILE to stringResource(R.string.edge_part_file)
        ) + if (hasChapters) listOf(PdfHeaderFooter.CHAPTER to stringResource(R.string.edge_part_chapter)) else emptyList()
    ) { part ->
        val at = value.selection
        put(TextFieldValue(value.text.replaceRange(at.min, at.max, part), TextRange(at.min + part.length)))
    }
    if (value.text.isBlank()) {
        Text(stringResource(R.string.edge_quick), style = MaterialTheme.typography.titleSmall)
        val (page, pages) = PdfHeaderFooter.PAGE to PdfHeaderFooter.PAGES
        Chips(listOf(page to "3", "$page of $pages" to "3 of 12", "Page $page" to "Page 3", "Page $page of $pages" to "Page 3 of 12"), false) { put(TextFieldValue(it, TextRange(it.length))) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(options: List<Pair<String, String>>, isPart: Boolean = true, onChoose: (String) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    options.forEach { (value, label) ->
        Row(
            Modifier.padding(bottom = 8.dp).clip(CircleShape).background(Lightbox.colors.ground).clickable(role = Role.Button) { onChoose(value) }.heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically
        ) {
            if (isPart) Icon(LightboxIcons.Plus, null, Modifier.size(16.dp), tint = Lightbox.colors.accentLine)
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Deleting into a part such as [page] takes all of it, instead of leaving brackets that mean nothing. */
internal fun withoutTornParts(before: TextFieldValue, after: TextFieldValue): TextFieldValue {
    if (after.text.length != before.text.length - 1) return after
    val at = after.selection.min
    if (after.text != before.text.removeRange(at.coerceAtMost(before.text.length - 1), (at + 1).coerceAtMost(before.text.length))) return after
    for (part in PdfHeaderFooter.PARTS) {
        var from = before.text.indexOf(part)
        while (from >= 0) {
            if (at in from until from + part.length) return TextFieldValue(before.text.removeRange(from, from + part.length), TextRange(from))
            from = before.text.indexOf(part, from + 1)
        }
    }
    return after
}

private class PartsInColor(private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val spans = PdfHeaderFooter.PARTS.flatMap { part ->
            Regex.fromLiteral(part).findAll(text.text).map { AnnotatedString.Range(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1) }
        }
        return TransformedText(AnnotatedString(text.text, spans), OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is PartsInColor && other.color == color
    override fun hashCode() = color.hashCode()
}

/** The top and the bottom of a page, with everything on them, and the six places to tap. */
@Composable
private fun Edges(opened: Opened, what: HeaderFooter, page: Int, facts: PageFacts, spot: EdgeSpot, onSpot: (EdgeSpot) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(opened, what, page) {
        // Neither typing nor a moving slider needs a picture of each step.
        if (picture != null) delay(200)
        try {
            withContext(Dispatchers.IO) {
                val single = PreviewPages.single(context, Uri.fromFile(opened.pages.file), page) ?: return@withContext null
                val output = PreviewPages.output(context)
                try {
                    // One page that stands for its place in the whole PDF.
                    PdfHeaderFooter.write(single, output, what, { _, _ -> facts })
                    CropPages.open(output, emptyMap()).let { try { it.picture(0, 1500) } finally { it.close() } }
                } finally {
                    output.delete()
                }
            }?.let { picture = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("HeaderFooter", "No preview: ${e.javaClass.simpleName}")
        }
    }
    Column(modifier.widthIn(max = 640.dp), Arrangement.spacedBy(6.dp)) {
        listOf(true, false).forEach { top ->
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Lightbox.colors.paper).clipToBounds()) {
                val now = picture
                if (now != null) Image(
                    now.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = if (top) Alignment.TopCenter else Alignment.BottomCenter
                ) else if (top) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
                Row(Modifier.fillMaxSize().padding(4.dp), Arrangement.spacedBy(4.dp)) {
                    EdgeSpot.entries.filter { it.isTop == top }.forEach { place ->
                        val turnsOver = what.mirror && page % 2 == 1
                        // The place on the screen is the place on this page, also when left and right have changed.
                        val meant = if (turnsOver) place.mirrored else place
                        val on = meant == spot
                        val isEmpty = what.texts[meant].isNullOrBlank() && !(what.logo != null && what.logoSpot == meant)
                        val called = stringResource(nameOf(meant))
                        val state = if (isEmpty) stringResource(R.string.edge_empty) else what.texts[meant].orEmpty()
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp))
                                .border(if (on) 2.dp else 1.dp, if (on) Color(0xFF1B3FE0) else Color(0x33000000), RoundedCornerShape(6.dp))
                                .selectable(on, role = Role.Tab) { onSpot(meant) }.semantics { contentDescription = called; stateDescription = state },
                            if (top) Alignment.TopCenter else Alignment.BottomCenter
                        ) {
                            if (isEmpty) Icon(LightboxIcons.Plus, null, Modifier.padding(8.dp).size(20.dp), tint = if (on) Color(0xFF1B3FE0) else Color(0xFF6B7176))
                        }
                    }
                }
            }
        }
    }
}

/** On which pages there is something already where this would go. Looks at some of them if there are many. */
private suspend fun crowded(pages: CropPages, what: HeaderFooter, logoShape: Float?, facts: (Int) -> PageFacts): List<Int> {
    val asked = (what.pages?.sorted() ?: pages.sizes.indices.toList())
    val step = (asked.size + 23) / 24
    return asked.filterIndexed { at, _ -> at % step.coerceAtLeast(1) == 0 }.filter { index ->
        val size = pages.sizes[index]
        val places = PdfHeaderFooter.places(size.width, size.height, what, facts(index), if (what.logo == null) null else logoShape)
        if (places.isEmpty()) return@filter false
        val picture = pages.picture(index, 800) ?: return@filter false
        withContext(Dispatchers.Default) {
            val pixels = IntArray(picture.width * picture.height)
            picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
            val found = places.any { isTaken(pixels, picture.width, picture.height, it) }
            picture.recycle()
            found
        }
    }
}

/** Whether there is more than one colour in this part of a picture. A coloured edge is fine to write on, letters are not. */
internal fun isTaken(pixels: IntArray, width: Int, height: Int, box: PageBox): Boolean {
    val xs = (box.left * width).toInt().coerceIn(0, width - 1)..(box.right * width).toInt().coerceIn(0, width - 1)
    val ys = (box.top * height).toInt().coerceIn(0, height - 1)..(box.bottom * height).toInt().coerceIn(0, height - 1)
    val seen = HashMap<Int, Int>()
    for (y in ys) for (x in xs) seen.merge(pixels[y * width + x] and 0xE0E0E0, 1, Int::plus)
    val all = seen.values.sum()
    return all > 0 && all - seen.values.max() > maxOf(2, all / 100)
}

/** Everything that can be set, kept for the next time. */
@Stable
private class EdgeSettings {
    val texts = mutableStateMapOf<EdgeSpot, TextFieldValue>()
    var logo by mutableStateOf<File?>(null)
    var logoShape by mutableFloatStateOf(1f)
    var logoSpot by mutableStateOf(EdgeSpot.TOP_LEFT)
    var logoHeight by mutableFloatStateOf(28f)
    var fontSize by mutableFloatStateOf(10f)
    var color by mutableIntStateOf(0)
    var bold by mutableStateOf(false)
    var marginY by mutableFloatStateOf(28f)
    var line by mutableStateOf(false)
    var firstNumber by mutableIntStateOf(1)
    var style by mutableStateOf(NumberStyle.DIGITS)
    var mirror by mutableStateOf(false)
    var isLoaded by mutableStateOf(false)

    fun asked(pages: Set<Int>?, room: Boolean, date: String, name: String) = HeaderFooter(
        texts.mapValues { it.value.text }.filterValues { it.isNotBlank() }, logo, logoSpot, logoHeight, fontSize, color, bold, marginY = marginY, line = line, pages = pages,
        firstNumber = firstNumber, style = style, mirror = mirror, makeRoom = room, date = date, fileName = name
    )

    suspend fun load(context: Context) {
        val saved = ToolSettingsStore.loadString(context, TOOL, "all")
        try {
            if (saved == null) old(context) else JSONObject(saved).let { all ->
                all.getJSONObject("texts").let { texts -> texts.keys().forEach { key -> this.texts[EdgeSpot.valueOf(key)] = texts.getString(key).let { TextFieldValue(it, TextRange(it.length)) } } }
                logoSpot = EdgeSpot.valueOf(all.getString("logoSpot"))
                logoHeight = all.getDouble("logoHeight").toFloat().coerceIn(14f, 86f)
                fontSize = all.getDouble("size").toFloat().coerceIn(6f, 24f)
                color = all.getInt("color")
                bold = all.getBoolean("bold")
                marginY = all.getDouble("distance").toFloat().coerceIn(12f, 86f)
                line = all.getBoolean("line")
                style = NumberStyle.valueOf(all.getString("style"))
                mirror = all.getBoolean("mirror")
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Settings from another version. The usual ones do.
        }
        if (texts.isEmpty() && saved == null) texts[EdgeSpot.BOTTOM_RIGHT] = TextFieldValue("${PdfHeaderFooter.PAGE} of ${PdfHeaderFooter.PAGES}")
        file(context).takeIf { it.length() > 0 }?.let { if (look(it)) logo = it }
        isLoaded = true
    }

    /** What was chosen for page numbers, before there was more than those. */
    private suspend fun old(context: Context) {
        val spot = ToolSettingsStore.loadString(context, "page_number", "position")?.let { EdgeSpot.valueOf(it) } ?: EdgeSpot.BOTTOM_RIGHT
        val (page, pages) = PdfHeaderFooter.PAGE to PdfHeaderFooter.PAGES
        texts[spot] = when (ToolSettingsStore.loadString(context, "page_number", "format")) {
            "SIMPLE" -> page
            "PREFIXED" -> "Page $page"
            "PREFIXED_WITH_TOTAL" -> "Page $page of $pages"
            else -> "$page of $pages"
        }.let { TextFieldValue(it, TextRange(it.length)) }
        ToolSettingsStore.loadString(context, "page_number", "font_size")?.toFloatOrNull()?.let { fontSize = it.coerceIn(6f, 24f) }
    }

    fun written(): String = JSONObject().apply {
        put("texts", JSONObject().apply { texts.forEach { (spot, value) -> if (value.text.isNotBlank()) put(spot.name, value.text) } })
        put("logoSpot", logoSpot.name); put("logoHeight", logoHeight.toDouble()); put("size", fontSize.toDouble()); put("color", color); put("bold", bold)
        put("distance", marginY.toDouble()); put("line", line); put("style", style.name); put("mirror", mirror)
    }.toString()

    private fun look(file: File): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return false
        logoShape = size.outWidth.toFloat() / size.outHeight
        return true
    }

    /** Keeps a copy, so that it is there the next time, also when the picture is gone. */
    suspend fun useLogo(context: Context, uri: Uri, spot: EdgeSpot) {
        val copy = withContext(Dispatchers.IO) {
            try {
                // A name of its own each time, or the preview would not notice that it is another picture.
                val next = File(folder(context), "logo_${System.currentTimeMillis()}")
                context.contentResolver.openInputStream(uri)!!.use { input -> next.outputStream().use { input.copyTo(it) } }
                if (look(next)) next.also { kept -> folder(context).listFiles()?.filter { it != kept }?.forEach { it.delete() } } else { next.delete(); null }
            } catch (e: Exception) {
                null
            }
        }
        if (copy == null) {
            android.widget.Toast.makeText(context, R.string.edge_logo_unreadable, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        logo = copy
        logoSpot = spot
    }

    fun forgetLogo(context: Context) {
        logo = null
        folder(context).listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val TOOL = "header_footer"
        private fun folder(context: Context) = File(context.filesDir, "header_footer").apply { mkdirs() }
        private fun file(context: Context) = folder(context).listFiles()?.maxByOrNull { it.lastModified() } ?: File(folder(context), "none")
    }
}

@Composable
private fun rememberEdgeSettings(): EdgeSettings {
    val context = LocalContext.current
    val settings = remember { EdgeSettings() }
    LaunchedEffect(settings) {
        settings.load(context)
        snapshotFlow { settings.written() }.collect { ToolSettingsStore.saveString(context, EdgeSettings.TOOL, "all", it) }
    }
    return settings
}
