package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.navigation.Screen
import com.yourname.pdftoolkit.ui.screens.ToolItem
import com.yourname.pdftoolkit.ui.screens.ToolSection
import com.yourname.pdftoolkit.ui.screens.getAllTools
import com.yourname.pdftoolkit.ui.screens.loadFavoriteToolIds
import com.yourname.pdftoolkit.ui.screens.saveFavoriteToolIds
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** Which tools work on an open PDF, in the groups people look for them. */
internal object ViewerTools {
    val groups: List<Pair<Int, List<String>>> = listOf(
        R.string.viewer_group_edit to listOf("edit_text", "watermark", "unwatermark", "page_numbers"),
        R.string.viewer_group_pages to
            listOf("rotate", "reorder", "delete_pages", "extract", "split", "merge", "crop_pdf", "halve", "straighten", "print_studio"),
        R.string.viewer_group_convert to listOf("compress", "pdf_to_image", "extract_text", "ocr", "grey", "invert_pdf"),
        R.string.viewer_group_sign to listOf("sign", "fill_forms", "flatten"),
        R.string.viewer_group_protect to listOf("lock", "unlock", "metadata", "repair")
    )

    /** Every tool, for the Tools screen: the ones above, and those that start from something else. */
    val allGroups: List<Pair<Int, List<String>>> = listOf(
        R.string.tools_group_read to listOf("view_pdf"),
        R.string.tools_group_make to listOf("scan_to_pdf", "image_to_pdf", "doc_to_pdf", "html_to_pdf")
    ) + groups + (R.string.tools_group_pictures to listOf("image_compress", "image_resize", "image_convert", "image_metadata"))

    /** What can be done with whole pages. The list of tools shows these under one name. */
    val pageTools = listOf("rotate", "reorder", "delete_pages", "extract")

    /** These read the PDF or make something else from it, so there is nothing to warn about. */
    val readOnly = setOf("pdf_to_image", "extract_text", "print_studio")

    /** These change one PDF. Started without one, it opens in the viewer first, so that the next tool finds it there too. */
    val startInViewer = setOf(
        "edit_text", "watermark", "unwatermark", "page_numbers", "rotate", "reorder", "delete_pages", "crop_pdf", "halve", "straighten",
        "compress", "grey", "invert_pdf", "sign", "fill_forms", "flatten", "metadata", "redact", "annotate"
    )

    /** Parts of the viewer that somebody may look for among the tools. */
    val searchOnly = listOf(
        ToolItem("redact", R.string.viewer_tool_redact, R.string.desc_redact, Icons.Default.Edit, ToolSection.SECURITY, Screen.PdfViewer),
        ToolItem("annotate", R.string.tool_annotate_pdf, R.string.desc_annotate_pdf, Icons.Default.Edit, ToolSection.ORGANIZE, Screen.PdfViewer)
    )

    fun byId(): Map<String, ToolItem> = getAllTools().associateBy { it.id }

    fun icon(id: String): ImageVector = when (id) {
        "rotate" -> LightboxIcons.RotateRight
        "reorder" -> LightboxIcons.Reorder
        "delete_pages" -> LightboxIcons.Delete
        "extract" -> LightboxIcons.Extract
        "split" -> LightboxIcons.Split
        "merge" -> LightboxIcons.Merge
        "crop_pdf" -> LightboxIcons.Crop
        "print_studio" -> LightboxIcons.Print
        "compress" -> LightboxIcons.Compress
        "pdf_to_image" -> LightboxIcons.Image
        "extract_text" -> LightboxIcons.Text
        "ocr" -> LightboxIcons.Ocr
        "invert_pdf" -> LightboxIcons.Invert
        "grey" -> LightboxIcons.Grey
        "straighten" -> LightboxIcons.Straight
        "halve" -> LightboxIcons.Halve
        "edit_text" -> LightboxIcons.EditText
        "redact" -> LightboxIcons.Redact
        "annotate" -> LightboxIcons.Annotate
        "sign" -> LightboxIcons.Sign
        "fill_forms" -> LightboxIcons.Form
        "watermark" -> LightboxIcons.Watermark
        "unwatermark" -> LightboxIcons.Eraser
        "page_numbers" -> LightboxIcons.PageNumbers
        "flatten" -> LightboxIcons.Flatten
        "lock" -> LightboxIcons.Lock
        "unlock" -> LightboxIcons.Unlock
        "metadata" -> LightboxIcons.Info
        "repair" -> LightboxIcons.Repair
        "view_pdf" -> LightboxIcons.Document
        "scan_to_pdf" -> LightboxIcons.Scan
        "image_to_pdf" -> LightboxIcons.Image
        "doc_to_pdf" -> LightboxIcons.Word
        "html_to_pdf" -> LightboxIcons.Web
        "image_compress" -> LightboxIcons.Compress
        "image_resize" -> LightboxIcons.Resize
        "image_convert" -> LightboxIcons.Swap
        "image_metadata" -> LightboxIcons.Hide
        else -> LightboxIcons.Tools
    }

    fun icon(type: OperationType): ImageVector = icon(
        when (type) {
            OperationType.MERGE -> "merge"
            OperationType.SPLIT -> "split"
            OperationType.COMPRESS -> "compress"
            OperationType.CONVERT -> "image_to_pdf"
            OperationType.PDF_TO_IMAGE -> "pdf_to_image"
            OperationType.EXTRACT -> "extract"
            OperationType.ROTATE -> "rotate"
            OperationType.ADD_PASSWORD -> "lock"
            OperationType.REMOVE_PASSWORD -> "unlock"
            OperationType.UNLOCK -> "unlock"
            OperationType.METADATA -> "metadata"
            OperationType.PAGE_NUMBER -> "page_numbers"
            OperationType.ORGANIZE -> "delete_pages"
            OperationType.REORDER -> "reorder"
            OperationType.REPAIR -> "repair"
            OperationType.HTML_TO_PDF -> "html_to_pdf"
            OperationType.EXTRACT_TEXT -> "extract_text"
            OperationType.WATERMARK -> "watermark"
            OperationType.UNWATERMARK -> "unwatermark"
            OperationType.GREY -> "grey"
            OperationType.STRAIGHTEN -> "straighten"
            OperationType.HALVE -> "halve"
            OperationType.FLATTEN -> "flatten"
            OperationType.SIGN -> "sign"
            OperationType.FILL_FORMS -> "fill_forms"
            OperationType.SCAN_TO_PDF -> "scan_to_pdf"
            OperationType.OCR -> "ocr"
            OperationType.IMAGE_TOOLS -> "image_convert"
            OperationType.OPEN_PDF -> "view_pdf"
            OperationType.VIEW_DOC -> "doc_to_pdf"
            OperationType.DOC_TO_PDF -> "doc_to_pdf"
            else -> ""
        }
    )

    private const val PREFS = "recent_tools"
    private const val KEY = "ids"

    fun recent(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
            .split(',').filter { it.isNotEmpty() }

    fun remember(context: Context, id: String) {
        if (searchOnly.any { it.id == id }) return
        val ids = (listOf(id) + recent(context).filter { it != id }).take(4)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, ids.joinToString(",")).apply()
    }
}

@Composable
internal fun BoxScope.ViewerToolsSheet(visible: Boolean, title: String, onDismiss: () -> Unit, onTool: (ToolItem) -> Unit) {
    LightboxSheet(
        visible, stringResource(R.string.nav_tab_tools), onDismiss,
        subtitle = stringResource(R.string.viewer_tools_for, title), fullHeight = true, maxWidth = 760.dp
    ) {
        ToolCatalogue(ViewerTools.groups, Modifier.weight(1f), onTool = onTool)
    }
}

/**
 * Tools to search, keep as favourites and open. The viewer's sheet and the Tools screen both
 * show this, so they always agree.
 */
@Composable
internal fun ToolCatalogue(
    groups: List<Pair<Int, List<String>>>,
    modifier: Modifier = Modifier,
    showDescriptions: Boolean = false,
    fieldColor: Color = Lightbox.colors.ground,
    circleColor: Color = Lightbox.colors.ground,
    bottomSpace: Dp = 24.dp,
    besideSearch: @Composable () -> Unit = {},
    onTool: (ToolItem) -> Unit
) {
    Column(modifier) {
        val context = LocalContext.current
        val tools = remember { ViewerTools.byId() }
        val offered = remember(groups) { groups.flatMap { it.second } }
        var favourites by remember { mutableStateOf(loadFavoriteToolIds(context)) }
        val recent = remember { ViewerTools.recent(context).filter { it in offered } }
        var query by remember { mutableStateOf("") }
        var editing by remember { mutableStateOf(false) }
        var pagesOpen by rememberSaveable { mutableStateOf(false) }

        Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(query, { query = it }, stringResource(R.string.viewer_find_tool), Modifier.weight(1f), fieldColor)
            besideSearch()
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (showDescriptions) 300.dp else 152.dp),
            modifier = Modifier.weight(1f).testTag("ToolGrid"),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = bottomSpace)
        ) {
            val search = query.trim()
            if (search.isNotEmpty()) {
                val found = ToolSearch.find(
                    search, offered.mapNotNull { tools[it] } + ViewerTools.searchOnly, { it.id }, { context.getString(it.titleResId) }, { context.getString(it.descResId) }
                )
                if (found.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.tools_search_empty), color = Lightbox.colors.muted,
                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(6.dp, 24.dp)
                    )
                }
                items(found, key = { it.id }) { ToolRow(it, null, showDescriptions) { onTool(it) } }
            } else {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GroupTitle(stringResource(R.string.tools_favorites), Modifier.weight(1f))
                            QuietButton(stringResource(if (editing) R.string.action_done else R.string.viewer_edit), { editing = !editing })
                        }
                        val chosen = offered.filter { it in favourites }.mapNotNull { tools[it] }
                        if (chosen.isEmpty()) Text(
                            stringResource(R.string.viewer_no_favourites), color = Lightbox.colors.muted,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 6.dp)
                        ) else FavouriteRow(chosen, circleColor, onTool)
                    }
                }
                if (recent.isNotEmpty() && !editing) {
                    group("recent", R.string.viewer_group_recent, recent.mapNotNull { tools[it] }, null, showDescriptions, onTool)
                }
                groups.forEach { (name, ids) ->
                    // While choosing favourites each is on its own, so that each can be chosen.
                    val together = !editing && ids.containsAll(ViewerTools.pageTools)
                    if (together) {
                        item(key = "title-$name", span = { GridItemSpan(maxLineSpan) }) {
                            GroupTitle(stringResource(name), Modifier.padding(top = 16.dp))
                        }
                        item(key = "page-tools", span = { GridItemSpan(maxLineSpan) }) {
                            PageToolsRow(pagesOpen, showDescriptions) { pagesOpen = !pagesOpen }
                        }
                        if (pagesOpen) items(ViewerTools.pageTools.mapNotNull { tools[it] }, key = { "$name-${it.id}" }) { tool ->
                            ToolRow(tool, null, showDescriptions, Modifier.padding(start = 20.dp)) { onTool(tool) }
                        }
                        items(ids.filter { it !in ViewerTools.pageTools }.mapNotNull { tools[it] }, key = { "$name-${it.id}" }) { tool ->
                            ToolRow(tool, null, showDescriptions) { onTool(tool) }
                        }
                    } else group("$name", name, ids.mapNotNull { tools[it] }, if (editing) favourites else null, showDescriptions) { tool ->
                        if (editing) {
                            favourites = if (tool.id in favourites) favourites - tool.id else favourites + tool.id
                            saveFavoriteToolIds(context, favourites)
                        } else onTool(tool)
                    }
                }
            }
        }
    }
}

private fun LazyGridScope.group(
    key: String, title: Int, tools: List<ToolItem>, favourites: Set<String>?, showDescriptions: Boolean,
    onTool: (ToolItem) -> Unit
) {
    item(key = "title-$key", span = { GridItemSpan(maxLineSpan) }) {
        GroupTitle(stringResource(title), Modifier.padding(top = 16.dp))
    }
    items(tools, key = { "$key-${it.id}" }) { tool ->
        ToolRow(tool, favourites?.let { tool.id in it }, showDescriptions) { onTool(tool) }
    }
}

@Composable
private fun GroupTitle(text: String, modifier: Modifier = Modifier) = Text(
    text, style = MaterialTheme.typography.titleSmall,
    modifier = modifier.padding(horizontal = 6.dp, vertical = 4.dp).semantics { heading() }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavouriteRow(tools: List<ToolItem>, circle: Color, onTool: (ToolItem) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tools.forEach { tool ->
            Column(
                Modifier.width(80.dp).clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button) { onTool(tool) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(60.dp).background(circle, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(ViewerTools.icon(tool.id), null)
                }
                Text(
                    tool.getTitle(), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

/** Opens and closes the tools for whole pages. */
@Composable
private fun PageToolsRow(open: Boolean, showDescription: Boolean, onClick: () -> Unit) {
    val state = stringResource(if (open) R.string.tools_pages_open else R.string.tools_pages_closed)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = state }.heightIn(min = 52.dp).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(LightboxIcons.Pages, null)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(stringResource(R.string.tool_organize_pages), style = MaterialTheme.typography.bodyLarge)
            if (!open || showDescription) Text(
                stringResource(R.string.tools_pages_what), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted
            )
        }
        Icon(if (open) LightboxIcons.Up else LightboxIcons.Down, null, tint = Lightbox.colors.muted)
    }
}

/** [favourite] is null outside editing, when a tap opens the tool. */
@Composable
private fun ToolRow(
    tool: ToolItem, favourite: Boolean?, showDescription: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val press = if (favourite == null) Modifier.clickable(role = Role.Button, onClick = onClick)
    else Modifier.toggleable(favourite, role = Role.Checkbox) { onClick() }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(press).heightIn(min = 52.dp).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(ViewerTools.icon(tool.id), null)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(tool.getTitle(), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (showDescription) Text(
                tool.getDescription(), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted
            )
        }
        if (favourite != null) Icon(
            if (favourite) LightboxIcons.Check else LightboxIcons.Star, null,
            tint = if (favourite) Lightbox.colors.accentLine else Lightbox.colors.muted
        )
    }
}
