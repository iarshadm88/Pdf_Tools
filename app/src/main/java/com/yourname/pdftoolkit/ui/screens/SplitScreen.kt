/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import androidx.compose.ui.res.pluralStringResource
import com.yourname.pdftoolkit.util.safeLaunch

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import com.yourname.pdftoolkit.ui.components.PdfThumbnailGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.domain.operations.PdfOrganizer
import com.yourname.pdftoolkit.domain.operations.PdfSplitter
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.util.FileOpener
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/**
 * Split modes available in the UI.
 */
private data class ReorderablePage(val originalIndex: Int, val thumbnail: android.graphics.Bitmap?)

private enum class SplitMode(val title: Int, val note: Int) {
    EXTRACT_RANGE(R.string.split_range, R.string.split_range_note),
    SPECIFIC_PAGES(R.string.split_list, R.string.split_list_note),
    VISUAL_SELECT(R.string.split_tap, R.string.split_tap_note),
    ALL_PAGES(R.string.split_each, R.string.split_each_note)
}

/**
 * Screen for splitting PDF files.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitScreen(
    onNavigateBack: () -> Unit,
    initialUri: android.net.Uri? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfSplitter = remember { PdfSplitter() }
    val organizer = remember { PdfOrganizer() }
    
    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    var pageCount by remember { mutableStateOf(0) }
    var selectedMode by remember { mutableStateOf(SplitMode.EXTRACT_RANGE) }
    var settingsLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "split", "mode")?.let { saved ->
            runCatching { SplitMode.valueOf(saved) }.getOrNull()?.let { selectedMode = it }
        }
        settingsLoaded = true
    }
    LaunchedEffect(selectedMode, settingsLoaded) {
        if (!settingsLoaded) return@LaunchedEffect
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "split", "mode", selectedMode.name)
    }
    var startPage by remember { mutableStateOf("1") }
    var endPage by remember { mutableStateOf("1") }
    var specificPages by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var showMultiOutputScreen by remember { mutableStateOf(false) }
    var useCustomLocation by remember { mutableStateOf(false) }
    
    // Visual Split Selection State
    var pages by remember { mutableStateOf<List<ReorderablePage>>(emptyList()) }
    var isLoadingThumbnails by remember { mutableStateOf(false) }
    var selectedVisualPages by remember { mutableStateOf<Set<Int>>(emptySet()) }
    
    // Sequential background-threaded thumbnail loading for Visual Split

    
    // File picker launcher - with PDF MIME type filter
    // One loader for both ways in: the file picker, and a PDF handed over by the viewer.
    val onPdfPicked: (android.net.Uri?) -> Unit = { uri ->
        uri?.let {
            // Validate PDF file
            val mimeType = context.contentResolver.getType(uri)
            if (uri != initialUri && mimeType != "application/pdf") {
                // Invalid file type - ignore or show error
                return@let
            }
            val fileInfo = FileManager.getFileInfo(context, uri)
            selectedFile = fileInfo
            
            scope.launch {
                pageCount = pdfSplitter.getPageCount(context, uri)
                endPage = pageCount.toString()
            }
        }
    }
    LaunchedEffect(initialUri) {
        if (initialUri != null && selectedFile == null) onPdfPicked(initialUri)
    }
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = PickFile(),
        onResult = onPdfPicked
    )
    
    // Save file launcher (for custom location - only for single output modes)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            performSplit(
                context = context,
                scope = scope,
                pdfSplitter = pdfSplitter,
                file = selectedFile!!,
                selectedMode = selectedMode,
                startPage = startPage,
                endPage = endPage,
                specificPages = specificPages,
                selectedVisualPages = selectedVisualPages,
                pageCount = pageCount,
                outputUri = outputUri,
                onProgress = { progress = it },
                onProcessing = { isProcessing = it },
                onResult = { success, message, uris ->
                    resultSuccess = success
                    resultMessage = message
                    resultUris = uris
                    showResult = true
                }
            )
        }
    }
    
    // Function to split with default location
    fun splitWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val originalFile = selectedFile!!
            
            // Handle ALL_PAGES mode separately to create multiple files
            if (selectedMode == SplitMode.ALL_PAGES) {
                val outputUris = mutableListOf<Uri>()
                var success = false
                var message = ""
                
                val result = withContext(Dispatchers.IO) {
                    try {
                        val splitResult = pdfSplitter.splitAllPages(
                            context = context,
                            inputUri = originalFile.uri,
                            outputCallback = { pageNumber, inputStream ->
                                // Save each page to a separate file
                                val fileName = "${originalFile.name.removeSuffix(".pdf")}_page_$pageNumber.pdf"
                                val outputFileResult = OutputFolderManager.createOutputStream(context, fileName)
                                
                                if (outputFileResult != null) {
                                    inputStream.copyTo(outputFileResult.outputStream)
                                    outputFileResult.outputStream.close()
                                    outputUris.add(outputFileResult.outputFile.contentUri)
                                }
                                inputStream.close()
                            },
                            onProgress = { progress = it }
                        )
                        
                        splitResult.fold(
                            onSuccess = { splitStats ->
                                success = true
                                message = context.getString(R.string.split_n_files_created, splitStats.totalFilesCreated)
                            },
                            onFailure = { error ->
                                success = false
                                message = error.message ?: context.getString(R.string.viewer_failed)
                            }
                        )
                    } catch (e: Exception) {
                        success = false
                        message = e.message ?: context.getString(R.string.viewer_failed)
                    }
                }
                
                resultSuccess = success
                resultMessage = message
                resultUris = outputUris
                
                // Record in history with multiple outputs
                if (success && outputUris.isNotEmpty()) {
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        outputFileUri = outputUris.firstOrNull(),
                        outputFileUris = outputUris,
                        outputFileName = "${originalFile.name.removeSuffix(".pdf")}_pages.pdf",
                        details = "Split into ${outputUris.size} individual pages"
                    )
                } else if (!success) {
                    HistoryManager.recordFailure(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        errorMessage = message
                    )
                }
                
                isProcessing = false
                if (success && outputUris.size > 1) {
                    showMultiOutputScreen = true
                } else {
                    showResult = true
                }
            } else {
                // Handle single output modes (EXTRACT_RANGE, SPECIFIC_PAGES)
                val result = withContext(Dispatchers.IO) {
                    try {
                        val fileName = FileManager.keepName(selectedFile?.name, "part")
                        val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                        
                        if (outputResult != null) {
                            val file = selectedFile!!
                            val pages = when (selectedMode) {
                                SplitMode.EXTRACT_RANGE -> {
                                    val start = startPage.toIntOrNull() ?: 1
                                    val end = endPage.toIntOrNull() ?: pageCount
                                    (start..end).toList()
                                }
                                SplitMode.SPECIFIC_PAGES -> parsePageNumbers(specificPages, pageCount)
                                SplitMode.VISUAL_SELECT -> selectedVisualPages.toList().sorted()
                                SplitMode.ALL_PAGES -> (1..pageCount).toList() // Won't reach here
                            }
                            
                            val splitResult = pdfSplitter.extractPages(
                                context = context,
                                inputUri = file.uri,
                                pageNumbers = pages,
                                outputStream = outputResult.outputStream,
                                onProgress = { progress = it }
                            )
                            
                            outputResult.outputStream.close()
                            
                            splitResult.fold(
                                onSuccess = { count ->
                                    Triple(true, context.resources.getQuantityString(R.plurals.viewer_page_count, count, count) + "\n\nSaved to: ${OutputFolderManager.getOutputFolderPath(context)}/${outputResult.outputFile.fileName}", listOf(outputResult.outputFile.contentUri))
                                },
                                onFailure = { error ->
                                    outputResult.outputFile.file.delete()
                                    Triple(false, error.message ?: context.getString(R.string.viewer_failed), emptyList())
                                }
                            )
                        } else {
                            Triple(false, context.getString(R.string.viewer_failed), emptyList())
                        }
                    } catch (e: Exception) {
                        Triple(false, e.message ?: context.getString(R.string.viewer_failed), emptyList())
                    }
                }
                
                resultSuccess = result.first
                resultMessage = result.second
                resultUris = result.third
                
                // Record in history
                if (resultSuccess && result.third.isNotEmpty()) {
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        outputFileUri = result.third.firstOrNull(),
                        outputFileUris = result.third,
                        outputFileName = originalFile.name,
                        details = "Extracted pages from PDF"
                    )
                } else if (!resultSuccess) {
                    HistoryManager.recordFailure(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        errorMessage = result.second
                    )
                }
                
                isProcessing = false
                showResult = true
            }
        }
    }
    
    val file = selectedFile
    val chosenPages = when (selectedMode) {
        SplitMode.EXTRACT_RANGE -> ((endPage.toIntOrNull() ?: 0) - (startPage.toIntOrNull() ?: 1) + 1).coerceAtLeast(0)
        SplitMode.SPECIFIC_PAGES -> parsePageNumbers(specificPages, pageCount).size
        SplitMode.VISUAL_SELECT -> selectedVisualPages.size
        SplitMode.ALL_PAGES -> pageCount
    }
    ToolPage(
        stringResource(R.string.tool_split_pdf), onNavigateBack,
        bottom = {
            if (isProcessing) OperationProgress(progress, stringResource(R.string.split_progress))
            else if (file == null) MainButton(
                stringResource(R.string.action_select_pdf), { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ) else {
                // A file for each page cannot go into one file that is chosen by hand.
                val oneFile = selectedMode != SplitMode.ALL_PAGES
                if (oneFile) SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
                MainButton(
                    pluralStringResource(if (oneFile) R.plurals.split_take_out else R.plurals.split_make_files, chosenPages, chosenPages),
                    {
                        if (useCustomLocation && oneFile) savePdfLauncher.safeLaunch(FileManager.keepName(file.name, "part"), context)
                        else splitWithDefaultLocation()
                    },
                    enabled = isValidInput(selectedMode, startPage, endPage, specificPages, selectedVisualPages, pageCount)
                )
            }
        }
    ) {
        if (file == null) {
            EmptyState(LightboxIcons.Split, stringResource(R.string.tool_choose_pdf), stringResource(R.string.split_no_pdf_subtitle))
        } else {
            ToolFile(
                file.name, pluralStringResource(R.plurals.viewer_page_count, pageCount, pageCount) + ", " + file.formattedSize
            ) { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ToolCard(stringResource(R.string.split_what)) {
                SplitMode.entries.forEach { mode ->
                    ChoiceWithNote(stringResource(mode.title), stringResource(mode.note), mode == selectedMode, { selectedMode = mode })
                }
            }
            when (selectedMode) {
                SplitMode.EXTRACT_RANGE -> ToolCard(stringResource(R.string.split_range_of, pageCount)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                        PageField(startPage, { startPage = it }, stringResource(R.string.split_from), pageCount, Modifier.weight(1f))
                        PageField(endPage, { endPage = it }, stringResource(R.string.split_to), pageCount, Modifier.weight(1f))
                    }
                }
                SplitMode.SPECIFIC_PAGES -> ToolCard(stringResource(R.string.split_range_of, pageCount)) {
                    OutlinedTextField(
                        specificPages, { specificPages = it }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.split_page_numbers)) },
                        placeholder = { Text(stringResource(R.string.split_placeholder)) },
                        singleLine = true, shape = RoundedCornerShape(16.dp)
                    )
                }
                SplitMode.VISUAL_SELECT -> ToolCard {
                    ChoicePills(
                        listOf(
                            (1..pageCount).toSet() to stringResource(R.string.action_select_all),
                            (1..pageCount step 2).toSet() to stringResource(R.string.split_odd),
                            (2..pageCount step 2).toSet() to stringResource(R.string.split_even),
                            emptySet<Int>() to stringResource(R.string.action_select_none)
                        ), selectedVisualPages, { selectedVisualPages = it }
                    )
                    // Scrolls by itself, so it needs a height of its own.
                    PdfThumbnailGrid(
                        uri = file.uri, pageCount = pageCount, selectedPages = selectedVisualPages,
                        onPageSelected = {
                            selectedVisualPages = if (it in selectedVisualPages) selectedVisualPages - it else selectedVisualPages + it
                        },
                        modifier = Modifier.fillMaxWidth().height(420.dp)
                    )
                }
                SplitMode.ALL_PAGES -> Unit
            }
        }
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.split_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = {
            showResult = false
            resultUris = emptyList()
        },
        resultUri = resultUris.firstOrNull(),
        canRename = resultUris.size == 1
    )

    if (showMultiOutputScreen && resultUris.isNotEmpty()) MultiOutputResultScreen(
        title = stringResource(R.string.split_done),
        outputUris = resultUris,
        isImageOutput = false,
        onNavigateBack = {
            showMultiOutputScreen = false
            resultUris = emptyList()
            selectedFile = null
        }
    )
}

@Composable
private fun PageField(value: String, onValue: (String) -> Unit, label: String, pageCount: Int, modifier: Modifier) = OutlinedTextField(
    value, { onValue(it.filter(Char::isDigit).take(6)) }, modifier, label = { Text(label) },
    isError = value.isNotEmpty() && value.toIntOrNull() !in 1..pageCount, singleLine = true, shape = RoundedCornerShape(16.dp),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
)

private fun performSplit(
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    pdfSplitter: PdfSplitter,
    file: PdfFileInfo,
    selectedMode: SplitMode,
    startPage: String,
    endPage: String,
    specificPages: String,
    selectedVisualPages: Set<Int>,
    pageCount: Int,
    outputUri: Uri,
    onProgress: (Float) -> Unit,
    onProcessing: (Boolean) -> Unit,
    onResult: (Boolean, String, List<Uri>) -> Unit
) {
    scope.launch {
        onProcessing(true)
        onProgress(0f)
        
        val outputStream = context.contentResolver.openOutputStream(outputUri)
        if (outputStream != null) {
            val pages = when (selectedMode) {
                SplitMode.EXTRACT_RANGE -> {
                    val start = startPage.toIntOrNull() ?: 1
                    val end = endPage.toIntOrNull() ?: pageCount
                    (start..end).toList()
                }
                SplitMode.SPECIFIC_PAGES -> parsePageNumbers(specificPages, pageCount)
                SplitMode.VISUAL_SELECT -> selectedVisualPages.toList().sorted()
                SplitMode.ALL_PAGES -> (1..pageCount).toList()
            }
            
            val result = pdfSplitter.extractPages(
                context = context,
                inputUri = file.uri,
                pageNumbers = pages,
                outputStream = outputStream,
                onProgress = onProgress
            )
            
            outputStream.close()
            
            result.fold(
                onSuccess = { count ->
                    onResult(true, context.resources.getQuantityString(R.plurals.viewer_page_count, count, count), listOf(outputUri))
                },
                onFailure = { error ->
                    onResult(false, error.message ?: context.getString(R.string.viewer_failed), emptyList())
                }
            )
        } else {
            onResult(false, context.getString(R.string.viewer_failed), emptyList())
        }
        
        onProcessing(false)
    }
}

/**
 * Parse page numbers from input string.
 * Supports formats: "1, 3, 5-8, 10"
 */
private fun parsePageNumbers(input: String, maxPages: Int): List<Int> {
    if (input.isBlank()) return emptyList()
    
    val pages = mutableSetOf<Int>()
    
    input.split(",").forEach { part ->
        val trimmed = part.trim()
        if (trimmed.contains("-")) {
            val range = trimmed.split("-")
            if (range.size == 2) {
                val start = range[0].trim().toIntOrNull() ?: return@forEach
                val end = range[1].trim().toIntOrNull() ?: return@forEach
                if (start in 1..maxPages && end in 1..maxPages) {
                    pages.addAll(start..end)
                }
            }
        } else {
            val page = trimmed.toIntOrNull()
            if (page != null && page in 1..maxPages) {
                pages.add(page)
            }
        }
    }
    
    return pages.sorted()
}

private fun isValidInput(
    mode: SplitMode,
    startPage: String,
    endPage: String,
    specificPages: String,
    selectedVisualPages: Set<Int>,
    pageCount: Int
): Boolean {
    return when (mode) {
        SplitMode.EXTRACT_RANGE -> {
            val start = startPage.toIntOrNull() ?: return false
            val end = endPage.toIntOrNull() ?: return false
            start in 1..pageCount && end in 1..pageCount && start <= end
        }
        SplitMode.SPECIFIC_PAGES -> {
            parsePageNumbers(specificPages, pageCount).isNotEmpty()
        }
        SplitMode.VISUAL_SELECT -> {
            selectedVisualPages.isNotEmpty()
        }
        SplitMode.ALL_PAGES -> true
    }
}
