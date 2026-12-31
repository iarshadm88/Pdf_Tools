package com.yourname.pdftoolkit.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.KeepReading
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.PersistedFile
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.ViewerTools
import kotlin.math.absoluteValue

/** Goes up each time the screen comes back, also from a PDF in its own window. */
@Composable
internal fun rememberVisits(): Int {
    var visits by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) visits++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return visits
}

internal val PersistedFile.isWord: Boolean
    get() = name.endsWith(".docx", true) || name.endsWith(".doc", true) ||
        mimeType == "application/msword" || mimeType.endsWith("wordprocessingml.document")

internal val PersistedFile.title: String
    get() = name.replace(Regex("\\.(pdf|docx?)$", RegexOption.IGNORE_CASE), "")

/** The same file can be listed as the original and as our copy. */
internal suspend fun recentDocuments(context: Context): List<PersistedFile> =
    SafUriManager.loadRecentFiles(context).distinctBy { it.name to it.size }

/** The page this PDF was left at, from 0. */
private fun lastPage(context: Context, uri: Uri): Int = OpenDocumentStore.find(context, uri)?.let {
    context.getSharedPreferences("pdf_viewer_prefs", Context.MODE_PRIVATE).getInt("last_page_${it.key}", 0)
} ?: 0

/** The title line of the three main screens. */
@Composable
internal fun MainTitle(title: String, onSettings: () -> Unit, extra: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Text(
        title, style = MaterialTheme.typography.headlineSmall, color = Lightbox.colors.ink,
        modifier = Modifier.weight(1f).semantics { heading() }
    )
    extra()
    LightboxIconButton(LightboxIcons.Settings, stringResource(R.string.settings_title), onSettings)
}

/** What was being read, at the page it was left, and the few tools used most. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onOpen: (Uri, String) -> Unit,
    onPick: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onTool: (ToolItem) -> Unit,
    bottomSpace: androidx.compose.ui.unit.Dp
) {
    val context = LocalContext.current
    val visits = rememberVisits()
    val shortcuts = rememberShortcutAsker()
    var files by remember { mutableStateOf<List<PersistedFile>?>(null) }
    var pins by remember { mutableStateOf(emptyList<String>()) }
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(visits, changes) {
        files = KeepReading.choose(context, SafUriManager.loadRecentFiles(context))
        pins = KeepReading.pinned(context)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Lightbox.colors.ground)) {
        val paperWidth = minOf(maxWidth * 0.68f, (maxHeight * 0.46f) / 1.414f, 320.dp)
        val screenWidth = maxWidth
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val shown = files
            MainTitle(
                stringResource(if (shown?.isEmpty() == true) R.string.app_name else R.string.home_keep_reading), onSettings
            ) { LightboxIconButton(LightboxIcons.Search, stringResource(R.string.files_search), onSearch) }

            when {
                shown == null -> Spacer(Modifier.height(paperWidth * 1.414f + 116.dp))
                shown.isEmpty() -> Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Paper(Modifier.size(paperWidth, paperWidth * 1.414f).clickable(role = Role.Button, onClick = onPick)) {
                        Icon(LightboxIcons.Plus, null, Modifier.align(Alignment.Center).size(48.dp), tint = PaperMuted)
                    }
                    Text(
                        stringResource(R.string.home_welcome), style = MaterialTheme.typography.titleLarge,
                        color = Lightbox.colors.ink, modifier = Modifier.padding(top = 24.dp)
                    )
                    Text(
                        stringResource(R.string.home_welcome_text), style = MaterialTheme.typography.bodyMedium,
                        color = Lightbox.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)
                    )
                }
                else -> {
                    // The pager asks for these again on its own, between two lists. So how many there are and
                    // which they are always come from the list of that moment, never from an older one.
                    fun file(index: Int) = files.orEmpty().getOrNull(index)
                    val pager = rememberPagerState { files.orEmpty().size }
                    // Once a file was read it is first again, so start there.
                    LaunchedEffect(shown.first().uriString) { pager.scrollToPage(0) }
                    HorizontalPager(
                        pager,
                        contentPadding = PaddingValues(horizontal = (screenWidth - paperWidth) / 2, vertical = 16.dp),
                        pageSpacing = 16.dp,
                        beyondBoundsPageCount = 1,
                        key = { file(it)?.uriString ?: it }
                    ) { index -> file(index)?.let { file -> HomeDocument(file, file.uriString in pins, paperWidth, visits, {
                        ((pager.currentPage - index) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    }, { changes++ }, { file.toUri()?.let { shortcuts.ask(it, file.name) } }) { file.toUri()?.let { onOpen(it, file.name) } } } }
                }
            }

            QuickTools(onTool)
            Spacer(Modifier.height(bottomSpace))
        }
    }
}

/** A file by its first page, like a cover. The line below says where reading goes on. */
@Composable
private fun HomeDocument(
    file: PersistedFile, pinned: Boolean, width: androidx.compose.ui.unit.Dp, visits: Int, away: () -> Float,
    onChange: () -> Unit, onShortcut: () -> Unit, onOpen: () -> Unit
) {
    val context = LocalContext.current
    val uri = remember(file.uriString) { file.toUri() }
    val page = remember(file.uriString, visits) { uri?.let { lastPage(context, it) } ?: 0 }
    var pages by remember(file.uriString) { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    // The words of the files at the sides are not seen, so their button must not be there either.
    // The place in the row changes when files before this one come or go.
    val awayNow by rememberUpdatedState(away)
    val inFront by remember { derivedStateOf { awayNow() < 0.5f } }
    Column(
        Modifier
            .graphicsLayer {
                val scale = 1f - 0.12f * away()
                scaleX = scale
                scaleY = scale
            }
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, role = Role.Button, onClick = onOpen),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val paper = Modifier.size(width, width * 1.414f)
        if (uri == null || file.isWord) Paper(paper) {
            Icon(LightboxIcons.Word, null, Modifier.align(Alignment.Center).size(48.dp), tint = PaperMuted)
        } else PagePaper(uri, paper, version = file.size) { pages = it?.pageCount ?: 0 }
        Column(Modifier.graphicsLayer { alpha = 1f - away() }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 6.dp).width(width).heightIn(min = 48.dp), Alignment.Center) {
                Text(
                    file.title, style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 44.dp)
                )
                if (inFront) Box(Modifier.align(Alignment.CenterEnd)) {
                    LightboxIconButton(
                        LightboxIcons.More, stringResource(R.string.home_options_for, file.title), { menu = true }, tint = Lightbox.colors.muted
                    )
                    DropdownMenu(menu, { menu = false }, Modifier.background(Lightbox.colors.surface)) {
                        MenuItem(if (pinned) R.string.home_unpin else R.string.home_pin, if (pinned) LightboxIcons.Pinned else LightboxIcons.Pin) {
                            menu = false
                            if (pinned) KeepReading.unpin(context, file) else KeepReading.pin(context, file)
                            onChange()
                        }
                        if (!file.isWord && uri != null) MenuItem(R.string.shortcut_menu, LightboxIcons.Phone) { menu = false; onShortcut() }
                        MenuItem(R.string.home_take_off, LightboxIcons.Hide) {
                            menu = false
                            KeepReading.hide(context, file)
                            android.widget.Toast.makeText(context, R.string.home_taken_off, android.widget.Toast.LENGTH_LONG).show()
                            onChange()
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pinned) Icon(
                    LightboxIcons.Pinned, stringResource(R.string.home_pinned), Modifier.padding(end = 6.dp).size(16.dp), tint = Lightbox.colors.accentLine
                )
                Text(
                    if (pages > 0) stringResource(R.string.viewer_page_of_long, page.coerceAtMost(pages - 1) + 1, pages) else "",
                    style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
                )
            }
        }
    }
}

/** Favourites first, then the tools most people want. */
@Composable
private fun QuickTools(onTool: (ToolItem) -> Unit) {
    val context = LocalContext.current
    val tools = remember {
        val all = getAllTools().associateBy { it.id }
        (loadFavoriteToolIds(context).sorted() + listOf("merge", "compress", "sign", "scan_to_pdf")).distinct()
            .mapNotNull { all[it] }.take(4)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp), Arrangement.SpaceEvenly) {
        tools.forEach { tool ->
            val name = tool.getTitle()
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { onTool(tool) }
                    .semantics(mergeDescendants = true) { contentDescription = name }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(64.dp).background(Lightbox.colors.surface, CircleShape), Alignment.Center) {
                    Icon(ViewerTools.icon(tool.id), null, tint = Lightbox.colors.ink)
                }
                Text(
                    name, style = MaterialTheme.typography.labelSmall, color = Lightbox.colors.ink, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp)
                )
            }
        }
    }
}
