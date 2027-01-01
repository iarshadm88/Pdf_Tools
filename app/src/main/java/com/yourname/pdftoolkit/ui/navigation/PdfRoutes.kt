package com.yourname.pdftoolkit.ui.navigation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.yourname.pdftoolkit.BuildConfig
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.OpenFailure
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.data.Share
import com.yourname.pdftoolkit.data.SharedFiles
import com.yourname.pdftoolkit.data.StoredDocument
import com.yourname.pdftoolkit.ui.components.LocalOpenPdf
import com.yourname.pdftoolkit.ui.components.OpenPdf
import com.yourname.pdftoolkit.ui.screens.*
import com.yourname.pdftoolkit.ui.screens.imposition.PrintImpositionStudioScreen
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.util.safeLaunch

private val optionalText: androidx.navigation.NavArgumentBuilder.() -> Unit = {
    type = NavType.StringType
    nullable = true
    defaultValue = null
}

/** The route of a tool, with the PDF it should open if there is one. */
fun toolRoute(screen: Screen, document: Uri? = null): String =
    if (document == null) screen.route else "${screen.route}?uri=${Uri.encode(document.toString())}"

/**
 * Every tool that works on an open PDF, once, for both ways in: from the home side without a
 * file, and from the viewer with one. Leaving a tool returns to whatever opened it.
 */
fun NavGraphBuilder.pdfToolScreens(navController: NavHostController) {
    /** [done] is what is said about the open PDF afterwards. Without it, the tool makes something else. */
    fun tool(screen: Screen, done: Int? = null, content: @Composable (back: () -> Unit, uri: Uri?) -> Unit) =
        composable("${screen.route}?uri={uri}", listOf(navArgument("uri", optionalText))) { entry ->
            val uri = entry.arguments?.getString("uri")?.takeIf { it.isNotEmpty() }?.let(Uri::parse)
            val said = done?.let { stringResource(it) }
            // The viewer is right below, with its PDF still open. After Android has stopped the app it is not, and then a new file is made.
            val into = remember(entry) {
                val below = navController.previousBackStackEntry
                if (said == null || uri == null || below == null) null
                else androidx.lifecycle.ViewModelProvider(below)[PdfViewerViewModel::class.java].takeIf { it.isOpen }?.let { viewer -> OpenPdf(viewer, said, entry.savedStateHandle) { navController.popBackStack() } }
            }
            CompositionLocalProvider(LocalOpenPdf provides into) { content({ navController.popBackStack() }, uri) }
        }

    tool(Screen.Merge) { back, uri -> MergeScreen(back, initialUri = uri) }
    tool(Screen.Split) { back, uri -> SplitScreen(back, initialUri = uri) }
    tool(Screen.Compress, R.string.done_compress) { back, uri -> CompressScreen(back, initialUri = uri) }
    tool(Screen.PdfToImage) { back, uri -> PdfToImageScreen(back, initialUri = uri) }
    tool(Screen.Reorder, R.string.done_reorder) { back, uri -> ReorderScreen(back, initialUri = uri) }
    tool(Screen.Rotate, R.string.done_rotate) { back, uri -> RotateScreen(back, initialUri = uri) }
    tool(Screen.Organize, R.string.done_organize) { back, uri -> OrganizeScreen(back, initialUri = uri) }
    tool(Screen.Extract) { back, uri -> ExtractScreen(back, initialUri = uri) }
    tool(Screen.CropPdf, R.string.done_crop) { back, uri -> CropPdfScreen(back, initialUri = uri) }
    tool(Screen.PrintStudio) { back, uri -> PrintImpositionStudioScreen(back, initialUri = uri) }
    if (BuildConfig.HAS_OCR) tool(Screen.Ocr, R.string.done_ocr) { back, uri -> OcrScreen(back, initialUri = uri) }
    tool(Screen.ExtractText) { back, uri -> ExtractTextScreen(back, initialUri = uri) }
    tool(Screen.Security) { back, uri -> SecurityScreen(back, initialUri = uri) }
    tool(Screen.Unlock) { back, uri -> UnlockScreen(back, initialUri = uri) }
    tool(Screen.Unwatermark, R.string.done_unwatermark) { back, uri -> UnwatermarkScreen(back, initialUri = uri) }
    tool(Screen.Watermark, R.string.done_watermark) { back, uri -> WatermarkScreen(back, initialUri = uri) }
    tool(Screen.SignPdf, R.string.done_sign) { back, uri -> SignPdfScreen(back, initialUri = uri) }
    tool(Screen.FillForms, R.string.done_form) { back, uri -> FillFormsScreen(back, initialUri = uri) }
    tool(Screen.Flatten, R.string.done_flatten) { back, uri -> FlattenScreen(back, initialUri = uri) }
    tool(Screen.Grey, R.string.done_grey) { back, uri -> GreyScreen(back, initialUri = uri) }
    tool(Screen.Straighten, R.string.done_straighten) { back, uri -> StraightenScreen(back, initialUri = uri) }
    tool(Screen.Halve, R.string.done_halve) { back, uri -> HalveScreen(back, initialUri = uri) }
    tool(Screen.InvertPdf, R.string.done_invert) { back, uri -> InvertPdfScreen(back, initialUri = uri) }
    tool(Screen.PageNumber, R.string.done_edge) { back, uri -> HeaderFooterScreen(back, initialUri = uri) }
    tool(Screen.Metadata, R.string.done_details) { back, uri -> MetadataScreen(back, initialUri = uri) }
    tool(Screen.Repair, R.string.done_repair) { back, uri -> RepairScreen(back, initialUri = uri) }
}

/** The viewer opened from inside the app. Back returns to the screen it was opened from. */
fun NavGraphBuilder.pdfViewer(navController: NavHostController) {
    composable(
        Screen.PdfViewer.route,
        listOf(navArgument("uri", optionalText), navArgument("name", optionalText), navArgument("tool", optionalText))
    ) { entry ->
        DocumentRoute(
            source = entry.arguments?.getString("uri").orEmpty().let(Uri::parse),
            name = entry.arguments?.getString("name")?.takeIf { it.isNotBlank() },
            navController = navController,
            onLeave = { navController.popBackStack() },
            startTool = entry.arguments?.getString("tool")
        )
    }
}

/**
 * Copies [source] into the app's own storage and shows it. The copy keeps its real name, so
 * every tool and every share shows that name too.
 */
@Composable
fun DocumentRoute(source: Uri, name: String?, navController: NavHostController, onLeave: () -> Unit, /** Opened by itself as soon as the PDF is there. */ startTool: String? = null, reopened: Boolean = false, share: Share? = null) {
    val context = LocalContext.current
    // Chosen by hand after the one that was handed over did not open.
    var chosen by rememberSaveable(source) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(PickFile()) { uri -> if (uri != null) chosen = uri.toString() }
    // Remembered across tools and rotation, so the document is only copied in once.
    var storedUri by rememberSaveable(source) { mutableStateOf<String?>(null) }
    var document by remember(source) {
        mutableStateOf<StoredDocument?>(storedUri?.let { OpenDocumentStore.find(context, Uri.parse(it)) })
    }
    var failure by remember(source) { mutableStateOf<OpenFailure?>(null) }
    var attempt by remember(source) { mutableIntStateOf(0) }

    LaunchedEffect(source, attempt, chosen) {
        if (document != null) return@LaunchedEffect
        failure = null
        val picked = chosen?.let(Uri::parse)
        val result = if (picked != null) OpenDocumentStore.importOrExplain(context, picked, null)
        else SharedFiles.document(context, source, name, reopened || storedUri != null, share)
        val imported = result.document
        failure = result.failure
        if (imported != null) {
            storedUri = imported.uri.toString()
            document = imported
            SafUriManager.addRecentFile(context, imported.uri, customName = imported.file.name)
        }
    }

    val open = document
    when {
        failure != null -> OpenFailedScreen(
            failure!!, onRetry = { failure = null; attempt++ },
            onChoose = { picker.safeLaunch(OPENABLE, context) }, onLeave = onLeave
        )
        open == null -> Box(Modifier.fillMaxSize().background(Lightbox.colors.ground), Alignment.Center) {
            CircularProgressIndicator(color = Lightbox.colors.accentLine)
        }
        open.file.extension.lowercase() in setOf("doc", "docx") -> DocxViewerScreen(
            uriString = open.uri.toString(),
            displayName = open.file.name,
            onNavigateBack = onLeave,
            onOpenPdfViewer = { uri, pdfName -> navigateToPdfViewer(navController, uri, pdfName) }
        )
        else -> PdfViewerScreen(
            document = open,
            onLeave = onLeave,
            startTool = startTool,
            onOpenTool = { tool, uri -> safeNavigate(navController, toolRoute(tool.screen, uri)) }
        )
    }
}
