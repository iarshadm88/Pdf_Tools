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

/** A page number to type, and the bookmarks and the PDF's own contents to tap. */
@Composable
internal fun BoxScope.ChaptersSheet(
    visible: Boolean, page: Int, pageCount: Int, chapters: List<Chapter>, bookmarks: List<Int>,
    onBookmark: (Int) -> Unit, onGo: (Int) -> Unit, onDismiss: () -> Unit
) = LightboxSheet(visible, stringResource(R.string.viewer_go_to), onDismiss, fullHeight = true) {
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
                    LightboxIcons.Close, stringResource(R.string.viewer_bookmark_remove_page, mark + 1), { onBookmark(mark) },
                    tint = Lightbox.colors.muted
                )
            }
        }
        if (chapters.isNotEmpty()) item { ListTitle(R.string.viewer_chapters) }
        items(chapters.size) { index ->
            val chapter = chapters[index]
            val on = index == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .background(if (on) Lightbox.colors.ground else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Button) { onGo(chapter.page + 1) }
                    .semantics { selected = on }
                    .heightIn(min = 52.dp)
                    .padding(start = 14.dp + 16.dp * minOf(chapter.level, 4), end = 14.dp, top = 8.dp, bottom = 8.dp),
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
            }
        }
    }
}

@Composable
private fun ListTitle(text: Int) = Text(
    stringResource(text), style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(start = 14.dp, top = 16.dp, bottom = 4.dp)
)
