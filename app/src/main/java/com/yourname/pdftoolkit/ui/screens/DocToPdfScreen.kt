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
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.viewinterop.AndroidView
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Makes a PDF of a Word document. */
@Composable
fun DocToPdfScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.tool_doc_to_pdf)
    val run = rememberToolRun()
    var source by remember { mutableStateOf<File?>(null) }
    var name by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    // Part of the screen, though not to be seen: only then does it lay a page out the way it is printed.
    var printer by remember { mutableStateOf<WebView?>(null) }
    val picker = rememberLauncherForActivityResult(PickFile()) { uri ->
        if (uri != null) scope.launch {
            val called = FileManager.getFileInfo(context, uri)?.name ?: "document.docx"
            if (!called.endsWith(".docx", true) && !called.endsWith(".doc", true)) {
                problem = R.string.doc_unsupported
                return@launch
            }
            problem = null
            try {
                source = withContext(Dispatchers.IO) {
                    File(context.cacheDir, "doctopdf_${System.currentTimeMillis()}.${called.substringAfterLast(".").lowercase()}").also { copy ->
                        context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                    }
                }
                name = called
            } catch (e: Exception) {
                problem = R.string.doc_access_expired
            }
        }
    }
    fun pick() = picker.safeLaunch(arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword"), context)
    val file = source
    ToolPage(title, onNavigateBack, bottom = {
        if (file == null) MainButton(stringResource(R.string.doc_pick_file), ::pick)
        else ToolAction(run, stringResource(R.string.doc_convert), stringResource(R.string.doc_converting)) {
            run.save(name.substringBeforeLast(".") + ".pdf", name, OperationType.DOC_TO_PDF) { output, onProgress ->
                onProgress(0.2f)
                convertWord(context, file, output, printer)
                context.getString(R.string.doc_done_note)
            }
        }
    }) {
        problem?.let { ToolNote(stringResource(it), wrong = true) }
        if (file == null) EmptyState(LightboxIcons.Word, stringResource(R.string.doc_choose), stringResource(R.string.doc_choose_note))
        else {
            ToolFile(name, FileManager.formatFileSize(file.length()), ::pick)
            ToolNote(stringResource(R.string.doc_note))
        }
        AndroidView({ ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(1080, 1920)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = true
                settings.allowContentAccess = true
                printer = this
            }
        }, Modifier.size(1.dp).alpha(0.01f))
    }
    ToolOutcome(run, stringResource(R.string.html_done))
}

private suspend fun convertWord(context: android.content.Context, source: File, output: File, printer: WebView?) {
    val web = WebViewDocxToPdfConverter()
    val result = if (source.name.endsWith(".docx") && printer != null) withContext(Dispatchers.Main) { web.convertWithWebView(source, output, printer, context) }
    else web.convertDocxToPdf(source, output, context.applicationContext)
    // Without the web view's help the layout is simpler, but the text is all there.
    if (result.isFailure) withContext(Dispatchers.IO) { OfficeConverter().convertDocxToPdf(source, output, context.applicationContext) }
    if (output.length() == 0L) throw java.io.IOException("Nothing was written")
}
