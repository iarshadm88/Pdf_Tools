/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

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

// The tools that change a PDF as a whole and need no more than a few settings.

// region Flatten

@Composable
fun FlattenScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_flatten_pdf)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    var notes by remember { mutableStateOf(true) }
    var forms by remember { mutableStateOf(true) }
    var scripts by remember { mutableStateOf(true) }
    var attachments by remember { mutableStateOf(false) }
    var pictures by remember { mutableStateOf(false) }
    val file = picked.file
    if (file == null) ToolStart(title, onNavigateBack, LightboxIcons.Flatten, stringResource(R.string.flatten_no_pdf), picked)
    else ToolPage(title, onNavigateBack, bottom = {
        ToolAction(run, title, stringResource(R.string.flatten_working), enabled = notes || forms || scripts || attachments || pictures) {
            val config = FlattenConfig(
                flattenAnnotations = notes, flattenForms = forms, removeJavaScript = scripts, removeEmbeddedFiles = attachments, rasterizeContent = pictures
            )
            run.save(FileManager.keepName(file.name), file.name, OperationType.FLATTEN) { output, onProgress ->
                val result = PdfFlattener().flattenPdf(context, file.uri, Uri.fromFile(output), config) { onProgress(it / 100f) }
                if (!result.success) throw ToolProblem(context.getString(R.string.viewer_failed))
                if (result.annotationsFlattened > 0 || result.formsFlattened > 0 || pictures) context.getString(R.string.flatten_done_note)
                else context.getString(R.string.result_already_flat)
            }
        }
    }) {
        ToolFile(file.name, file.formattedSize, picked::pick)
        ToolCard {
            ToolSwitch(stringResource(R.string.flatten_notes), notes, stringResource(R.string.flatten_notes_note)) { notes = it }
            ToolSwitch(stringResource(R.string.flatten_forms), forms, stringResource(R.string.flatten_forms_note)) { forms = it }
        }
        ToolCard {
            ToolSwitch(stringResource(R.string.flatten_scripts), scripts, stringResource(R.string.flatten_scripts_note)) { scripts = it }
            ToolSwitch(stringResource(R.string.flatten_attachments), attachments, stringResource(R.string.flatten_attachments_note)) { attachments = it }
        }
        ToolCard { ToolSwitch(stringResource(R.string.flatten_pictures), pictures, stringResource(R.string.flatten_pictures_note)) { pictures = it } }
    }
    ToolOutcome(run, stringResource(R.string.result_flattened))
}

// endregion

// region Invert

@Composable
fun InvertPdfScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_invert_pdf)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    if (file == null) {
        ToolStart(title, onNavigateBack, LightboxIcons.Invert, stringResource(R.string.invert_no_pdf), picked)
    } else {
        val preview: @Composable (Modifier) -> Unit = { place ->
            ToolPreview(file.uri, null, place) { input, output ->
                output.outputStream().use { PdfColorInverter.invertPdf(context, input, it) }.isSuccess
            }
        }
        ToolPage(title, onNavigateBack, preview = preview, previewHeight = tallPreview(), bottom = {
            ToolAction(run, stringResource(R.string.invert_save), stringResource(R.string.invert_working)) {
                run.save(FileManager.keepName(file.name), file.name, OperationType.CONVERT) { output, onProgress ->
                    val pages = output.outputStream().use { PdfColorInverter.invertPdf(context, file.uri, it, onProgress = onProgress) }.getOrThrow()
                    context.resources.getQuantityString(R.plurals.invert_done_note, pages, pages)
                }
            }
        }) {
            ToolFile(file.name, file.formattedSize, picked::pick)
            ToolNote(stringResource(R.string.invert_note))
        }
    }
    ToolOutcome(run, stringResource(R.string.invert_done))
}

/** Close to half of the screen, for tools whose preview is what matters. */
@Composable
internal fun tallPreview() = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.44f).dp.coerceAtLeast(260.dp)

// endregion

// region Repair

@Composable
fun RepairScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_repair_pdf)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    var found by remember(file) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(file) { if (file != null) found = PdfRepairer().diagnose(context, file.uri) }
    if (file == null) ToolStart(title, onNavigateBack, LightboxIcons.Repair, stringResource(R.string.repair_no_pdf_subtitle), picked)
    else ToolPage(title, onNavigateBack, bottom = {
        ToolAction(run, title, stringResource(R.string.repair_working)) {
            run.save(FileManager.keepName(file.name), file.name, OperationType.REPAIR) { output, onProgress ->
                val result = output.outputStream().use { PdfRepairer().repairPdf(context, file.uri, it, onProgress) }.getOrElse { throw ToolProblem(context.getString(R.string.repair_failed)) }
                (listOf(
                    context.getString(if (result.wasCorrupted) R.string.repair_was_broken else R.string.repair_was_fine),
                    context.resources.getQuantityString(R.plurals.repair_pages, result.pagesRecovered, result.pagesRecovered)
                ) + result.repairNotes).joinToString("\n")
            }
        }
    }) {
        ToolFile(file.name, file.formattedSize, picked::pick)
        // The size of a page is only worth a line if there is something wrong with it.
        val lines = found?.filterNot { it.startsWith("Page ") && "ERROR" !in it }
        if (lines == null) ToolCard { OperationProgress(0f, stringResource(R.string.repair_analyzing_structure)) }
        else if (lines.isNotEmpty()) ToolCard(stringResource(R.string.repair_found)) {
            lines.forEach { line ->
                val wrong = line.startsWith("\u2717") || "ERROR" in line
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (wrong) LightboxIcons.Info else LightboxIcons.Check, null, tint = if (wrong) Lightbox.colors.danger else Lightbox.colors.muted)
                    Text(line.trimStart('\u2713', '\u2717', '\u26A0', '\uFE0F', ' '), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        ToolNote(stringResource(R.string.repair_note))
    }
    ToolOutcome(run, stringResource(R.string.repair_done))
}

// endregion

// region Lock

@Composable
fun SecurityScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_lock_pdf)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    // Only ever in memory, and forgotten with this screen.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var printing by remember { mutableStateOf(true) }
    var copying by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val file = picked.file
    val look = if (visible) VisualTransformation.None else PasswordVisualTransformation()
    if (file == null) ToolStart(title, onNavigateBack, LightboxIcons.Lock, stringResource(R.string.lock_no_pdf), picked)
    else ToolPage(title, onNavigateBack, bottom = {
        ToolAction(run, stringResource(R.string.lock_save), stringResource(R.string.lock_working), enabled = password.isNotBlank() && password.length >= 4 && password == again) {
            val options = PdfSecurityOptions(password = password, allowPrinting = printing, allowCopying = copying, allowModifying = editing)
            run.save(FileManager.keepName(file.name), file.name, OperationType.ADD_PASSWORD, onDone = { password = ""; again = "" }) { output, onProgress ->
                output.outputStream().use { PdfSecurityManager().encryptPdf(context, file.uri, it, options, onProgress) }.getOrThrow()
                context.getString(R.string.lock_done_note)
            }
        }
    }) {
        ToolFile(file.name, file.formattedSize, picked::pick)
        ToolCard {
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.label_password)) },
                supportingText = { Text(stringResource(R.string.security_password_info)) }, visualTransformation = look, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = password.isNotEmpty() && password.length < 4,
                shape = RoundedCornerShape(16.dp)
            )
            val differs = again.isNotEmpty() && password != again
            OutlinedTextField(
                again, { again = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.security_confirm_password)) },
                supportingText = if (differs) ({ Text(stringResource(R.string.security_passwords_mismatch)) }) else null, visualTransformation = look,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, isError = differs, shape = RoundedCornerShape(16.dp)
            )
            ToolSwitch(stringResource(R.string.unlock_show), visible) { visible = it }
        }
        ToolCard(stringResource(R.string.lock_allowed)) {
            ToolSwitch(stringResource(R.string.security_allow_printing), printing) { printing = it }
            ToolSwitch(stringResource(R.string.security_allow_copying), copying) { copying = it }
            ToolSwitch(stringResource(R.string.security_allow_editing), editing) { editing = it }
        }
        ToolNote(stringResource(R.string.lock_note))
    }
    ToolOutcome(run, stringResource(R.string.lock_done))
}

// endregion

// region Document details

@Composable
fun MetadataScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_view_metadata)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val manager = remember { PdfMetadataManager() }
    val file = picked.file
    var details by remember(file) { mutableStateOf<PdfMetadata?>(null) }
    var unreadable by remember(file) { mutableStateOf(false) }
    var edited by remember(file) { mutableStateOf<EditableMetadata?>(null) }
    LaunchedEffect(file) { if (file != null) manager.readMetadata(context, file.uri).fold({ details = it }, { unreadable = true }) }
    val now = details
    if (file == null || now == null) ToolStart(
        title, onNavigateBack, LightboxIcons.Info, stringResource(R.string.metadata_no_pdf_selected_subtitle), picked,
        if (unreadable) R.string.metadata_unreadable else null
    ) else ToolPage(title, onNavigateBack, bottom = {
        val fields = edited
        if (fields != null) ToolAction(run, stringResource(R.string.action_save_changes), stringResource(R.string.metadata_updating_progress)) {
            run.save(FileManager.keepName(file.name), file.name, OperationType.METADATA, onDone = { edited = null }) { output, onProgress ->
                output.outputStream().use { manager.updateMetadata(context, file.uri, it, fields.trimmed(), onProgress) }.getOrThrow()
                context.getString(R.string.metadata_updated_success)
            }
        } else ToolAction(run, stringResource(R.string.action_edit), stringResource(R.string.metadata_updating_progress), choosePlace = false) {
            edited = EditableMetadata(now.title.orEmpty(), now.author.orEmpty(), now.subject.orEmpty(), now.keywords.orEmpty(), now.creator.orEmpty(), now.producer.orEmpty())
        }
    }) {
        ToolFile(file.name, stringResource(R.string.metadata_pages_and_size, now.pageCount, file.formattedSize), picked::pick)
        val fields = edited
        if (fields != null) ToolCard {
            @Composable
            fun field(label: Int, value: String?, onValue: (String) -> Unit) = OutlinedTextField(
                value.orEmpty(), onValue, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = true, shape = RoundedCornerShape(16.dp)
            )
            field(R.string.label_title, fields.title) { edited = fields.copy(title = it) }
            field(R.string.label_author, fields.author) { edited = fields.copy(author = it) }
            field(R.string.label_subject, fields.subject) { edited = fields.copy(subject = it) }
            field(R.string.label_keywords, fields.keywords) { edited = fields.copy(keywords = it) }
            field(R.string.label_creator, fields.creator) { edited = fields.copy(creator = it) }
            field(R.string.label_producer, fields.producer) { edited = fields.copy(producer = it) }
            QuietButton(stringResource(R.string.action_cancel), { edited = null })
        } else {
            val none = stringResource(R.string.metadata_not_set)
            ToolCard {
                Detail(R.string.label_title, now.title ?: none)
                Detail(R.string.label_author, now.author ?: none)
                Detail(R.string.label_subject, now.subject ?: none)
                Detail(R.string.label_keywords, now.keywords ?: none)
            }
            ToolCard(stringResource(R.string.metadata_advanced_properties)) {
                val unknown = stringResource(R.string.metadata_unknown)
                Detail(R.string.label_creator, now.creator ?: unknown)
                Detail(R.string.label_producer, now.producer ?: unknown)
                Detail(R.string.label_created, now.creationDate ?: unknown)
                Detail(R.string.label_modified, now.modificationDate ?: unknown)
                Detail(R.string.label_pdf_version, now.pdfVersion ?: unknown)
                Detail(R.string.label_encrypted, stringResource(if (now.isEncrypted) R.string.label_yes else R.string.label_no))
            }
            ToolCard(stringResource(R.string.metadata_strip_banner_title)) {
                Text(stringResource(R.string.metadata_strip_banner_subtitle), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
                QuietButton(stringResource(R.string.metadata_strip_all), {
                    run.save(FileManager.keepName(file.name), file.name, OperationType.METADATA) { output, onProgress ->
                        output.outputStream().use { manager.removeMetadata(context, file.uri, it, onProgress) }.getOrThrow()
                        context.getString(R.string.metadata_stripped)
                    }
                }, danger = true)
            }
        }
    }
    ToolOutcome(run, stringResource(R.string.metadata_update_complete))
}

private fun EditableMetadata.trimmed() =
    EditableMetadata(title?.trim(), author?.trim(), subject?.trim(), keywords?.trim(), creator?.trim(), producer?.trim())

@Composable
private fun Detail(label: Int, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
    Text(stringResource(label), Modifier.weight(0.4f), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
    Text(value, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium)
}

// endregion
