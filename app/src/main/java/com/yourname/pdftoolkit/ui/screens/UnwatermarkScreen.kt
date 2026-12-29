package com.yourname.pdftoolkit.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.Finding
import com.yourname.pdftoolkit.domain.operations.Kind
import com.yourname.pdftoolkit.domain.operations.Repeated
import com.yourname.pdftoolkit.domain.operations.Unmark
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.BundledFaces
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Finds what repeats on the pages, such as the watermarks of other apps, and takes off what is ticked. */
@Composable
fun UnwatermarkScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val title = stringResource(R.string.tool_unwatermark)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    val opened = rememberOpenedPdf(file?.uri)
    val pages = opened.pages
    if (file == null || pages == null) ToolStart(title, onNavigateBack, LightboxIcons.Eraser, stringResource(R.string.unwatermark_no_pdf), picked, opened.problem)
    else key(pages) { Marks(title, onNavigateBack, file.name, file.formattedSize, picked, pages, run) }
    ToolOutcome(run, stringResource(R.string.unwatermark_done))
}

@Composable
private fun Marks(title: String, onBack: () -> Unit, name: String, detail: String, picked: PickedPdf, pages: CropPages, run: ToolRun) {
    val context = LocalContext.current
    val face = remember { BundledFaces.of(context) }
    var share by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf(false) }
    val finding by produceState<Finding?>(null) {
        try {
            value = withContext(Dispatchers.IO) { val scope = this; Unmark.find(pages.file, face) { scope.ensureActive(); share = it } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.w("Unwatermark", "Nothing can be looked for: ${e.javaClass.simpleName}")
            failed = true
        }
    }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    // Tapped on the page, because it was not found by itself.
    val tapped = remember { mutableStateListOf<Repeated>() }
    var page by remember { mutableIntStateOf(0) }
    LaunchedEffect(finding) { finding?.let { found -> found.items.firstOrNull { Unmark.isWorthy(it, found.looked) }?.let { first -> if (page !in first.pages) page = first.pages.min() } } }
    // Everything on the page that is shown, whether it repeats or not.
    val here by produceState(emptyList<Repeated>(), page) {
        value = emptyList()
        value = try {
            withContext(Dispatchers.IO) { PreviewPages.single(context, Uri.fromFile(pages.file), page)?.let { Unmark.find(it, face).items } }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
    }
    fun flip(mark: Repeated) {
        ticked = if (mark.key in ticked) ticked - mark.key else ticked + mark.key
        if (finding?.items?.none { it.key == mark.key } != false && tapped.none { it.key == mark.key }) tapped += mark
    }

    val picture by produceState<Bitmap?>(null, page, ticked) {
        if (value != null) delay(150)
        value = try {
            withContext(Dispatchers.IO) {
                val single = PreviewPages.single(context, Uri.fromFile(pages.file), page) ?: return@withContext null
                if (ticked.isEmpty()) CropPages.open(single, emptyMap()).let { try { it.picture(0, 1500) } finally { it.close() } }
                else PreviewPages.output(context).let { output ->
                    try {
                        Unmark.remove(single, output, ticked, face)
                        CropPages.open(output, emptyMap()).let { try { it.picture(0, 1500) } finally { it.close() } }
                    } finally {
                        output.delete()
                    }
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
            val now = picture
            if (now == null) CircularProgressIndicator(Modifier.size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
            else PageSheet(now, stringResource(R.string.unwatermark_page, page + 1)) {
                val marks by rememberUpdatedState(here)
                // The paper is white in the dark as well.
                val gone = androidx.compose.ui.graphics.Color(0xFFB3261E)
                Canvas(Modifier.matchParentSize().pointerInput(Unit) {
                    detectTapGestures { at ->
                        val x = at.x / size.width
                        val y = at.y / size.height
                        val reach = 12.dp.toPx() / size.width
                        marks.filter { mark -> mark.places[0].orEmpty().any { x in it.left - reach..it.right + reach && y in it.top - reach..it.bottom + reach } }
                            .minByOrNull { mark -> mark.places[0]!!.minOf { (it.right - it.left) * (it.bottom - it.top) } }?.let(::flip)
                    }
                }) {
                    // It is gone already. The frames show from where.
                    here.filter { it.key in ticked }.forEach { mark ->
                        mark.places[0].orEmpty().forEach {
                            drawRect(gone.copy(alpha = 0.4f), Offset(it.left * size.width, it.top * size.height), Size((it.right - it.left) * size.width, (it.bottom - it.top) * size.height), style = Stroke(1.5.dp.toPx()))
                        }
                    }
                }
            }
        }
    }
    val action = stringResource(R.string.unwatermark_action)
    ToolPage(title, onBack, preview = preview, previewHeight = 340.dp, bottom = {
        ToolAction(run, action, stringResource(R.string.unwatermark_working), enabled = ticked.isNotEmpty()) {
            run.save(FileManager.keepName(name), name, OperationType.UNWATERMARK) { output, onProgress ->
                val done = withContext(Dispatchers.IO) { val scope = this; Unmark.remove(pages.file, output, ticked, face) { scope.ensureActive(); onProgress(it) } }
                context.resources.getQuantityString(R.plurals.unwatermark_done_note, done, done)
            }
        }
    }) {
        ToolFile(name, detail, picked::pick)
        val found = finding
        ToolCard(stringResource(R.string.unwatermark_found)) {
            if (failed) ToolNote(stringResource(R.string.crop_unreadable), wrong = true)
            else if (found == null) OperationProgress(share, stringResource(R.string.unwatermark_looking))
            else {
                val shown = found.items.filter { Unmark.isWorthy(it, found.looked) }.take(20) + tapped
                Text(
                    stringResource(if (shown.isEmpty()) R.string.unwatermark_nothing else R.string.unwatermark_explanation),
                    style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
                )
                shown.forEach { mark -> MarkRow(mark, mark.key in ticked, found, mark in tapped) { flip(mark) } }
            }
        }
        if (pages.sizes.size > 1) ToolCard { ToolStepper(stringResource(R.string.edge_shown, pages.sizes.size), page + 1, 1..pages.sizes.size) { page = it - 1 } }
        ToolNote(stringResource(R.string.unwatermark_note))
    }
}

@Composable
private fun MarkRow(mark: Repeated, on: Boolean, found: Finding, isTapped: Boolean, onFlip: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Lightbox.colors.ground else androidx.compose.ui.graphics.Color.Transparent)
        .toggleable(on, role = Role.Checkbox) { onFlip() }.heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = Lightbox.colors.accent, uncheckedColor = Lightbox.colors.muted, checkmarkColor = androidx.compose.ui.graphics.Color.White))
    Column(Modifier.weight(1f)) {
        val kind = stringResource(
            when (mark.kind) {
                Kind.MARKED -> R.string.unwatermark_marked; Kind.SLANTED -> R.string.unwatermark_slanted; Kind.TEXT -> R.string.unwatermark_text; Kind.PICTURE -> R.string.unwatermark_picture
                Kind.DRAWING -> R.string.unwatermark_drawing; Kind.LINK -> R.string.unwatermark_link; Kind.NOTE -> R.string.unwatermark_stamp
            }
        )
        val words = mark.title
        Text(if (words == null) kind else if (mark.kind == Kind.LINK) words else "\u201c$words\u201d", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val where = if (isTapped) stringResource(R.string.unwatermark_tapped) else if (mark.pages.size == found.looked) stringResource(R.string.unwatermark_every_page)
        else pluralStringResource(R.plurals.unwatermark_some_pages, mark.pages.size, mark.pages.size, found.looked)
        val often = if (mark.most > 1) ", " + stringResource(R.string.unwatermark_times, mark.most) else ""
        Text((if (words == null) "" else "$kind. ") + where + often, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    }
}
