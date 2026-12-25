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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.screens.ToolItem
import com.yourname.pdftoolkit.ui.screens.getAllTools
import com.yourname.pdftoolkit.ui.screens.loadFavoriteToolIds
import com.yourname.pdftoolkit.ui.screens.saveFavoriteToolIds
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** Which tools work on an open PDF, in the groups people look for them. */
internal object ViewerTools {
    val groups: List<Pair<Int, List<String>>> = listOf(
        R.string.viewer_group_pages to
            listOf("rotate", "reorder", "delete_pages", "extract", "split", "merge", "crop_pdf", "print_studio"),
        R.string.viewer_group_convert to listOf("compress", "pdf_to_image", "extract_text", "ocr", "invert_pdf"),
        R.string.viewer_group_sign to listOf("sign", "fill_forms", "watermark", "page_numbers", "flatten"),
        R.string.viewer_group_protect to listOf("lock", "unlock", "metadata", "repair")
    )

    /** These read the PDF or make something else from it, so there is nothing to warn about. */
    val readOnly = setOf("pdf_to_image", "extract_text", "print_studio")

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
        "sign" -> LightboxIcons.Sign
        "fill_forms" -> LightboxIcons.Form
        "watermark" -> LightboxIcons.Watermark
        "page_numbers" -> LightboxIcons.PageNumbers
        "flatten" -> LightboxIcons.Flatten
        "lock" -> LightboxIcons.Lock
        "unlock" -> LightboxIcons.Unlock
        "metadata" -> LightboxIcons.Info
        "repair" -> LightboxIcons.Repair
        else -> LightboxIcons.Tools
    }

    private const val PREFS = "recent_tools"
    private const val KEY = "ids"

    fun recent(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
            .split(',').filter { it.isNotEmpty() }

    fun remember(context: Context, id: String) {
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
        val context = LocalContext.current
        val tools = remember { ViewerTools.byId() }
        val offered = remember { ViewerTools.groups.flatMap { it.second } }
        var favourites by remember { mutableStateOf(loadFavoriteToolIds(context)) }
        val recent = remember { ViewerTools.recent(context).filter { it in offered } }
        var query by remember { mutableStateOf("") }
        var editing by remember { mutableStateOf(false) }

        SearchField(query, { query = it })
        LazyVerticalGrid(
            columns = GridCells.Adaptive(152.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 24.dp)
        ) {
            val search = query.trim()
            if (search.isNotEmpty()) {
                val found = offered.mapNotNull { tools[it] }.filter {
                    context.getString(it.titleResId).contains(search, true) ||
                        context.getString(it.descResId).contains(search, true)
                }
                if (found.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.tools_search_empty), color = Lightbox.colors.muted,
                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(6.dp, 24.dp)
                    )
                }
                items(found, key = { it.id }) { ToolRow(it, null) { onTool(it) } }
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
                        ) else FavouriteRow(chosen, onTool)
                    }
                }
                if (recent.isNotEmpty() && !editing) {
                    group("recent", R.string.viewer_group_recent, recent.mapNotNull { tools[it] }, null, onTool)
                }
                ViewerTools.groups.forEach { (name, ids) ->
                    group("$name", name, ids.mapNotNull { tools[it] }, if (editing) favourites else null) { tool ->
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
    key: String, title: Int, tools: List<ToolItem>, favourites: Set<String>?, onTool: (ToolItem) -> Unit
) {
    item(key = "title-$key", span = { GridItemSpan(maxLineSpan) }) {
        GroupTitle(stringResource(title), Modifier.padding(top = 16.dp))
    }
    items(tools, key = { "$key-${it.id}" }) { tool ->
        ToolRow(tool, favourites?.let { tool.id in it }) { onTool(tool) }
    }
}

@Composable
private fun GroupTitle(text: String, modifier: Modifier = Modifier) = Text(
    text, style = MaterialTheme.typography.titleSmall,
    modifier = modifier.padding(horizontal = 6.dp, vertical = 4.dp).semantics { heading() }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavouriteRow(tools: List<ToolItem>, onTool: (ToolItem) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tools.forEach { tool ->
            Column(
                Modifier.width(80.dp).clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button) { onTool(tool) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(60.dp).background(Lightbox.colors.ground, CircleShape), contentAlignment = Alignment.Center) {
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

/** [favourite] is null outside editing, when a tap opens the tool. */
@Composable
private fun ToolRow(tool: ToolItem, favourite: Boolean?, onClick: () -> Unit) {
    val press = if (favourite == null) Modifier.clickable(role = Role.Button, onClick = onClick)
    else Modifier.toggleable(favourite, role = Role.Checkbox) { onClick() }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(press).heightIn(min = 52.dp).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(ViewerTools.icon(tool.id), null)
        Text(
            tool.getTitle(), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
        )
        if (favourite != null) Icon(
            if (favourite) LightboxIcons.Check else LightboxIcons.Star, null,
            tint = if (favourite) Lightbox.colors.accentLine else Lightbox.colors.muted
        )
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val label = stringResource(R.string.viewer_find_tool)
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
            .background(Lightbox.colors.ground, CircleShape).heightIn(min = 52.dp).padding(start = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(LightboxIcons.Search, null, tint = Lightbox.colors.muted)
        Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            if (query.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted)
            BasicTextField(
                query, onQuery, singleLine = true, cursorBrush = SolidColor(Lightbox.colors.accentLine),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Lightbox.colors.ink),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
            )
        }
        if (query.isNotEmpty()) LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_clear), { onQuery("") })
    }
}
