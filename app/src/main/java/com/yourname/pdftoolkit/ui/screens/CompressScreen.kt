/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import androidx.compose.foundation.shape.RoundedCornerShape
import com.yourname.pdftoolkit.util.safeLaunch

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.domain.operations.CompressionLevel
import com.yourname.pdftoolkit.domain.operations.CompressionMode
import com.yourname.pdftoolkit.domain.operations.PdfCompressor
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.util.FileOpener
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen for compressing PDF files.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressScreen(
    onNavigateBack: () -> Unit,
    initialUri: Uri? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfCompressor = remember { PdfCompressor() }
    
    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    // "Normal" is the user-facing name for our automatic hybrid strategy.
    var compressionMode by remember { mutableStateOf(CompressionMode.HYBRID) }
    var compressionSliderValue by remember { mutableStateOf(50f) }
    var targetSizeText by remember { mutableStateOf("") }
    var settingsLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "compress", "mode")?.let { saved ->
            runCatching { CompressionMode.valueOf(saved) }.getOrNull()?.let { compressionMode = it }
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "compress", "slider")?.toFloatOrNull()?.let {
            compressionSliderValue = it.coerceIn(0f, 100f)
        }
        settingsLoaded = true
    }
    LaunchedEffect(compressionMode, compressionSliderValue, settingsLoaded) {
        if (!settingsLoaded) return@LaunchedEffect
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "compress", "mode", compressionMode.name)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "compress", "slider", compressionSliderValue.toString())
    }
    
    // Derive CompressionLevel from slider position
    val compressionLevel = when {
        compressionSliderValue < 25f -> CompressionLevel.LOW
        compressionSliderValue < 50f -> CompressionLevel.MEDIUM
        compressionSliderValue < 75f -> CompressionLevel.HIGH
        else -> CompressionLevel.MAXIMUM
    }
    
    // Parse target size input to bytes (null when invalid/empty)
    val targetSizeBytes: Long? = targetSizeText.toDoubleOrNull()?.let { value ->
        (value * 1024L).toLong().takeIf { it > 0 }
    }
    val targetInputValid = compressionMode != CompressionMode.TARGET_SIZE || targetSizeBytes != null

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
    val into = LocalOpenPdf.current
    LaunchedEffect(initialUri) {
        if (initialUri != null && selectedFile == null) onPdfPicked(initialUri)
    }
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = PickFile(),
        onResult = { if (it != null) into?.useOther(); onPdfPicked(it) }
    )
    
    // Save file launcher (for custom location)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            selectedFile?.let { file ->
                scope.launch {
                    isProcessing = true
                    progress = 0f
                    
                    val outputStream = context.contentResolver.openOutputStream(outputUri)
                    if (outputStream != null) {
                        val resolvedTargetBytes = if (compressionMode == CompressionMode.TARGET_SIZE) {
                            targetSizeBytes
                        } else null
                        
                        val result = if (resolvedTargetBytes != null) {
                            pdfCompressor.compressPdfToTargetSize(
                                context = context,
                                inputUri = file.uri,
                                outputStream = outputStream,
                                targetBytes = resolvedTargetBytes,
                                onProgress = { progress = it }
                            ).mapCatching { it.base }
                        } else {
                            pdfCompressor.compressPdf(
                                context = context,
                                inputUri = file.uri,
                                outputStream = outputStream,
                                level = compressionLevel,
                                qualityPercent = compressionSliderValue.toInt(),
                                onProgress = { progress = it }
                            )
                        }
                        
                        outputStream.close()
                        
                        // Get compressed file size
                        val compressedInfo = FileManager.getFileInfo(context, outputUri)
                        
                        result.fold(
                            onSuccess = { compressionResult ->
                                val actualCompressedSize = compressedInfo?.size ?: compressionResult.compressedSize
                                // IMPORTANT: Copy the file to cache for "Open PDF" functionality
                                // CreateDocument URIs lose read permission after the operation
                                val cachedUri = copyToViewerCache(context, outputUri)
                                
                                resultSuccess = true
                                resultUri = cachedUri ?: outputUri
                                resultMessage = compressReport(context, file.size, actualCompressedSize, resolvedTargetBytes)
                                selectedFile = null
                            },
                            onFailure = { error ->
                                resultSuccess = false
                                resultMessage = error.message ?: context.getString(R.string.viewer_failed)
                            }
                        )
                    } else {
                        resultSuccess = false
                        resultMessage = context.getString(R.string.viewer_failed)
                    }
                    
                    isProcessing = false
                    showResult = true
                }
            }
        }
    }
    
    // Function to compress with default location
    fun compressWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            // Snapshot: the selection can be cleared mid-compress, never !! across suspensions.
            val originalFile = selectedFile
            if (originalFile == null) {
                isProcessing = false
                return@launch
            }
            val isTargetMode = compressionMode == CompressionMode.TARGET_SIZE
            val resolvedTargetBytes = if (isTargetMode) targetSizeBytes else null
            
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = FileManager.keepName(selectedFile?.name)
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                    
                    if (outputResult != null) {
                        val compressResult = if (resolvedTargetBytes != null) {
                            pdfCompressor.compressPdfToTargetSize(
                                context = context,
                                inputUri = originalFile.uri,
                                outputStream = outputResult.outputStream,
                                targetBytes = resolvedTargetBytes,
                                onProgress = { progress = it }
                            ).mapCatching { it.base }
                        } else {
                            pdfCompressor.compressPdf(
                                context = context,
                                inputUri = originalFile.uri,
                                outputStream = outputResult.outputStream,
                                level = compressionLevel,
                                qualityPercent = compressionSliderValue.toInt(),
                                onProgress = { progress = it }
                            )
                        }
                        
                        outputResult.outputStream.close()
                        
                        compressResult.fold(
                            onSuccess = { cResult ->
                                val compressedSize = FileManager.getFileInfo(context, outputResult.outputFile.contentUri)?.size ?: outputResult.outputFile.file.length()
                                val message = compressReport(context, originalFile.size, compressedSize, resolvedTargetBytes) +
                                    "\n\nSaved to: ${OutputFolderManager.getOutputFolderPath(context)}/${outputResult.outputFile.fileName}"
                                Triple(true, message, outputResult.outputFile.contentUri)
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
            
            // Record in history
            val successUri = result.third
            if (resultSuccess && successUri != null) {
                // Add to recent files
                SafUriManager.addRecentFile(context, successUri)

                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.COMPRESS,
                    inputFileName = originalFile.name,
                    outputFileUri = successUri,
                    outputFileName = originalFile.name,
                    details = if (isTargetMode) {
                        "Compressed from ${originalFile.formattedSize} (target size)"
                    } else {
                        "Compressed from ${originalFile.formattedSize}"
                    }
                )
            } else if (!resultSuccess) {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.COMPRESS,
                    inputFileName = originalFile.name,
                    errorMessage = result.second
                )
            }
            
            if (resultSuccess) {
                selectedFile = null
            }
            isProcessing = false
            showResult = true
        }
    }
    
    /** Puts the smaller version in the place of the PDF in the viewer. */
    fun compressHere(open: OpenPdf) {
        val original = selectedFile ?: return
        if (isProcessing) return
        val target = if (compressionMode == CompressionMode.TARGET_SIZE) targetSizeBytes else null
        scope.launch {
            isProcessing = true
            progress = 0f
            val made = java.io.File(context.cacheDir, "tool_output/${System.nanoTime()}.pdf")
            try {
                withContext(Dispatchers.IO) {
                    made.parentFile?.mkdirs()
                    made.outputStream().use { out ->
                        if (target != null) pdfCompressor.compressPdfToTargetSize(context, original.uri, out, targetBytes = target, onProgress = { progress = it }).getOrThrow()
                        else pdfCompressor.compressPdf(context, original.uri, out, level = compressionLevel, qualityPercent = compressionSliderValue.toInt(), onProgress = { progress = it }).getOrThrow()
                    }
                }
                val size = made.length()
                if (size >= original.size) {
                    resultSuccess = false
                    resultMessage = compressReport(context, original.size, size, target)
                    showResult = true
                } else open.apply(context, made, context.getString(R.string.done_compress_sizes, FileManager.formatFileSize(original.size), FileManager.formatFileSize(size)))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                resultSuccess = false
                resultMessage = context.getString(if (e is OutOfMemoryError) R.string.tool_too_large else R.string.viewer_failed)
                showResult = true
            } finally {
                made.delete()
                isProcessing = false
            }
        }
    }

    val file = selectedFile
    // Apart from the rest: this compiler takes the "no file" of one argument for granted in the next ones.
    val shownFile = selectedFile
    var comparedPage by remember(shownFile?.uri) { mutableIntStateOf(0) }
    val preview: (@Composable (Modifier) -> Unit)? = if (shownFile == null || compressionMode == CompressionMode.TARGET_SIZE || isProcessing) null else ({ place ->
        ComparePreview(shownFile.uri, compressionLevel to compressionSliderValue.toInt(), comparedPage, { comparedPage = it }, place) { input, output ->
            output.outputStream().use {
                pdfCompressor.compressPdf(context, input, it, level = compressionLevel, qualityPercent = compressionSliderValue.toInt())
            }.isSuccess
        }
    })
    ToolPage(
        stringResource(R.string.tool_compress_pdf), onNavigateBack, preview = preview, previewHeight = tallPreview(),
        bottom = {
            if (isProcessing) OperationProgress(progress, stringResource(R.string.compress_progress))
            else if (file == null) MainButton(
                stringResource(R.string.action_select_pdf), { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ) else if (into?.applies == true) ApplyAction(into, targetInputValid) { compressHere(into) }
            else {
                SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
                MainButton(stringResource(R.string.tool_compress_pdf), {
                    if (useCustomLocation) savePdfLauncher.safeLaunch(FileManager.keepName(file.name), context)
                    else compressWithDefaultLocation()
                }, enabled = targetInputValid)
                BackToApplying()
            }
        }
    ) {
        if (file == null) {
            EmptyState(LightboxIcons.Compress, stringResource(R.string.tool_choose_pdf), stringResource(R.string.compress_no_pdf_subtitle))
        } else {
            ToolFile(file.name, stringResource(R.string.compress_now, file.formattedSize)) { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ToolCard(stringResource(R.string.compress_how)) {
                ChoiceWithNote(
                    stringResource(R.string.compress_by_quality), stringResource(R.string.compress_by_quality_note),
                    compressionMode != CompressionMode.TARGET_SIZE, { compressionMode = CompressionMode.HYBRID }
                )
                ChoiceWithNote(
                    stringResource(R.string.compress_by_size), stringResource(R.string.compress_by_size_note),
                    compressionMode == CompressionMode.TARGET_SIZE, { compressionMode = CompressionMode.TARGET_SIZE }
                )
            }
            if (compressionMode == CompressionMode.TARGET_SIZE) ToolCard {
                val wrong = targetSizeText.isNotEmpty() && targetSizeBytes == null
                OutlinedTextField(
                    targetSizeText, { if (it.length <= 7 && it.matches(Regex("^\\d*\\.?\\d*$"))) targetSizeText = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.compress_target)) }, isError = wrong, singleLine = true,
                    supportingText = if (wrong) ({ Text(stringResource(R.string.compress_target_wrong)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = RoundedCornerShape(16.dp)
                )
            } else ToolCard {
                ToolSlider(
                    stringResource(R.string.compress_level),
                    stringResource(
                        when (compressionLevel) {
                            CompressionLevel.LOW -> R.string.compress_level_low
                            CompressionLevel.MEDIUM -> R.string.compress_level_medium
                            CompressionLevel.HIGH -> R.string.compress_level_high
                            CompressionLevel.MAXIMUM -> R.string.compress_level_maximum
                        }
                    ),
                    compressionSliderValue, 0f..100f, { compressionSliderValue = it },
                    ends = stringResource(R.string.compress_better_quality) to stringResource(R.string.compress_smaller_file)
                )
            }
        }
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.compress_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = {
            showResult = false
            resultUri = null
        },
        resultUri = resultUri
    )
}

/** Before and after in plain words. */
private fun compressReport(context: android.content.Context, before: Long, after: Long, wanted: Long?): String {
    fun size(bytes: Long) = FileManager.formatFileSize(bytes)
    val sizes = context.getString(R.string.compress_from_to, size(before), size(after))
    return when {
        wanted != null && after > wanted -> context.getString(R.string.compress_missed, size(wanted)) + "\n" + sizes
        after < before -> sizes + "\n" + context.getString(R.string.compress_saved_part, ((before - after) * 100 / before).toInt())
        else -> context.getString(R.string.compress_no_smaller) + "\n" + sizes
    }
}

/**
 * Copy a URI to the viewer cache directory and return a FileProvider URI.
 * This is necessary for CreateDocument results where read permission is lost
 * after the save operation completes.
 */
private fun copyToViewerCache(context: android.content.Context, uri: Uri): Uri? {
    return try {
        val cacheDir = java.io.File(context.cacheDir, "viewer_cache")
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        
        // Clean old cached files (older than 24 hours)
        val oneDayAgo = System.currentTimeMillis() - (24 * 60 * 60 * 1000)
        cacheDir.listFiles()?.forEach { file ->
            if (file.lastModified() < oneDayAgo) {
                file.deleteRecursively()
            }
        }
        
        val cachedFile = java.io.File(java.io.File(cacheDir, "${System.currentTimeMillis()}").apply { mkdirs() },
            com.yourname.pdftoolkit.data.OpenDocumentStore.safeFileName(
                com.yourname.pdftoolkit.data.OpenDocumentStore.queryName(context, uri) ?: "document.pdf"
            )
        )
        
        context.contentResolver.openInputStream(uri)?.use { input ->
            cachedFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        
        if (cachedFile.exists() && cachedFile.length() > 0) {
            androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                cachedFile
            )
        } else {
            null
        }
    } catch (e: Exception) {
        android.util.Log.e("CompressScreen", "Failed to copy to viewer cache", e)
        null
    }
}
