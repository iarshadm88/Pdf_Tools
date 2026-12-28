/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.domain.operations.PdfOrganizer
import com.yourname.pdftoolkit.domain.operations.PdfRotator
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.PageArranger
import com.yourname.pdftoolkit.util.safeLaunch

// The tools that work on whole pages, all with the same grid. The viewer has its own page grid for what can be done there.

@Composable
private fun PagesOf(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, note: String, onBack: () -> Unit, picked: PickedPdf, tool: @Composable (PdfFileInfo, CropPages) -> Unit) {
    val opened = rememberOpenedPdf(picked.file?.uri)
    val file = picked.file
    val pages = opened.pages
    if (file != null && pages != null) key(pages) { tool(file, pages) }
    else ToolStart(title, onBack, icon, note, picked, opened.problem)
}

/** A page in a grid. It can be turned by [turn] degrees, and carry a mark for being selected. */
@Composable
internal fun PageTile(pages: CropPages, page: Int, number: Int, was: Int? = null, isSelected: Boolean? = null, turn: Int = 0, held: Int = 0) = Column(
    Modifier.padding(2.dp), horizontalAlignment = Alignment.CenterHorizontally
) {
    val picture by produceState<Bitmap?>(null, pages, page) { value = pages.thumbnail(page) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(0.707f)
            .then(if (isSelected == true) Modifier.border(3.dp, Lightbox.colors.accentLine, RoundedCornerShape(6.dp)) else Modifier).padding(5.dp),
        Alignment.Center
    ) {
        val size = pages.sizes[page]
        val shape = (size.width / size.height).takeIf { it.isFinite() && it > 0f } ?: 0.707f
        BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
            val width = minOf(maxWidth, maxHeight * shape)
            // On its side it has to fit as well.
            val fit = if (turn % 180 == 0) 1f else minOf(maxWidth / (width / shape), maxHeight / width, 1f)
            Paper(Modifier.size(width, width / shape).graphicsLayer { rotationZ = turn.toFloat(); scaleX = fit; scaleY = fit }) {
                picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
            }
        }
        if (held > 1) Text(
            "$held", Modifier.background(Lightbox.colors.accent, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
            color = Color.White, style = MaterialTheme.typography.titleMedium
        )
        if (isSelected != null && held == 0) TileMark(isSelected, Modifier.align(Alignment.TopEnd).padding(4.dp))
    }
    Text(
        if (was != null) stringResource(R.string.pages_was, number, was) else "$number",
        style = if (isSelected == true || was != null) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 6.dp)
    )
}

@Composable
private fun TileMark(on: Boolean, modifier: Modifier = Modifier) = Box(
    modifier.size(26.dp).background(if (on) Lightbox.colors.accent else Color.White, CircleShape)
        .border(2.dp, if (on) Lightbox.colors.accent else Color(0xFF6B7176), CircleShape),
    Alignment.Center
) { if (on) Icon(LightboxIcons.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }

/** Pages to choose from. */
@Composable
private fun ColumnScope.ChoosePages(pages: CropPages, chosen: Set<Int>, onChosen: (Set<Int>) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(pluralStringResource(R.plurals.viewer_selected_count, chosen.size, chosen.size), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
        QuietButton(stringResource(R.string.viewer_all), { onChosen(pages.sizes.indices.toSet()) })
        QuietButton(stringResource(R.string.viewer_none), { onChosen(emptySet()) })
    }
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp), Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(pages.sizes.size) { page ->
            val label = stringResource(R.string.cd_page_number, page + 1)
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).toggleable(page in chosen) { onChosen(if (it) chosen + page else chosen - page) }
                    .semantics(mergeDescendants = true) { contentDescription = label }
            ) { PageTile(pages, page, page + 1, isSelected = page in chosen) }
        }
    }
}

@Composable
private fun fileDetail(file: PdfFileInfo, pages: CropPages) =
    pluralStringResource(R.plurals.pages_and_size, pages.sizes.size, pages.sizes.size, file.formattedSize)

@Composable
private fun FileOnTop(file: PdfFileInfo, pages: CropPages, picked: PickedPdf) = Box(Modifier.padding(horizontal = 16.dp)) {
    ToolFile(file.name, fileDetail(file, pages), picked::pick)
}

// region Reorder

@Composable
fun ReorderScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_reorder_pages)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    PagesOf(title, LightboxIcons.Reorder, stringResource(R.string.reorder_no_pdf), onNavigateBack, picked) { file, pages ->
        val original = remember { pages.sizes.indices.toList() }
        var order by remember { mutableStateOf(original) }
        var chosen by remember { mutableStateOf(emptySet<Int>()) }
        val grid = rememberLazyGridState()
        val first = order.indexOfFirst { it in chosen }
        fun place(at: Int) {
            order = PageMoves.placed(order, chosen, at)
        }
        ToolFrame(title, onNavigateBack, bottom = {
            if (chosen.isNotEmpty() && !run.isBusy) FloatingSurface(Modifier.fillMaxWidth(), RoundedCornerShape(30.dp)) {
                val last = order.size - chosen.size
                Row(Modifier.padding(6.dp)) {
                    LabeledAction(LightboxIcons.Up, stringResource(R.string.reorder_first), { place(0) }, Modifier.weight(1f), first > 0)
                    LabeledAction(LightboxIcons.Back, stringResource(R.string.reorder_back), { place(first - 1) }, Modifier.weight(1f), first > 0)
                    LabeledAction(LightboxIcons.Next, stringResource(R.string.reorder_on), { place(first + 1) }, Modifier.weight(1f), first < last)
                    LabeledAction(LightboxIcons.Down, stringResource(R.string.reorder_last), { place(last) }, Modifier.weight(1f), first < last)
                }
            }
            ToolAction(run, stringResource(R.string.reorder_save), stringResource(R.string.viewer_arranging), enabled = order != original) {
                run.save(FileManager.keepName(file.name), file.name, OperationType.REORDER) { output, onProgress ->
                    onProgress(0.3f)
                    PageArranger.arrange(pages.file, output, order)
                    context.getString(R.string.reorder_done_note)
                }
            }
        }) {
            FileOnTop(file, pages, picked)
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.viewer_drag_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
                if (order != original) QuietButton(stringResource(R.string.reorder_reset), { order = original; chosen = emptySet() })
            }
            PageDragGrid(
                order, chosen, grid, onHold = { chosen = chosen + it }, onMoved = { now, _ -> order = now }, modifier = Modifier.weight(1f),
                enabled = !run.isBusy, padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)
            ) { page, position, held ->
                val label = stringResource(R.string.cd_page_number, position + 1)
                val hold = stringResource(R.string.action_select)
                Box(
                    (if (held > 0) Modifier else Modifier.clip(RoundedCornerShape(10.dp)).clickable { chosen = if (page in chosen) chosen - page else chosen + page })
                        .semantics(mergeDescendants = true) {
                            contentDescription = label
                            selected = page in chosen
                            if (held == 0) onLongClick(hold) { chosen = chosen + page; true }
                        }
                ) { PageTile(pages, page, position + 1, was = (page + 1).takeIf { it != position + 1 }, isSelected = page in chosen, held = held) }
            }
        }
    }
    ToolOutcome(run, stringResource(R.string.reorder_done))
}

// endregion

// region Rotate

@Composable
fun RotateScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_rotate_pages)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    PagesOf(title, LightboxIcons.RotateRight, stringResource(R.string.rotate_no_pdf_subtitle), onNavigateBack, picked) { file, pages ->
        var turns by remember { mutableStateOf(emptyMap<Int, Int>()) }
        var chosen by remember { mutableStateOf(emptySet<Int>()) }
        fun turn(which: Collection<Int>, degrees: Int) {
            turns = (turns + which.associateWith { ((turns[it] ?: 0) + degrees) % 360 }).filterValues { it != 0 }
        }
        val which = chosen.ifEmpty { pages.sizes.indices.toSet() }
        ToolFrame(title, onNavigateBack, bottom = {
            if (!run.isBusy) FloatingSurface(Modifier.fillMaxWidth(), RoundedCornerShape(30.dp)) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                    Text(
                        if (chosen.isEmpty()) stringResource(R.string.rotate_all) else pluralStringResource(R.plurals.viewer_selected_count, chosen.size, chosen.size),
                        Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall
                    )
                    Row {
                        LabeledAction(LightboxIcons.RotateLeft, stringResource(R.string.viewer_left), { turn(which, 270) }, Modifier.weight(1f))
                        LabeledAction(LightboxIcons.RotateRight, stringResource(R.string.viewer_right), { turn(which, 90) }, Modifier.weight(1f))
                        LabeledAction(LightboxIcons.Undo, stringResource(R.string.reorder_reset), { turns = turns - which }, Modifier.weight(1f), which.any { it in turns })
                    }
                }
            }
            ToolAction(run, stringResource(R.string.rotate_save), stringResource(R.string.rotate_working), enabled = turns.isNotEmpty()) {
                run.save(FileManager.keepName(file.name), file.name, OperationType.ROTATE) { output, onProgress ->
                    output.outputStream().use { out ->
                        PdfRotator().rotateSpecificPagesWithDegrees(context, Uri.fromFile(pages.file), out, turns.mapKeys { it.key + 1 }, onProgress).getOrThrow()
                    }
                    context.resources.getQuantityString(R.plurals.rotate_done_note, turns.size, turns.size)
                }
            }
        }) {
            FileOnTop(file, pages, picked)
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.rotate_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
                QuietButton(
                    stringResource(if (chosen.isEmpty()) R.string.viewer_all else R.string.viewer_none),
                    { chosen = if (chosen.isEmpty()) pages.sizes.indices.toSet() else emptySet() }
                )
            }
            LazyVerticalGrid(
                GridCells.Adaptive(104.dp), Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(pages.sizes.size) { page ->
                    val label = stringResource(R.string.cd_page_number, page + 1)
                    val state = stringResource(R.string.rotate_state, turns[page] ?: 0)
                    val mark = stringResource(R.string.action_select)
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = stringResource(R.string.viewer_rotate)) { turn(listOf(page), 90) }
                            .semantics { contentDescription = label; stateDescription = state }
                    ) {
                        PageTile(pages, page, page + 1, turn = turns[page] ?: 0)
                        Box(
                            Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape)
                                .toggleable(page in chosen) { chosen = if (it) chosen + page else chosen - page }
                                .semantics { contentDescription = "$mark, $label" },
                            Alignment.Center
                        ) { TileMark(page in chosen) }
                    }
                }
            }
        }
    }
    ToolOutcome(run, stringResource(R.string.rotate_done))
}

// endregion

// region Extract, and remove or add pages

@Composable
fun ExtractScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_extract_pages)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    PagesOf(title, LightboxIcons.Extract, stringResource(R.string.extract_pages_no_pdf), onNavigateBack, picked) { file, pages ->
        var chosen by remember { mutableStateOf(emptySet<Int>()) }
        ToolFrame(title, onNavigateBack, bottom = {
            ToolAction(run, stringResource(R.string.extract_save), stringResource(R.string.extract_working), enabled = chosen.isNotEmpty()) {
                run.save(FileManager.keepName(file.name, "part"), file.name, OperationType.EXTRACT) { output, onProgress ->
                    onProgress(0.3f)
                    PageArranger.arrange(pages.file, output, chosen.sorted())
                    context.resources.getQuantityString(R.plurals.extract_done_note, chosen.size, chosen.size)
                }
            }
        }) {
            FileOnTop(file, pages, picked)
            ChoosePages(pages, chosen) { chosen = it }
        }
    }
    ToolOutcome(run, stringResource(R.string.extract_done))
}

@Composable
fun OrganizeScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_organize_pages)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    PagesOf(title, LightboxIcons.Delete, stringResource(R.string.organize_no_pdf_subtitle), onNavigateBack, picked) { file, pages ->
        var chosen by remember { mutableStateOf(emptySet<Int>()) }
        var keeps by remember { mutableStateOf(false) }
        val count = pages.sizes.size
        // New pages go behind the last one that is selected, or to the end.
        val after = (chosen.maxOrNull() ?: (count - 1)) + 1
        val insert = rememberLauncherForActivityResult(PickFile()) { other ->
            if (other != null) run.save(FileManager.keepName(file.name), file.name, OperationType.ORGANIZE) { output, onProgress ->
                output.outputStream().use { PdfOrganizer().insertExternalPdf(context, Uri.fromFile(pages.file), other, it, after, onProgress).getOrThrow() }
                context.getString(R.string.organize_inserted, after)
            }
        }
        ToolFrame(title, onNavigateBack, bottom = {
            if (!run.isBusy) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(LightboxIcons.Plus, stringResource(R.string.organize_blank), {
                    run.save(FileManager.keepName(file.name), file.name, OperationType.ORGANIZE) { output, onProgress ->
                        output.outputStream().use { PdfOrganizer().insertBlankPage(context, Uri.fromFile(pages.file), it, after, onProgress).getOrThrow() }
                        context.getString(R.string.organize_inserted, after)
                    }
                }, Modifier.weight(1f))
                PillButton(LightboxIcons.Merge, stringResource(R.string.organize_insert), { insert.safeLaunch(arrayOf("application/pdf"), context) }, Modifier.weight(1f))
            }
            ToolAction(
                run, stringResource(if (keeps) R.string.organize_keep_save else R.string.organize_remove_save), stringResource(R.string.organize_working),
                enabled = chosen.isNotEmpty() && (keeps || chosen.size < count)
            ) {
                val order = if (keeps) chosen.sorted() else pages.sizes.indices - chosen
                run.save(FileManager.keepName(file.name, if (keeps) "part" else ""), file.name, OperationType.ORGANIZE) { output, onProgress ->
                    onProgress(0.3f)
                    PageArranger.arrange(pages.file, output, order)
                    context.resources.getQuantityString(R.plurals.organize_done_note, order.size, order.size)
                }
            }
        }) {
            FileOnTop(file, pages, picked)
            Segments(
                listOf(false to stringResource(R.string.organize_remove_pages), true to stringResource(R.string.organize_keep_pages)), keeps,
                { keeps = it; chosen = emptySet() }, Modifier.padding(horizontal = 16.dp)
            )
            Text(
                stringResource(R.string.organize_new_place, after), Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
            )
            ChoosePages(pages, chosen) { chosen = it }
        }
    }
    ToolOutcome(run, stringResource(R.string.organize_done))
}

// endregion
