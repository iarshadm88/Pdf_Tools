/*
 * Modified from the original PDF Toolkit (Apache License 2.0): redrawn, and what used to be
 * the history drawer now sits beside the recent files.
 */
package com.yourname.pdftoolkit.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.res.pluralStringResource
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.*
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.ViewerTools
import com.yourname.pdftoolkit.util.FileOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch

private enum class FilesTab { RECENT, PHONE, HISTORY }
private enum class FileKind(val label: Int) { ALL(R.string.files_all), PDF(R.string.files_pdf), WORD(R.string.files_word) }

/**
 * The lists, kept while a file is open. Without them the screen comes back empty for a moment,
 * and an empty list forgets how far down it was.
 */
class FilesLists : ViewModel() {
    internal var recent by mutableStateOf<List<PersistedFile>?>(null)
    internal var history by mutableStateOf<List<HistoryEntry>?>(null)
    internal var phone by mutableStateOf<List<DevicePdf>?>(null)
}

/** Files opened lately, and what the tools made. */
@Composable
fun FilesScreen(onOpen: (Uri, String?) -> Unit, onSettings: () -> Unit, bottomSpace: Dp, lists: FilesLists = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visits = rememberVisits()
    var tab by rememberSaveable { mutableStateOf(FilesTab.RECENT) }
    var kind by rememberSaveable { mutableStateOf(FileKind.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val recent = lists.recent
    val history = lists.history
    val phone = lists.phone
    var allowed by remember { mutableStateOf(DevicePdfs.hasAccess(context)) }
    var clearing by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(FileSort.load(context)) }

    var change by remember { mutableStateOf<FileChange?>(null) }
    var changed by remember { mutableIntStateOf(0) }

    suspend fun load() {
        lists.recent = recentDocuments(context)
        lists.history = HistoryManager.getHistory(context).filter { it.operationType != OperationType.VIEW_DOC }
    }
    LaunchedEffect(visits, changed) {
        load()
        allowed = DevicePdfs.hasAccess(context)
    }
    LaunchedEffect(visits, changed, allowed, tab == FilesTab.PHONE) {
        if (!allowed || tab != FilesTab.PHONE) return@LaunchedEffect
        // The first of the two lists can lack files. It is only for when there is nothing to show yet.
        if (lists.phone == null) DevicePdfs.list(context).collect { lists.phone = it }
        else lists.phone = DevicePdfs.list(context).last()
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    fun allow() {
        val pages = DevicePdfs.accessSettings(context)
        if (pages.isEmpty()) ask.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        // Some phones lack the page for a single app; the list of all apps is next.
        else if (pages.none { runCatching { context.startActivity(it) }.isSuccess }) {
            android.widget.Toast.makeText(context, R.string.files_phone_no_settings, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val askToChange = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun allowChanges() {
        if (DevicePdfs.accessSettings(context).isEmpty()) askToChange.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) else allow()
    }
    /** Finds the real file behind a line first, so that the question can say where it is. */
    fun change(uri: Uri, name: String, rename: Boolean) {
        change = FileChange.Looking
        scope.launch {
            val found = FileChanges.find(context, uri, name)
            if (change == FileChange.Looking) change = when (found) {
                is FileChanges.Found.Here -> if (rename) FileChange.Rename(found.file) else FileChange.Delete(found.file)
                FileChanges.Found.NeedsAccess -> FileChange.NeedsAccess
                FileChanges.Found.Nowhere -> FileChange.Nowhere
            }
        }
    }
    val shortcuts = rememberShortcutAsker()
    fun share(uri: Uri, type: String) { scope.launch { FileOpener.shareFile(context, uri, type) } }
    val onPhone = remember(phone, query, sort) {
        sort.of(phone.orEmpty().filter { DevicePdfs.matches(it.name, query) }, { it.name }, { it.size }, { it.changed })
    }

    val files = recent.orEmpty().filter {
        it.name.contains(query.trim(), true) && when (kind) {
            FileKind.ALL -> true
            FileKind.PDF -> !it.isWord
            FileKind.WORD -> it.isWord
        }
    }.let { found -> sort.of(found, { it.title }, { it.size }, { it.lastAccessed }) }
    val entries = history.orEmpty().filter {
        listOfNotNull(it.operationName, it.outputFileName, it.inputFileName).any { text -> text.contains(query.trim(), true) }
    }

    // When Android closed the app meanwhile, the lists are read again, and only then is there a place to go back to.
    val loaded = when (tab) {
        FilesTab.RECENT -> recent != null
        FilesTab.PHONE -> phone != null
        FilesTab.HISTORY -> history != null
    }
    val position = rememberLazyListState()
    var left by remember { mutableStateOf(if (loaded) null else position.firstVisibleItemIndex to position.firstVisibleItemScrollOffset) }
    LaunchedEffect(loaded) {
        if (loaded) left?.let { (index, offset) ->
            left = null
            if (index > 0) position.scrollToItem(index, offset)
        }
    }

    Column(Modifier.fillMaxSize().background(Lightbox.colors.ground), horizontalAlignment = Alignment.CenterHorizontally) {
        MainTitle(stringResource(R.string.nav_tab_files), onSettings)
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxSize(), position,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomSpace)
        ) {
            item {
                Segments(
                    listOf(
                        FilesTab.RECENT to stringResource(R.string.files_recent),
                        FilesTab.PHONE to stringResource(R.string.files_phone),
                        FilesTab.HISTORY to stringResource(R.string.history_title)
                    ), tab, { tab = it }
                )
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchField(query, { query = it }, stringResource(R.string.files_search), Modifier.weight(1f))
                    if (tab != FilesTab.HISTORY) SortButton(sort) {
                        sort = it
                        FileSort.save(context, it)
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (tab == FilesTab.RECENT) FileKind.entries.forEach { option ->
                        val on = kind == option
                        Text(
                            stringResource(option.label), style = MaterialTheme.typography.labelLarge,
                            color = if (on) Lightbox.colors.ink else Lightbox.colors.muted,
                            modifier = Modifier.clip(CircleShape)
                                .clickable(role = Role.Tab) { kind = option }
                                .then(if (on) Modifier.background(Lightbox.colors.surface) else Modifier)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                    if (tab == FilesTab.PHONE && allowed && phone != null) Text(
                        pluralStringResource(R.plurals.files_phone_count, onPhone.size, onPhone.size),
                        style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted, modifier = Modifier.padding(start = 6.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    if (tab != FilesTab.PHONE) if (if (tab == FilesTab.RECENT) !recent.isNullOrEmpty() else !history.isNullOrEmpty()) {
                        QuietButton(stringResource(R.string.action_clear), { clearing = true })
                    }
                }
            }
            if (tab == FilesTab.PHONE) {
                val list = phone
                when {
                    !allowed -> item { AllowPhone(::allow) }
                    list == null -> item {
                        Box(Modifier.fillMaxWidth().padding(top = 72.dp), Alignment.Center) {
                            CircularProgressIndicator(color = Lightbox.colors.accentLine)
                        }
                    }
                    onPhone.isEmpty() -> item {
                        Text(
                            stringResource(if (list.isEmpty()) R.string.files_phone_none else R.string.files_no_match),
                            style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp)
                        )
                    }
                    else -> itemsIndexed(onPhone) { index, file ->
                        FileRow(
                            LightboxIcons.Document, file.name.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), ""),
                            listOf(file.folder, FileManager.formatFileSize(file.size), ago(file.changed)).filter { it.isNotEmpty() }.joinToString(", "),
                            rowShape(index, onPhone.size), onClick = { onOpen(file.uri, file.name) }
                        ) { dismiss ->
                            val uri = Uri.fromFile(java.io.File(file.path))
                            MenuItem(R.string.action_share, LightboxIcons.Share) { dismiss(); share(DevicePdfs.shareable(context, file), "application/pdf") }
                            MenuItem(R.string.shortcut_menu, LightboxIcons.Phone) { dismiss(); shortcuts.ask(uri, file.name) }
                            MenuItem(R.string.action_rename, LightboxIcons.EditText) { dismiss(); change(uri, file.name, rename = true) }
                            MenuItem(R.string.files_delete, LightboxIcons.Delete) { dismiss(); change(uri, file.name, rename = false) }
                        }
                    }
                }
                return@LazyColumn
            }
            val nothing = if (tab == FilesTab.RECENT) files.isEmpty() else entries.isEmpty()
            if (loaded && nothing) item {
                val searched = query.isNotBlank() || kind != FileKind.ALL
                Column(Modifier.fillMaxWidth().padding(vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(if (searched) R.string.files_no_match else R.string.files_empty),
                        style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink, textAlign = TextAlign.Center
                    )
                    if (!searched) Text(
                        stringResource(if (tab == FilesTab.RECENT) R.string.files_empty_text else R.string.history_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted, textAlign = TextAlign.Center
                    )
                }
            }
            // No keys for these: the list would follow a file that moves to the top because it was opened.
            if (tab == FilesTab.RECENT) itemsIndexed(files) { index, file -> key(file.uriString) {
                FileRow(
                    if (file.isWord) LightboxIcons.Word else LightboxIcons.Document, file.title,
                    "${FileManager.formatFileSize(file.size)}, ${ago(file.lastAccessed)}", rowShape(index, files.size),
                    onClick = {
                        scope.launch { SafUriManager.updateLastAccessed(context, file.uriString) }
                        file.toUri()?.let { onOpen(it, file.name) }
                    }
                ) { dismiss ->
                    val pinned = file.uriString in KeepReading.pinned(context)
                    MenuItem(if (pinned) R.string.home_unpin else R.string.files_pin, if (pinned) LightboxIcons.Pinned else LightboxIcons.Pin) {
                        dismiss()
                        if (pinned) KeepReading.unpin(context, file) else KeepReading.pin(context, file)
                    }
                    file.toUri()?.let { uri ->
                        MenuItem(R.string.action_share, LightboxIcons.Share) { dismiss(); share(uri, file.mimeType) }
                        if (!file.isWord) MenuItem(R.string.shortcut_menu, LightboxIcons.Phone) { dismiss(); shortcuts.ask(uri, file.name) }
                        MenuItem(R.string.action_rename, LightboxIcons.EditText) { dismiss(); change(uri, file.name, rename = true) }
                    }
                    MenuItem(R.string.files_take_off, LightboxIcons.Hide) {
                        dismiss()
                        scope.launch { SafUriManager.removeRecentFile(context, file.uriString); load() }
                    }
                    file.toUri()?.let { uri ->
                        MenuItem(R.string.files_delete, LightboxIcons.Delete) { dismiss(); change(uri, file.name, rename = false) }
                    }
                }
            } } else itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                HistoryRow(entry, rowShape(index, entries.size), onOpen, onDelete = {
                    scope.launch { HistoryManager.deleteEntry(context, entry.id); load() }
                }, onShare = ::share, onShortcut = shortcuts::ask, onChange = ::change)
            }
        }
    }

    FileChangeDialogs(change, onAllow = ::allowChanges, onDone = { changed++ }) { change = null }

    if (clearing) LightboxDialog(
        stringResource(if (tab == FilesTab.RECENT) R.string.files_clear_dialog_title else R.string.history_clear_dialog_title),
        { clearing = false },
        stringResource(R.string.action_clear), {
            clearing = false
            scope.launch {
                if (tab == FilesTab.RECENT) SafUriManager.clearAllRecentFiles(context) else HistoryManager.clearHistory(context)
                load()
            }
        },
        stringResource(R.string.action_cancel), danger = true
    ) {
        Text(
            stringResource(if (tab == FilesTab.RECENT) R.string.files_clear_dialog_message else R.string.history_clear_dialog_message),
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry, shape: Shape, onOpen: (Uri, String?) -> Unit, onDelete: () -> Unit,
    onShare: (Uri, String) -> Unit, onShortcut: (Uri, String) -> Unit, onChange: (Uri, String, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val worked = entry.status == OperationStatus.SUCCESS
    val outputs = remember(entry) {
        if (!worked) emptyList() else entry.outputFileUris.ifEmpty { listOfNotNull(entry.outputFileUri) }.map(Uri::parse)
    }
    fun open() {
        val first = outputs.firstOrNull() ?: return
        when {
            entry.isImage -> scope.launch(Dispatchers.IO) { FileOpener.openMultipleImages(context, outputs) }
            (entry.outputFileName ?: "$first").endsWith(".pdf", true) -> onOpen(first, entry.outputFileName)
            else -> scope.launch(Dispatchers.IO) { FileOpener.openWithSystemPicker(context, first) }
        }
    }
    val name = entry.outputFileName ?: entry.inputFileName
    FileRow(
        ViewerTools.icon(entry.operationType),
        name?.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "") ?: entry.operationName,
        when {
            entry.status == OperationStatus.FAILED -> stringResource(R.string.files_failed, entry.operationName)
            name == null -> ago(entry.timestamp)
            else -> "${entry.operationName}, ${ago(entry.timestamp)}"
        },
        shape, danger = entry.status == OperationStatus.FAILED,
        note = entry.details.takeIf { entry.status == OperationStatus.FAILED },
        onClick = ::open.takeIf { outputs.isNotEmpty() }
    ) { dismiss ->
        if (outputs.isNotEmpty()) MenuItem(R.string.action_open, LightboxIcons.Extract) { dismiss(); open() }
        if (outputs.size > 1 && !entry.isImage) outputs.forEachIndexed { index, uri ->
            if (index in 1..19) DropdownMenuItem(
                { Text(uri.lastPathSegment.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                { dismiss(); onOpen(uri, null) }
            )
        }
        // Several files at once are for the apps that show them.
        val one = outputs.singleOrNull()
        val file = entry.outputFileName
        if (one != null && file != null) {
            MenuItem(R.string.action_share, LightboxIcons.Share) {
                dismiss()
                onShare(one, android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.substringAfterLast('.', "").lowercase()) ?: "application/pdf")
            }
            if (file.endsWith(".pdf", true)) MenuItem(R.string.shortcut_menu, LightboxIcons.Phone) { dismiss(); onShortcut(one, file) }
            MenuItem(R.string.action_rename, LightboxIcons.EditText) { dismiss(); onChange(one, file, true) }
        }
        MenuItem(R.string.files_take_off, LightboxIcons.Hide) { dismiss(); onDelete() }
        if (one != null && file != null) MenuItem(R.string.files_delete, LightboxIcons.Delete) { dismiss(); onChange(one, file, false) }
    }
}

@Composable
internal fun SortButton(sort: FileSort, onSort: (FileSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        LightboxIconButton(LightboxIcons.Sort, stringResource(R.string.files_sort), { open = true })
        DropdownMenu(open, { open = false }, Modifier.background(Lightbox.colors.surface)) {
            FileSort.entries.forEach { option ->
                DropdownMenuItem(
                    { Text(stringResource(option.titleRes), style = MaterialTheme.typography.bodyLarge) },
                    { open = false; onSort(option) },
                    trailingIcon = {
                        if (option == sort) Icon(LightboxIcons.Check, stringResource(R.string.files_sort_chosen), tint = Lightbox.colors.accentLine)
                    }
                )
            }
        }
    }
}

/** Why the phone's PDFs are not shown yet, and how to change that. */
@Composable
private fun AllowPhone(onAllow: () -> Unit) = Column(
    Modifier.fillMaxWidth().background(Lightbox.colors.surface, RoundedCornerShape(26.dp)).padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally
) {
    Icon(LightboxIcons.Phone, null, Modifier.size(40.dp), tint = Lightbox.colors.ink)
    Text(
        stringResource(R.string.files_phone_title), style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp)
    )
    Text(
        stringResource(R.string.files_phone_text), style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp)
    )
    MainButton(stringResource(R.string.files_phone_allow), onAllow)
}

/** Rows that touch form one card: only its outer corners are round. */
internal fun rowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 26.dp else 4.dp
    val bottom = if (index == count - 1) 26.dp else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
internal fun FileRow(
    icon: ImageVector, title: String, detail: String, shape: Shape,
    danger: Boolean = false, note: String? = null,
    /** For choosing several: the place among the chosen ones, from 0, or -1. */
    place: Int? = null, onClick: (() -> Unit)?,
    menu: (@Composable (dismiss: () -> Unit) -> Unit)?
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(bottom = 2.dp).fillMaxWidth().clip(shape).background(Lightbox.colors.surface)
            .then(
                if (onClick == null) Modifier
                else if (place != null) Modifier.toggleable(place >= 0, role = Role.Checkbox) { onClick() }
                else Modifier.clickable(role = Role.Button, onClick = onClick)
            )
            .heightIn(min = 72.dp).padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (danger) Lightbox.colors.danger else Lightbox.colors.ink)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Lightbox.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.danger, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (place != null) Box(
            Modifier.padding(end = 14.dp).size(32.dp)
                .background(if (place >= 0) Lightbox.colors.accent else Lightbox.colors.ground, CircleShape),
            Alignment.Center
        ) { if (place >= 0) Text("${place + 1}", style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.White) }
        if (menu != null) Box {
            LightboxIconButton(LightboxIcons.More, stringResource(R.string.cd_more_options), { open = true }, tint = Lightbox.colors.muted)
            DropdownMenu(open, { open = false }, Modifier.background(Lightbox.colors.surface)) { menu { open = false } }
        }
    }
}

@Composable
internal fun MenuItem(text: Int, icon: ImageVector, onClick: () -> Unit) = DropdownMenuItem(
    { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) }, onClick, trailingIcon = { Icon(icon, null) }
)

@Composable
internal fun ago(time: Long): String = if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) {
    stringResource(R.string.files_just_now)
} else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
