/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens
import com.yourname.pdftoolkit.ui.picker.rememberPicturesPicker
import com.yourname.pdftoolkit.ui.design.LabeledAction
import com.yourname.pdftoolkit.ui.design.QuietButton
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.theme.Lightbox
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.pluralStringResource
import com.yourname.pdftoolkit.util.safeLaunch

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFiles

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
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
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.ImageConverter
import com.yourname.pdftoolkit.domain.operations.PageOrientation
import com.yourname.pdftoolkit.domain.operations.PageSize
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.util.CropHelper
import com.yourname.pdftoolkit.util.FileOpener
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Data class for selected image info.
 */
private data class ImageInfo(
    val uri: Uri,
    val name: String,
    val originalIndex: Int = 0
)

/**
 * Screen for converting images to PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConvertScreen(
    onNavigateBack: () -> Unit,
    initialImages: List<Uri> = emptyList()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imageConverter = remember { ImageConverter() }
    
    // State
    var selectedImages by remember { mutableStateOf<List<ImageInfo>>(emptyList()) }
    var pageSize by remember { mutableStateOf(PageSize.A4) }
    var pageOrientation by remember { mutableStateOf(PageOrientation.AUTO) }
    var quality by remember { mutableStateOf(85f) }
    var settingsLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "convert", "page_size")?.let { saved ->
            runCatching { PageSize.valueOf(saved) }.getOrNull()?.let { pageSize = it }
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "convert", "orientation")?.let { saved ->
            runCatching { PageOrientation.valueOf(saved) }.getOrNull()?.let { pageOrientation = it }
        }
        com.yourname.pdftoolkit.util.ToolSettingsStore.loadString(context, "convert", "quality")?.toFloatOrNull()?.let {
            quality = it.coerceIn(10f, 100f)
        }
        settingsLoaded = true
    }
    LaunchedEffect(pageSize, pageOrientation, quality, settingsLoaded) {
        if (!settingsLoaded) return@LaunchedEffect
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "convert", "page_size", pageSize.name)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "convert", "orientation", pageOrientation.name)
        com.yourname.pdftoolkit.util.ToolSettingsStore.saveString(context, "convert", "quality", quality.toString())
    }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }
    
    // Crop state - track which image index is being cropped
    var cropImageIndex by remember { mutableStateOf(-1) }
    var selectedItemIndex by remember { mutableStateOf<Int?>(null) }

    val hasOrderChanged = remember(selectedImages) {
        selectedImages.zipWithNext { a, b -> a.originalIndex > b.originalIndex }.any { it }
    }
    
    // Crop launcher - handles the result from uCrop activity
    val cropLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val croppedUri = CropHelper.getResultUri(result.resultCode, result.data)
            if (croppedUri != null && cropImageIndex >= 0 && cropImageIndex < selectedImages.size) {
                // Replace the original image with the cropped one
                val updatedImages = selectedImages.toMutableList()
                val originalName = updatedImages[cropImageIndex].name
                updatedImages[cropImageIndex] = ImageInfo(
                    uri = croppedUri,
                    name = "${originalName.substringBeforeLast(".")}_cropped.${originalName.substringAfterLast(".", "jpg")}"
                )
                selectedImages = updatedImages
            }
        }
        cropImageIndex = -1
    }
    
    // One way in for picked pictures and shared ones
    val addImages: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            val currentSize = selectedImages.size
            val newImages = uris.mapIndexedNotNull { index, uri ->
                val info = FileManager.getFileInfo(context, uri)
                if (info != null) {
                    ImageInfo(
                        uri = uri,
                        name = info.name,
                        originalIndex = currentSize + index
                    )
                } else null
            }
            selectedImages = selectedImages + newImages
        }
    }
    val pickImagesLauncher = rememberPicturesPicker { addImages(it) }
    LaunchedEffect(Unit) { if (selectedImages.isEmpty()) addImages(initialImages) }
    
    // Save file launcher (for custom location)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            if (selectedImages.isNotEmpty()) {
                scope.launch {
                    isProcessing = true
                    progress = 0f
                    
                    val outputStream = context.contentResolver.openOutputStream(outputUri)
                    if (outputStream != null) {
                        val result = imageConverter.imagesToPdf(
                            context = context,
                            imageUris = selectedImages.map { it.uri },
                            outputStream = outputStream,
                            pageSize = pageSize,
                            quality = quality.toInt(),
                            orientation = pageOrientation,
                            onProgress = { progress = it }
                        )
                        
                        outputStream.close()
                        
                        result.fold(
                            onSuccess = { count ->
                                resultSuccess = true
                                resultUri = outputUri
                                resultMessage = context.resources.getQuantityString(R.plurals.convert_pictures, count, count)
                                selectedImages = emptyList()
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
    
    // Function to convert with default location
    fun convertWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val imageCount = selectedImages.size
            
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = FileManager.generateOutputFileName("Pictures")
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                    
                    if (outputResult != null) {
                        val convertResult = imageConverter.imagesToPdf(
                            context = context,
                            imageUris = selectedImages.map { it.uri },
                            outputStream = outputResult.outputStream,
                            pageSize = pageSize,
                            quality = quality.toInt(),
                            orientation = pageOrientation,
                            onProgress = { progress = it }
                        )
                        
                        outputResult.outputStream.close()
                        
                        convertResult.fold(
                            onSuccess = { count ->
                                Triple(true, context.resources.getQuantityString(R.plurals.convert_pictures, count, count) + "\n\nSaved to: ${OutputFolderManager.getOutputFolderPath(context)}/${outputResult.outputFile.fileName}", outputResult.outputFile.contentUri)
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
            if (resultSuccess && result.third != null) {
                // Add to recent files
                SafUriManager.addRecentFile(context, result.third!!)

                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.CONVERT,
                    inputFileName = "$imageCount images",
                    outputFileUri = result.third,
                    outputFileName = "images_to_pdf.pdf",
                    details = "Converted $imageCount images to PDF"
                )
            } else if (!resultSuccess) {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.CONVERT,
                    inputFileName = "$imageCount images",
                    errorMessage = result.second
                )
            }
            
            if (resultSuccess) {
                selectedImages = emptyList()
            }
            isProcessing = false
            showResult = true
        }
    }
    
    fun move(from: Int, to: Int) {
        if (from !in selectedImages.indices || to !in selectedImages.indices) return
        selectedImages = selectedImages.toMutableList().apply { add(to, removeAt(from)) }
        selectedItemIndex = to
    }
    val pick = { pickImagesLauncher.safeLaunch(arrayOf("image/*"), context) }
    ToolPage(
        stringResource(R.string.convert_title), onNavigateBack,
        bottom = {
            val chosen = selectedItemIndex?.takeIf { it in selectedImages.indices }
            if (isProcessing) OperationProgress(progress, stringResource(R.string.convert_working))
            else if (selectedImages.isEmpty()) MainButton(stringResource(R.string.convert_choose), pick)
            else if (chosen != null) PictureActions(
                first = chosen == 0, last = chosen == selectedImages.lastIndex,
                onFirst = { move(chosen, 0) }, onBefore = { move(chosen, chosen - 1) },
                onAfter = { move(chosen, chosen + 1) }, onLast = { move(chosen, selectedImages.lastIndex) },
                onCrop = {
                    cropImageIndex = chosen
                    cropLauncher.safeLaunch(
                        CropHelper.getCropIntent(context = context, sourceUri = selectedImages[chosen].uri, aspectRatio = null, maxSize = 2048),
                        context
                    )
                },
                onRemove = {
                    selectedImages = selectedImages.filterIndexed { index, _ -> index != chosen }
                    selectedItemIndex = null
                },
                onDone = { selectedItemIndex = null }
            ) else {
                SaveLocationSelector(useCustomLocation, { useCustomLocation = it })
                MainButton(stringResource(R.string.convert_make), {
                    if (useCustomLocation) savePdfLauncher.safeLaunch(FileManager.generateOutputFileName("Pictures"), context)
                    else convertWithDefaultLocation()
                })
            }
        }
    ) {
        if (selectedImages.isEmpty()) {
            EmptyState(LightboxIcons.Image, stringResource(R.string.convert_none), stringResource(R.string.convert_no_images_subtitle))
        } else {
            ToolCard(pluralStringResource(R.plurals.convert_pictures, selectedImages.size, selectedImages.size)) {
                Text(stringResource(R.string.convert_hint), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
                selectedImages.chunked(3).forEachIndexed { row, images ->
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        images.forEachIndexed { column, image ->
                            val index = row * 3 + column
                            PictureTile(
                                image, index + 1, index == selectedItemIndex,
                                { selectedItemIndex = if (selectedItemIndex == index) null else index }, Modifier.weight(1f)
                            )
                        }
                        repeat(3 - images.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    QuietButton(stringResource(R.string.action_add_more_images), pick)
                    Spacer(Modifier.weight(1f))
                    if (hasOrderChanged) QuietButton(stringResource(R.string.action_reset), {
                        selectedImages = selectedImages.sortedBy { it.originalIndex }
                        selectedItemIndex = null
                    })
                    QuietButton(stringResource(R.string.action_clear), {
                        selectedImages = emptyList()
                        selectedItemIndex = null
                    })
                }
            }
            ToolCard(stringResource(R.string.convert_page)) {
                ChoicePills(
                    PageSize.entries.map { size ->
                        size to stringResource(
                            when (size) {
                                PageSize.A4 -> R.string.page_a4
                                PageSize.A3 -> R.string.page_a3
                                PageSize.LETTER -> R.string.page_letter
                                PageSize.LEGAL -> R.string.page_legal
                                PageSize.FIT_IMAGE -> R.string.page_like_picture
                            }
                        )
                    }, pageSize, { pageSize = it }
                )
                if (pageSize != PageSize.FIT_IMAGE) ChoicePills(
                    PageOrientation.entries.map { way ->
                        way to stringResource(
                            when (way) {
                                PageOrientation.AUTO -> R.string.page_auto
                                PageOrientation.PORTRAIT -> R.string.page_upright
                                PageOrientation.LANDSCAPE -> R.string.page_sideways
                            }
                        )
                    }, pageOrientation, { pageOrientation = it }
                )
                ToolSlider(
                    stringResource(R.string.convert_quality), stringResource(R.string.tool_percent, quality.toInt()),
                    quality.coerceIn(20f, 100f), 20f..100f, { quality = it }, steps = 7,
                    ends = stringResource(R.string.compress_smaller_file) to stringResource(R.string.compress_better_quality)
                )
            }
        }
    }

    if (showResult) ResultDialog(
        isSuccess = resultSuccess,
        title = stringResource(if (resultSuccess) R.string.convert_done else R.string.tool_did_not_work),
        message = resultMessage,
        onDismiss = {
            showResult = false
            resultUri = null
        },
        resultUri = resultUri
    )
}

@Composable
private fun PictureTile(image: ImageInfo, position: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier) = Box(
    modifier.aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Lightbox.colors.ground)
        .border(if (selected) 4.dp else 0.dp, if (selected) Lightbox.colors.accentLine else Color.Transparent, RoundedCornerShape(14.dp))
        .selectable(selected, role = Role.RadioButton, onClick = onClick)
) {
    AsyncImage(image.uri, image.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    // Blue once it is no longer where it was added.
    val moved = image.originalIndex + 1 != position
    Text(
        "$position", style = MaterialTheme.typography.labelMedium, color = if (moved) Lightbox.colors.onAccent else Lightbox.colors.ink,
        modifier = Modifier.padding(6.dp).background(if (moved) Lightbox.colors.accent else Lightbox.colors.surface, CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

/** What can be done with the chosen picture. */
@Composable
private fun PictureActions(
    first: Boolean, last: Boolean, onFirst: () -> Unit, onBefore: () -> Unit, onAfter: () -> Unit, onLast: () -> Unit,
    onCrop: () -> Unit, onRemove: () -> Unit, onDone: () -> Unit
) = Column(Modifier.fillMaxWidth().background(Lightbox.colors.surface, RoundedCornerShape(26.dp)).padding(8.dp)) {
    Row(Modifier.fillMaxWidth()) {
        LabeledAction(LightboxIcons.Previous, stringResource(R.string.convert_before), onBefore, Modifier.weight(1f), enabled = !first)
        LabeledAction(LightboxIcons.Next, stringResource(R.string.convert_after), onAfter, Modifier.weight(1f), enabled = !last)
        LabeledAction(LightboxIcons.Crop, stringResource(R.string.action_crop), onCrop, Modifier.weight(1f))
        LabeledAction(LightboxIcons.Delete, stringResource(R.string.action_remove), onRemove, Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Row {
            if (!first) QuietButton(stringResource(R.string.convert_first), onFirst)
            if (!last) QuietButton(stringResource(R.string.convert_last), onLast)
        }
        QuietButton(stringResource(R.string.action_done), onDone)
    }
}
