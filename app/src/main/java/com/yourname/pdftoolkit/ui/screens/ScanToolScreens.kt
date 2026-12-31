package com.yourname.pdftoolkit.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.QuietButton
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

// region Black and white

/** Takes the colours out. Text stays text, unlike with a scanner. */
@Composable
fun GreyScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_grey)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    val opened = rememberOpenedPdf(file?.uri)
    val pages = opened.pages
    if (file == null || pages == null) ToolStart(title, onNavigateBack, LightboxIcons.Grey, stringResource(R.string.grey_no_pdf), picked, opened.problem)
    else key(pages) {
        var page by remember { mutableIntStateOf(0) }
        val preview: @Composable (Modifier) -> Unit = { place ->
            ToolPreview(Uri.fromFile(pages.file), null, place, page) { input, output -> Grey.write(File(input.path!!), output); true }
        }
        ToolPage(title, onNavigateBack, preview = preview, previewHeight = tallPreview(), bottom = {
            ToolAction(run, stringResource(R.string.grey_action), stringResource(R.string.grey_working)) {
                run.save(FileManager.keepName(file.name), file.name, OperationType.GREY) { output, onProgress ->
                    val done = withContext(Dispatchers.IO) { val scope = this; Grey.write(pages.file, output) { scope.ensureActive(); onProgress(it) } }
                    if (done == 0) context.getString(R.string.grey_none) else context.resources.getQuantityString(R.plurals.grey_done_note, done, done)
                }
            }
        }) {
            ToolFile(file.name, file.formattedSize, picked::pick)
            PageStepper(pages, page) { page = it }
            ToolNote(stringResource(R.string.grey_note))
        }
    }
    ToolOutcome(run, stringResource(R.string.grey_done))
}

@Composable
private fun PageStepper(pages: CropPages, page: Int, onPage: (Int) -> Unit) {
    if (pages.sizes.size > 1) ToolCard { ToolStepper(stringResource(R.string.edge_shown, pages.sizes.size), page + 1, 1..pages.sizes.size) { onPage(it - 1) } }
}

@Composable
private fun Waiting() = CircularProgressIndicator(Modifier.size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)

// endregion

// region Straighten scans

/** Turns crooked scans level and cuts off what is around the paper. */
@Composable
fun StraightenScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val title = stringResource(R.string.tool_straighten)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    val opened = rememberOpenedPdf(file?.uri)
    val pages = opened.pages
    if (file == null || pages == null) ToolStart(title, onNavigateBack, LightboxIcons.Straight, stringResource(R.string.straighten_no_pdf), picked, opened.problem)
    else key(pages) { Straighten(title, onNavigateBack, file.name, file.formattedSize, picked, pages, run) }
    ToolOutcome(run, stringResource(R.string.straighten_done))
}

/** What was found on each page, and what the person made of it. */
@Stable
internal class StraightState(private val pages: CropPages) {
    /** Null for pages that are not scans. */
    val found = mutableStateMapOf<Int, FoundSheet?>()
    val byHand = mutableStateMapOf<Int, Corners>()
    var asIs by mutableStateOf(emptySet<Int>())
    var cutEdges by mutableStateOf(true)
    val count get() = pages.sizes.size
    val scans get() = found.values.count { it != null }
    val isDone get() = found.size == count

    fun cornersOf(index: Int): Corners {
        if (index in asIs) return Corners.WHOLE
        byHand[index]?.let { return it }
        val sheet = found[index] ?: return Corners.WHOLE
        val size = pages.sizes[index]
        return if (cutEdges || !sheet.hasEdges) sheet.corners else if (abs(sheet.degrees) < 0.05f) Corners.WHOLE else Corners.turned(size.width, size.height, sheet.degrees)
    }

    fun changes(): Map<Int, Corners> = (0 until count).associateWith(::cornersOf).filterValues { !it.isWhole }
}

@Composable
private fun Straighten(title: String, onBack: () -> Unit, name: String, detail: String, picked: PickedPdf, pages: CropPages, run: ToolRun) {
    val context = LocalContext.current
    val state = remember { StraightState(pages) }
    var page by remember { mutableIntStateOf(0) }
    var after by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            try {
                PDDocument.load(pages.file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    // The page on the screen comes first.
                    while (state.found.size < pages.sizes.size) {
                        ensureActive()
                        val next = if (page !in state.found) page else (0 until pages.sizes.size).first { it !in state.found }
                        state.found[next] = try { Straightener.find(document, pages, next) } catch (e: CancellationException) { throw e } catch (e: Throwable) { null }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                pages.sizes.indices.forEach { if (it !in state.found) state.found[it] = null }
            }
        }
    }
    val corners = state.cornersOf(page)
    val isScan = state.found[page] != null
    val now by produceState<Pair<Int, Bitmap>?>(null, page) { value = pages.picture(page, 1500)?.let { page to it } }
    val made by produceState<Triple<Int, Corners, Bitmap>?>(null, page, corners, after) {
        if (!after || corners.isWhole) return@produceState
        if (value?.first == page) delay(150)
        value = try {
            withContext(Dispatchers.IO) {
                val single = PreviewPages.single(context, Uri.fromFile(pages.file), page) ?: return@withContext null
                val output = PreviewPages.output(context)
                try {
                    val alone = CropPages.open(single, emptyMap())
                    try { Straightener.write(alone, output, mapOf(0 to corners)) } finally { alone.close() }
                    val result = CropPages.open(output, emptyMap())
                    try { result.picture(0, 1500)?.let { Triple(page, corners, it) } } finally { result.close() }
                } finally {
                    output.delete()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        } ?: value
    }

    val preview: @Composable (Modifier) -> Unit = { place ->
        Box(place, Alignment.Center) {
            val before = now?.takeIf { it.first == page }?.second
            val result = made?.takeIf { it.first == page }?.third
            if (after && !corners.isWhole) { if (result == null) Waiting() else PageSheet(result, stringResource(R.string.straighten_after_page, page + 1)) }
            else if (before == null) Waiting()
            else PageSheet(before, stringResource(R.string.unwatermark_page, page + 1)) {
                if (!after && isScan && page !in state.asIs) CornerFrame(page, corners) { state.byHand[page] = it }
            }
        }
    }
    val action = stringResource(R.string.straighten_action)
    val changed = state.changes()
    ToolPage(title, onBack, preview = preview, previewHeight = tallPreview(), bottom = {
        if (!state.isDone) OperationProgress(state.found.size / state.count.toFloat(), stringResource(R.string.straighten_looking))
        else ToolAction(run, action, stringResource(R.string.straighten_working), enabled = changed.isNotEmpty()) {
            run.save(FileManager.keepName(name), name, OperationType.STRAIGHTEN) { output, onProgress ->
                val anew = withContext(Dispatchers.IO) { val scope = this; Straightener.write(pages, output, changed) { scope.ensureActive(); onProgress(it) } }
                val note = context.resources.getQuantityString(R.plurals.straighten_done_note, changed.size, changed.size)
                if (anew == 0) note else note + "\n" + context.resources.getQuantityString(R.plurals.straighten_done_anew, anew, anew)
            }
        }
    }) {
        ToolCard {
            ChoicePills(listOf(false to stringResource(R.string.straighten_now), true to stringResource(R.string.straighten_after)), after, { after = it })
            if (state.count > 1) ToolStepper(stringResource(R.string.edge_shown, state.count), page + 1, 1..state.count) { page = it - 1 }
        }
        StraightSettings(state, page, changed.size)
        ToolFile(name, detail, picked::pick)
    }
}

@Composable
internal fun StraightSettings(state: StraightState, page: Int, changed: Int) {
    val sheet = state.found[page]
    ToolCard(stringResource(R.string.cd_page_number, page + 1)) {
        val said = when {
            page !in state.found -> stringResource(R.string.straighten_looking)
            sheet == null -> stringResource(R.string.straighten_not_scan)
            page in state.asIs -> stringResource(R.string.straighten_kept)
            page in state.byHand -> stringResource(R.string.straighten_by_hand)
            else -> listOfNotNull(
                if (abs(sheet.degrees) >= 0.05f) stringResource(R.string.straighten_turned, abs(sheet.degrees)) else stringResource(R.string.straighten_level),
                stringResource(if (sheet.hasEdges) R.string.straighten_edges else R.string.straighten_no_edges)
            ).joinToString(" ")
        }
        Text(said, style = MaterialTheme.typography.bodyMedium)
        if (sheet != null) {
            if (page !in state.asIs) Text(stringResource(R.string.straighten_pull), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
            if (page in state.byHand && page !in state.asIs) QuietButton(stringResource(R.string.straighten_back), { state.byHand.remove(page) })
            ToolSwitch(stringResource(R.string.straighten_leave), page in state.asIs) { state.asIs = if (it) state.asIs + page else state.asIs - page }
        }
    }
    if (state.isDone) ToolNote(
        if (state.scans == 0) stringResource(R.string.straighten_no_scans)
        else (if (changed == 0) stringResource(R.string.straighten_nothing) else pluralStringResource(R.plurals.straighten_pages, changed, changed)) +
            (state.count - state.scans).let { if (it > 0) " " + pluralStringResource(R.plurals.straighten_text_pages, it, it) else "" }
    )
    if (state.scans > 0) ToolCard(stringResource(R.string.straighten_how)) {
        ChoiceWithNote(stringResource(R.string.straighten_cut), stringResource(R.string.straighten_cut_note), state.cutEdges) { state.cutEdges = true }
        ChoiceWithNote(stringResource(R.string.straighten_only), stringResource(R.string.straighten_only_note), !state.cutEdges) { state.cutEdges = false }
    }
    if (state.scans > 0) ToolNote(stringResource(R.string.straighten_note))
}

/** The corners of the paper, to pull. What is outside gets dark. */
@Composable
internal fun BoxScope.CornerFrame(page: Int, corners: Corners, onCorners: (Corners) -> Unit) {
    val line = Lightbox.colors.accent
    val now by rememberUpdatedState(corners)
    val change by rememberUpdatedState(onCorners)
    var held by remember { mutableIntStateOf(-1) }
    val words = stringResource(R.string.straighten_corners, page + 1)
    Canvas(
        Modifier.matchParentSize().semantics { contentDescription = words }.pointerInput(page) {
            detectDragGestures(
                // Whichever corner is nearest, so that no finger has to hide it.
                onDragStart = { at -> held = now.all.indices.minByOrNull { hypot(now.all[it].x * size.width - at.x, now.all[it].y * size.height - at.y) } ?: -1 },
                onDragEnd = { held = -1 }, onDragCancel = { held = -1 }
            ) { event, by ->
                event.consume()
                if (held < 0) return@detectDragGestures
                val old = now.all[held]
                val next = now.with(held, At((old.x + by.x / size.width).coerceIn(-0.05f, 1.05f), (old.y + by.y / size.height).coerceIn(-0.05f, 1.05f)))
                if (next.isSound) change(next)
            }
        }
    ) {
        val on = corners.all.map { Offset(it.x * size.width, it.y * size.height) }
        val frame = Path().apply { moveTo(on[0].x, on[0].y); on.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        val outside = Path().apply { op(Path().apply { addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }, frame, PathOperation.Difference) }
        drawPath(outside, Color.Black.copy(alpha = 0.45f))
        drawPath(frame, line, style = Stroke(2.dp.toPx()))
        on.forEachIndexed { i, at -> val wide = (if (held == i) 12 else 9).dp.toPx(); drawCircle(Color.White, wide, at); drawCircle(line, wide, at, style = Stroke(3.dp.toPx())) }
    }
}

// endregion

// region Halve pages

/** Cuts pages in two, such as scans of an open book. */
@Composable
fun HalveScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val title = stringResource(R.string.tool_halve)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    val opened = rememberOpenedPdf(file?.uri)
    val pages = opened.pages
    if (file == null || pages == null) ToolStart(title, onNavigateBack, LightboxIcons.Halve, stringResource(R.string.halve_no_pdf), picked, opened.problem)
    else key(pages) { Halve(title, onNavigateBack, file.name, file.formattedSize, picked, pages, run) }
    ToolOutcome(run, stringResource(R.string.halve_done))
}

@Composable
private fun Halve(title: String, onBack: () -> Unit, name: String, detail: String, picked: PickedPdf, pages: CropPages, run: ToolRun) {
    val context = LocalContext.current
    val count = pages.sizes.size
    var cuts by remember { mutableStateOf(pages.sizes.indices.filter { pages.sizes[it].let { size -> Halver.isWide(size.width, size.height) } }.associateWith { Halving() }) }
    var second by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(cuts.keys.minOrNull() ?: 0) }
    // Where each fold is. Lines that were pulled by then stay where they are.
    var looked by remember { mutableIntStateOf(0) }
    val wide = remember { cuts.keys.sorted() }
    val pulled = remember { mutableSetOf<Int>() }
    LaunchedEffect(Unit) {
        for (index in wide) {
            val at = pages.picture(index, 700)?.let { picture ->
                withContext(Dispatchers.Default) { val (w, h) = picture.width to picture.height; val light = Straightener.light(picture); picture.recycle(); Halver.fold(light, w, h) }
            }
            if (at != null && index !in pulled) cuts[index]?.let { if (!it.across) cuts = cuts + (index to it.copy(at = at)) }
            looked++
        }
    }
    val now by produceState<Pair<Int, Bitmap>?>(null, page) { value = pages.picture(page, 1500)?.let { page to it } }
    val preview: @Composable (Modifier) -> Unit = { place ->
        Box(place, Alignment.Center) {
            val picture = now?.takeIf { it.first == page }?.second
            if (picture == null) Waiting()
            else PageSheet(picture, stringResource(R.string.unwatermark_page, page + 1)) {
                cuts[page]?.let { cut -> CutLine(page, cut, page + 1 + cuts.keys.count { it < page }, second) { pulled += page; cuts = cuts + (page to it) } }
            }
        }
    }
    val action = stringResource(R.string.halve_action)
    ToolPage(title, onBack, preview = preview, previewHeight = tallPreview(), bottom = {
        if (looked < wide.size) OperationProgress(looked / wide.size.toFloat(), stringResource(R.string.halve_looking))
        else ToolAction(run, action, stringResource(R.string.halve_working), enabled = cuts.isNotEmpty()) {
            val these = cuts
            val turned = second
            run.save(FileManager.keepName(name), name, OperationType.HALVE) { output, onProgress ->
                val total = withContext(Dispatchers.IO) { val scope = this; Halver.write(pages.file, output, these, turned) { scope.ensureActive(); onProgress(it) } }
                context.resources.getQuantityString(R.plurals.halve_done_note, total, total)
            }
        }
    }) {
        PageStepper(pages, page) { page = it }
        HalveSettings(count, page, cuts, second, { changed -> pulled += pages.sizes.indices; cuts = changed }, { second = it })
        ToolFile(name, detail, picked::pick)
        ToolNote(stringResource(R.string.halve_note))
    }
}

@Composable
internal fun HalveSettings(count: Int, page: Int, cuts: Map<Int, Halving>, second: Boolean, onCuts: (Map<Int, Halving>) -> Unit, onSecond: (Boolean) -> Unit) {
    val cut = cuts[page]
    ToolCard(if (cuts.isEmpty()) stringResource(R.string.halve_none) else pluralStringResource(R.plurals.halve_becomes, count, count, count + cuts.size)) {
        Text(
            stringResource(if (cuts.isEmpty()) R.string.halve_none_note else R.string.halve_pull), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
        )
        ToolSwitch(stringResource(R.string.halve_this, page + 1), cut != null) { onCuts(if (it) cuts + (page to (cuts.values.firstOrNull() ?: Halving())) else cuts - page) }
        if (cut != null) {
            ChoicePills(
                listOf(false to stringResource(R.string.halve_sides), true to stringResource(R.string.halve_across)), cut.across,
                { if (it != cut.across) onCuts(cuts + (page to Halving(across = it))) }
            )
        }
        if (cut != null && cuts.size > 1 && cuts.values.any { it != cut }) QuietButton(stringResource(R.string.halve_same), { onCuts(cuts.mapValues { cut }) })
        if (cuts.size < count && count > 1) QuietButton(stringResource(R.string.halve_all), { onCuts((0 until count).associateWith { cuts[it] ?: cut ?: Halving() }) })
    }
    if (cuts.isNotEmpty()) {
        val across = (cut ?: cuts.values.first()).across
        ToolCard(stringResource(R.string.halve_first)) {
            ChoicePills(
                listOf(false to stringResource(if (across) R.string.halve_upper else R.string.halve_left), true to stringResource(if (across) R.string.halve_lower else R.string.halve_right)), second, onSecond
            )
            if (!across) Text(stringResource(R.string.halve_right_note), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
        }
    }
}

/** Where the page is cut, to pull, and which half becomes which page. */
@OptIn(ExperimentalTextApi::class)
@Composable
internal fun BoxScope.CutLine(page: Int, cut: Halving, first: Int, second: Boolean, onCut: (Halving) -> Unit) {
    val line = Lightbox.colors.accent
    val now by rememberUpdatedState(cut)
    val change by rememberUpdatedState(onCut)
    val measure = rememberTextMeasurer()
    val words = stringResource(R.string.halve_line, page + 1)
    Canvas(
        Modifier.matchParentSize().semantics {
            contentDescription = words
            progressBarRangeInfo = ProgressBarRangeInfo(cut.at, 0.05f..0.95f)
            setProgress { change(now.copy(at = it.coerceIn(0.05f, 0.95f))); true }
        }.pointerInput(page) {
            detectDragGestures { event, by ->
                event.consume()
                change(now.copy(at = (now.at + if (now.across) by.y / size.height else by.x / size.width).coerceIn(0.05f, 0.95f)))
            }
        }
    ) {
        val from = if (cut.across) Offset(0f, cut.at * size.height) else Offset(cut.at * size.width, 0f)
        val to = if (cut.across) Offset(size.width, from.y) else Offset(from.x, size.height)
        drawLine(line, from, to, 3.dp.toPx())
        val knob = Offset((from.x + to.x) / 2, (from.y + to.y) / 2)
        drawCircle(Color.White, 13.dp.toPx(), knob); drawCircle(line, 13.dp.toPx(), knob, style = Stroke(3.dp.toPx()))
        for (half in 0..1) {
            val middle = if (cut.across) Offset(size.width / 4, if (half == 0) from.y / 2 else (from.y + size.height) / 2) else Offset(if (half == 0) from.x / 2 else (from.x + size.width) / 2, size.height / 2)
            drawCircle(Color.White.copy(alpha = 0.92f), 18.dp.toPx(), middle); drawCircle(line, 18.dp.toPx(), middle, style = Stroke(2.dp.toPx()))
            val number = measure.measure("${first + if ((half == 0) == second) 1 else 0}", TextStyle(Color(0xFF111111), 16.sp, FontWeight.Bold))
            drawText(number, topLeft = middle - Offset(number.size.width / 2f, number.size.height / 2f))
        }
    }
}

// endregion
