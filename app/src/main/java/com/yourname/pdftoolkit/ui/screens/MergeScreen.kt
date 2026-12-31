/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.picker.rememberPicturesPicker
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
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourname.pdftoolkit.ui.picker.PickFiles
import com.yourname.pdftoolkit.util.safeLaunch

/** Joins PDFs and pictures into one PDF, in the order they are dragged into. */
@Composable
fun MergeScreen(
    onNavigateBack: () -> Unit, initialUri: Uri? = null, initialUris: List<Uri> = listOfNotNull(initialUri), viewModel: MergeViewModel = viewModel()
) {
    val context = LocalContext.current
    val title = stringResource(R.string.merge_title)
    val run = rememberToolRun()
    val files by viewModel.selectedItems.collectAsState()
    val mode by viewModel.viewMode.collectAsState()
    val pages by viewModel.pageItems.collectAsState()
    val picker = rememberPicturesPicker { if (it.isNotEmpty()) viewModel.addFiles(context, it) }
    fun pick() = picker.safeLaunch(arrayOf("application/pdf", "image/*"), context)
    // What the viewer or another app handed over goes in first, through the same loader as the picker.
    var handedOver by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialUris) {
        if (initialUris.isNotEmpty() && !handedOver) {
            handedOver = true
            viewModel.addFiles(context, initialUris)
        }
    }
    if (files.isEmpty()) ToolPage(title, onNavigateBack, bottom = { MainButton(stringResource(R.string.merge_add_files), ::pick) }) {
        EmptyState(LightboxIcons.Merge, stringResource(R.string.merge_empty_title), stringResource(R.string.merge_empty_subtitle))
    } else ToolFrame(title, onNavigateBack, bottom = {
        if (!run.isBusy) PillButton(LightboxIcons.Plus, stringResource(R.string.merge_add_files), ::pick, Modifier.fillMaxWidth())
        ToolAction(run, pluralStringResource(R.plurals.merge_go, files.size, files.size), stringResource(R.string.merge_progress)) {
            val all = files
            run.save(FileManager.keepName(all.first().name.substringBeforeLast("."), "joined"), all.first().name, OperationType.MERGE, onDone = viewModel::clearItems) { output, onProgress ->
                output.outputStream().use { PdfMerger().mergeItems(context, all, it, onProgress) }.getOrThrow()
                context.resources.getQuantityString(R.plurals.merge_done_note, all.size, all.size)
            }
        }
    }) {
        Segments(
            listOf(MergeViewMode.FILE_VIEW to stringResource(R.string.merge_file_view), MergeViewMode.PAGE_VIEW to stringResource(R.string.merge_page_view)),
            mode, viewModel::setViewMode, Modifier.padding(horizontal = 16.dp)
        )
        if (mode == MergeViewMode.FILE_VIEW) {
            if (files.size > 1) Text(stringResource(R.string.merge_drag), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
            // One column of the same grid that pages are dragged in.
            val byNumber = files.associateBy { it.id.hashCode() }
            PageDragGrid(
                files.map { it.id.hashCode() }, emptySet(), rememberLazyGridState(), onHold = {}, onMoved = { order, _ -> viewModel.setOrder(order.mapNotNull(byNumber::get)) },
                modifier = Modifier.weight(1f).widthIn(max = 640.dp), enabled = !run.isBusy && files.size > 1,
                padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), cell = 2000.dp
            ) { id, position, held ->
                byNumber[id]?.let { item ->
                    MergeRow(
                        item, position + 1, held > 0, isFirst = position == 0, isLast = position == files.lastIndex,
                        onUp = { viewModel.moveItemUp(position) }, onDown = { viewModel.moveItemDown(position) }, onRemove = { viewModel.removeItem(position) }
                    )
                }
            }
        } else LazyVerticalGrid(
            GridCells.Adaptive(104.dp), Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(pages, key = { it.id }) { page ->
                val picture by produceState<Bitmap?>(null, page) { value = viewModel.getPageThumbnail(context, page) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.707f), Alignment.Center) {
                        val shown = picture?.takeIf { !it.isRecycled }
                        if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        else Paper(Modifier.fillMaxSize()) {}
                    }
                    Text("${page.overallPageNumber}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium)
                    Text(page.sourceLabel, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    ToolOutcome(run, stringResource(R.string.merge_complete))
}

@Composable
private fun MergeRow(
    item: MergeItem, number: Int, isHeld: Boolean, isFirst: Boolean, isLast: Boolean, onUp: () -> Unit, onDown: () -> Unit, onRemove: () -> Unit
) = Row(
    Modifier.fillMaxWidth().then(if (isHeld) Modifier.shadow(12.dp, RoundedCornerShape(26.dp)) else Modifier)
        .background(Lightbox.colors.surface, RoundedCornerShape(26.dp)).heightIn(min = 72.dp).padding(start = 18.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Text("$number", style = MaterialTheme.typography.titleMedium, color = Lightbox.colors.muted)
    Icon(if (item.type == MergeItemType.IMAGE) LightboxIcons.Image else LightboxIcons.Document, null, Modifier.padding(start = 12.dp))
    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            if (item.type == MergeItemType.IMAGE) item.formattedSize else pluralStringResource(R.plurals.pages_and_size, item.pageCount, item.pageCount, item.formattedSize),
            style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted
        )
    }
    if (!isFirst || !isLast) {
        LightboxIconButton(LightboxIcons.Up, stringResource(R.string.action_move_up), onUp, enabled = !isFirst)
        LightboxIconButton(LightboxIcons.Down, stringResource(R.string.action_move_down), onDown, enabled = !isLast)
    }
    LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_remove), onRemove)
}
