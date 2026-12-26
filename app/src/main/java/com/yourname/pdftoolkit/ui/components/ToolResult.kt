package com.yourname.pdftoolkit.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.ui.ViewerActivity
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.ViewerOutput
import com.yourname.pdftoolkit.util.OutputFolderManager
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens a PDF of ours in our own viewer, on top of what is on screen. */
fun openInViewer(context: Context, uri: Uri) {
    context.startActivity(
        Intent(Intent.ACTION_VIEW).setClass(context, ViewerActivity::class.java)
            .setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
}

/**
 * Where every tool ends: the new PDF, its name, and Open, Share or Save to.
 *
 * The name can be changed here. The saved file is renamed with it, and whoever it is shared
 * with sees that name.
 */
@Composable
fun ResultDialog(
    isSuccess: Boolean,
    title: String,
    message: String,
    onDismiss: () -> Unit,
    resultUri: Uri? = null,
    canRename: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var uri by remember(resultUri) { mutableStateOf(resultUri) }
    var savedName by remember(resultUri) { mutableStateOf("") }
    var name by rememberSaveable(resultUri) { mutableStateOf("") }
    LaunchedEffect(resultUri) {
        if (resultUri == null) return@LaunchedEffect
        val real = withContext(Dispatchers.IO) { OpenDocumentStore.queryName(context, resultUri) }.orEmpty()
        savedName = real.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "")
        if (name.isEmpty()) name = savedName
    }

    /** Gives the saved file the typed name. Where that is not possible, only shared copies carry it. */
    suspend fun settleName(): Uri? {
        val from = uri ?: return null
        val wanted = name.trim()
        if (!canRename || wanted.isEmpty() || wanted == savedName) return from
        val renamed = withContext(Dispatchers.IO) { OutputFolderManager.renameOutputUri(context, from, wanted) } ?: return from
        HistoryManager.outputRenamed(context, from.toString(), renamed.contentUri.toString(), renamed.fileName)
        SafUriManager.removeRecentFile(context, from.toString())
        SafUriManager.addRecentFile(context, renamed.contentUri)
        uri = renamed.contentUri
        savedName = renamed.fileName.removeSuffix(".pdf")
        name = savedName
        return renamed.contentUri
    }

    fun failed() = Toast.makeText(context, R.string.viewer_failed, Toast.LENGTH_LONG).show()

    fun close() {
        scope.launch {
            settleName()
            onDismiss()
        }
    }

    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val from = uri
        if (target != null && from != null) scope.launch {
            val done = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(from)!!.use { input ->
                        context.contentResolver.openOutputStream(target)!!.use { input.copyTo(it) }
                    }
                }.isSuccess
            }
            if (done) Toast.makeText(context, R.string.viewer_copy_saved, Toast.LENGTH_SHORT).show() else failed()
        }
    }

    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ResultContent(
            isSuccess, title, message.withoutPath(), uri, name,
            if (canRename && resultUri != null) { typed -> name = typed } else null,
            onClose = ::close,
            onOpen = {
                scope.launch {
                    try {
                        settleName()?.let { openInViewer(context, it) }
                    } catch (e: Exception) {
                        failed()
                    }
                }
            },
            onShare = {
                scope.launch {
                    try {
                        val from = settleName() ?: return@launch
                        val fileName = OpenDocumentStore.safeFileName("${name.trim().ifEmpty { savedName }}.pdf")
                        val output = ViewerOutput(context)
                        output.share(output.shareable(from, fileName), fileName)
                    } catch (e: Exception) {
                        failed()
                    }
                }
            },
            onSaveTo = { saveTo.safeLaunch(OpenDocumentStore.safeFileName("${name.trim().ifEmpty { savedName }}.pdf"), context) }
        )
    }
}

/** The path under the name says where it is, and the name can change, so the message leaves it out. */
private fun String.withoutPath() = lines().filterNot { it.trim().startsWith("Saved to") }.joinToString("\n").trim()

@Composable
internal fun ResultContent(
    isSuccess: Boolean,
    title: String,
    message: String,
    uri: Uri?,
    name: String,
    onName: ((String) -> Unit)?,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSaveTo: () -> Unit
) {
    val context = LocalContext.current
    CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
        Box(Modifier.fillMaxSize().background(Lightbox.colors.ground), Alignment.TopCenter) {
            Column(
                Modifier.fillMaxHeight().widthIn(max = 560.dp).systemBarsPadding().imePadding()
            ) {
                LightboxIconButton(
                    LightboxIcons.Close, stringResource(R.string.action_close), onClose, Modifier.padding(start = 12.dp, top = 6.dp)
                )
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isSuccess && uri != null) Box {
                        PagePaper(uri, Modifier.padding(end = 20.dp, bottom = 20.dp).size(180.dp, 250.dp))
                        Badge(LightboxIcons.Check, Lightbox.colors.accent, Modifier.align(Alignment.BottomEnd))
                    } else Badge(
                        if (isSuccess) LightboxIcons.Check else LightboxIcons.Close,
                        if (isSuccess) Lightbox.colors.accent else Lightbox.colors.danger, Modifier.padding(top = 48.dp)
                    )
                    Text(
                        title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 20.dp).semantics { heading() }
                    )
                    if (message.isNotEmpty()) Text(
                        message, style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)
                    )
                    if (isSuccess && onName != null) Column(
                        Modifier.padding(top = 24.dp).fillMaxWidth()
                            .background(Lightbox.colors.surface, RoundedCornerShape(26.dp)).padding(16.dp)
                    ) {
                        FileNameField(name, onName)
                        if (uri?.authority == "${context.packageName}.provider" && "viewer_cache" !in uri.path.orEmpty()) Text(
                            stringResource(R.string.result_saved_in, OutputFolderManager.getDisplayExportPath(context)),
                            style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp)
                        )
                    }
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isSuccess && uri != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton(LightboxIcons.Share, stringResource(R.string.action_share), onShare, Modifier.weight(1f))
                            PillButton(LightboxIcons.Folder, stringResource(R.string.result_save_to), onSaveTo, Modifier.weight(1f))
                        }
                        MainButton(stringResource(R.string.action_open), onOpen)
                    } else MainButton(stringResource(R.string.action_close), onClose)
                }
            }
        }
    }
}

@Composable
private fun Badge(icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, modifier: Modifier) = Box(
    modifier.size(56.dp).background(color, CircleShape), Alignment.Center
) {
    Icon(icon, null, Modifier.size(28.dp), tint = if (color == Lightbox.colors.danger && Lightbox.colors.isDark) Color.Black else Color.White)
}
