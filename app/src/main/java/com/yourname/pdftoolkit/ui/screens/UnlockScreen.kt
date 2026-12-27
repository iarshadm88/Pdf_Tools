/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.util.safeLaunch

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.domain.operations.PdfUnlocker
import com.yourname.pdftoolkit.domain.operations.UnlockError
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.util.FileOpener
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen for unlocking password-protected PDFs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockScreen(
    onNavigateBack: () -> Unit,
    initialUri: android.net.Uri? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unlocker = remember { PdfUnlocker() }
    
    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var isEncrypted by remember { mutableStateOf<Boolean?>(null) }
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
            password = ""
            isEncrypted = null
            
            // Check if file is encrypted
            scope.launch {
                isEncrypted = unlocker.isEncrypted(context, uri)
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
    
    // Save file launcher (for custom location)
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            val file = selectedFile ?: return@let
            
            scope.launch {
                isProcessing = true
                progress = 0f
                
                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val result = unlocker.unlockPdf(
                        context = context,
                        inputUri = file.uri,
                        outputStream = outputStream,
                        password = password,
                        onProgress = { progress = it }
                    )
                    
                    result.fold(
                        onSuccess = { unlockResult ->
                            resultSuccess = true
                            resultUri = saveUri
                            resultMessage = unlockedRights(context, unlockResult)
                            selectedFile = null
                            password = ""
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = unlockProblem(context, error)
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
    
    // Function to unlock with default location
    fun unlockWithDefaultLocation() {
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
                        val unlockResult = unlocker.unlockPdf(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputResult.outputStream,
                            password = password,
                            onProgress = { progress = it }
                        )
                        
                        outputResult.outputStream.close()
                        
                        unlockResult.fold(
                            onSuccess = { result ->
                                val message = unlockedRights(context, result) +
                                    "\n\nSaved to: ${OutputFolderManager.getOutputFolderPath(context)}/${outputResult.outputFile.fileName}"
                                Triple(true, message, outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                val errorMsg = unlockProblem(context, error)
                                Triple(false, errorMsg, null)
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
                password = ""
            }
            isProcessing = false
            showResult = true
        }
    }
    
    val chosen = selectedFile
    ToolPage(
        stringResource(R.string.tool_unlock_pdf), onNavigateBack,
        bottom = {
            if (isProcessing) OperationProgress(progress, stringResource(R.string.unlock_working))
            else if (chosen == null) MainButton(
                stringResource(R.string.action_select_pdf), { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ) else {
                if (isEncrypted == true) SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
                MainButton(stringResource(R.string.tool_unlock_pdf), {
                    if (useCustomLocation) saveFileLauncher.safeLaunch("${chosen.name.removeSuffix(".pdf")}.pdf", context)
                    else unlockWithDefaultLocation()
                }, enabled = isEncrypted == true && password.isNotEmpty())
            }
        }
    ) {
        if (chosen == null) {
            EmptyState(LightboxIcons.Unlock, stringResource(R.string.tool_choose_pdf), stringResource(R.string.unlock_no_pdf))
        } else {
            ToolFile(chosen.name, chosen.formattedSize) { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            when (isEncrypted) {
                null -> ToolNote(stringResource(R.string.unlock_checking))
                false -> ToolNote(stringResource(R.string.unlock_not_needed))
                true -> {
                    ToolCard(stringResource(R.string.unlock_password_title)) {
                        OutlinedTextField(
                            password, { password = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.unlock_password)) }, singleLine = true, shape = RoundedCornerShape(16.dp),
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                        ToolSwitch(stringResource(R.string.unlock_show), passwordVisible) { passwordVisible = it }
                    }
                    ToolNote(stringResource(R.string.unlock_note))
                }
            }
        }
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.unlock_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = {
            showResult = false
            resultUri = null
        },
        resultUri = resultUri
    )
}

private fun unlockProblem(context: android.content.Context, error: Throwable): String = context.getString(
    when (error) {
        is UnlockError.IncorrectPassword -> R.string.unlock_wrong
        is UnlockError.NotEncrypted -> R.string.unlock_not_needed
        is UnlockError.FileNotFound -> R.string.tool_cannot_open
        is UnlockError.EmptyDocument -> R.string.tool_no_pages
        else -> R.string.viewer_failed
    }
)

/** What the PDF did not allow before, one on a line. */
private fun unlockedRights(context: android.content.Context, result: com.yourname.pdftoolkit.domain.operations.UnlockResult): String {
    val before = result.originalPermissions ?: return ""
    val limits = listOfNotNull(
        R.string.unlock_right_print.takeIf { !before.canPrint }, R.string.unlock_right_copy.takeIf { !before.canCopy },
        R.string.unlock_right_edit.takeIf { !before.canModify }, R.string.unlock_right_notes.takeIf { !before.canAnnotate }
    )
    return if (limits.isEmpty()) "" else context.getString(R.string.unlock_now_allowed, limits.joinToString(", ") { context.getString(it) })
}
