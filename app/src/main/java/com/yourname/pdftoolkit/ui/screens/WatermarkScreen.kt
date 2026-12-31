/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.PillButton
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.components.EmptyState
import com.yourname.pdftoolkit.ui.components.ApplyAction
import com.yourname.pdftoolkit.ui.components.BackToApplying
import com.yourname.pdftoolkit.ui.components.LocalOpenPdf
import com.yourname.pdftoolkit.ui.components.OpenPdf
import com.yourname.pdftoolkit.ui.components.OperationProgress
import com.yourname.pdftoolkit.ui.components.ChoicePills
import com.yourname.pdftoolkit.ui.components.ToolNote
import com.yourname.pdftoolkit.ui.components.ToolSlider
import com.yourname.pdftoolkit.ui.components.ToolCard
import com.yourname.pdftoolkit.ui.components.ToolSwitch
import com.yourname.pdftoolkit.ui.components.ColourRow
import com.yourname.pdftoolkit.ui.components.FontRow
import com.yourname.pdftoolkit.ui.components.codeOf
import com.yourname.pdftoolkit.ui.components.colourOf
import com.yourname.pdftoolkit.ui.components.ToolFile
import com.yourname.pdftoolkit.ui.components.ToolPreview
import com.yourname.pdftoolkit.ui.components.ToolPage
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.ui.components.ActionButton
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import com.yourname.pdftoolkit.util.safeLaunch

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.util.FileOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for Watermark Screen.
 */
class WatermarkViewModel : ViewModel() {
    private val _state = MutableStateFlow(WatermarkUiState())
    val state: StateFlow<WatermarkUiState> = _state.asStateFlow()
    
    fun setSourcePdf(uri: Uri, name: String) {
        _state.value = _state.value.copy(sourceUri = uri, sourceName = name)
    }
    
    fun setWatermarkImage(uri: Uri) {
        _state.value = _state.value.copy(watermarkImageUri = uri)
    }
    
    fun updateWatermarkText(text: String) {
        _state.value = _state.value.copy(watermarkText = text)
    }
    
    fun setWatermarkType(isText: Boolean) {
        _state.value = _state.value.copy(isTextWatermark = isText)
    }
    
    fun setPosition(position: WatermarkPosition) {
        _state.value = _state.value.copy(position = position)
    }
    
    fun setOpacity(opacity: Float) {
        _state.value = _state.value.copy(opacity = opacity)
    }
    
    fun setFontSize(size: Float) {
        _state.value = _state.value.copy(fontSize = size)
    }
    
    fun setRotation(rotation: Float) {
        _state.value = _state.value.copy(rotation = rotation)
    }
    
    fun setFont(font: com.yourname.pdftoolkit.ui.viewer.LetterFont?) {
        _state.value = _state.value.copy(font = font)
    }

    fun setBold(bold: Boolean) {
        _state.value = _state.value.copy(bold = bold)
    }

    fun setColor(color: Color) {
        _state.value = _state.value.copy(color = color)
    }
    
    fun addWatermark(
        context: android.content.Context,
        outputUri: Uri,
        /** Takes the result instead of a new file. */
        onMade: (suspend () -> Unit)? = null
    ) {
        val currentState = _state.value
        val sourceUri = currentState.sourceUri ?: return
        val sourceName = currentState.sourceName
        
        viewModelScope.launch {
            _state.value = _state.value.copy(isProcessing = true, progress = 0)
            
            val watermarker = PdfWatermarker()
            
            val config = currentState.config()
            
            val result = watermarker.addWatermark(
                context = context,
                inputUri = sourceUri,
                outputUri = outputUri,
                config = config,
                progressCallback = { progress ->
                    _state.value = _state.value.copy(progress = progress)
                }
            )
            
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
            // Record in history
            if (result.success) {
                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.WATERMARK,
                    inputFileName = sourceName,
                    outputFileUri = outputUri,
                    outputFileName = sourceName,
                    details = if (currentState.isTextWatermark) "Text: ${currentState.watermarkText}" else "Image watermark"
                )
            } else {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.WATERMARK,
                    inputFileName = sourceName,
                    errorMessage = result.errorMessage
                )
            }
            
            _state.value = _state.value.copy(
                isProcessing = false,
                isComplete = result.success,
                error = result.errorMessage,
                pagesProcessed = result.pagesProcessed,
                resultUri = if (result.success) outputUri else null
            )
        }
    }
    
    fun reset() {
        _state.value = WatermarkUiState()
    }
}

data class WatermarkUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val isTextWatermark: Boolean = true,
    val watermarkText: String = "CONFIDENTIAL",
    val watermarkImageUri: Uri? = null,
    val position: WatermarkPosition = WatermarkPosition.CENTER,
    val opacity: Float = 0.3f,
    val fontSize: Float = 48f,
    val rotation: Float = 45f,
    val color: Color = Color(0xFF808080),
    val font: com.yourname.pdftoolkit.ui.viewer.LetterFont? = null,
    val bold: Boolean = true,
    val isProcessing: Boolean = false,
    val progress: Int = 0,
    val isComplete: Boolean = false,
    val error: String? = null,
    val pagesProcessed: Int = 0,
    val resultUri: Uri? = null
) {
    val isReady get() = if (isTextWatermark) watermarkText.isNotBlank() else watermarkImageUri != null

    /** The same for the preview and for the saved PDF. */
    fun config() = WatermarkConfig(
        type = if (!isTextWatermark && watermarkImageUri != null) WatermarkType.Image(
            imageUri = watermarkImageUri, width = 150f, height = 150f, rotation = rotation
        ) else WatermarkType.Text(content = watermarkText, fontSize = fontSize, rotation = rotation, color = color.toArgb() and 0xFFFFFF, font = font, bold = bold),
        position = position, opacity = opacity, applyToAllPages = true
    )
}

/**
 * Watermark Screen - Add text or image watermarks to PDF documents.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatermarkScreen(
    onNavigateBack: () -> Unit,
    initialUri: Uri? = null,
    viewModel: WatermarkViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()
    var settingsLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "watermark", "text")?.let {
            if (it.isNotEmpty()) viewModel.updateWatermarkText(it)
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "watermark", "position")?.let { saved ->
            runCatching { WatermarkPosition.valueOf(saved) }.getOrNull()?.let { viewModel.setPosition(it) }
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "watermark", "opacity")?.toFloatOrNull()?.let {
            viewModel.setOpacity(it.coerceIn(0.05f, 1f))
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "watermark", "color")?.let(::colourOf)?.let { viewModel.setColor(Color(it or -0x1000000)) }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "watermark", "font")?.let { key ->
            kotlinx.coroutines.withContext(Dispatchers.IO) { com.yourname.pdftoolkit.ui.viewer.LetterFonts.find(context, key) }?.let(viewModel::setFont)
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "watermark", "bold")?.let { viewModel.setBold(it == "true") }
        settingsLoaded = true
    }
    LaunchedEffect(state.watermarkText, state.position, state.opacity, state.color, state.font, state.bold, settingsLoaded) {
        if (!settingsLoaded) return@LaunchedEffect
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "text", state.watermarkText)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "position", state.position.name)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "opacity", state.opacity.toString())
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "color", codeOf(state.color.toArgb()))
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "font", state.font?.key.orEmpty())
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "watermark", "bold", state.bold.toString())
    }
    
    // One loader for both ways in: the file picker, and a PDF handed over by the viewer.
    val into = LocalOpenPdf.current
    fun applyHere(open: OpenPdf) {
        val made = java.io.File(context.cacheDir, "tool_output/${System.nanoTime()}.pdf").apply { parentFile?.mkdirs() }
        viewModel.addWatermark(context, Uri.fromFile(made)) { try { open.apply(context, made) } finally { made.delete() } }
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
    
    val imagePickerLauncher = com.yourname.pdftoolkit.ui.picker.rememberPicturePicker { uri ->
        uri?.let { viewModel.setWatermarkImage(it) }
    }
    
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { viewModel.addWatermark(context, it) }
    }
    
    val source = state.sourceUri
    // Apart from the rest: this compiler takes the "no file" of one argument for granted in the next ones.
    val shownSource = state.sourceUri
    val preview: (@Composable (Modifier) -> Unit)? = if (shownSource == null) null else ({ place ->
        ToolPreview(shownSource, if (state.isReady) state.config() else null, place) { input, output ->
            state.isReady && PdfWatermarker().addWatermark(context, input, Uri.fromFile(output), state.config()).success
        }
    })
    ToolPage(
        stringResource(R.string.tool_add_watermark), onNavigateBack,
        preview = preview,
        bottom = {
            if (state.isProcessing) OperationProgress(state.progress / 100f, stringResource(R.string.watermark_working))
            else if (source == null) MainButton(
                stringResource(R.string.action_select_pdf), { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ) else if (into?.applies == true) ApplyAction(into, state.isReady) { applyHere(into) }
            else {
                MainButton(
                    stringResource(R.string.tool_add_watermark),
                    { saveDocumentLauncher.safeLaunch(FileManager.keepName(state.sourceName), context) }, enabled = state.isReady
                )
                BackToApplying()
            }
        }
    ) {
        if (source == null) {
            EmptyState(LightboxIcons.Watermark, stringResource(R.string.tool_choose_pdf), stringResource(R.string.watermark_no_pdf_subtitle))
        } else {
            state.error?.let { ToolNote(it, wrong = true) }
            ToolFile(state.sourceName, null) { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }
            ToolCard {
                ChoicePills(
                    listOf(true to stringResource(R.string.watermark_words), false to stringResource(R.string.watermark_picture)),
                    state.isTextWatermark, viewModel::setWatermarkType
                )
                if (state.isTextWatermark) {
                    OutlinedTextField(
                        state.watermarkText, viewModel::updateWatermarkText, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.watermark_label_text)) }, singleLine = true, shape = RoundedCornerShape(16.dp)
                    )
                    ToolSlider(
                        stringResource(R.string.tool_text_size), stringResource(R.string.tool_points, state.fontSize.toInt()),
                        state.fontSize, 12f..120f, viewModel::setFontSize
                    )
                } else PillButton(
                    LightboxIcons.Image,
                    stringResource(if (state.watermarkImageUri == null) R.string.watermark_select_image else R.string.watermark_other_image),
                    { imagePickerLauncher.safeLaunch(arrayOf("image/*"), context) }, Modifier.fillMaxWidth()
                )
            }
            ToolCard(stringResource(R.string.tool_where)) {
                ChoicePills(
                    listOf(
                        WatermarkPosition.CENTER to stringResource(R.string.place_middle),
                        WatermarkPosition.TILED to stringResource(R.string.place_everywhere),
                        WatermarkPosition.TOP_LEFT to stringResource(R.string.place_top_left),
                        WatermarkPosition.TOP_RIGHT to stringResource(R.string.place_top_right),
                        WatermarkPosition.BOTTOM_LEFT to stringResource(R.string.place_bottom_left),
                        WatermarkPosition.BOTTOM_RIGHT to stringResource(R.string.place_bottom_right)
                    ), state.position, viewModel::setPosition
                )
            }
            ToolCard(stringResource(R.string.tool_look)) {
                if (state.isTextWatermark) {
                    FontRow(state.font, viewModel::setFont)
                    ColourRow(state.color.toArgb()) { viewModel.setColor(Color(it or -0x1000000)) }
                    ToolSwitch(stringResource(R.string.edge_bold), state.bold, onChange = viewModel::setBold)
                }
                ToolSlider(
                    stringResource(R.string.watermark_strength), stringResource(R.string.tool_percent, (state.opacity * 100).toInt()),
                    state.opacity, 0.1f..1f, viewModel::setOpacity
                )
                ToolSlider(
                    stringResource(R.string.watermark_label_rotation), stringResource(R.string.tool_degrees, state.rotation.toInt()),
                    state.rotation, 0f..360f, viewModel::setRotation
                )
            }
        }
    }

    var resultSeen by remember(state.resultUri, state.isProcessing) { mutableStateOf(false) }
    if (state.isComplete && !state.isProcessing && !resultSeen) ResultDialog(
        isSuccess = true,
        title = stringResource(R.string.result_watermarked),
        message = stringResource(R.string.result_pages_done, state.pagesProcessed),
        onDismiss = { resultSeen = true },
        resultUri = state.resultUri
    )
}
