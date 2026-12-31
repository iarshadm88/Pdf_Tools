/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.picker.rememberPicturePicker
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.util.ToolSettingsStore
import com.yourname.pdftoolkit.util.safeLaunch

private class Source(val uri: Uri, val name: String, val isPicture: Boolean)
private class Recognised(val plain: String, val markdown: String, val pages: Int)

/** Reads the text in scans and pictures, on the phone itself. */
@Composable
fun OcrScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null, initialPicture: Pair<Uri, String>? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.ocr_title)
    val run = rememberToolRun()
    // Only made when something is read, and closed only if it was.
    val made = remember { lazy { PdfOcrProcessor(context.applicationContext) } }
    val reader by made
    DisposableEffect(made) { onDispose { if (made.isInitialized()) reader.close() } }
    fun nameOf(uri: Uri) = FileManager.getFileInfo(context, uri)?.name.orEmpty()
    var source by remember {
        mutableStateOf(initialPicture?.let { Source(it.first, it.second, true) } ?: initialUri?.let { Source(it, nameOf(it), false) })
    }
    var searchable by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<Recognised?>(null) }
    var isMarkdown by remember { mutableStateOf(true) }
    var reading by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        searchable = ToolSettingsStore.loadString(context, "ocr", "mode") == "MAKE_SEARCHABLE"
        restored = true
    }
    LaunchedEffect(searchable, restored) { if (restored) ToolSettingsStore.saveString(context, "ocr", "mode", if (searchable) "MAKE_SEARCHABLE" else "EXTRACT_TEXT") }
    fun use(uri: Uri?, isPicture: Boolean) {
        if (uri == null) return
        source = Source(uri, nameOf(uri), isPicture)
        found = null
    }
    val into = LocalOpenPdf.current
    val pdfs = rememberLauncherForActivityResult(PickFile()) { if (it != null) into?.useOther(); use(it, false) }
    val pictures = rememberPicturePicker { if (it != null) into?.useOther(); use(it, true) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        val text = found
        if (target != null && text != null) run.start {
            (context.contentResolver.openOutputStream(target) ?: throw java.io.IOException("Nowhere to write")).use { it.write((if (isMarkdown) text.markdown else text.plain).toByteArray()) }
            ToolRun.Outcome(true, "", null)
        }
    }
    val now = source
    val text = found
    val clipboard = LocalClipboardManager.current
    fun copy() = clipboard.setText(AnnotatedString(if (isMarkdown) text?.markdown.orEmpty() else text?.plain.orEmpty()))
    fun save() = saver.safeLaunch(now?.name.orEmpty().substringBeforeLast(".").ifEmpty { "text" } + if (isMarkdown) ".md" else ".txt", context)

    ToolPage(title, onNavigateBack, bottom = {
        if (now == null) {
            PillButton(LightboxIcons.Image, stringResource(R.string.ocr_pick_picture), { pictures.safeLaunch(arrayOf("image/*"), context) }, Modifier.fillMaxWidth())
            MainButton(stringResource(R.string.action_select_pdf), { pdfs.safeLaunch(arrayOf("application/pdf"), context) })
        } else ToolAction(run, stringResource(if (searchable) R.string.ocr_make_searchable else R.string.ocr_read), stringResource(R.string.ocr_working), choosePlace = searchable) {
            if (searchable) run.save(FileManager.keepName(now.name.substringBeforeLast(".")), now.name, OperationType.OCR) { output, onProgress ->
                val target = Uri.fromFile(output)
                val result = if (now.isPicture) reader.makeImageSearchable(now.uri, target) { onProgress(it / 100f) } else reader.makeSearchable(now.uri, target) { onProgress(it / 100f) }
                if (!result.success) throw ToolProblem(context.getString(R.string.viewer_failed))
                context.resources.getQuantityString(R.plurals.ocr_pages_read, result.pagesProcessed, result.pagesProcessed)
            } else run.start {
                val read = if (now.isPicture) reader.extractTextFromImage(now.uri).text.let { Recognised(it, it, 1) } else {
                    val result = reader.extractTextWithOcr(now.uri) { run.report(it / 100f) }
                    if (!result.success) throw ToolProblem(context.getString(R.string.viewer_failed))
                    Recognised(result.fullText, result.markdownText, result.pages.size)
                }
                if (read.plain.isBlank()) throw ToolProblem(context.getString(R.string.ocr_nothing))
                found = read
                null
            }
        }
    }) {
        if (now == null) EmptyState(LightboxIcons.Ocr, stringResource(R.string.ocr_choose), stringResource(R.string.ocr_offline))
        else {
            ToolCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (now.isPicture) LightboxIcons.Image else LightboxIcons.Document, null)
                    Text(now.name, Modifier.weight(1f).padding(start = 14.dp), style = MaterialTheme.typography.titleSmall)
                }
                Row {
                    QuietButton(stringResource(R.string.ocr_other_pdf), { pdfs.safeLaunch(arrayOf("application/pdf"), context) })
                    QuietButton(stringResource(R.string.ocr_other_picture), { pictures.safeLaunch(arrayOf("image/*"), context) })
                }
            }
            ToolCard {
                ChoiceWithNote(stringResource(R.string.ocr_read), stringResource(R.string.ocr_read_note), !searchable) { searchable = false }
                ChoiceWithNote(stringResource(R.string.ocr_make_searchable), stringResource(R.string.ocr_make_searchable_note), searchable) { searchable = true }
            }
            if (text != null && !searchable) ToolCard(stringResource(R.string.ocr_found)) {
                Text(stringResource(R.string.text_done_note, text.pages, text.plain.split(Regex("\\s+")).count { it.isNotBlank() }, text.plain.length), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
                ChoicePills(listOf(true to stringResource(R.string.ocr_markdown_view), false to stringResource(R.string.ocr_raw_text)), isMarkdown, { isMarkdown = it })
                Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).background(Lightbox.colors.ground, RoundedCornerShape(18.dp)).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    ReadText(text, isMarkdown)
                }
                Row {
                    LabeledAction(LightboxIcons.Copy, stringResource(R.string.action_copy), ::copy, Modifier.weight(1f))
                    LabeledAction(LightboxIcons.Save, stringResource(R.string.pdf_save), ::save, Modifier.weight(1f))
                    LabeledAction(LightboxIcons.Search, stringResource(R.string.ocr_large), { reading = true }, Modifier.weight(1f))
                }
                if (isMarkdown) Text(stringResource(R.string.ocr_layout_note), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
            }
            ToolNote(stringResource(R.string.ocr_offline))
        }
    }
    if (reading && text != null) FullScreenDialog({ reading = false }) {
        ToolFrame(now?.name.orEmpty(), { reading = false }, bottom = {
            Row {
                LabeledAction(LightboxIcons.Copy, stringResource(R.string.action_copy), ::copy, Modifier.weight(1f))
                LabeledAction(LightboxIcons.Save, stringResource(R.string.pdf_save), ::save, Modifier.weight(1f))
            }
        }) { Column(Modifier.weight(1f).widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp)) { ReadText(text, isMarkdown) } }
    }
    ToolOutcome(run, stringResource(if (searchable) R.string.ocr_searchable_done else R.string.text_done))
}

@Composable
private fun ReadText(text: Recognised, isMarkdown: Boolean) {
    val type = MaterialTheme.typography
    if (!isMarkdown) Text(text.plain, style = type.bodyMedium)
    else text.markdown.lines().forEach { line ->
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() -> Spacer(Modifier.height(6.dp))
            trimmed == "---" -> Divider(Modifier.padding(vertical = 10.dp), color = Lightbox.colors.outline.copy(alpha = 0.4f))
            trimmed.startsWith("### ") -> Text(trimmed.drop(4), style = type.labelLarge, color = Lightbox.colors.muted, modifier = Modifier.padding(vertical = 6.dp))
            trimmed.startsWith("## ") -> Text(trimmed.drop(3), style = type.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
            trimmed.startsWith("# ") -> Text(trimmed.drop(2), style = type.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
            trimmed.startsWith("- ") -> Text("\u2022  " + trimmed.drop(2), style = type.bodyMedium)
            else -> Text(line, style = type.bodyMedium)
        }
    }
}
