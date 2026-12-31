package com.yourname.pdftoolkit.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.SearchState
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlin.math.roundToInt

/** Back, the file name with the page count, search and the short menu. */
@Composable
internal fun ViewerTopBar(
    title: String,
    page: Int,
    pageCount: Int,
    onBack: () -> Unit,
    onGoToPage: () -> Unit,
    onSearch: () -> Unit,
    menu: @Composable (dismiss: () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FloatingSurface { LightboxIconButton(LightboxIcons.Back, stringResource(R.string.action_back), onBack) }
        FloatingSurface(Modifier.weight(1f)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.pdf_go_to_page),
                        enabled = pageCount > 0,
                        onClick = onGoToPage
                    )
                    .padding(horizontal = 18.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pageCount > 0) Text(
                    stringResource(R.string.viewer_page_of, page, pageCount),
                    style = MaterialTheme.typography.labelSmall, color = Lightbox.colors.muted, maxLines = 1
                )
            }
        }
        FloatingSurface { LightboxIconButton(LightboxIcons.Search, stringResource(R.string.pdf_search), onSearch) }
        FloatingSurface {
            LightboxIconButton(LightboxIcons.More, stringResource(R.string.cd_more_options), { menuOpen = true })
            DropdownMenu(menuOpen, { menuOpen = false }, Modifier.background(Lightbox.colors.surface)) {
                menu { menuOpen = false }
            }
        }
    }
}


@Composable
internal fun ViewerSearchBar(
    state: SearchState,
    onQuery: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    FloatingSurface(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), RoundedCornerShape(26.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LightboxIconButton(LightboxIcons.Back, stringResource(R.string.cd_close_search), onClose)
                Box(Modifier.weight(1f).heightIn(min = 52.dp), contentAlignment = Alignment.CenterStart) {
                    if (state.query.isEmpty()) Text(
                        stringResource(R.string.pdf_search_placeholder),
                        style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted
                    )
                    val label = stringResource(R.string.pdf_search)
                    BasicTextField(
                        value = state.query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Lightbox.colors.ink),
                        cursorBrush = SolidColor(Lightbox.colors.accentLine),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label }
                    )
                }
                if (state.isLoading) CircularProgressIndicator(
                    Modifier.padding(horizontal = 14.dp).size(20.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp
                ) else if (state.query.isNotEmpty()) {
                    LightboxIconButton(LightboxIcons.Close, stringResource(R.string.cd_clear_search), { onQuery("") })
                }
            }
            if (state.query.length >= 2 && !state.isLoading) Row(
                Modifier.padding(start = 20.dp, end = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (state.matches.isEmpty()) stringResource(R.string.pdf_search_no_matches)
                    else stringResource(R.string.viewer_match_of, state.currentMatchIndex + 1, state.matches.size),
                    style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted, modifier = Modifier.weight(1f)
                )
                if (state.matches.isNotEmpty()) {
                    LightboxIconButton(LightboxIcons.Up, stringResource(R.string.cd_previous_result), onPrevious)
                    LightboxIconButton(LightboxIcons.Down, stringResource(R.string.cd_next_result), onNext)
                }
            }
        }
    }
}

/** The page strip and the four things people do with a PDF. */
@Composable
internal fun ViewerBottomBar(
    page: Int,
    pageCount: Int,
    pageVersions: Map<Int, Int>,
    loadThumbnail: suspend (Int) -> Bitmap?,
    onPage: (Int) -> Unit,
    onPages: () -> Unit,
    onAnnotate: () -> Unit,
    onShare: () -> Unit,
    onTools: () -> Unit,
    modifier: Modifier = Modifier,
    showStrip: Boolean = true,
    signs: Map<Int, PageSigns> = emptyMap(),
    onAct: (Int, PageAct) -> Unit = { _, _ -> }
) {
    val tall = LocalConfiguration.current.screenHeightDp >= 480
    FloatingSurface(
        modifier.padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 520.dp).fillMaxWidth(),
        RoundedCornerShape(30.dp)
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
            if (tall && pageCount > 1 && showStrip) PageStrip(page, pageCount, pageVersions, loadThumbnail, signs, onAct, onPage)
            Row(Modifier.fillMaxWidth()) {
                LabeledAction(LightboxIcons.Pages, stringResource(R.string.viewer_pages), onPages, Modifier.weight(1f))
                LabeledAction(LightboxIcons.Annotate, stringResource(R.string.viewer_annotate), onAnnotate, Modifier.weight(1f))
                LabeledAction(LightboxIcons.Share, stringResource(R.string.action_share), onShare, Modifier.weight(1f))
                LabeledAction(LightboxIcons.Tools, stringResource(R.string.nav_tab_tools), onTools, Modifier.weight(1f))
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PageStrip(
    page: Int,
    pageCount: Int,
    pageVersions: Map<Int, Int>,
    loadThumbnail: suspend (Int) -> Bitmap?,
    signs: Map<Int, PageSigns>,
    onAct: (Int, PageAct) -> Unit,
    onPage: (Int) -> Unit
) {
    val state = rememberLazyListState()
    var menuOf by remember { mutableStateOf<Int?>(null) }
    val touch = androidx.compose.ui.platform.LocalHapticFeedback.current
    val menuLabel = stringResource(R.string.page_menu)
    LaunchedEffect(page) {
        val width = state.layoutInfo.viewportSize.width
        state.animateScrollToItem((page - 1).coerceAtLeast(0), if (width > 0) -width / 2 + 60 else 0)
    }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().height(58.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(horizontal = 12.dp)
    ) {
        items(pageCount, key = { it }) { index ->
            val current = index == page - 1
            val here = signs[index]
            val label = stringResource(R.string.cd_page_number, index + 1) + here.said()
            Box(
                Modifier
                    .size(width = 40.dp, height = 56.dp)
                    .combinedClickable(
                        role = Role.Button, onLongClickLabel = menuLabel,
                        onLongClick = { touch.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); menuOf = index }
                    ) { onPage(index) }
                    .semantics { contentDescription = label; selected = current },
                contentAlignment = Alignment.Center
            ) {
                PageThumbnail(
                    index, pageVersions[index] ?: 0, loadThumbnail,
                    Modifier
                        .size(width = if (current) 36.dp else 29.dp, height = if (current) 50.dp else 40.dp)
                        .then(
                            if (current) Modifier.border(2.5.dp, Lightbox.colors.accentLine, RoundedCornerShape(4.dp)).padding(3.dp)
                            else Modifier.border(1.dp, Lightbox.colors.outline.copy(alpha = 0.5f), RoundedCornerShape(2.dp))
                        )
                )
                SignsOver(here)
                PageMenu(menuOf == index, index + 1, here?.bookmark == true, pageCount == 1, { menuOf = null }) { onAct(index, it) }
            }
        }
    }
}

@Composable
internal fun PageThumbnail(index: Int, version: Int, load: suspend (Int) -> Bitmap?, modifier: Modifier = Modifier) {
    val picture by produceState<Bitmap?>(null, index, version) { value = load(index) }
    val bitmap = picture?.takeIf { !it.isRecycled }
    if (bitmap != null) {
        Image(
            bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier,
            colorFilter = LocalPageTint.current.filter
        )
    } else {
        Box(modifier.background(Lightbox.colors.paper.copy(alpha = if (Lightbox.colors.isDark) 0.2f else 0.8f)))
    }
}

/** Drawing tools. Replaces the four main actions while annotating. */
@Composable
internal fun AnnotateBar(
    tool: AnnotationTool,
    color: Color,
    width: Float?,
    widthRange: ClosedFloatingPointRange<Float>,
    onTool: (AnnotationTool) -> Unit,
    onColor: () -> Unit,
    onWidth: (Float) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showWidth by remember { mutableStateOf(false) }
    FloatingSurface(
        modifier.padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 640.dp).fillMaxWidth(),
        RoundedCornerShape(30.dp)
    ) {
        Column(Modifier.padding(6.dp)) {
            if (showWidth && width != null) Row(
                Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.viewer_line_width), style = MaterialTheme.typography.labelMedium)
                Slider(
                    width, onWidth, valueRange = widthRange, modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Lightbox.colors.accentLine, activeTrackColor = Lightbox.colors.accentLine,
                        inactiveTrackColor = Lightbox.colors.outline.copy(alpha = 0.35f)
                    )
                )
                Text("${width.roundToInt()}", style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LightboxIconButton(LightboxIcons.Undo, stringResource(R.string.pdf_undo), onUndo, enabled = canUndo)
                LightboxIconButton(LightboxIcons.Redo, stringResource(R.string.viewer_redo), onRedo, enabled = canRedo)
                Spacer(Modifier.weight(1f))
                if (tool in SHAPES) SHAPE_CHOICES.forEach { (shape, icon, name) ->
                    val label = stringResource(name)
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(if (shape == tool) Lightbox.colors.ground else Color.Transparent)
                            .clickable(role = Role.RadioButton) { onTool(shape) }
                            .semantics { contentDescription = label; selected = shape == tool },
                        contentAlignment = Alignment.Center
                    ) { Icon(icon, null, tint = if (shape == tool) Lightbox.colors.accentLine else Lightbox.colors.ink) }
                }
                if (width != null) LightboxIconButton(
                    LightboxIcons.LineWidth, stringResource(R.string.pdf_brush_size), { showWidth = !showWidth }
                )
                val colorLabel = stringResource(R.string.pdf_select_color)
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onColor)
                        .semantics { contentDescription = colorLabel },
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(28.dp).background(color, CircleShape).border(2.dp, Lightbox.colors.outline, CircleShape))
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TOOLS.forEach { (item, icon, label) ->
                    // One button for all shapes; which one is chosen above it.
                    val on = item == tool || item == AnnotationTool.RECTANGLE && tool in SHAPES
                    AnnotateTool(icon, stringResource(label), on) { if (!on) onTool(item) }
                }
            }
        }
    }
}

/** While the PDF's own text is being edited and nothing is chosen yet. */
@Composable
internal fun EditTextBar(canUndo: Boolean, canRedo: Boolean, onUndo: () -> Unit, onRedo: () -> Unit) = FloatingSurface(
    Modifier.padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 640.dp).fillMaxWidth(), RoundedCornerShape(30.dp)
) {
    Row(Modifier.padding(6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LightboxIconButton(LightboxIcons.Undo, stringResource(R.string.pdf_undo), onUndo, enabled = canUndo)
        LightboxIconButton(LightboxIcons.Redo, stringResource(R.string.viewer_redo), onRedo, enabled = canRedo)
        Text(
            stringResource(R.string.viewer_edit_text_hint), style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
        )
    }
}

/** While some of the PDF's own text is chosen, and before anything is typed. */
@Composable
internal fun PickBar(onEdit: () -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) = FloatingSurface(
    Modifier.padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 640.dp).fillMaxWidth(), RoundedCornerShape(30.dp)
) {
    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.viewer_pick_hint), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)
            )
            LightboxIconButton(LightboxIcons.Delete, stringResource(R.string.viewer_delete_line), onDelete)
            LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_cancel), onCancel)
        }
        MainButton(stringResource(R.string.viewer_pick_edit), onEdit)
    }
}

/** While typing on the page: what stays in place, and whether it fits. */
@Composable
internal fun TypingBar(typing: Typing, onFont: () -> Unit, onDone: () -> Unit, onCancel: () -> Unit) = FloatingSurface(
    Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 640.dp).fillMaxWidth(), RoundedCornerShape(30.dp)
) {
    val now = typing.hold ?: typing.look.hold
    Column(Modifier.padding(6.dp)) {
        val note = when {
            typing.fit < LineEditor.NARROWEST -> R.string.viewer_typing_no_room
            typing.fit < 0.97f -> R.string.viewer_typing_tight
            else -> null
        }
        if (note != null) Text(
            stringResource(note), style = MaterialTheme.typography.bodyMedium,
            color = if (typing.fit < LineEditor.NARROWEST) Lightbox.colors.danger else Lightbox.colors.ink,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }
        )
        val own = typing.ownName
        if (own != null || typing.lacksFont) Row(
            Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            val name = FontNames.shown(typing.look.font.name)
            Text(
                if (own != null) stringResource(R.string.viewer_font_own, own)
                else stringResource(if (typing.look.font.isStored) R.string.viewer_font_letters else R.string.viewer_font_missing, name),
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            QuietButton(stringResource(if (own != null) R.string.viewer_font_change else R.string.viewer_font_add), onFont)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HOLDS.filter { (hold, _, _) -> hold != Hold.BOTH || typing.look.hold == Hold.BOTH }.forEach { (hold, icon, name) ->
                val label = stringResource(name)
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .background(if (hold == now) Lightbox.colors.ground else Color.Transparent)
                        .clickable(role = Role.RadioButton) { typing.hold = hold }
                        .semantics { contentDescription = label; selected = hold == now },
                    contentAlignment = Alignment.Center
                ) { Icon(icon, null, tint = if (hold == now) Lightbox.colors.accentLine else Lightbox.colors.ink) }
            }
            Spacer(Modifier.weight(1f))
            QuietButton(stringResource(R.string.action_cancel), onCancel)
            QuietButton(stringResource(R.string.action_done), onDone)
        }
    }
}

private val HOLDS = listOf(
    Triple(Hold.LEFT, LightboxIcons.HoldLeft, R.string.viewer_hold_left),
    Triple(Hold.MIDDLE, LightboxIcons.HoldMiddle, R.string.viewer_hold_middle),
    Triple(Hold.RIGHT, LightboxIcons.HoldRight, R.string.viewer_hold_right),
    Triple(Hold.BOTH, LightboxIcons.HoldBoth, R.string.viewer_hold_both)
)

/** What can be done with the stamp, text or picture that is selected. The same as with its handles, and easier to hit. */
@Composable
internal fun ItemBar(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onEdit: (() -> Unit)?,
    onScale: (Float) -> Unit,
    onTurn: (Float) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) = FloatingSurface(
    Modifier.padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 640.dp).fillMaxWidth(), RoundedCornerShape(30.dp)
) {
    Column(Modifier.padding(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LightboxIconButton(LightboxIcons.Undo, stringResource(R.string.pdf_undo), onUndo, enabled = canUndo)
            LightboxIconButton(LightboxIcons.Redo, stringResource(R.string.viewer_redo), onRedo, enabled = canRedo)
            Text(
                stringResource(R.string.viewer_item_hint), style = MaterialTheme.typography.labelMedium, color = Lightbox.colors.muted,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            LightboxIconButton(LightboxIcons.Delete, stringResource(R.string.action_delete), onDelete)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            if (onEdit != null) AnnotateTool(LightboxIcons.Annotate, stringResource(R.string.viewer_item_edit), false, Role.Button, onEdit)
            AnnotateTool(LightboxIcons.Minus, stringResource(R.string.viewer_item_smaller), false, Role.Button) { onScale(1 / 1.15f) }
            AnnotateTool(LightboxIcons.Plus, stringResource(R.string.viewer_item_bigger), false, Role.Button) { onScale(1.15f) }
            AnnotateTool(LightboxIcons.TurnLeft, stringResource(R.string.viewer_item_turn_left), false, Role.Button) { onTurn(-15f) }
            AnnotateTool(LightboxIcons.TurnRight, stringResource(R.string.viewer_item_turn_right), false, Role.Button) { onTurn(15f) }
            AnnotateTool(LightboxIcons.Copy, stringResource(R.string.viewer_item_copy), false, Role.Button, onDuplicate)
        }
    }
}

private val SHAPE_CHOICES = listOf(
    Triple(AnnotationTool.RECTANGLE, LightboxIcons.Rectangle, R.string.viewer_shape_rectangle),
    Triple(AnnotationTool.CIRCLE, LightboxIcons.Circle, R.string.viewer_shape_circle),
    Triple(AnnotationTool.ARROW, LightboxIcons.Arrow, R.string.viewer_shape_arrow)
)

private val TOOLS = listOf(
    Triple(AnnotationTool.NONE, LightboxIcons.Hand, R.string.viewer_tool_move),
    Triple(AnnotationTool.HIGHLIGHTER, LightboxIcons.Highlighter, R.string.viewer_highlight),
    Triple(AnnotationTool.UNDERLINE, LightboxIcons.Underline, R.string.pdf_underline),
    Triple(AnnotationTool.STRIKETHROUGH, LightboxIcons.Strikethrough, R.string.viewer_tool_strike),
    Triple(AnnotationTool.MARKER, LightboxIcons.Annotate, R.string.viewer_tool_pen),
    Triple(AnnotationTool.TEXT, LightboxIcons.Text, R.string.viewer_tool_text),
    Triple(AnnotationTool.NOTE, LightboxIcons.Note, R.string.pdf_note),
    Triple(AnnotationTool.RECTANGLE, LightboxIcons.Shapes, R.string.viewer_tool_shape),
    Triple(AnnotationTool.STAMP, LightboxIcons.Stamp, R.string.viewer_tool_stamp),
    Triple(AnnotationTool.IMAGE, LightboxIcons.Image, R.string.viewer_tool_picture),
    Triple(AnnotationTool.REDACT, LightboxIcons.Redact, R.string.viewer_tool_redact),
    Triple(AnnotationTool.ERASER, LightboxIcons.Eraser, R.string.pdf_tool_eraser)
)

@Composable
private fun AnnotateTool(icon: ImageVector, label: String, selected: Boolean, role: Role = Role.RadioButton, onClick: () -> Unit) {
    val colors = Lightbox.colors
    val content = if (!selected) colors.ink else if (colors.ink.luminance() > 0.5f) Color.Black else Color.White
    Column(
        Modifier
            .clip(RoundedCornerShape(24.dp))
            .background(if (selected) colors.ink else Color.Transparent)
            .clickable(role = role, onClick = onClick)
            .semantics { if (role == Role.RadioButton) this.selected = selected }
            .widthIn(min = 68.dp)
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
    ) {
        Icon(icon, null, tint = content)
        Text(label, color = content, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
