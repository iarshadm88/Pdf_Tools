package com.yourname.pdftoolkit.ui.viewer

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.components.PageDragGrid
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox

/**
 * Every page at a glance. The page being read can be turned straight away; selecting pages
 * swaps in the actions for a selection.
 */
@Composable
internal fun ViewerPagesPanel(
    visible: Boolean,
    page: Int,
    pageCount: Int,
    pageVersions: Map<Int, Int>,
    loadThumbnail: suspend (Int) -> Bitmap?,
    /** A number for each page that it keeps when it moves. */
    ids: List<Int>,
    selecting: Boolean,
    selection: Set<Int>,
    onSelecting: (Boolean) -> Unit,
    onSelection: (Set<Int>) -> Unit,
    onBack: () -> Unit,
    onOpenPage: (Int) -> Unit,
    onRotateCurrent: (Int) -> Unit,
    onRotateSelection: () -> Unit,
    onMoved: suspend (List<Int>, Set<Int>) -> Unit,
    onMove: () -> Unit,
    onExtract: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    /** Shown after turning, moving or removing pages: what happened, undo and save. */
    changeBar: (@Composable () -> Unit)?,
    signs: Map<Int, PageSigns> = emptyMap()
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
                PageDragGrid(
                    ids, selection.mapNotNull { ids.getOrNull(it) }.toSet(), grid,
                    onHold = { id ->
                        val index = ids.indexOf(id)
                        if (!selecting) {
                            onSelecting(true)
                            onSelection(setOf(index))
                        } else if (index !in selection) onSelection(selection + index)
                    },
                    onMoved = { order, moved -> onMoved(order.map(ids::indexOf), moved.map(ids::indexOf).toSet()) },
                    modifier = Modifier.weight(1f)
                ) { id, position, held ->
                    val index = ids.indexOf(id)
                    val isSelected = selecting && index in selection
                    val isCurrent = !selecting && index == page - 1
                    val label = stringResource(R.string.cd_page_number, position + 1) + signs[index].said()
                    val hold = stringResource(R.string.action_select)
                    fun toggle() = onSelection(if (index in selection) selection - index else selection + index)
                    Column(
                        (if (held > 0) Modifier else Modifier.clip(RoundedCornerShape(10.dp)).clickable { if (selecting) toggle() else onOpenPage(index) })
                            .semantics(mergeDescendants = true) {
                                contentDescription = label
                                selected = isSelected || isCurrent
                                if (held == 0) onLongClick(hold) {
                                    if (!selecting) onSelecting(true)
                                    onSelection(selection + index)
                                    true
                                }
                            }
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
                            if (held == 0 && !selecting) SignsOver(signs[index], 20.dp)
                            if (held > 1) Text(
                                "$held", Modifier.background(Lightbox.colors.accent, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
                                color = Color.White, style = MaterialTheme.typography.titleMedium
                            )
                            if (selecting && held == 0) SelectionMark(isSelected, Modifier.align(Alignment.TopEnd).padding(4.dp))
                        }
                        Text(
                            "${position + 1}",
                            style = if (isSelected || isCurrent) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 6.dp)
                        )
                    }
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                changeBar?.invoke()
                FloatingSurface(Modifier.fillMaxWidth(), RoundedCornerShape(30.dp)) {
                    if (selecting) Column {
                    if (pageCount > 1) Text(
                        stringResource(R.string.viewer_drag_hint), Modifier.fillMaxWidth().padding(top = 12.dp, start = 16.dp, end = 16.dp),
                        style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Row(Modifier.padding(6.dp)) {
                        val on = selection.isNotEmpty()
                        LabeledAction(LightboxIcons.RotateRight, stringResource(R.string.viewer_rotate), onRotateSelection, Modifier.weight(1f), on)
                        LabeledAction(LightboxIcons.Reorder, stringResource(R.string.viewer_move), onMove, Modifier.weight(1f), on && selection.size < pageCount)
                        LabeledAction(LightboxIcons.Extract, stringResource(R.string.viewer_extract), onExtract, Modifier.weight(1f), on)
                        LabeledAction(
                            LightboxIcons.Delete, stringResource(R.string.action_delete), onDelete, Modifier.weight(1f),
                            on && selection.size < pageCount
                        )
                        LabeledAction(LightboxIcons.Share, stringResource(R.string.action_share), onShare, Modifier.weight(1f), on)
                    }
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
