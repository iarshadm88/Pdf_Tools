/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.components.ApplyAction
import com.yourname.pdftoolkit.ui.components.BackToApplying
import com.yourname.pdftoolkit.ui.components.LocalOpenPdf
import com.yourname.pdftoolkit.ui.components.OpenPdf
import com.yourname.pdftoolkit.ui.components.OperationProgress
import com.yourname.pdftoolkit.ui.components.EmptyState
import com.yourname.pdftoolkit.ui.components.ChoicePills
import com.yourname.pdftoolkit.ui.components.ToolNote
import com.yourname.pdftoolkit.ui.components.ToolStepper
import com.yourname.pdftoolkit.ui.components.ToolSwitch
import com.yourname.pdftoolkit.ui.components.ToolCard
import com.yourname.pdftoolkit.ui.components.ToolFile
import com.yourname.pdftoolkit.ui.components.ToolPage
import com.yourname.pdftoolkit.ui.design.QuietButton
import com.yourname.pdftoolkit.ui.design.LightboxIconButton
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.design.PaperMuted
import com.yourname.pdftoolkit.ui.theme.Lightbox
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.ui.components.ActionButton
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import com.yourname.pdftoolkit.util.safeLaunch

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.util.FileOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * ViewModel for Sign PDF Screen.
 */
class SignPdfViewModel : ViewModel() {
    private val _state = MutableStateFlow(SignPdfUiState())
    val state: StateFlow<SignPdfUiState> = _state.asStateFlow()
    
    fun setSourcePdf(uri: Uri, name: String) {
        _state.value = _state.value.copy(sourceUri = uri, sourceName = name)
    }
    
    fun addPathPoint(x: Float, y: Float) {
        val currentPath = _state.value.currentPath.toMutableList()
        currentPath.add(SignaturePoint(x, y))
        _state.value = _state.value.copy(currentPath = currentPath)
    }
    
    fun finishCurrentPath() {
        if (_state.value.currentPath.isNotEmpty()) {
            val currentPaths = _state.value.signaturePaths.toMutableList()
            currentPaths.add(SignaturePath(_state.value.currentPath))
            _state.value = _state.value.copy(
                signaturePaths = currentPaths,
                currentPath = emptyList()
            )
        }
    }
    
    fun clearSignature() {
        _state.value = _state.value.copy(
            signaturePaths = emptyList(),
            currentPath = emptyList(),
            selectedSavedSignature = null
        )
    }

    fun loadSavedSignatures(context: android.content.Context) {
        viewModelScope.launch(Dispatchers.IO) {
            val signer = PdfSigner(context.applicationContext)
            val saved = signer.getSavedSignatures()
            _state.value = _state.value.copy(savedSignatures = saved)
        }
    }

    fun saveCurrentSignature(context: android.content.Context, name: String) {
        val paths = _state.value.signaturePaths
        if (paths.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val signer = PdfSigner(context.applicationContext)
            signer.saveSignature(
                signatureData = SignatureData(paths = paths),
                name = name.ifBlank { "Signature ${System.currentTimeMillis()}" }
            )
            val saved = signer.getSavedSignatures()
            _state.value = _state.value.copy(savedSignatures = saved)
        }
    }

    fun selectSavedSignature(signature: SavedSignature?) {
        _state.value = _state.value.copy(
            selectedSavedSignature = signature,
            signaturePaths = emptyList(),
            currentPath = emptyList()
        )
    }

    fun deleteSavedSignature(context: android.content.Context, signature: SavedSignature) {
        viewModelScope.launch(Dispatchers.IO) {
            val signer = PdfSigner(context.applicationContext)
            signer.deleteSignature(signature)
            val saved = signer.getSavedSignatures()
            val selected = _state.value.selectedSavedSignature
            _state.value = _state.value.copy(
                savedSignatures = saved,
                selectedSavedSignature = if (selected?.id == signature.id) null else selected
            )
        }
    }
    
    fun setPageIndex(index: Int) {
        _state.value = _state.value.copy(pageIndex = index)
    }
    
    fun setSignaturePosition(x: Float, y: Float) {
        _state.value = _state.value.copy(signatureX = x, signatureY = y)
    }
    
    fun setSignatureSize(width: Float, height: Float) {
        _state.value = _state.value.copy(signatureWidth = width, signatureHeight = height)
    }

    fun setSignaturePlacement(x: Float, y: Float, width: Float, height: Float) {
        _state.value = _state.value.copy(
            signatureX = x,
            signatureY = y,
            signatureWidth = width,
            signatureHeight = height
        )
    }
    
    fun toggleAddDate() {
        _state.value = _state.value.copy(addDate = !_state.value.addDate)
    }
    
    fun toggleAddName() {
        _state.value = _state.value.copy(addName = !_state.value.addName)
    }
    
    fun setName(name: String) {
        _state.value = _state.value.copy(signerName = name)
    }

    fun toggleApplyToAllPages() {
        _state.value = _state.value.copy(applyToAllPages = !_state.value.applyToAllPages)
    }

    fun setCustomPagesText(text: String) {
        _state.value = _state.value.copy(customPagesText = text)
    }

    fun setDateFormat(format: String) {
        _state.value = _state.value.copy(dateFormat = format)
    }

    private fun resolveTargetPages(currentState: SignPdfUiState, totalPages: Int): List<Int>? {
        if (currentState.applyToAllPages && totalPages > 0) {
            return (0 until totalPages).toList()
        }
        val raw = currentState.customPagesText.trim()
        if (raw.isEmpty()) return null
        val result = mutableListOf<Int>()
        raw.split(",").forEach { token ->
            val part = token.trim()
            if (part.contains("-")) {
                val bounds = part.split("-")
                val start = bounds.getOrNull(0)?.trim()?.toIntOrNull()
                val end = bounds.getOrNull(1)?.trim()?.toIntOrNull()
                if (start != null && end != null && start <= end) {
                    for (p in start..end) result.add(p - 1)
                }
            } else {
                part.toIntOrNull()?.let { result.add(it - 1) }
            }
        }
        return result.filter { it >= 0 }.distinct().takeIf { it.isNotEmpty() }
    }
    
    fun signPdf(
        context: android.content.Context,
        outputUri: Uri,
        /** Takes the result instead of a new file. */
        onMade: (suspend () -> Unit)? = null
    ) {
        val currentState = _state.value
        val sourceUri = currentState.sourceUri ?: return

        val savedSignature = currentState.selectedSavedSignature
        val hasDrawnSignature = currentState.signaturePaths.isNotEmpty()
        if (savedSignature == null && !hasDrawnSignature) return

        if (_state.value.isProcessing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isProcessing = true, progress = 0, error = null)

            val signer = PdfSigner(context)

            val placement = SignaturePlacement(
                pageIndex = currentState.pageIndex,
                x = currentState.signatureX,
                y = currentState.signatureY,
                width = currentState.signatureWidth,
                height = currentState.signatureHeight
            )

            val extras = SignatureExtras(
                addDate = currentState.addDate,
                dateFormat = currentState.dateFormat,
                addName = currentState.addName,
                name = currentState.signerName
            )
            val totalPages = try {
                context.contentResolver.openFileDescriptor(sourceUri, "r")?.use { pfd ->
                    PdfRenderer(pfd).use { it.pageCount }
                } ?: 0
            } catch (_: Exception) {
                0
            }
            val targetPages = resolveTargetPages(currentState, totalPages)

            val result = if (savedSignature != null) {
                signer.addSignatureFromSaved(
                    inputUri = sourceUri,
                    outputUri = outputUri,
                    savedSignature = savedSignature,
                    placement = placement,
                    extras = extras,
                    targetPages = targetPages,
                    progressCallback = { progress ->
                        _state.value = _state.value.copy(progress = progress)
                    }
                )
            } else {
                val signatureData = SignatureData(
                    paths = currentState.signaturePaths,
                    strokeWidth = 3f,
                    strokeColor = Color.BLACK
                )

                signer.addSignature(
                    inputUri = sourceUri,
                    outputUri = outputUri,
                    signatureData = signatureData,
                    placement = placement,
                    extras = extras,
                    targetPages = targetPages,
                    progressCallback = { progress ->
                        _state.value = _state.value.copy(progress = progress)
                    }
                )
            }
            
            if (onMade != null) {
                var problem = result.errorMessage
                if (result.success) try {
                    onMade()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    problem = context.getString(R.string.viewer_failed)
                }
                _state.value = _state.value.copy(isProcessing = false, error = problem)
                return@launch
            }
            _state.value = _state.value.copy(
                isProcessing = false,
                isComplete = result.success,
                error = result.errorMessage,
                resultUri = if (result.success) outputUri else null
            )
        }
    }
    
    fun reset() {
        _state.value = SignPdfUiState()
    }
}

data class SignPdfUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val signaturePaths: List<SignaturePath> = emptyList(),
    val currentPath: List<SignaturePoint> = emptyList(),
    val savedSignatures: List<SavedSignature> = emptyList(),
    val selectedSavedSignature: SavedSignature? = null,
    val pageIndex: Int = 0,
    val signatureX: Float = 50f,
    val signatureY: Float = 50f,
    val signatureWidth: Float = 200f,
    val signatureHeight: Float = 100f,
    val addDate: Boolean = true,
    val dateFormat: String = "yyyy-MM-dd",
    val applyToAllPages: Boolean = false,
    val customPagesText: String = "",
    val addName: Boolean = false,
    val signerName: String = "",
    val isProcessing: Boolean = false,
    val progress: Int = 0,
    val isComplete: Boolean = false,
    val error: String? = null,
    val resultUri: Uri? = null
)

private data class SignaturePagePreview(
    val bitmap: Bitmap,
    val pageWidth: Float,
    val pageHeight: Float,
    val pageCount: Int
)

private data class SignaturePlacementRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

private suspend fun renderSignaturePagePreview(
    context: android.content.Context,
    uri: Uri,
    pageIndex: Int
): SignaturePagePreview? = withContext(Dispatchers.IO) {
    var tempFile: File? = null
    var pfd: ParcelFileDescriptor? = null
    var renderer: PdfRenderer? = null
    var page: PdfRenderer.Page? = null

    try {
        val temp = File.createTempFile("sign_preview_", ".pdf", context.cacheDir)
        tempFile = temp

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output ->
                input.copyTo(output)
            }
        } ?: return@withContext null

        pfd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(pfd)

        if (renderer.pageCount == 0) return@withContext null

        val safePageIndex = pageIndex.coerceIn(0, renderer.pageCount - 1)
        page = renderer.openPage(safePageIndex)

        val pageWidth = page.width.toFloat()
        val pageHeight = page.height.toFloat()
        // Guard: zero-size pages produce Inf scale -> Int.MAX bitmap -> OOM/crash.
        if (pageWidth <= 0f || pageHeight <= 0f) return@withContext null
        val maxPreviewWidth = 1600
        val scale = minOf(2f, maxPreviewWidth / pageWidth).coerceAtLeast(1f)
        val bitmapWidth = (page.width * scale).toInt().coerceIn(1, 2048)
        val bitmapHeight = (page.height * scale).toInt().coerceIn(1, 2048)
        val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)

        page.render(
            bitmap,
            null,
            null,
            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
        )

        SignaturePagePreview(
            bitmap = bitmap,
            pageWidth = pageWidth,
            pageHeight = pageHeight,
            pageCount = renderer.pageCount
        )
    } catch (e: Exception) {
        null
    } finally {
        try {
            page?.close()
        } catch (_: Exception) {
        }
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
        try {
            tempFile?.delete()
        } catch (_: Exception) {
        }
    }
}

private fun pdfRectToImageRect(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    pageWidth: Float,
    pageHeight: Float,
    imageSize: Size
): SignaturePlacementRect {
    if (pageWidth <= 0f || pageHeight <= 0f || imageSize.width <= 0f || imageSize.height <= 0f) {
        return SignaturePlacementRect(0f, 0f, 0f, 0f)
    }

    val left = (x / pageWidth) * imageSize.width
    val rectWidth = (width / pageWidth) * imageSize.width
    val rectHeight = (height / pageHeight) * imageSize.height
    val top = imageSize.height - (((y + height) / pageHeight) * imageSize.height)

    return SignaturePlacementRect(left, top, rectWidth, rectHeight)
}

/**
 * Sign PDF Screen - Add handwritten signatures to PDF documents.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignPdfScreen(
    onNavigateBack: () -> Unit,
    initialUri: android.net.Uri? = null,
    viewModel: SignPdfViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()
    var pagePreview by remember { mutableStateOf<SignaturePagePreview?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    val latestPagePreview by rememberUpdatedState(pagePreview)
    
    // One loader for both ways in: the file picker, and a PDF handed over by the viewer.
    val into = LocalOpenPdf.current
    fun applyHere(open: OpenPdf) {
        val made = java.io.File(context.cacheDir, "tool_output/${System.nanoTime()}.pdf").apply { parentFile?.mkdirs() }
        viewModel.signPdf(context, Uri.fromFile(made)) { try { open.apply(context, made) } finally { made.delete() } }
    }
    val onPdfPicked: (android.net.Uri?) -> Unit = { uri ->
        uri?.let {
            val name = context.contentResolver.query(it, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                cursor.moveToFirst()
                cursor.getString(nameIndex)
            } ?: "Selected PDF"
            viewModel.setSourcePdf(it, name)
        }
    }
    LaunchedEffect(initialUri) {
        if (initialUri != null && state.sourceUri == null) onPdfPicked(initialUri)
    }
    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = PickFile(),
        onResult = { if (it != null) into?.useOther(); onPdfPicked(it) }
    )
    
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { viewModel.signPdf(context, it) }
    }

    LaunchedEffect(Unit) {
        viewModel.loadSavedSignatures(context)
    }

    LaunchedEffect(state.sourceUri, state.pageIndex) {
        pagePreview?.bitmap?.let { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        pagePreview = null
        previewError = null

        val sourceUri = state.sourceUri ?: return@LaunchedEffect
        val preview = renderSignaturePagePreview(context, sourceUri, state.pageIndex)
        if (preview != null) {
            pagePreview = preview
        } else {
            previewError = context.getString(R.string.tool_cannot_open)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestPagePreview?.bitmap?.let { bitmap ->
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }
    
    val hasSignature = state.signaturePaths.isNotEmpty() || state.selectedSavedSignature != null
    val source = state.sourceUri
    val pickPdf = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }
    ToolPage(
        stringResource(R.string.tool_sign_pdf), onNavigateBack,
        bottom = {
            if (state.isProcessing) OperationProgress(state.progress / 100f, stringResource(R.string.sign_working))
            else if (source == null) MainButton(stringResource(R.string.action_select_pdf), pickPdf)
            else if (into?.applies == true) ApplyAction(into, hasSignature) { applyHere(into) }
            else {
                MainButton(
                    stringResource(R.string.tool_sign_pdf),
                    { saveDocumentLauncher.safeLaunch(FileManager.keepName(state.sourceName), context) }, enabled = hasSignature
                )
                BackToApplying()
            }
        }
    ) {
        if (source == null) {
            EmptyState(LightboxIcons.Sign, stringResource(R.string.tool_choose_pdf), stringResource(R.string.sign_no_pdf_subtitle))
        } else {
            state.error?.let { ToolNote(it, wrong = true) }
            ToolFile(state.sourceName, null, pickPdf)
            SignatureCard(state, viewModel)
            ToolCard(stringResource(R.string.sign_place)) {
                val preview = pagePreview
                Text(
                    stringResource(if (hasSignature) R.string.sign_place_hint else R.string.sign_place_first),
                    style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
                )
                ToolStepper(
                    stringResource(R.string.sign_on_page), state.pageIndex + 1, 1..(preview?.pageCount ?: (state.pageIndex + 1)),
                    { viewModel.setPageIndex(it - 1) }
                )
                if (preview != null) PlacementPage(preview, state, viewModel::setSignaturePlacement)
                else Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                    if (previewError == null) CircularProgressIndicator(color = Lightbox.colors.accentLine)
                    else Text(previewError.orEmpty(), color = Lightbox.colors.danger, style = MaterialTheme.typography.bodyMedium)
                }
            }
            ToolCard(stringResource(R.string.sign_pages)) {
                ToolSwitch(stringResource(R.string.sign_every_page), state.applyToAllPages) { viewModel.toggleApplyToAllPages() }
                if (!state.applyToAllPages) OutlinedTextField(
                    state.customPagesText, viewModel::setCustomPagesText, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.sign_more_pages)) },
                    placeholder = { Text(stringResource(R.string.split_placeholder)) },
                    singleLine = true, shape = RoundedCornerShape(16.dp)
                )
            }
            ToolCard(stringResource(R.string.sign_below)) {
                ToolSwitch(stringResource(R.string.sign_date), state.addDate) { viewModel.toggleAddDate() }
                if (state.addDate) {
                    // Each way of writing a date shows today, which says more than its letters.
                    val today = remember { java.util.Date() }
                    ChoicePills(
                        listOf("dd/MM/yyyy", "dd MMM yyyy", "MM/dd/yyyy", "yyyy-MM-dd").map {
                            it to java.text.SimpleDateFormat(it, java.util.Locale.getDefault()).format(today)
                        }, state.dateFormat, viewModel::setDateFormat
                    )
                }
                ToolSwitch(stringResource(R.string.sign_name), state.addName) { viewModel.toggleAddName() }
                if (state.addName) OutlinedTextField(
                    state.signerName, viewModel::setName, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.sign_your_name)) }, singleLine = true, shape = RoundedCornerShape(16.dp)
                )
            }
        }
    }

    var resultSeen by remember(state.resultUri, state.isProcessing) { mutableStateOf(false) }
    if (state.isComplete && !state.isProcessing && !resultSeen) ResultDialog(
        isSuccess = true,
        title = stringResource(R.string.result_signed),
        message = "",
        onDismiss = { resultSeen = true },
        resultUri = state.resultUri
    )
}

/** Draw a signature, or take one that was kept. */
@Composable
private fun SignatureCard(state: SignPdfUiState, viewModel: SignPdfViewModel) = ToolCard(stringResource(R.string.sign_yours)) {
    val context = LocalContext.current
    if (state.savedSignatures.isNotEmpty()) Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)
    ) {
        state.savedSignatures.forEach { saved ->
            val chosen = state.selectedSavedSignature?.id == saved.id
            val picture = rememberSignature(saved)
            val name = stringResource(
                R.string.sign_kept_on, java.text.DateFormat.getDateInstance().format(java.util.Date(saved.createdAt))
            )
            Box(
                Modifier.size(150.dp, 86.dp).clip(RoundedCornerShape(16.dp)).background(Lightbox.colors.paper)
                    .border(
                        if (chosen) 3.dp else 1.dp, if (chosen) Lightbox.colors.accentLine else Lightbox.colors.outline, RoundedCornerShape(16.dp)
                    )
                    .selectable(chosen, role = Role.RadioButton) { viewModel.selectSavedSignature(if (chosen) null else saved) }
                    .semantics { contentDescription = name }
            ) {
                if (picture != null) Image(picture, null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
                LightboxIconButton(
                    LightboxIcons.Delete, stringResource(R.string.sign_forget), { viewModel.deleteSavedSignature(context, saved) },
                    Modifier.align(Alignment.TopEnd), tint = PaperMuted
                )
            }
        }
    }
    if (state.selectedSavedSignature == null) {
        val pad = stringResource(R.string.sign_pad)
        Box(
            Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(18.dp)).background(Lightbox.colors.paper)
                .border(1.dp, Lightbox.colors.outline, RoundedCornerShape(18.dp))
                .semantics { contentDescription = pad }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { viewModel.addPathPoint(it.x, it.y) },
                        onDrag = { change, _ ->
                            change.consume()
                            viewModel.addPathPoint(change.position.x, change.position.y)
                        },
                        onDragEnd = { viewModel.finishCurrentPath() },
                        onDragCancel = { viewModel.finishCurrentPath() }
                    )
                }
        ) {
            Canvas(Modifier.matchParentSize()) {
                (state.signaturePaths + SignaturePath(state.currentPath)).forEach { drawSignature(it, 1f, Offset.Zero, 3f) }
            }
            if (state.signaturePaths.isEmpty() && state.currentPath.isEmpty()) Text(
                stringResource(R.string.sign_here), Modifier.align(Alignment.Center), color = PaperMuted, style = MaterialTheme.typography.bodyLarge
            )
        }
        if (state.signaturePaths.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            QuietButton(stringResource(R.string.action_clear), viewModel::clearSignature)
            QuietButton(stringResource(R.string.sign_keep), { viewModel.saveCurrentSignature(context, "") })
        }
    } else QuietButton(stringResource(R.string.sign_draw_new), { viewModel.selectSavedSignature(null) })
}

@Composable
private fun rememberSignature(saved: SavedSignature?): androidx.compose.ui.graphics.ImageBitmap? {
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, saved?.bitmapPath) {
        value = saved?.let { withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(it.bitmapPath)?.asImageBitmap() } }
    }
    return picture
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSignature(line: SignaturePath, scale: Float, move: Offset, width: Float) {
    if (line.points.size < 2) return
    val path = Path()
    line.points.forEachIndexed { index, point ->
        val x = point.x * scale + move.x
        val y = point.y * scale + move.y
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, androidx.compose.ui.graphics.Color.Black, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The page with the signature on it. Drag the signature to move it; drag anywhere else to draw a new place for it. */
@Composable
private fun PlacementPage(preview: SignaturePagePreview, state: SignPdfUiState, onPlace: (Float, Float, Float, Float) -> Unit) {
    val now by rememberUpdatedState(state)
    val place by rememberUpdatedState(onPlace)
    val kept = rememberSignature(state.selectedSavedSignature)
    var drawn by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    // Guard: corrupt/empty renders give height 0 -> Inf aspect crashes Constraints measurement.
    val shape = (preview.bitmap.width.toFloat() / preview.bitmap.height).takeIf { it.isFinite() && it > 0f } ?: 1f
    Box(Modifier.fillMaxWidth().aspectRatio(shape).clip(RoundedCornerShape(6.dp)).background(Lightbox.colors.paper)) {
        Image(
            preview.bitmap.asImageBitmap(), stringResource(R.string.cd_page_number, state.pageIndex + 1),
            Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
        )
        val line = Lightbox.colors.accent
        Canvas(
            Modifier.matchParentSize().pointerInput(preview) {
                var moving = false
                detectDragGestures(
                    onDragStart = { at ->
                        val box = pdfRectToImageRect(
                            now.signatureX, now.signatureY, now.signatureWidth, now.signatureHeight,
                            preview.pageWidth, preview.pageHeight, Size(size.width.toFloat(), size.height.toFloat())
                        )
                        moving = at.x in box.left..(box.left + box.width) && at.y in box.top..(box.top + box.height)
                        if (!moving) drawn = at to at
                    },
                    onDrag = { change, by ->
                        change.consume()
                        if (moving) {
                            val x = now.signatureX + by.x / size.width * preview.pageWidth
                            val y = now.signatureY - by.y / size.height * preview.pageHeight
                            place(
                                x.coerceIn(0f, (preview.pageWidth - now.signatureWidth).coerceAtLeast(0f)),
                                y.coerceIn(0f, (preview.pageHeight - now.signatureHeight).coerceAtLeast(0f)),
                                now.signatureWidth, now.signatureHeight
                            )
                        } else drawn = drawn?.copy(second = change.position)
                    },
                    onDragEnd = {
                        drawn?.let { (a, b) ->
                            val left = minOf(a.x, b.x).coerceIn(0f, size.width.toFloat())
                            val right = maxOf(a.x, b.x).coerceIn(0f, size.width.toFloat())
                            val top = minOf(a.y, b.y).coerceIn(0f, size.height.toFloat())
                            val bottom = maxOf(a.y, b.y).coerceIn(0f, size.height.toFloat())
                            // Too small to be meant as a place.
                            if (right - left > 24.dp.toPx() && bottom - top > 12.dp.toPx()) place(
                                left / size.width * preview.pageWidth, (1f - bottom / size.height) * preview.pageHeight,
                                (right - left) / size.width * preview.pageWidth, (bottom - top) / size.height * preview.pageHeight
                            )
                        }
                        drawn = null
                    },
                    onDragCancel = { drawn = null }
                )
            }
        ) {
            val box = drawn?.let { (a, b) ->
                SignaturePlacementRect(minOf(a.x, b.x), minOf(a.y, b.y), kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y))
            } ?: pdfRectToImageRect(
                state.signatureX, state.signatureY, state.signatureWidth, state.signatureHeight, preview.pageWidth, preview.pageHeight, size
            )
            if (box.width > 0f && box.height > 0f) {
                drawRect(line.copy(alpha = 0.08f), Offset(box.left, box.top), Size(box.width, box.height))
                if (kept != null) drawImage(
                    kept, dstOffset = androidx.compose.ui.unit.IntOffset(box.left.toInt(), box.top.toInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(box.width.toInt().coerceAtLeast(1), box.height.toInt().coerceAtLeast(1))
                ) else {
                    val points = state.signaturePaths.flatMap { it.points }
                    if (points.size > 1) {
                        // Fitted into its place like in the signed PDF: whole, in the middle, with a little room around it.
                        val point = box.width / state.signatureWidth
                        val wide = (points.maxOf { it.x } - points.minOf { it.x }).coerceAtLeast(1f)
                        val high = (points.maxOf { it.y } - points.minOf { it.y }).coerceAtLeast(1f)
                        val scale = minOf((box.width - 20f * point) / wide, (box.height - 20f * point) / high).coerceAtLeast(0f)
                        val move = Offset(
                            box.left + (box.width - wide * scale) / 2f - points.minOf { it.x } * scale,
                            box.top + (box.height - high * scale) / 2f - points.minOf { it.y } * scale
                        )
                        state.signaturePaths.forEach { drawSignature(it, scale, move, 3f * point) }
                    }
                }
                drawRect(
                    line, Offset(box.left, box.top), Size(box.width, box.height),
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f), 0f))
                )
            }
        }
    }
}
