/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.picker.rememberPicturesPicker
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.yourname.pdftoolkit.ui.picker.PickFiles
import com.yourname.pdftoolkit.util.CacheManager
import com.yourname.pdftoolkit.util.Gallery
import com.yourname.pdftoolkit.util.ImageProcessor
import com.yourname.pdftoolkit.util.OutputFormat
import com.yourname.pdftoolkit.util.ResolutionPreset
import com.yourname.pdftoolkit.util.safeLaunch

enum class ImageOperation(val title: Int, val note: Int) {
    RESIZE(R.string.pictures_resize, R.string.pictures_resize_note),
    COMPRESS(R.string.pictures_compress, R.string.pictures_compress_note),
    CONVERT(R.string.pictures_convert, R.string.pictures_convert_note),
    STRIP_METADATA(R.string.pictures_strip, R.string.pictures_strip_note)
}

/** Changes pictures, several at a time. The originals stay as they are. */
@Composable
fun ImageToolsScreen(initialOperation: String = "resize", onNavigateBack: () -> Unit, initialImages: List<Uri> = emptyList()) {
    val context = LocalContext.current
    val title = stringResource(R.string.imgtools_title)
    val run = rememberToolRun()
    var images by remember { mutableStateOf(initialImages) }
    var operation by rememberSaveable {
        mutableStateOf(
            when (initialOperation.lowercase()) {
                "compress" -> ImageOperation.COMPRESS
                "convert" -> ImageOperation.CONVERT
                "strip_metadata" -> ImageOperation.STRIP_METADATA
                else -> ImageOperation.RESIZE
            }
        )
    }
    var preset by remember { mutableStateOf<ResolutionPreset?>(ResolutionPreset.HD) }
    var width by remember { mutableStateOf("1280") }
    var height by remember { mutableStateOf("720") }
    var keepShape by remember { mutableStateOf(true) }
    var quality by remember { mutableFloatStateOf(75f) }
    var format by remember { mutableStateOf(if (SettingsPreferences.getDefaultImageFormat(context) == DefaultImageFormat.JPEG) OutputFormat.JPEG else OutputFormat.WEBP) }
    var made by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var said by remember { mutableStateOf("") }
    val picker = rememberPicturesPicker { if (it.isNotEmpty()) images = it }
    fun pick() = picker.safeLaunch(arrayOf("image/*"), context)
    val isSizeWrong = operation == ImageOperation.RESIZE && preset == null && ((width.toIntOrNull() ?: 0) !in 1..20_000 || (height.toIntOrNull() ?: 0) !in 1..20_000)

    fun go() = run.start {
        val saved = mutableListOf<Uri>()
        var before = 0L
        var less = 0L
        images.forEachIndexed { index, uri ->
            val size = preset
            val result = when (operation) {
                ImageOperation.RESIZE ->
                    if (size != null) ImageProcessor.resizeToPreset(context, uri, size, format = format, quality = quality.toInt())
                    else ImageProcessor.resize(
                        context, uri, targetWidth = width.toInt(), targetHeight = height.toInt(), maintainAspectRatio = keepShape, format = format, quality = quality.toInt()
                    )
                ImageOperation.COMPRESS -> ImageProcessor.compress(context, uri, quality = quality.toInt(), format = format)
                ImageOperation.CONVERT -> ImageProcessor.convertFormat(context, uri, targetFormat = format, quality = quality.toInt())
                ImageOperation.STRIP_METADATA -> ImageProcessor.stripMetadata(context, uri, format = format, quality = 95)
            }
            val output = result.outputFile
            if (result.success && output != null) {
                val name = FileManager.getFileInfo(context, uri)?.name?.substringBeforeLast(".") ?: "picture_${index + 1}"
                Gallery.save(context, "${name}_${operation.name.lowercase()}", format.extension, format.mimeType) { out -> output.inputStream().use { it.copyTo(out) } }?.let {
                    saved += it
                    before += result.originalSize
                    less += result.savedBytes
                }
                output.delete()
            }
            run.report((index + 1f) / images.size)
        }
        CacheManager.clearImageProcessingCache(context)
        if (saved.isEmpty()) throw ToolProblem(context.getString(R.string.viewer_failed))
        said = if (operation == ImageOperation.COMPRESS && less > 0) context.getString(R.string.pictures_smaller, FileManager.formatFileSize(less), (less * 100 / before.coerceAtLeast(1)).toInt()) else ""
        made = saved
        images = emptyList()
        null
    }

    ToolPage(title, onNavigateBack, bottom = {
        if (images.isEmpty()) MainButton(stringResource(R.string.pictures_choose), ::pick)
        else ToolAction(run, pluralStringResource(R.plurals.pictures_go, images.size, images.size), stringResource(R.string.pictures_working), enabled = !isSizeWrong, choosePlace = false) { go() }
    }) {
        if (images.isNotEmpty()) ToolCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pluralStringResource(R.plurals.pictures_chosen, images.size, images.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                QuietButton(stringResource(R.string.action_change), ::pick)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(images) { AsyncImage(it, null, Modifier.size(84.dp).clip(RoundedCornerShape(14.dp)).background(Lightbox.colors.ground), contentScale = ContentScale.Crop) }
            }
        }
        ToolCard {
            ChoicePills(ImageOperation.entries.map { it to stringResource(it.title) }, operation, { operation = it })
            Text(stringResource(operation.note), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
        }
        if (operation == ImageOperation.RESIZE) ToolCard(stringResource(R.string.pictures_size)) {
            ChoicePills(
                ResolutionPreset.entries.map<ResolutionPreset, Pair<ResolutionPreset?, String>> { it to "${it.width} \u00D7 ${it.height}" } + (null to stringResource(R.string.pictures_own_size)),
                preset, { preset = it }
            )
            if (preset == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    @Composable
                    fun number(value: String, label: Int, onValue: (String) -> Unit) = OutlinedTextField(
                        value, { onValue(it.filter(Char::isDigit).take(5)) }, Modifier.weight(1f), label = { Text(stringResource(label)) }, singleLine = true,
                        isError = isSizeWrong, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(16.dp)
                    )
                    number(width, R.string.label_width) { width = it }
                    number(height, R.string.label_height) { height = it }
                }
                ToolSwitch(stringResource(R.string.pictures_keep_shape), keepShape) { keepShape = it }
            }
        }
        ToolCard(stringResource(R.string.pictures_format)) {
            ChoicePills(OutputFormat.entries.map { it to it.extension.uppercase() }, format, { format = it })
            if (operation != ImageOperation.STRIP_METADATA && format != OutputFormat.PNG) ToolSlider(
                stringResource(R.string.label_quality), stringResource(R.string.tool_percent, quality.toInt()), quality, 10f..100f, { quality = it }, steps = 8,
                ends = stringResource(R.string.compress_smaller_file) to stringResource(R.string.compress_better_quality)
            )
        }
        ToolNote(stringResource(R.string.pictures_place))
    }
    if (made.isNotEmpty()) MultiOutputResultScreen(said.ifEmpty { title }, made, isImageOutput = true) { made = emptyList() }
    ToolOutcome(run, title)
}
