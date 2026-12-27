package com.yourname.pdftoolkit.ui.picker

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.DevicePdf
import com.yourname.pdftoolkit.data.DevicePdfs
import com.yourname.pdftoolkit.data.DevicePicture
import com.yourname.pdftoolkit.data.DevicePictures
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.FileSort
import com.yourname.pdftoolkit.data.PersistedFile
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.design.PillButton
import com.yourname.pdftoolkit.ui.design.SearchField
import com.yourname.pdftoolkit.ui.design.Segments
import com.yourname.pdftoolkit.ui.screens.FileRow
import com.yourname.pdftoolkit.ui.screens.SortButton
import com.yourname.pdftoolkit.ui.screens.ago
import com.yourname.pdftoolkit.ui.screens.recentDocuments
import com.yourname.pdftoolkit.ui.screens.rowShape
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** One line of the list, wherever it comes from. */
private data class Choice(val uri: Uri, val name: String, val detail: String)

private enum class Source { PHONE, RECENT, PICTURES }

/** The PDFs, Word files and pictures that a tool can start from. Only the kinds it can use are offered. */
@Composable
fun PickerScreen(
    extensions: Set<String>, pictures: Boolean, several: Boolean,
    onPicked: (List<Uri>) -> Unit, onElsewhere: () -> Unit, onLeave: () -> Unit
) {
    val context = LocalContext.current
    val wantsPdf = "pdf" in extensions
    val wantsWord = extensions.any { it != "pdf" }
    val onlyPictures = extensions.isEmpty()
    var source by rememberSaveable { mutableStateOf(if (onlyPictures) Source.PICTURES else Source.PHONE) }
    val lately = source == Source.RECENT
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var gallery by remember { mutableStateOf<List<DevicePicture>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by remember { mutableStateOf(FileSort.load(context)) }
    var phone by remember { mutableStateOf<List<DevicePdf>?>(null) }
    var recent by remember { mutableStateOf<List<PersistedFile>?>(null) }
    // In the order they were tapped, by address.
    var chosen by rememberSaveable { mutableStateOf(ArrayList<String>()) }

    LaunchedEffect(Unit) { if (!onlyPictures) DevicePdfs.list(context, extensions).collect { phone = it } }
    LaunchedEffect(Unit) { if (pictures) gallery = DevicePictures.list(context) }
    LaunchedEffect(Unit) {
        recent = recentDocuments(context).filter { it.name.substringAfterLast('.', "").lowercase() in extensions && it.toUri() != null }
    }

    val found = remember(phone, query, sort) {
        sort.of(phone.orEmpty().filter { DevicePdfs.matches(it.name, query) }, { it.name }, { it.size }, { it.changed })
    }
    val opened = remember(recent, query, sort) {
        sort.of(recent.orEmpty().filter { DevicePdfs.matches(it.name, query) }, { it.name }, { it.size }, { it.lastAccessed })
    }
    val loading = if (lately) recent == null else phone == null
    val count = if (lately) opened.size else found.size
    val pick: (Uri) -> Unit = { uri ->
        if (!several) onPicked(listOf(uri))
        else {
            val key = uri.toString()
            chosen = ArrayList(if (key in chosen) chosen - key else chosen + key)
        }
    }

    Column(
        Modifier.fillMaxSize().background(Lightbox.colors.ground).navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToolTopBar(
            stringResource(
                when {
                    onlyPictures -> if (several) R.string.picker_pictures else R.string.picker_picture
                    several -> R.string.picker_files
                    wantsPdf && wantsWord -> R.string.picker_file
                    wantsWord -> R.string.picker_word
                    else -> R.string.picker_pdf
                }
            ), onLeave
        )
        if (!onlyPictures) Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
            Segments(
                listOfNotNull(
                    Source.PHONE to stringResource(R.string.files_phone), Source.RECENT to stringResource(R.string.files_recent),
                    if (pictures) Source.PICTURES to stringResource(R.string.picker_tab_pictures) else null
                ),
                source, { source = it }
            )
            if (source != Source.PICTURES) Row(Modifier.padding(top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchField(query, { query = it }, stringResource(R.string.files_search), Modifier.weight(1f))
                SortButton(sort) {
                    sort = it
                    FileSort.save(context, it)
                }
            }
        }
        if (source == Source.PICTURES) PictureGrid(
            gallery, album, { album = it }, if (several) ({ uri -> chosen.indexOf(uri.toString()) }) else null, pick,
            Modifier.weight(1f).widthIn(max = 1000.dp).fillMaxWidth()
        ) else LazyColumn(
            Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp)
        ) {
            if (loading) item {
                Box(Modifier.fillMaxWidth().padding(top = 72.dp), Alignment.Center) {
                    CircularProgressIndicator(color = Lightbox.colors.accentLine)
                }
            }
            else if (count == 0) item {
                Text(
                    stringResource(if (query.isBlank()) R.string.picker_none else R.string.files_no_match),
                    style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp)
                )
            }
            else if (lately) itemsIndexed(opened, key = { _, file -> file.uriString }) { index, file ->
                val uri = Uri.parse(file.uriString)
                ChoiceRow(
                    Choice(uri, file.name, "${FileManager.formatFileSize(file.size)}, ${ago(file.lastAccessed)}"),
                    index, count, if (several) chosen.indexOf(uri.toString()) else null, pick
                )
            }
            else itemsIndexed(found, key = { _, file -> file.path }) { index, file ->
                val uri = remember(file.path) { DevicePdfs.shareable(context, file) }
                ChoiceRow(
                    Choice(
                        uri, file.name,
                        listOf(file.folder, FileManager.formatFileSize(file.size), ago(file.changed)).filter { it.isNotEmpty() }.joinToString(", ")
                    ),
                    index, count, if (several) chosen.indexOf(uri.toString()) else null, pick
                )
            }
        }
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PillButton(
                LightboxIcons.Folder, stringResource(R.string.picker_other),
                onElsewhere, Modifier.fillMaxWidth()
            )
            if (several && chosen.isNotEmpty()) MainButton(
                pluralStringResource(if (onlyPictures) R.plurals.picker_add_pictures else R.plurals.picker_add, chosen.size, chosen.size), { onPicked(chosen.map(Uri::parse)) }
            )
        }
    }
}

/** [place] is where it stands among the chosen files, -1 when it is not, null when only one can be chosen. */
@Composable
private fun ChoiceRow(choice: Choice, index: Int, count: Int, place: Int?, onPick: (Uri) -> Unit) = FileRow(
    if (choice.name.endsWith(".pdf", true)) LightboxIcons.Document else LightboxIcons.Word,
    choice.name.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), ""), choice.detail, rowShape(index, count),
    place = place, onClick = { onPick(choice.uri) }, menu = null
)
