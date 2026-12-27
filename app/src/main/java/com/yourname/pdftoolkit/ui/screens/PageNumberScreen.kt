/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.design.PagePreviews
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.util.safeLaunch

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.domain.operations.PageNumberFormat
import com.yourname.pdftoolkit.domain.operations.PageNumberOptions
import com.yourname.pdftoolkit.domain.operations.PageNumberPosition
import com.yourname.pdftoolkit.domain.operations.PdfPageNumberer
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.util.FileOpener
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen for adding page numbers to PDFs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageNumberScreen(
    onNavigateBack: () -> Unit,
    initialUri: android.net.Uri? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pageNumberer = remember { PdfPageNumberer() }
    
    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    var position by remember { mutableStateOf(PageNumberPosition.BOTTOM_RIGHT) }
    var format by remember { mutableStateOf(PageNumberFormat.WITH_TOTAL) }
    var fontSize by remember { mutableStateOf(10f) }
    var startPage by remember { mutableStateOf(1) }
    var settingsLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "page_number", "position")?.let { saved ->
            runCatching { PageNumberPosition.valueOf(saved) }.getOrNull()?.let { position = it }
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "page_number", "format")?.let { saved ->
            runCatching { PageNumberFormat.valueOf(saved) }.getOrNull()?.let { format = it }
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "page_number", "font_size")?.toFloatOrNull()?.let {
            fontSize = it.coerceIn(6f, 36f)
        }
        settingsLoaded = true
    }
    LaunchedEffect(position, format, fontSize, settingsLoaded) {
        if (!settingsLoaded) return@LaunchedEffect
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "page_number", "position", position.name)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "page_number", "format", format.name)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "page_number", "font_size", fontSize.toString())
    }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }
    
    // File picker launcher
    // One loader for both ways in: the file picker, and a PDF handed over by the viewer.
    val onPdfPicked: (android.net.Uri?) -> Unit = { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
        }
    }
    LaunchedEffect(initialUri) {
        if (initialUri != null && selectedFile == null) onPdfPicked(initialUri)
    }
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = PickFile(),
        onResult = onPdfPicked
    )
    
    // Save file launcher (for custom location)
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            resultUri = saveUri
            val file = selectedFile ?: return@let
            
            scope.launch {
                isProcessing = true
                progress = 0f
                
                val options = PageNumberOptions(
                    position = position,
                    format = format,
                    fontSize = fontSize,
                    startPage = startPage
                )
                
                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val result = pageNumberer.addPageNumbers(
                        context = context,
                        inputUri = file.uri,
                        outputStream = outputStream,
                        options = options,
                        onProgress = { progress = it }
                    )
                    
                    result.fold(
                        onSuccess = { count ->
                            resultSuccess = true
                            resultMessage = context.getString(R.string.pagenum_result, count)
                            selectedFile = null
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.viewer_failed)
                        }
                    )
                } ?: run {
                    resultSuccess = false
                    resultMessage = context.getString(R.string.viewer_failed)
                }
                
                isProcessing = false
                showResult = true
            }
        }
    }
    
    // Function to add page numbers with default location
    fun addNumbersWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            
            val result = withContext(Dispatchers.IO) {
                try {
                    val file = selectedFile!!
                    val baseName = file.name.removeSuffix(".pdf")
                    val fileName = "${baseName}.pdf"
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                    
                    if (outputResult != null) {
                        val options = PageNumberOptions(
                            position = position,
                            format = format,
                            fontSize = fontSize,
                            startPage = startPage
                        )
                        
                        val pageResult = pageNumberer.addPageNumbers(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputResult.outputStream,
                            options = options,
                            onProgress = { progress = it }
                        )
                        
                        outputResult.outputStream.close()
                        
                        pageResult.fold(
                            onSuccess = { count ->
                                Triple(true, context.getString(R.string.pagenum_result, count) + "\n\nSaved to: ${OutputFolderManager.getOutputFolderPath(context)}/${outputResult.outputFile.fileName}", outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.viewer_failed), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.viewer_failed), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.viewer_failed), null)
                }
            }
            
            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third
            if (resultSuccess) {
                selectedFile = null
            }
            isProcessing = false
            showResult = true
        }
    }
    
    val file = selectedFile
    // Which page the preview shows, and of how many: the first one that gets a number.
    var pageCount by remember { mutableStateOf(0) }
    LaunchedEffect(file?.uri) {
        pageCount = file?.let { PagePreviews.load(context, it.uri)?.pageCount } ?: 0
        startPage = startPage.coerceIn(1, pageCount.coerceAtLeast(1))
    }
    // Apart from the rest: this compiler takes the "no file" of one argument for granted in the next ones.
    val shownFile = selectedFile
    val preview: (@Composable (Modifier) -> Unit)? = if (shownFile == null || pageCount == 0) null else ({ place ->
        val options = PageNumberOptions(position, format, fontSize, startPage = startPage, standsFor = startPage to pageCount)
        ToolPreview(shownFile.uri, options, place, page = startPage - 1) { input, output ->
            output.outputStream().use { pageNumberer.addPageNumbers(context, input, it, options) }.isSuccess
        }
    })
    ToolPage(
        stringResource(R.string.pagenum_title), onNavigateBack,
        preview = preview,
        bottom = {
            if (isProcessing) OperationProgress(progress, stringResource(R.string.pagenum_working))
            else if (file == null) MainButton(
                stringResource(R.string.action_select_pdf), { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ) else {
                SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
                MainButton(stringResource(R.string.pagenum_add), {
                    if (useCustomLocation) saveFileLauncher.safeLaunch("${file.name.removeSuffix(".pdf")}.pdf", context)
                    else addNumbersWithDefaultLocation()
                })
            }
        }
    ) {
        if (file == null) {
            EmptyState(LightboxIcons.PageNumbers, stringResource(R.string.tool_choose_pdf), stringResource(R.string.pagenum_no_pdf_subtitle))
        } else {
            ToolFile(file.name, file.formattedSize) { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ToolCard(stringResource(R.string.tool_where)) {
                ChoicePills(
                    listOf(
                        PageNumberPosition.BOTTOM_LEFT to stringResource(R.string.place_bottom_left),
                        PageNumberPosition.BOTTOM_CENTER to stringResource(R.string.place_bottom_middle),
                        PageNumberPosition.BOTTOM_RIGHT to stringResource(R.string.place_bottom_right),
                        PageNumberPosition.TOP_LEFT to stringResource(R.string.place_top_left),
                        PageNumberPosition.TOP_CENTER to stringResource(R.string.place_top_middle),
                        PageNumberPosition.TOP_RIGHT to stringResource(R.string.place_top_right)
                    ), position, { position = it }
                )
            }
            ToolCard(stringResource(R.string.tool_look)) {
                // Written the way the tool writes them into the PDF.
                ChoicePills(
                    listOf(
                        PageNumberFormat.SIMPLE to "1", PageNumberFormat.WITH_TOTAL to "1 of 5",
                        PageNumberFormat.PREFIXED to "Page 1", PageNumberFormat.PREFIXED_WITH_TOTAL to "Page 1 of 5"
                    ), format, { format = it }
                )
                ToolSlider(
                    stringResource(R.string.tool_text_size), stringResource(R.string.tool_points, fontSize.toInt()),
                    fontSize, 8f..24f, { fontSize = it }, steps = 7
                )
                ToolStepper(stringResource(R.string.pagenum_first), startPage, 1..pageCount.coerceAtLeast(1)) { startPage = it }
            }
        }
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.pagenum_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = {
            showResult = false
            resultUri = null
        },
        resultUri = resultUri
    )
}
