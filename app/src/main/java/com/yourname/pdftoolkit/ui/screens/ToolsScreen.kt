/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.LightboxIconButton
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.navigation.Screen
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.ToolCatalogue
import com.yourname.pdftoolkit.ui.viewer.ViewerTools
import com.yourname.pdftoolkit.util.ToolSettingsStore
import kotlinx.coroutines.launch

/**
 * Favorite tool ids persisted in SharedPreferences as a string set.
 */
private const val FAVORITE_TOOLS_PREFS = "favorite_tools_prefs"
private const val FAVORITE_TOOLS_KEY = "favorite_tool_ids"

internal fun loadFavoriteToolIds(context: android.content.Context): Set<String> {
    return context.getSharedPreferences(FAVORITE_TOOLS_PREFS, android.content.Context.MODE_PRIVATE)
        .getStringSet(FAVORITE_TOOLS_KEY, emptySet())
        .orEmpty()
}

internal fun saveFavoriteToolIds(context: android.content.Context, ids: Set<String>) {
    context.getSharedPreferences(FAVORITE_TOOLS_PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .putStringSet(FAVORITE_TOOLS_KEY, ids)
        .apply()
}

// Keep for backwards compatibility
enum class ToolSection(val title: String) {
    QUICK_ACTIONS("Quick Actions"),
    ORGANIZE("Organize"),
    CONVERT("Convert"),
    SECURITY("Security"),
    IMAGE_TOOLS("Image Tools"),
    VIEW_EXPORT("View & Export")
}

/**
 * Data class representing a PDF/Image tool.
 */
data class ToolItem(
    val id: String,
    val titleResId: Int,
    val descResId: Int,
    val icon: ImageVector,
    val section: ToolSection,
    val screen: Screen
) {
    @Composable
    fun getTitle(): String = stringResource(titleResId)
    
    @Composable
    fun getDescription(): String = stringResource(descResId)
}

/** Every tool, in the groups people look for them. */
@Composable
fun ToolsScreen(onTool: (ToolItem) -> Unit, onSettings: () -> Unit, bottomSpace: Dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asList by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { asList = ToolSettingsStore.loadBoolean(context, "tools_ui", "is_list_view") ?: false }
    CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
        Column(Modifier.fillMaxSize().background(Lightbox.colors.ground), horizontalAlignment = Alignment.CenterHorizontally) {
            MainTitle(stringResource(R.string.nav_tab_tools), onSettings)
            ToolCatalogue(
                ViewerTools.allGroups, Modifier.weight(1f).widthIn(max = 840.dp),
                showDescriptions = asList,
                fieldColor = Lightbox.colors.surface, circleColor = Lightbox.colors.surface, bottomSpace = bottomSpace,
                besideSearch = {
                    LightboxIconButton(
                        if (asList) LightboxIcons.Pages else LightboxIcons.ListRows,
                        stringResource(if (asList) R.string.tools_show_grid else R.string.tools_show_list), {
                            asList = !asList
                            scope.launch { ToolSettingsStore.saveBoolean(context, "tools_ui", "is_list_view", asList) }
                        }
                    )
                },
                onTool = onTool
            )
        }
    }
}

/**
 * Every tool in the app. The home side and the viewer's Tools sheet both read this list.
 */
fun getAllTools(): List<ToolItem> = listOf(
    // SECTION 1: QUICK ACTIONS (Top, Always Visible)
    ToolItem(
        id = "merge",
        titleResId = R.string.tool_merge_pdf,
        descResId = R.string.desc_merge_pdfs,
        icon = Icons.Default.MergeType,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Merge
    ),
    ToolItem(
        id = "split",
        titleResId = R.string.tool_split_pdf,
        descResId = R.string.desc_split_pdf,
        icon = Icons.Default.CallSplit,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Split
    ),
    ToolItem(
        id = "compress",
        titleResId = R.string.tool_compress_pdf,
        descResId = R.string.desc_compress_pdf,
        icon = Icons.Default.Compress,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Compress
    ),
    ToolItem(
        id = "pdf_to_image",
        titleResId = R.string.tool_pdf_to_images,
        descResId = R.string.desc_pdf_to_images,
        icon = Icons.Default.PhotoLibrary,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.PdfToImage
    ),
    ToolItem(
        id = "image_to_pdf",
        titleResId = R.string.tool_images_to_pdf,
        descResId = R.string.desc_images_to_pdf,
        icon = Icons.Default.Image,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Convert
    ),
    
    // SECTION 2: ORGANIZE
    ToolItem(
        id = "reorder",
        titleResId = R.string.tool_reorder_pages,
        descResId = R.string.desc_reorder_pages,
        icon = Icons.Default.SwapVert,
        section = ToolSection.ORGANIZE,
        screen = Screen.Reorder
    ),
    ToolItem(
        id = "rotate",
        titleResId = R.string.tool_rotate_pages,
        descResId = R.string.desc_rotate_pages,
        icon = Icons.Default.RotateRight,
        section = ToolSection.ORGANIZE,
        screen = Screen.Rotate
    ),
    ToolItem(
        id = "delete_pages",
        titleResId = R.string.tool_delete_pages,
        descResId = R.string.desc_delete_pages,
        icon = Icons.Default.Delete,
        section = ToolSection.ORGANIZE,
        screen = Screen.Organize
    ),
    ToolItem(
        id = "extract",
        titleResId = R.string.tool_extract_pages,
        descResId = R.string.desc_extract_pages,
        icon = Icons.Default.ContentCopy,
        section = ToolSection.ORGANIZE,
        screen = Screen.Extract
    ),
    ToolItem(
        id = "crop_pdf",
        titleResId = R.string.tool_crop_pdf,
        descResId = R.string.desc_crop_pdf,
        icon = Icons.Default.Crop,
        section = ToolSection.ORGANIZE,
        screen = Screen.CropPdf
    ),
    ToolItem(
        id = "print_studio",
        titleResId = R.string.tool_print_studio,
        descResId = R.string.desc_print_studio,
        icon = Icons.Default.Print,
        section = ToolSection.ORGANIZE,
        screen = Screen.PrintStudio
    ),
    
    // SECTION 3: CONVERT (PDF-CENTRIC)
    ToolItem(
        id = "html_to_pdf",
        titleResId = R.string.tool_html_to_pdf,
        descResId = R.string.desc_html_to_pdf,
        icon = Icons.Default.Language,
        section = ToolSection.CONVERT,
        screen = Screen.HtmlToPdf
    ),
    ToolItem(
        id = "scan_to_pdf",
        titleResId = R.string.tool_scan_to_pdf,
        descResId = R.string.desc_scan_to_pdf,
        icon = Icons.Default.CameraAlt,
        section = ToolSection.CONVERT,
        screen = Screen.ScanToPdf
    ),
    ToolItem(
        id = "doc_to_pdf",
        titleResId = R.string.tool_doc_to_pdf,
        descResId = R.string.desc_doc_to_pdf,
        icon = Icons.Default.Description,
        section = ToolSection.CONVERT,
        screen = Screen.DocToPdf
    ),
    ToolItem(
        id = "ocr",
        titleResId = R.string.tool_ocr,
        descResId = R.string.desc_ocr,
        icon = Icons.Default.DocumentScanner,
        section = ToolSection.CONVERT,
        screen = Screen.Ocr
    ),
    ToolItem(
        id = "extract_text",
        titleResId = R.string.tool_extract_text,
        descResId = R.string.desc_extract_text,
        icon = Icons.Default.TextFields,
        section = ToolSection.CONVERT,
        screen = Screen.ExtractText
    ),
    
    // SECTION 4: SECURITY
    ToolItem(
        id = "lock",
        titleResId = R.string.tool_lock_pdf,
        descResId = R.string.desc_lock_pdf,
        icon = Icons.Default.Lock,
        section = ToolSection.SECURITY,
        screen = Screen.Security
    ),
    ToolItem(
        id = "unlock",
        titleResId = R.string.tool_unlock_pdf,
        descResId = R.string.desc_unlock_pdf,
        icon = Icons.Default.LockOpen,
        section = ToolSection.SECURITY,
        screen = Screen.Unlock
    ),
    ToolItem(
        id = "watermark",
        titleResId = R.string.tool_add_watermark,
        descResId = R.string.desc_add_watermark,
        icon = Icons.Default.WaterDrop,
        section = ToolSection.SECURITY,
        screen = Screen.Watermark
    ),
    ToolItem(
        id = "unwatermark",
        titleResId = R.string.tool_unwatermark,
        descResId = R.string.desc_unwatermark,
        icon = Icons.Default.CleaningServices,
        section = ToolSection.SECURITY,
        screen = Screen.Unwatermark
    ),
    ToolItem(
        id = "sign",
        titleResId = R.string.tool_sign_pdf,
        descResId = R.string.desc_sign,
        icon = Icons.Default.Draw,
        section = ToolSection.SECURITY,
        screen = Screen.SignPdf
    ),
    ToolItem(
        id = "fill_forms",
        titleResId = R.string.tool_fill_forms,
        descResId = R.string.desc_fill_forms,
        icon = Icons.Default.EditNote,
        section = ToolSection.SECURITY,
        screen = Screen.FillForms
    ),
    ToolItem(
        id = "flatten",
        titleResId = R.string.tool_flatten_pdf,
        descResId = R.string.desc_flatten_pdf,
        icon = Icons.Default.Layers,
        section = ToolSection.SECURITY,
        screen = Screen.Flatten
    ),
    ToolItem(
        id = "grey",
        titleResId = R.string.tool_grey,
        descResId = R.string.desc_grey,
        icon = Icons.Default.FilterBAndW,
        section = ToolSection.CONVERT,
        screen = Screen.Grey
    ),
    ToolItem(
        id = "straighten",
        titleResId = R.string.tool_straighten,
        descResId = R.string.desc_straighten,
        icon = Icons.Default.CropRotate,
        section = ToolSection.CONVERT,
        screen = Screen.Straighten
    ),
    ToolItem(
        id = "halve",
        titleResId = R.string.tool_halve,
        descResId = R.string.desc_halve,
        icon = Icons.Default.VerticalSplit,
        section = ToolSection.CONVERT,
        screen = Screen.Halve
    ),
    ToolItem(
        id = "invert_pdf",
        titleResId = R.string.tool_invert_pdf,
        descResId = R.string.desc_invert_pdf,
        icon = Icons.Default.InvertColors,
        section = ToolSection.CONVERT,
        screen = Screen.InvertPdf
    ),
    
    // SECTION 5: IMAGE TOOLS (LOW-BLOAT ONLY)
    ToolItem(
        id = "image_compress",
        titleResId = R.string.tool_image_compress,
        descResId = R.string.desc_compress_image,
        icon = Icons.Default.Compress,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    ToolItem(
        id = "image_resize",
        titleResId = R.string.tool_image_resize,
        descResId = R.string.desc_resize_image,
        icon = Icons.Default.AspectRatio,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    ToolItem(
        id = "image_convert",
        titleResId = R.string.tool_image_convert,
        descResId = R.string.desc_convert_format,
        icon = Icons.Default.Transform,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    ToolItem(
        id = "image_metadata",
        titleResId = R.string.tool_image_metadata,
        descResId = R.string.desc_strip_metadata,
        icon = Icons.Default.DeleteSweep,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    
    // SECTION 6: VIEW & EXPORT
    ToolItem(
        id = "edit_text",
        titleResId = R.string.tool_edit_text,
        descResId = R.string.desc_edit_text,
        icon = Icons.Default.Edit,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Home // Opens the viewer
    ),
    ToolItem(
        id = "view_pdf",
        titleResId = R.string.tool_view_pdf,
        descResId = R.string.desc_view_pdf,
        icon = Icons.Default.PictureAsPdf,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Home // Special handling
    ),
    ToolItem(
        id = "page_numbers",
        titleResId = R.string.tool_page_numbers,
        descResId = R.string.desc_page_numbers,
        icon = Icons.Default.FormatListNumbered,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.PageNumber
    ),
    ToolItem(
        id = "metadata",
        titleResId = R.string.tool_view_metadata,
        descResId = R.string.desc_view_metadata,
        icon = Icons.Default.Info,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Metadata
    ),
    ToolItem(
        id = "repair",
        titleResId = R.string.tool_repair_pdf,
        descResId = R.string.desc_repair_pdf,
        icon = Icons.Default.Build,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Repair
    )
)
