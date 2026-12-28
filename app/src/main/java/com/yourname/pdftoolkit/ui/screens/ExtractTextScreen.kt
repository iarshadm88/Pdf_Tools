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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.yourname.pdftoolkit.util.safeLaunch

/** Takes the text out of a PDF. Pictures of text are for the OCR tool. */
@Composable
fun ExtractTextScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_extract_text)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    var hasText by remember(file) { mutableStateOf<Boolean?>(null) }
    var start by remember(file) { mutableStateOf("") }
    var marks by remember { mutableStateOf(true) }
    var isMarkdown by remember { mutableStateOf(false) }
    LaunchedEffect(file) {
        if (file == null) return@LaunchedEffect
        val found = TextExtractor().hasExtractableText(context, file.uri)
        if (found) start = TextExtractor().extractFromPage(context, file.uri, 1).let { if (it.length > 500) it.take(500) + "\u2026" else it }
        hasText = found
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        if (target != null && file != null) run.start {
            val result = (context.contentResolver.openOutputStream(target) ?: throw java.io.IOException("Nowhere to write")).use {
                TextExtractor().extractToTextFile(context, file.uri, it, TextExtractionOptions(addPageBreaks = marks, preserveLineBreaks = true), run::report)
            }.getOrThrow()
            ToolRun.Outcome(true, context.getString(R.string.text_done_note, result.pageCount, result.wordCount, result.characterCount), null)
        }
    }
    if (file == null) ToolStart(title, onNavigateBack, LightboxIcons.Text, stringResource(R.string.extract_no_pdf_subtitle), picked)
    else ToolPage(title, onNavigateBack, bottom = {
        ToolAction(run, stringResource(R.string.text_save), stringResource(R.string.text_working), enabled = hasText == true, choosePlace = false) {
            saver.safeLaunch(file.name.removeSuffix(".pdf") + if (isMarkdown) ".md" else ".txt", context)
        }
    }) {
        ToolFile(file.name, file.formattedSize, picked::pick)
        if (hasText == null) ToolCard { OperationProgress(0f, stringResource(R.string.text_looking)) }
        else if (hasText == false) ToolNote(stringResource(R.string.text_none), wrong = true)
        else {
            if (start.isNotBlank()) ToolCard(stringResource(R.string.text_start)) { Text(start.trim(), style = MaterialTheme.typography.bodyMedium) }
            ToolCard {
                ChoicePills(listOf(false to stringResource(R.string.text_plain), true to stringResource(R.string.text_markdown)), isMarkdown, { isMarkdown = it })
                ToolSwitch(stringResource(R.string.text_marks), marks, stringResource(R.string.text_marks_note)) { marks = it }
            }
        }
    }
    ToolOutcome(run, stringResource(R.string.text_done))
}
