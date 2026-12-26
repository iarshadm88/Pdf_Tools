/*
 * Modified from the original PDF Toolkit (Apache License 2.0): redrawn, and what used to be
 * the history drawer now sits beside the recent files.
 */
package com.yourname.pdftoolkit.ui.screens

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.*
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.ViewerTools
import com.yourname.pdftoolkit.util.FileOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private enum class FilesTab { RECENT, HISTORY }
private enum class FileKind(val label: Int) { ALL(R.string.files_all), PDF(R.string.files_pdf), WORD(R.string.files_word) }

/** Files opened lately, and what the tools made. */
@Composable
fun FilesScreen(onOpen: (Uri, String?) -> Unit, onSettings: () -> Unit, bottomSpace: Dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visits = rememberVisits()
    var tab by rememberSaveable { mutableStateOf(FilesTab.RECENT) }
    var kind by rememberSaveable { mutableStateOf(FileKind.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var recent by remember { mutableStateOf<List<PersistedFile>?>(null) }
    var history by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var clearing by remember { mutableStateOf(false) }

    suspend fun load() {
        recent = recentDocuments(context)
        history = HistoryManager.getHistory(context).filter { it.operationType != OperationType.VIEW_DOC }
    }
    LaunchedEffect(visits) { load() }

    val files = recent.orEmpty().filter {
        it.name.contains(query.trim(), true) && when (kind) {
            FileKind.ALL -> true
            FileKind.PDF -> !it.isWord
            FileKind.WORD -> it.isWord
        }
    }
    val entries = history.orEmpty().filter {
        listOfNotNull(it.operationName, it.outputFileName, it.inputFileName).any { text -> text.contains(query.trim(), true) }
    }

    Column(Modifier.fillMaxSize().background(Lightbox.colors.ground), horizontalAlignment = Alignment.CenterHorizontally) {
        MainTitle(stringResource(R.string.nav_tab_files), onSettings)
        LazyColumn(
            Modifier.widthIn(max = 720.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomSpace)
        ) {
            item {
                Segments(
                    listOf(
                        FilesTab.RECENT to stringResource(R.string.files_recent),
                        FilesTab.HISTORY to stringResource(R.string.history_title)
                    ), tab, { tab = it }
                )
                SearchField(query, { query = it }, stringResource(R.string.files_search), Modifier.padding(top = 10.dp))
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
                    Spacer(Modifier.weight(1f))
                    if (if (tab == FilesTab.RECENT) !recent.isNullOrEmpty() else !history.isNullOrEmpty()) {
                        QuietButton(stringResource(R.string.action_clear), { clearing = true })
                    }
                }
            }
            val loaded = if (tab == FilesTab.RECENT) recent != null else history != null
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
            if (tab == FilesTab.RECENT) itemsIndexed(files, key = { _, file -> file.uriString }) { index, file ->
                FileRow(
                    if (file.isWord) LightboxIcons.Word else LightboxIcons.Document, file.title,
                    "${FileManager.formatFileSize(file.size)}, ${ago(file.lastAccessed)}", rowShape(index, files.size),
                    onClick = {
                        scope.launch { SafUriManager.updateLastAccessed(context, file.uriString) }
                        file.toUri()?.let { onOpen(it, file.name) }
                    }
                ) { dismiss ->
                    MenuItem(R.string.action_remove, LightboxIcons.Delete) {
                        dismiss()
                        scope.launch { SafUriManager.removeRecentFile(context, file.uriString); load() }
                    }
                }
            } else itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                HistoryRow(entry, rowShape(index, entries.size), onOpen, onDelete = {
                    scope.launch { HistoryManager.deleteEntry(context, entry.id); load() }
                })
            }
        }
    }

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
private fun HistoryRow(entry: HistoryEntry, shape: Shape, onOpen: (Uri, String?) -> Unit, onDelete: () -> Unit) {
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
        MenuItem(R.string.action_remove, LightboxIcons.Delete) { dismiss(); onDelete() }
    }
}

/** Rows that touch form one card: only its outer corners are round. */
private fun rowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 26.dp else 4.dp
    val bottom = if (index == count - 1) 26.dp else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
private fun FileRow(
    icon: ImageVector, title: String, detail: String, shape: Shape,
    danger: Boolean = false, note: String? = null, onClick: (() -> Unit)?,
    menu: @Composable (dismiss: () -> Unit) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(bottom = 2.dp).fillMaxWidth().clip(shape).background(Lightbox.colors.surface)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 72.dp).padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (danger) Lightbox.colors.danger else Lightbox.colors.ink)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Lightbox.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.danger, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box {
            LightboxIconButton(LightboxIcons.More, stringResource(R.string.cd_more_options), { open = true }, tint = Lightbox.colors.muted)
            DropdownMenu(open, { open = false }, Modifier.background(Lightbox.colors.surface)) { menu { open = false } }
        }
    }
}

@Composable
private fun MenuItem(text: Int, icon: ImageVector, onClick: () -> Unit) = DropdownMenuItem(
    { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) }, onClick, trailingIcon = { Icon(icon, null) }
)

@Composable
private fun ago(time: Long): String = if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) {
    stringResource(R.string.files_just_now)
} else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
