/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.components.EmptyState
import com.yourname.pdftoolkit.ui.components.ToolNote
import com.yourname.pdftoolkit.ui.components.ToolSlider
import com.yourname.pdftoolkit.ui.components.ToolCard
import com.yourname.pdftoolkit.ui.components.ToolFile
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.components.CropPreview
import com.yourname.pdftoolkit.ui.components.ToolPage
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.domain.operations.PdfCropper
import com.yourname.pdftoolkit.ui.components.ActionButton
import com.yourname.pdftoolkit.ui.components.OperationProgress
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.ui.components.SaveLocationSelector
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import com.yourname.pdftoolkit.util.FileOpener
import com.yourname.pdftoolkit.util.OutputFolderManager
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropPdfScreen(
    onNavigateBack: () -> Unit,
    initialUri: android.net.Uri? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    var margins by remember { mutableStateOf(CropMargins()) }
    var useCustomLocation by remember { mutableStateOf(false) }

    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }

    // One loader for both ways in: the file picker, and a PDF handed over by the viewer.
    val onPdfPicked: (android.net.Uri?) -> Unit = { uri ->
        uri?.let { selectedFile = FileManager.getFileInfo(context, it) }
    }
    LaunchedEffect(initialUri) {
        if (initialUri != null && selectedFile == null) onPdfPicked(initialUri)
    }
    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = PickFile(),
        onResult = onPdfPicked
    )

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { saveUri ->
        val file = selectedFile ?: return@rememberLauncherForActivityResult
        if (saveUri != null) {
            scope.launch {
                isProcessing = true
                progress = 0f
                val res = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(saveUri)?.use { out ->
                        PdfCropper().cropPdf(
                            context = context,
                            inputUri = file.uri,
                            outputStream = out,
                            leftPct = margins.left,
                            topPct = margins.top,
                            rightPct = margins.right,
                            bottomPct = margins.bottom,
                            onProgress = { progress = it }
                        )
                    }
                }
                isProcessing = false
                if (res?.success == true) {
                    resultSuccess = true
                    resultUri = saveUri
                    resultMessage = context.getString(R.string.crop_result, res.pagesCropped)
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.ORGANIZE,
                        inputFileName = file.name,
                        outputFileName = file.name,
                        outputFileUri = saveUri,
                        details = resultMessage
                    )
                } else {
                    resultSuccess = false
                    resultMessage = res?.errorMessage ?: context.getString(R.string.viewer_failed)
                }
                showResult = true
            }
        }
    }

    fun cropToDefaultLocation() {
        val file = selectedFile ?: return
        scope.launch {
            isProcessing = true
            progress = 0f
            val baseName = file.name.removeSuffix(".pdf")
            val outName = "${baseName}.pdf"
            val outputResult = withContext(Dispatchers.IO) {
                OutputFolderManager.createOutputStream(context, outName)
            }
            if (outputResult != null) {
                val res = PdfCropper().cropPdf(
                    context = context,
                    inputUri = file.uri,
                    outputStream = outputResult.outputStream,
                    leftPct = margins.left,
                    topPct = margins.top,
                    rightPct = margins.right,
                    bottomPct = margins.bottom,
                    onProgress = { progress = it }
                )
                withContext(Dispatchers.IO) { outputResult.outputStream.close() }
                if (res.success) {
                    resultSuccess = true
                    resultUri = outputResult.outputFile.contentUri
                    resultMessage = context.getString(R.string.crop_result, res.pagesCropped)
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.ORGANIZE,
                        inputFileName = file.name,
                        outputFileName = outputResult.outputFile.fileName,
                        outputFileUri = outputResult.outputFile.contentUri,
                        details = resultMessage
                    )
                } else {
                    resultSuccess = false
                    resultMessage = res.errorMessage ?: context.getString(R.string.viewer_failed)
                }
            } else {
                resultSuccess = false
                resultMessage = context.getString(R.string.viewer_failed)
            }
            isProcessing = false
            showResult = true
        }
    }

    val chosen = selectedFile
    // Apart from the rest: this compiler takes the "no file" of one argument for granted in the next ones.
    val shownFile = selectedFile
    val preview: (@Composable (Modifier) -> Unit)? =
        if (shownFile == null) null else ({ place -> CropPreview(shownFile.uri, margins, { margins = it }, place) })
    ToolPage(
        stringResource(R.string.tool_crop_pdf), onNavigateBack,
        preview = preview,
        bottom = {
            if (isProcessing) OperationProgress(progress, stringResource(R.string.crop_working))
            else if (chosen == null) MainButton(
                stringResource(R.string.action_select_pdf), { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ) else {
                SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
                MainButton(stringResource(R.string.tool_crop_pdf), {
                    if (useCustomLocation) saveLauncher.safeLaunch("${chosen.name.removeSuffix(".pdf")}.pdf", context)
                    else cropToDefaultLocation()
                })
            }
        }
    ) {
        if (chosen == null) {
            EmptyState(LightboxIcons.Crop, stringResource(R.string.tool_choose_pdf), stringResource(R.string.crop_no_pdf))
        } else {
            ToolNote(stringResource(R.string.crop_hint))
            ToolFile(chosen.name, chosen.formattedSize) { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ToolCard(stringResource(R.string.crop_cut_off)) {
                @Composable
                fun side(name: Int, value: Float, onValue: (Float) -> Unit) = ToolSlider(
                    stringResource(name), stringResource(R.string.tool_percent, (value * 100).toInt()), value, 0f..CropMargins.MOST, onValue
                )
                side(R.string.side_left, margins.left) { margins = margins.copy(left = it) }
                side(R.string.side_top, margins.top) { margins = margins.copy(top = it) }
                side(R.string.side_right, margins.right) { margins = margins.copy(right = it) }
                side(R.string.side_bottom, margins.bottom) { margins = margins.copy(bottom = it) }
            }
        }
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.crop_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = { showResult = false },
        resultUri = resultUri
    )
}
