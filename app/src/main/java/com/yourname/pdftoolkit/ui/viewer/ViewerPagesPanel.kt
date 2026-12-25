package com.yourname.pdftoolkit.ui.viewer

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox

/**
 * Every page at a glance. The page being read can be turned straight away; selecting pages
 * swaps in the actions for a selection.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ViewerPagesPanel(
    visible: Boolean,
    page: Int,
    pageCount: Int,
    pageVersions: Map<Int, Int>,
    loadThumbnail: suspend (Int) -> Bitmap?,
    selecting: Boolean,
    selection: Set<Int>,
    onSelecting: (Boolean) -> Unit,
    onSelection: (Set<Int>) -> Unit,
    onBack: () -> Unit,
    onOpenPage: (Int) -> Unit,
    onRotateCurrent: (Int) -> Unit,
    onRotateSelection: () -> Unit,
    onReorder: () -> Unit,
    onExtract: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    /** Shown after turning pages: what happened, undo and save. */
    changeBar: (@Composable () -> Unit)?
) {
    AnimatedVisibility(visible, enter = fadeIn(tween(LightboxMotion.QUICK)), exit = fadeOut(tween(LightboxMotion.QUICK))) {
        val paneName = stringResource(R.string.viewer_pages)
        Box(Modifier.fillMaxSize().background(Lightbox.colors.ground).semantics { paneTitle = paneName }) {
            val grid = rememberLazyGridState(initialFirstVisibleItemIndex = (page - 1).coerceAtLeast(0))
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LightboxIconButton(
                        if (selecting) LightboxIcons.Close else LightboxIcons.Back,
                        stringResource(if (selecting) R.string.viewer_stop_selecting else R.string.action_back), onBack
                    )
                    Text(
                        if (selecting) pluralStringResource(R.plurals.viewer_selected_count, selection.size, selection.size)
                        else stringResource(R.string.viewer_pages),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }
                    )
                    if (selecting) {
                        QuietButton(stringResource(R.string.viewer_all), { onSelection((0 until pageCount).toSet()) })
                        QuietButton(stringResource(R.string.viewer_none), { onSelection(emptySet()) })
                    } else {
                        QuietButton(stringResource(R.string.action_select), { onSelecting(true) })
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    state = grid,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 240.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(pageCount, key = { it }) { index ->
                        val isSelected = selecting && index in selection
                        val isCurrent = !selecting && index == page - 1
                        val label = stringResource(R.string.cd_page_number, index + 1)
                        fun toggle() = onSelection(if (index in selection) selection - index else selection + index)
                        Column(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .combinedClickable(
                                    onClick = { if (selecting) toggle() else onOpenPage(index) },
                                    onLongClickLabel = stringResource(R.string.action_select),
                                    onLongClick = { if (!selecting) { onSelecting(true); onSelection(setOf(index)) } else toggle() }
                                )
                                .semantics(mergeDescendants = true) { contentDescription = label; selected = isSelected || isCurrent }
                                .padding(2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(0.707f)
                                    .then(
                                        if (isSelected || isCurrent) Modifier.border(3.dp, Lightbox.colors.accentLine, RoundedCornerShape(6.dp))
                                        else Modifier
                                    )
                                    .padding(5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                PageThumbnail(index, pageVersions[index] ?: 0, loadThumbnail, Modifier.fillMaxSize())
                                if (selecting) SelectionMark(isSelected, Modifier.align(Alignment.TopEnd).padding(4.dp))
                            }
                            Text(
                                "${index + 1}",
                                style = if (isSelected || isCurrent) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        }
                    }
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                changeBar?.invoke()
                FloatingSurface(Modifier.fillMaxWidth(), RoundedCornerShape(30.dp)) {
                    if (selecting) Row(Modifier.padding(6.dp)) {
                        val on = selection.isNotEmpty()
                        LabeledAction(LightboxIcons.RotateRight, stringResource(R.string.viewer_rotate), onRotateSelection, Modifier.weight(1f), on)
                        LabeledAction(LightboxIcons.Reorder, stringResource(R.string.viewer_reorder), onReorder, Modifier.weight(1f))
                        LabeledAction(LightboxIcons.Extract, stringResource(R.string.viewer_extract), onExtract, Modifier.weight(1f), on)
                        LabeledAction(
                            LightboxIcons.Delete, stringResource(R.string.action_delete), onDelete, Modifier.weight(1f),
                            on && selection.size < pageCount
                        )
                        LabeledAction(LightboxIcons.Share, stringResource(R.string.action_share), onShare, Modifier.weight(1f), on)
                    } else Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(
                            stringResource(R.string.viewer_rotate_page, page),
                            style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        Row {
                            LabeledAction(LightboxIcons.RotateLeft, stringResource(R.string.viewer_left), { onRotateCurrent(270) }, Modifier.weight(1f))
                            LabeledAction(LightboxIcons.UpsideDown, stringResource(R.string.viewer_upside_down), { onRotateCurrent(180) }, Modifier.weight(1f))
                            LabeledAction(LightboxIcons.RotateRight, stringResource(R.string.viewer_right), { onRotateCurrent(90) }, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionMark(selected: Boolean, modifier: Modifier) {
    Box(
        modifier
            .size(26.dp)
            .background(if (selected) Lightbox.colors.accent else Color.White, CircleShape)
            .border(2.dp, if (selected) Lightbox.colors.accent else Color(0xFF6B7176), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) Icon(LightboxIcons.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/** "Page 5 rotated", with a way back and a way to keep it. */
@Composable
internal fun ChangeBar(text: String, onUndo: () -> Unit, onSave: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Lightbox.colors
    val back = colors.ink
    val front = if (colors.isDark) Color.Black else Color.White
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(back).padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = front, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        TextButton(onUndo) { Text(stringResource(R.string.pdf_undo), color = front, style = MaterialTheme.typography.labelLarge) }
        TextButton(onSave) { Text(stringResource(R.string.viewer_save_copy), color = front, style = MaterialTheme.typography.labelLarge) }
    }
}
