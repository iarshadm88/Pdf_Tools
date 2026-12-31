/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.ui.components.EmptyState
import com.yourname.pdftoolkit.ui.components.ApplyAction
import com.yourname.pdftoolkit.ui.components.BackToApplying
import com.yourname.pdftoolkit.ui.components.LocalOpenPdf
import com.yourname.pdftoolkit.ui.components.OperationProgress
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.ui.components.SaveLocationSelector
import com.yourname.pdftoolkit.ui.components.ToolFile
import com.yourname.pdftoolkit.ui.components.ToolNote
import com.yourname.pdftoolkit.ui.components.ToolPage
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.crop.CropPane
import com.yourname.pdftoolkit.ui.crop.CropState
import com.yourname.pdftoolkit.ui.crop.CropWriter
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.util.OutputFolderManager
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Crops a PDF into a new file. The viewer crops on its own pages instead, see CropPane. */
@Composable
fun CropPdfScreen(
    onNavigateBack: () -> Unit,
    initialUri: Uri? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    var pages by remember { mutableStateOf<CropPages?>(null) }
    var state by remember { mutableStateOf<CropState?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }

    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }

    // One loader for both ways in: the file picker, and a PDF handed over from elsewhere.
    val into = LocalOpenPdf.current
    val onPdfPicked: (Uri?) -> Unit = { uri ->
        uri?.let { selectedFile = FileManager.getFileInfo(context, it) }
    }
    LaunchedEffect(initialUri) {
        if (initialUri != null && selectedFile == null) onPdfPicked(initialUri)
    }
    val pdfPickerLauncher = rememberLauncherForActivityResult(contract = PickFile(), onResult = { if (it != null) into?.useOther(); onPdfPicked(it) })

    LaunchedEffect(selectedFile?.uri) {
        val file = selectedFile ?: return@LaunchedEffect
        pages = null
        state = null
        problem = null
        var opened: CropPages? = null
        try {
            opened = CropPages.open(context, file.uri)
            state = CropState(opened.sizes)
            pages = opened
            kotlinx.coroutines.awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidPasswordException) {
            problem = R.string.crop_locked
        } catch (e: Throwable) {
            Log.w("CropPdf", "The PDF cannot be opened: ${e.javaClass.simpleName}")
            problem = R.string.crop_unreadable
        } finally {
            withContext(NonCancellable) { opened?.close() }
        }
    }

    /** Does the [work] and puts the result at [target], or in the app's folder. */
    fun save(target: Uri?, done: (Int) -> String, work: suspend (source: File, output: File) -> Int) {
        val file = selectedFile ?: return
        val source = pages?.file ?: return
        if (isProcessing) return
        isProcessing = true
        progress = 0f
        scope.launch {
            val output = File(context.cacheDir, "crop/result_${System.nanoTime()}.pdf")
            try {
                output.parentFile?.mkdirs()
                val count = work(source, output)
                val open = into?.takeIf { it.applies }
                if (open != null) {
                    open.apply(context, output)
                    return@launch
                }
                val name = "${file.name.removeSuffix(".pdf")}.pdf"
                val (uri, savedAs) = withContext(Dispatchers.IO) {
                    if (target != null) {
                        (context.contentResolver.openOutputStream(target) ?: throw IOException("Nowhere to write")).use { out -> output.inputStream().use { it.copyTo(out) } }
                        target to file.name
                    } else {
                        val made = OutputFolderManager.createOutputStream(context, name) ?: throw IOException("Nowhere to write")
                        made.outputStream.use { out -> output.inputStream().use { it.copyTo(out) } }
                        made.outputFile.contentUri to made.outputFile.fileName
                    }
                }
                resultSuccess = true
                resultUri = uri
                resultMessage = done(count)
                HistoryManager.recordSuccess(
                    context = context, operationType = OperationType.ORGANIZE, inputFileName = file.name,
                    outputFileName = savedAs, outputFileUri = uri, details = resultMessage
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("CropPdf", "Not cropped", e)
                resultSuccess = false
                resultMessage = context.getString(R.string.viewer_failed)
            } finally {
                output.delete()
                isProcessing = false
            }
            showResult = true
        }
    }

    fun crop(target: Uri?) {
        val now = state ?: return
        val frames = now.result()?.takeIf { it.isNotEmpty() } ?: return
        save(target, { context.getString(R.string.crop_result, it) }) { source, output ->
            CropWriter(context).crop(source, output, frames, now.forGood) { progress = it }
            frames.size
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { if (it != null) crop(it) }

    val chosen = selectedFile
    val nowPages = pages
    val nowState = state
    if (chosen != null && nowPages != null && nowState != null) CropPane(
        nowState, nowPages, onNavigateBack,
        onUncover = {
            save(null, { context.getString(R.string.crop_uncovered) }) { source, output ->
                CropWriter.uncover(source, output)
                nowPages.hidden.size
            }
        },
        top = { ToolFile(chosen.name, chosen.formattedSize) { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) } }
    ) {
        if (isProcessing) OperationProgress(progress, stringResource(R.string.crop_working))
        else if (into?.applies == true) ApplyAction(into, !nowState.result().isNullOrEmpty()) { crop(null) }
        else {
            SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
            MainButton(stringResource(R.string.tool_crop_pdf), {
                if (useCustomLocation) saveLauncher.safeLaunch("${chosen.name.removeSuffix(".pdf")}.pdf", context) else crop(null)
            }, enabled = !nowState.result().isNullOrEmpty())
            BackToApplying()
        }
    }
    else ToolPage(
        stringResource(R.string.tool_crop_pdf), onNavigateBack,
        bottom = {
            if (chosen != null && problem == null) OperationProgress(0f, stringResource(R.string.crop_opening))
            else MainButton(stringResource(R.string.action_select_pdf), { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) })
        }
    ) {
        val wrong = problem
        if (wrong != null) ToolNote(stringResource(wrong), wrong = true)
        else if (chosen == null) EmptyState(LightboxIcons.Crop, stringResource(R.string.tool_choose_pdf), stringResource(R.string.crop_no_pdf))
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.crop_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = { showResult = false },
        resultUri = resultUri
    )
}
