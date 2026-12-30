package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlin.math.roundToInt

/** From this many pages on, scrolling alone is a chore. */
internal const val LONG_DOCUMENT = 10

/**
 * How much of the document lies above and below the screen, in pages and parts of pages.
 *
 * The handle follows this and not the page number: that changes a whole page at a time, and stops
 * short of the last one where two fit on the screen.
 */
internal data class ReadingPlace(val above: Float, val below: Float) {
    /** From 0 at the very top to 1 at the very bottom. */
    val fraction get() = if (above + below > 0f) (above / (above + below)).coerceIn(0f, 1f) else 0f

    /** The position in pages for a handle at [fraction] of its way. The end is the end, whatever is on screen now. */
    fun at(fraction: Float, pageCount: Int): Float =
        if (fraction >= 1f) pageCount.toFloat() else fraction.coerceAtLeast(0f) * (above + below)
}

/** A page in the list: where it begins, and how tall it is. */
internal data class PageSpan(val index: Int, val offset: Int, val size: Int)

/** The place when the screen shows the list from [start] to [end], measured like the [pages]. */
internal fun readingPlace(pages: List<PageSpan>, start: Float, end: Float, pageCount: Int): ReadingPlace {
    if (pages.isEmpty()) return ReadingPlace(0f, pageCount.toFloat())
    fun position(y: Float): Float {
        val page = pages.lastOrNull { it.offset <= y } ?: pages.first()
        return page.index + if (page.size > 0) ((y - page.offset) / page.size).coerceIn(0f, 1f) else 0f
    }
    return ReadingPlace(position(start), (pageCount - position(end)).coerceAtLeast(0f))
}

/**
 * The handle at the right edge. Dragging it runs through the whole document, with the page
 * number beside it.
 *
 * @param page the page on screen, from 1
 * @param place where the document is right now. Read while the handle is placed, so that following
 * a scroll redraws nothing else.
 * @param onSeek a position in pages, from 0; 3.5 is halfway down the fourth page
 */
@Composable
internal fun BoxScope.PageScroller(
    visible: Boolean,
    page: Int,
    pageCount: Int,
    chapters: List<Chapter>,
    place: () -> ReadingPlace,
    onStart: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var held by remember { mutableStateOf<Float?>(null) }
    AnimatedVisibility(
        visible || held != null, modifier.align(Alignment.CenterEnd),
        enter = fadeIn(tween(LightboxMotion.QUICK)) + slideInHorizontally(tween(LightboxMotion.SHEET)) { it / 2 },
        exit = fadeOut(tween(LightboxMotion.SHEET)) + slideOutHorizontally(tween(LightboxMotion.SHEET)) { it / 2 }
    ) {
        val density = LocalDensity.current
        val handle = with(density) { 60.dp.roundToPx() }
        var track by remember { mutableIntStateOf(0) }
        // Plain holders: only read while a finger moves.
        val places = remember { arrayOfNulls<LayoutCoordinates>(2) }
        val start by rememberUpdatedState(onStart)
        val seek by rememberUpdatedState(onSeek)
        val current by rememberUpdatedState(place)
        val label = stringResource(R.string.viewer_scroller)
        val now = stringResource(R.string.viewer_page_of_long, page, pageCount)
        Box(Modifier.fillMaxHeight().fillMaxWidth().onSizeChanged { track = it.height }.onGloballyPositioned { places[0] = it }, Alignment.TopEnd) {
            fun top() = ((held ?: current().fraction) * (track - handle).coerceAtLeast(0)).roundToInt()
            if (held != null) {
                val chapter = remember(chapters, page) { Chapters.at(chapters, page - 1) }
                FloatingSurface(
                    Modifier.offset { IntOffset(-64.dp.roundToPx(), top()) }.widthIn(max = 260.dp),
                    RoundedCornerShape(24.dp)
                ) {
                    Column(Modifier.heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.Center, Alignment.End) {
                        Text("$page", style = MaterialTheme.typography.headlineMedium)
                        if (chapter != null) Text(
                            chapter.title, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Box(
                Modifier
                    .offset { IntOffset(0, top()) }
                    .size(48.dp, 60.dp)
                    .onGloballyPositioned { places[1] = it }
                    // The edge of the screen also means "back" on most phones; here it means the handle.
                    .systemGestureExclusion()
                    .semantics {
                        contentDescription = label
                        stateDescription = now
                        progressBarRangeInfo = ProgressBarRangeInfo(page.toFloat(), 1f..pageCount.toFloat())
                        setProgress { wanted -> start(); seek(wanted.roundToInt().coerceIn(1, pageCount) - 1f); true }
                    }
                    .pointerInput(pageCount) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            val way = (track - handle).coerceAtLeast(1)
                            // The handle moves under the finger, so positions are taken on the track, which rests.
                            fun onTrack(y: Float): Float {
                                val (line, knob) = places
                                return if (line?.isAttached == true && knob?.isAttached == true) {
                                    line.localPositionOf(knob, Offset(0f, y)).y
                                } else y
                            }
                            val began = onTrack(down.position.y)
                            val origin = current().fraction
                            var moved = false
                            held = origin
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val by = onTrack(change.position.y) - began
                                    change.consume()
                                    if (!moved && kotlin.math.abs(by) < viewConfiguration.touchSlop / 2) continue
                                    if (!moved) start()
                                    moved = true
                                    val at = (origin + by / way).coerceIn(0f, 1f)
                                    held = at
                                    seek(current().at(at, pageCount))
                                }
                            } finally {
                                held = null
                            }
                        }
                    },
                contentAlignment = Alignment.CenterEnd
            ) {
                FloatingSurface(Modifier.padding(end = 4.dp).size(26.dp, 52.dp), RoundedCornerShape(13.dp)) {
                    Icon(LightboxIcons.UpDown, null, Modifier.align(Alignment.Center).size(18.dp))
                }
            }
        }
    }
}

/** After a jump: the way back to where one was reading. */
@Composable
internal fun BackToPage(page: Int, onBack: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) =
    FloatingSurface(modifier) {
        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            QuietButton(stringResource(R.string.viewer_back_to_page, page), onBack)
            LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_close), onDismiss, tint = Lightbox.colors.muted)
        }
    }

/** The parts of the sheet that lead to places in the PDF. */
internal enum class PlacesTab { CONTENTS, MARKS, FILES }

/** What can be done from the sheet. */
internal class PlacesActions(
    val onBookmark: (Int) -> Unit, /** A page, from 1. */ val onGo: (Int) -> Unit, val onChapter: (ChapterEdit) -> Unit,
    val onFile: (Attachment, FileAction) -> Unit
)

internal enum class FileAction { OPEN, SAVE, SHARE }

/** A chapter to name: a new one at [page], or the one at [index]. Without a dialog if it is to go. */
internal data class ChapterEdit(val index: Int?, val page: Int, val title: String, val remove: Boolean = false)

/** A page number to type, bookmarks and contents, then what is marked in the PDF and the files inside it. */
@Composable
internal fun BoxScope.PlacesSheet(
    visible: Boolean, page: Int, pageCount: Int, chapters: List<Chapter>, bookmarks: List<Int>, attachments: List<Attachment>,
    tab: PlacesTab, onTab: (PlacesTab) -> Unit,
    loadMarks: suspend () -> List<PageMark>, textOf: suspend (Int) -> PageText?,
    actions: PlacesActions, onDismiss: () -> Unit
) = LightboxSheet(visible, stringResource(R.string.viewer_go_to), onDismiss, fullHeight = true) {
    Segments(
        listOfNotNull(
            PlacesTab.CONTENTS to stringResource(R.string.viewer_chapters), PlacesTab.MARKS to stringResource(R.string.viewer_marks),
            (PlacesTab.FILES to stringResource(R.string.viewer_files)).takeIf { attachments.isNotEmpty() }
        ), tab, onTab, Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
    )
    when (tab) {
        PlacesTab.CONTENTS -> ContentsPart(page, pageCount, chapters, bookmarks, actions)
        PlacesTab.MARKS -> MarksPart(loadMarks, textOf, actions.onGo)
        PlacesTab.FILES -> FilesPart(attachments, actions.onFile)
    }
}

@Composable
private fun ColumnScope.ContentsPart(page: Int, pageCount: Int, chapters: List<Chapter>, bookmarks: List<Int>, actions: PlacesActions) {
    val onGo = actions.onGo
    var input by remember { mutableStateOf("") }
    val chosen = input.toIntOrNull()?.takeIf { it in 1..pageCount }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically
    ) {
        OutlinedTextField(
            input, { input = it.filter(Char::isDigit).take(6) },
            label = { Text(stringResource(R.string.pdf_enter_page_number_range, pageCount)) },
            isError = input.isNotEmpty() && chosen == null, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { chosen?.let(onGo) }),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)
        )
        MainButton(stringResource(R.string.action_go), { chosen?.let(onGo) }, Modifier.width(96.dp), enabled = chosen != null)
    }
    val current = remember(chapters, page) { chapters.indexOf(Chapters.at(chapters, page - 1)) }
    val list = rememberLazyListState(if (bookmarks.isEmpty()) (current - 1).coerceAtLeast(0) else 0)
    LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 32.dp)) {
        if (bookmarks.isNotEmpty()) item { ListTitle(R.string.viewer_bookmarks) }
        items(bookmarks, key = { "mark-$it" }) { mark ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { onGo(mark + 1) }
                    .heightIn(min = 56.dp).padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(LightboxIcons.Bookmarked, null, Modifier.size(20.dp), tint = Lightbox.colors.accentLine)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(stringResource(R.string.cd_page_number, mark + 1), style = MaterialTheme.typography.bodyLarge)
                    Chapters.at(chapters, mark)?.let {
                        Text(
                            it.title, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                LightboxIconButton(
                    LightboxIcons.Close, stringResource(R.string.viewer_bookmark_remove_page, mark + 1), { actions.onBookmark(mark) },
                    tint = Lightbox.colors.muted
                )
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (bookmarks.isNotEmpty()) ListTitle(R.string.viewer_chapters) else Spacer(Modifier.width(1.dp))
                QuietButton(stringResource(R.string.viewer_chapter_add, page), { actions.onChapter(ChapterEdit(null, page - 1, "")) })
            }
        }
        if (chapters.isEmpty()) item { Nothing(R.string.viewer_chapters_none, R.string.viewer_chapters_none_text) }
        items(chapters.size) { index ->
            val chapter = chapters[index]
            val on = index == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .background(if (on) Lightbox.colors.ground else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Button) { onGo(chapter.page + 1) }
                    .semantics { selected = on }
                    .heightIn(min = 52.dp)
                    .padding(start = 14.dp + 16.dp * minOf(chapter.level, 4), top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    chapter.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (chapter.level == 0) FontWeight.SemiBold else FontWeight.Normal
                )
                Text(
                    "${chapter.page + 1}", style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted,
                    modifier = Modifier.padding(start = 12.dp)
                )
                RowMenu(stringResource(R.string.viewer_chapter_more, chapter.title)) { dismiss ->
                    Choice(R.string.action_rename, LightboxIcons.EditText) { dismiss(); actions.onChapter(ChapterEdit(index, chapter.page, chapter.title)) }
                    Choice(R.string.viewer_chapter_remove, LightboxIcons.Delete) { dismiss(); actions.onChapter(ChapterEdit(index, chapter.page, chapter.title, remove = true)) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.MarksPart(load: suspend () -> List<PageMark>, textOf: suspend (Int) -> PageText?, onGo: (Int) -> Unit) {
    val marks by produceState<List<PageMark>?>(null) { value = load() }
    val found = marks
    if (found == null) {
        Box(Modifier.fillMaxWidth().padding(top = 56.dp), Alignment.Center) { CircularProgressIndicator(color = Lightbox.colors.accentLine) }
        return
    }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp)) {
        if (found.isEmpty()) item { Nothing(R.string.viewer_marks_none, R.string.viewer_marks_none_text) }
        items(found.size) { index ->
            val mark = found[index]
            // The words are looked up when the line comes into view.
            val words by produceState(mark.note.orEmpty(), mark) { if (mark.kind != PageMarkKind.NOTE) value = mark.words(textOf(mark.page)) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { onGo(mark.page + 1) }
                    .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(36.dp).background(mark.color?.copy(alpha = 0.35f) ?: Lightbox.colors.ground, CircleShape), Alignment.Center
                ) {
                    Icon(
                        when (mark.kind) {
                            PageMarkKind.HIGHLIGHT -> LightboxIcons.Highlighter
                            PageMarkKind.UNDERLINE -> LightboxIcons.Underline
                            PageMarkKind.STRIKE -> LightboxIcons.Strikethrough
                            PageMarkKind.NOTE -> LightboxIcons.Note
                        }, null, Modifier.size(20.dp)
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(words.ifEmpty { stringResource(mark.kind.label) }, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(mark.kind.label) + ", " + stringResource(R.string.cd_page_number, mark.page + 1).replaceFirstChar(Char::lowercase),
                        style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.FilesPart(files: List<Attachment>, onFile: (Attachment, FileAction) -> Unit) =
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp)) {
        item {
            Text(
                stringResource(R.string.viewer_files_text), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
        items(files.size) { index ->
            val file = files[index]
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { onFile(file, FileAction.OPEN) }
                    .heightIn(min = 60.dp).padding(start = 14.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (file.type.startsWith("image/")) LightboxIcons.Image else LightboxIcons.Document, null)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            com.yourname.pdftoolkit.data.FileManager.formatFileSize(file.size),
                            file.page?.let { stringResource(R.string.cd_page_number, it + 1).replaceFirstChar(Char::lowercase) }
                        ).joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted
                    )
                }
                RowMenu(stringResource(R.string.viewer_chapter_more, file.name)) { dismiss ->
                    Choice(R.string.action_save, LightboxIcons.Save) { dismiss(); onFile(file, FileAction.SAVE) }
                    Choice(R.string.action_share, LightboxIcons.Share) { dismiss(); onFile(file, FileAction.SHARE) }
                }
            }
        }
    }

@Composable
private fun RowMenu(label: String, menu: @Composable (dismiss: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        LightboxIconButton(LightboxIcons.More, label, { open = true }, tint = Lightbox.colors.muted)
        DropdownMenu(open, { open = false }, Modifier.background(Lightbox.colors.surface)) { menu { open = false } }
    }
}

@Composable
private fun Choice(text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) = DropdownMenuItem(
    { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) }, onClick, trailingIcon = { Icon(icon, null) }
)

@Composable
private fun Nothing(title: Int, text: Int) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 32.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
private fun ListTitle(text: Int) = Text(
    stringResource(text), style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(start = 14.dp, top = 16.dp, bottom = 4.dp)
)
