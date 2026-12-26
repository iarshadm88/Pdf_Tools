/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.design.Segments
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import com.yourname.pdftoolkit.ui.components.SurfaceDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.BuildConfig
import com.yourname.pdftoolkit.ui.components.LicensesDialog
import com.yourname.pdftoolkit.util.CacheManager
import com.yourname.pdftoolkit.util.OutputFolderManager
import com.yourname.pdftoolkit.util.ThemeManager
import com.yourname.pdftoolkit.util.ThemeMode
import com.yourname.pdftoolkit.util.PdfTools
import com.yourname.pdftoolkit.util.LanguageManager
import com.yourname.pdftoolkit.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Image format options for default setting.
 */
enum class DefaultImageFormat(val displayName: String, val extension: String) {
    WEBP("WebP (Recommended)", "webp"),
    JPEG("JPEG", "jpg")
}

/**
 * Settings preferences manager.
 */
object SettingsPreferences {
    private const val PREFS_NAME = "pdf_toolkit_settings"
    private const val KEY_COMPRESSION_QUALITY = "compression_quality"
    private const val KEY_IMAGE_FORMAT = "default_image_format"
    
    fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    
    fun getCompressionQuality(context: Context): Int {
        return getPrefs(context).getInt(KEY_COMPRESSION_QUALITY, 75)
    }
    
    fun setCompressionQuality(context: Context, quality: Int) {
        getPrefs(context).edit().putInt(KEY_COMPRESSION_QUALITY, quality).apply()
    }
    
    fun getDefaultImageFormat(context: Context): DefaultImageFormat {
        val formatName = getPrefs(context).getString(KEY_IMAGE_FORMAT, DefaultImageFormat.WEBP.name)
        return try {
            DefaultImageFormat.valueOf(formatName ?: DefaultImageFormat.WEBP.name)
        } catch (e: Exception) {
            DefaultImageFormat.WEBP
        }
    }
    
    fun setDefaultImageFormat(context: Context, format: DefaultImageFormat) {
        getPrefs(context).edit().putString(KEY_IMAGE_FORMAT, format.name).apply()
    }
}

/**
 * Comprehensive Settings Screen with organized sections.
 * Includes: Default compression quality, Default image format, Cache cleanup, About/Privacy/License
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    
    var cacheSize by remember { mutableStateOf("Calculating...") }
    var isClearing by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showFeatureRequestDialog by remember { mutableStateOf(false) }
    var showImageFormatDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showLanguageScreen by remember { mutableStateOf(false) }
    var showExportFolderDialog by remember { mutableStateOf(false) }
    var showCacheLimitDialog by remember { mutableStateOf(false) }
    
    // Settings state
    var compressionQuality by remember { mutableStateOf(SettingsPreferences.getCompressionQuality(context)) }
    var defaultImageFormat by remember { mutableStateOf(SettingsPreferences.getDefaultImageFormat(context)) }
    var exportSubfolder by remember { mutableStateOf(OutputFolderManager.getExportSubfolderName(context)) }
    var cacheLimitMb by remember { mutableStateOf(CacheManager.getMaxCacheSizeMb(context)) }
    
    // Theme state
    val currentTheme by ThemeManager.getThemeMode(context).collectAsState(initial = ThemeMode.SYSTEM)
    
    // Language state
    val currentLanguage by LanguageManager.getLanguageFlow(context).collectAsState(initial = LanguageManager.getCurrentLanguage())
    
    // Calculate cache size on screen load
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            cacheSize = CacheManager.getFormattedCacheSize(context)
        }
    }
    
    if (showLanguageScreen) {
        LanguageSelectionScreen(
            currentLanguage = currentLanguage,
            onNavigateBack = { showLanguageScreen = false }
        )
        return
    }

    Column(
        Modifier.fillMaxSize().background(Lightbox.colors.ground), horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToolTopBar(stringResource(R.string.settings_title), onNavigateBack)
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = WindowInsets.navigationBars.asPaddingValues().let {
                PaddingValues(start = 16.dp, end = 16.dp, bottom = it.calculateBottomPadding() + 24.dp)
            }
        ) {
            item {
                SettingsSectionHeader(stringResource(R.string.settings_look))
                Segments(
                    listOf(
                        ThemeMode.SYSTEM to stringResource(R.string.settings_auto),
                        ThemeMode.LIGHT to stringResource(R.string.settings_light),
                        ThemeMode.DARK to stringResource(R.string.settings_dark),
                        ThemeMode.AMOLED to stringResource(R.string.settings_black)
                    ),
                    currentTheme, { scope.launch { ThemeManager.setThemeMode(context, it) } }
                )
                Spacer(Modifier.height(8.dp))
                SettingsCard {
                    SettingsRow(
                        stringResource(R.string.settings_section_language),
                        LanguageManager.getLanguageDisplayName(currentLanguage)
                    ) { showLanguageScreen = true }
                }
            }
            item {
                SettingsSectionHeader(stringResource(R.string.settings_new_files))
                SettingsCard {
                    SettingsRow(stringResource(R.string.settings_save_in), "Documents/$exportSubfolder") { showExportFolderDialog = true }
                    SettingsRow(stringResource(R.string.settings_image_format), defaultImageFormat.displayName) { showImageFormatDialog = true }
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Text(stringResource(R.string.settings_compression_quality), style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${compressionQuality}%, ${getQualityDescription(compressionQuality)}",
                            style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
                        )
                        Slider(
                            value = compressionQuality.toFloat(),
                            onValueChange = { compressionQuality = it.toInt() },
                            onValueChangeFinished = { SettingsPreferences.setCompressionQuality(context, compressionQuality) },
                            valueRange = 30f..100f,
                            steps = 6,
                            colors = SliderDefaults.colors(inactiveTrackColor = Lightbox.colors.outline.copy(alpha = 0.3f))
                        )
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.compress_smaller_file), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
                            Text(stringResource(R.string.compress_better_quality), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
                        }
                    }
                }
            }
            item {
                SettingsSectionHeader(stringResource(R.string.settings_section_storage))
                SettingsCard {
                    SettingsRow(stringResource(R.string.settings_cache_size), cacheSize, action = stringResource(R.string.action_clear), busy = isClearing) {
                        showClearCacheDialog = true
                    }
                    SettingsRow(
                        stringResource(R.string.settings_keep_at_most), stringResource(R.string.settings_size_mb, cacheLimitMb.toInt())
                    ) { showCacheLimitDialog = true }
                }
            }
            item {
                SettingsSectionHeader(stringResource(R.string.settings_help))
                SettingsCard {
                    SettingsRow(stringResource(R.string.settings_request_feature)) { showFeatureRequestDialog = true }
                    SettingsRow(stringResource(R.string.settings_report_bug)) { sendBugReport(context) }
                    SettingsRow(stringResource(R.string.settings_rate_app)) { openPlayStore(context) }
                }
            }
            item {
                SettingsSectionHeader(stringResource(R.string.settings_section_about))
                SettingsCard {
                    SettingsRow(stringResource(R.string.settings_version), BuildConfig.VERSION_NAME) { showAboutDialog = true }
                    SettingsRow(stringResource(R.string.settings_privacy_policy)) { openPrivacyPolicy(context) }
                    SettingsRow(stringResource(R.string.settings_licenses)) { showLicensesDialog = true }
                }
                Text(
                    stringResource(R.string.settings_made_with_love) + "\n" + stringResource(R.string.settings_copyright),
                    style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 28.dp)
                )
            }
        }
    }

    // Licenses Dialog
    if (showLicensesDialog) {
        LicensesDialog(
            onDismiss = { showLicensesDialog = false }
        )
    }
    
    // Default Export Folder Dialog
    if (showExportFolderDialog) {
        var folderInput by remember(showExportFolderDialog) { mutableStateOf(exportSubfolder) }
        SurfaceDialog(
            onDismissRequest = { showExportFolderDialog = false },
            icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
            title = { Text("Default Export Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Files are saved inside Documents/<folder>",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = folderInput,
                        onValueChange = { folderInput = it },
                        label = { Text("Folder name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = { folderInput = "Folix" },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("Reset to default (Folix)")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        OutputFolderManager.setExportSubfolderName(context, folderInput)
                        exportSubfolder = OutputFolderManager.getExportSubfolderName(context)
                        showExportFolderDialog = false
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportFolderDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Cache Size Limit Dialog
    if (showCacheLimitDialog) {
        val options = listOf(50L, 100L, 250L, 500L)
        SurfaceDialog(
            onDismissRequest = { showCacheLimitDialog = false },
            icon = { Icon(Icons.Default.DataUsage, contentDescription = null) },
            title = { Text("Cache Size Limit") },
            text = {
                Column {
                    options.forEach { limitMb ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    CacheManager.setMaxCacheSizeMb(context, limitMb)
                                    cacheLimitMb = limitMb
                                    showCacheLimitDialog = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = cacheLimitMb == limitMb,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "$limitMb MB" + if (limitMb == 100L) " (Default)" else "",
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCacheLimitDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Image Format Selection Dialog
    if (showImageFormatDialog) {
        SurfaceDialog(
            onDismissRequest = { showImageFormatDialog = false },
            icon = { Icon(Icons.Default.Image, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_image_format)) },
            text = {
                Column {
                    DefaultImageFormat.entries.forEach { format ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    defaultImageFormat = format
                                    SettingsPreferences.setDefaultImageFormat(context, format)
                                    showImageFormatDialog = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = defaultImageFormat == format,
                                onClick = {
                                    defaultImageFormat = format
                                    SettingsPreferences.setDefaultImageFormat(context, format)
                                    showImageFormatDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = format.displayName,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                if (format == DefaultImageFormat.WEBP) {
                                    Text(
                                        text = "Best compression, smaller files",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Text(
                                        text = "Universal compatibility",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showImageFormatDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
    
    // Clear Cache Dialog
    if (showClearCacheDialog) {
        SurfaceDialog(
            onDismissRequest = { showClearCacheDialog = false },
            icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_clear_cache)) },
            text = {
                Text(stringResource(R.string.settings_clear_cache_message))
            },
            confirmButton = {
                Button(
                    onClick = {
                        isClearing = true
                        showClearCacheDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                CacheManager.clearAllCache(context)
                            }
                            cacheSize = CacheManager.getFormattedCacheSize(context)
                            isClearing = false
                            Toast.makeText(context, context.getString(R.string.settings_cache_cleared), Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text(stringResource(R.string.action_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
    
    // About Dialog
    if (showAboutDialog) {
        SurfaceDialog(
            onDismissRequest = { showAboutDialog = false },
            icon = { Icon(Icons.Default.Info, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_about_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(R.string.settings_about_description))
                    
                    Divider()
                    
                    Text(
                        text = stringResource(R.string.settings_about_features),
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(stringResource(R.string.settings_about_feature_1))
                    Text(stringResource(R.string.settings_about_feature_2))
                    Text(stringResource(R.string.settings_about_feature_3))
                    Text(stringResource(R.string.settings_about_feature_4))
                    Text(stringResource(R.string.settings_about_feature_5))
                    
                    Divider()
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.settings_about_version), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(BuildConfig.VERSION_NAME)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.settings_about_build), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(BuildConfig.VERSION_CODE.toString())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.settings_about_made_with), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.settings_about_kotlin_compose))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }
    
    // Feature Request Dialog
    if (showFeatureRequestDialog) {
        FeatureRequestDialog(
            onDismiss = { showFeatureRequestDialog = false },
            onSubmit = { featureText ->
                sendFeatureRequest(context, featureText)
                showFeatureRequestDialog = false
            }
        )
    }
}

@Composable
private fun getQualityDescription(quality: Int): String {
    return when {
        quality >= 90 -> stringResource(R.string.compress_quality_maximum)
        quality >= 75 -> stringResource(R.string.compress_quality_high)
        quality >= 60 -> stringResource(R.string.compress_quality_balanced)
        quality >= 45 -> stringResource(R.string.compress_quality_compressed)
        else -> stringResource(R.string.compress_quality_maximum_compression)
    }
}

@Composable
private fun SettingsSectionHeader(title: String) = Text(
    title, style = MaterialTheme.typography.titleSmall, color = Lightbox.colors.ink,
    modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp).semantics { heading() }
)

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) = CompositionLocalProvider(
    LocalContentColor provides Lightbox.colors.ink
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Lightbox.colors.surface).padding(vertical = 6.dp),
        content = content
    )
}

@Composable
private fun SettingsRow(title: String, value: String? = null, action: String? = null, busy: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
    if (value != null) Text(
        value, style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted, textAlign = TextAlign.End,
        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)
    )
    when {
        busy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        action != null -> Text(action, style = MaterialTheme.typography.labelLarge)
        else -> Icon(LightboxIcons.Next, null, Modifier.size(20.dp), tint = Lightbox.colors.muted)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeatureRequestDialog(
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var featureText by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Feature") }
    var showCategoryMenu by remember { mutableStateOf(false) }
    
    SurfaceDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Lightbulb, contentDescription = null) },
        title = { Text(stringResource(R.string.feature_request_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.feature_request_description))
                
                // Category selector
                ExposedDropdownMenuBox(
                    expanded = showCategoryMenu,
                    onExpandedChange = { showCategoryMenu = it }
                ) {
                    OutlinedTextField(
                        value = category,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.feature_request_category)) },
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = showCategoryMenu)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor()
                    )
                    ExposedDropdownMenu(
                        expanded = showCategoryMenu,
                        onDismissRequest = { showCategoryMenu = false }
                    ) {
                        listOf("Feature", "Improvement", "UI/UX", "Other").forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    category = option
                                    showCategoryMenu = false
                                }
                            )
                        }
                    }
                }
                
                OutlinedTextField(
                    value = featureText,
                    onValueChange = { featureText = it },
                    label = { Text(stringResource(R.string.feature_request_idea)) },
                    placeholder = { Text(stringResource(R.string.feature_request_placeholder)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    maxLines = 6
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit("[$category] $featureText") },
                enabled = featureText.isNotBlank()
            ) {
                Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

// Helper functions for intents

/**
 * Developer email for support requests.
 */
private const val DEVELOPER_EMAIL = "developerncn29@gmail.com"

private fun sendFeatureRequest(context: Context, featureText: String) {
    val deviceInfo = """
        
        ---
        Device: ${Build.MANUFACTURER} ${Build.MODEL}
        Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})
        App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
    """.trimIndent()
    
    val emailBody = "$featureText\n$deviceInfo"
    
    try {
        // Restrict to Gmail only
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "message/rfc822"
            setPackage("com.google.android.gm") // Gmail package
            putExtra(Intent.EXTRA_EMAIL, arrayOf(DEVELOPER_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, "[Feature Request] Folix")
            putExtra(Intent.EXTRA_TEXT, emailBody)
        }
        
        context.startActivity(intent)
    } catch (e: Exception) {
        // Gmail not installed
        Toast.makeText(
            context, 
            "Gmail app is required. Please install Gmail or send feedback to $DEVELOPER_EMAIL", 
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun sendBugReport(context: Context) {
    val deviceInfo = """
        Bug Description:
        [Please describe the issue you encountered]
        
        Steps to Reproduce:
        1. 
        2. 
        3. 
        
        Expected Behavior:
        [What did you expect to happen?]
        
        Actual Behavior:
        [What actually happened?]
        
        ---
        Device: ${Build.MANUFACTURER} ${Build.MODEL}
        Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})
        App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
    """.trimIndent()
    
    try {
        // Restrict to Gmail only
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "message/rfc822"
            setPackage("com.google.android.gm") // Gmail package
            putExtra(Intent.EXTRA_EMAIL, arrayOf(DEVELOPER_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, "[Bug Report] Folix")
            putExtra(Intent.EXTRA_TEXT, deviceInfo)
        }
        
        context.startActivity(intent)
    } catch (e: Exception) {
        // Gmail not installed
        Toast.makeText(
            context, 
            "Gmail app is required. Please install Gmail or send bug reports to $DEVELOPER_EMAIL", 
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun openPlayStore(context: Context) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${BuildConfig.APPLICATION_ID.removeSuffix(".debug")}"))
        )
    } catch (e: Exception) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${BuildConfig.APPLICATION_ID.removeSuffix(".debug")}"))
        )
    }
}

private fun openPrivacyPolicy(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://karna14314.github.io/Pdf_Tools/"))
    context.startActivity(intent)
}
