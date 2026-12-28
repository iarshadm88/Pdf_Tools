/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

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
import android.graphics.Bitmap
import android.os.Build
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.util.Gallery
import com.yourname.pdftoolkit.util.ToolSettingsStore

/** Saves every page as a picture. */
@Composable
fun PdfToImageScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_pdf_to_images)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    var format by remember { mutableStateOf(if (SettingsPreferences.getDefaultImageFormat(context) == DefaultImageFormat.JPEG) ImageFormat.JPEG else ImageFormat.WEBP) }
    var dpi by remember { mutableFloatStateOf(150f) }
    var restored by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<List<Uri>>(emptyList()) }
    LaunchedEffect(Unit) {
        ToolSettingsStore.loadString(context, "pdf_to_image", "format")?.let { saved -> ImageFormat.entries.firstOrNull { it.name == saved }?.let { format = it } }
        ToolSettingsStore.loadString(context, "pdf_to_image", "dpi")?.toFloatOrNull()?.let { dpi = it.coerceIn(72f, 300f) }
        restored = true
    }
    LaunchedEffect(format, dpi, restored) {
        if (!restored) return@LaunchedEffect
        ToolSettingsStore.saveString(context, "pdf_to_image", "format", format.name)
        ToolSettingsStore.saveString(context, "pdf_to_image", "dpi", dpi.toString())
    }
    val file = picked.file
    if (file == null) ToolStart(title, onNavigateBack, LightboxIcons.Image, stringResource(R.string.pdf2img_no_pdf_subtitle), picked)
    else ToolPage(title, onNavigateBack, bottom = {
        ToolAction(run, stringResource(R.string.pdf2img_save), stringResource(R.string.pdf2img_working), choosePlace = false) {
            run.start {
                val name = file.name.removeSuffix(".pdf")
                val saved = mutableListOf<Uri>()
                ImageConverter().pdfToImages(
                    context = context, inputUri = file.uri, format = format, dpi = dpi.toInt(), pageNumbers = null,
                    outputCallback = { page, bitmap ->
                        val (kind, quality) = compression(format)
                        Gallery.save(context, "${name}_page_$page", format.extension, format.mimeType) { bitmap.compress(kind, quality, it) }?.let { saved += it }
                    },
                    onProgress = run::report
                ).getOrThrow()
                if (saved.isEmpty()) throw ToolProblem(context.getString(R.string.viewer_failed))
                HistoryManager.recordSuccess(
                    context = context, operationType = OperationType.PDF_TO_IMAGE, inputFileName = file.name, outputFileUri = saved.first(), outputFileUris = saved,
                    outputFileName = "$name.${format.extension}", details = context.resources.getQuantityString(R.plurals.pictures_saved, saved.size, saved.size), isImageOutput = true
                )
                made = saved
                null
            }
        }
    }) {
        ToolFile(file.name, file.formattedSize, picked::pick)
        ToolCard(stringResource(R.string.pictures_format)) { ChoicePills(ImageFormat.entries.map { it to it.extension.uppercase() }, format, { format = it }) }
        ToolCard {
            ToolSlider(
                stringResource(R.string.pdf2img_sharpness), stringResource(R.string.pdf2img_dpi, dpi.toInt()), dpi, 72f..300f, { dpi = it }, steps = 4,
                ends = stringResource(R.string.pdf2img_small) to stringResource(R.string.pdf2img_sharp)
            )
        }
        ToolNote(stringResource(R.string.pictures_place))
    }
    if (made.isNotEmpty()) MultiOutputResultScreen(title, made, isImageOutput = true) { made = emptyList() }
    ToolOutcome(run, title)
}

@Suppress("DEPRECATION")
private fun compression(format: ImageFormat): Pair<Bitmap.CompressFormat, Int> = when (format) {
    ImageFormat.WEBP -> (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP) to 78
    ImageFormat.PNG -> Bitmap.CompressFormat.PNG to 100
    ImageFormat.JPEG -> Bitmap.CompressFormat.JPEG to 92
}
