package com.yourname.pdftoolkit.ui.components

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.PdfFileInfo
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.util.OutputFolderManager
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Something went wrong that can be said in a sentence. */
class ToolProblem(message: String) : Exception(message)

/**
 * The PDF in the viewer that a tool was opened from. What the tool makes takes its place there, and is saved later.
 *
 * @property done what is said about the PDF afterwards
 */
@Stable
class OpenPdf(private val viewer: com.yourname.pdftoolkit.ui.screens.PdfViewerViewModel, val done: String, private val kept: androidx.lifecycle.SavedStateHandle, private val back: () -> Unit) {
    /** Another PDF was chosen in the tool. */
    var isOther by mutableStateOf(kept["isOther"] ?: false)
        private set

    /** Kept with the tool, because some tools remember their PDF longer than the screen lives. */
    fun useOther() {
        isOther = true
        kept["isOther"] = true
    }

    /** A new file is wanted all the same. */
    var apart by mutableStateOf(false)
    val applies get() = !isOther && !apart

    suspend fun apply(context: Context, made: File, said: String = done) {
        withContext(Dispatchers.Main) {
            viewer.applyMade(context, made, said)
            back()
        }
    }
}

/** Null for a tool that was opened by itself, or that makes something else. */
val LocalOpenPdf = compositionLocalOf<OpenPdf?> { null }

/** The PDF a tool works on, whether it was picked here or handed over by the viewer. */
@Stable
class PickedPdf internal constructor() {
    var file by mutableStateOf<PdfFileInfo?>(null)
    internal var ask: () -> Unit = {}
    fun pick() = ask()
}

@Composable
fun rememberPickedPdf(initialUri: Uri?): PickedPdf {
    val context = LocalContext.current
    val picked = remember { PickedPdf() }
    val into = LocalOpenPdf.current
    val launcher = rememberLauncherForActivityResult(PickFile()) { uri -> if (uri != null) into?.useOther(); if (uri != null) picked.file = FileManager.getFileInfo(context, uri) }
    picked.ask = { launcher.safeLaunch(arrayOf("application/pdf"), context) }
    LaunchedEffect(initialUri) { if (initialUri != null && picked.file == null) picked.file = FileManager.getFileInfo(context, initialUri) }
    return picked
}

/** A PDF that is open to look at its pages. */
@Stable
class OpenedPdf internal constructor() {
    var pages by mutableStateOf<CropPages?>(null)
        internal set
    /** Why it cannot be opened. */
    var problem by mutableStateOf<Int?>(null)
        internal set
}

@Composable
fun rememberOpenedPdf(uri: Uri?): OpenedPdf {
    val context = LocalContext.current
    val opened = remember(uri) { OpenedPdf() }
    LaunchedEffect(opened) {
        if (uri == null) return@LaunchedEffect
        var pages: CropPages? = null
        try {
            pages = CropPages.open(context, uri)
            opened.pages = pages
            kotlinx.coroutines.awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidPasswordException) {
            opened.problem = R.string.crop_locked
        } catch (e: Throwable) {
            Log.w("Tool", "The PDF cannot be opened: ${e.javaClass.simpleName}")
            opened.problem = R.string.crop_unreadable
        } finally {
            withContext(NonCancellable) { pages?.close() }
        }
    }
    return opened
}

/** Runs a tool: one at a time, with its progress, and with a result that is kept and can be shown. */
@Stable
class ToolRun internal constructor(private val context: Context, private val scope: CoroutineScope) {
    class Outcome(val success: Boolean, val message: String, val uri: Uri?)

    /** Null while nothing runs. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var outcome by mutableStateOf<Outcome?>(null)
    /** Ask where to save, instead of using the app's folder. */
    var ownPlace by mutableStateOf(false)
    val isBusy get() = progress != null
    internal var into: OpenPdf? = null

    internal var ask: (String) -> Unit = {}
    private var waiting: ((Uri) -> Unit)? = null
    internal fun placeChosen(uri: Uri?) {
        val go = waiting
        waiting = null
        if (uri != null) go?.invoke(uri)
    }

    /**
     * Makes a PDF called [name] out of [inputName]. [work] writes it into a file and returns what it has done, in a sentence.
     * Nothing half finished is left behind if it fails.
     */
    fun save(name: String, inputName: String, type: OperationType, onDone: () -> Unit = {}, work: suspend (output: File, onProgress: (Float) -> Unit) -> String) {
        if (isBusy) return
        val open = into?.takeIf { it.applies }
        if (open != null) apply(open, work)
        else if (ownPlace) {
            waiting = { target -> write(name, target, inputName, type, onDone, work) }
            ask(name)
        } else write(name, null, inputName, type, onDone, work)
    }

    /** Puts the result in the place of the PDF in the viewer. */
    private fun apply(open: OpenPdf, work: suspend (File, (Float) -> Unit) -> String) = start {
        val made = File(File(context.cacheDir, "tool_output").apply { mkdirs() }, "${System.nanoTime()}.pdf")
        try {
            work(made) { progress = it }
            open.apply(context, made)
            null
        } finally {
            made.delete()
        }
    }

    private fun write(name: String, target: Uri?, inputName: String, type: OperationType, onDone: () -> Unit, work: suspend (File, (Float) -> Unit) -> String) = start {
        val folder = File(context.cacheDir, "tool_output").apply { mkdirs() }
        val made = File(folder, "${System.nanoTime()}.pdf")
        try {
            val said = work(made) { progress = it }
            val (uri, savedAs) = withContext(Dispatchers.IO) {
                if (target != null) {
                    (context.contentResolver.openOutputStream(target) ?: throw IOException("Nowhere to write")).use { out -> made.inputStream().use { it.copyTo(out) } }
                    target to (FileManager.getFileInfo(context, target)?.name ?: name)
                } else {
                    val place = OutputFolderManager.createOutputStream(context, name) ?: throw IOException("Nowhere to write")
                    place.outputStream.use { out -> made.inputStream().use { it.copyTo(out) } }
                    place.outputFile.contentUri to place.outputFile.fileName
                }
            }
            SafUriManager.addRecentFile(context, uri)
            HistoryManager.recordSuccess(context, type, inputFileName = inputName, outputFileUri = uri, outputFileName = savedAs, details = said)
            onDone()
            Outcome(true, said, uri)
        } finally {
            made.delete()
        }
    }

    /** Runs anything else. [work] returns the result, or null if there is nothing to say. */
    fun start(work: suspend () -> Outcome?) {
        if (isBusy) return
        progress = 0f
        scope.launch {
            try {
                outcome = work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("Tool", "It did not work", e)
                val said = when {
                    e is ToolProblem -> e.message.orEmpty()
                    e is InvalidPasswordException || e.cause is InvalidPasswordException -> context.getString(R.string.crop_locked)
                    e is OutOfMemoryError -> context.getString(R.string.tool_too_large)
                    else -> context.getString(R.string.viewer_failed)
                }
                outcome = Outcome(false, said, null)
            } finally {
                progress = null
            }
        }
    }

    fun report(at: Float) {
        if (isBusy) progress = at
    }
}

@Composable
fun rememberToolRun(): ToolRun {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val run = remember { ToolRun(context.applicationContext, scope) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf"), run::placeChosen)
    run.ask = { launcher.safeLaunch(it, context) }
    run.into = LocalOpenPdf.current
    return run
}

/** The one main action of a tool, or how far it is. */
@Composable
fun ToolAction(run: ToolRun, text: String, working: String, enabled: Boolean = true, choosePlace: Boolean = true, onClick: () -> Unit) {
    val progress = run.progress
    val into = LocalOpenPdf.current
    if (progress != null) OperationProgress(progress, working)
    else if (choosePlace && into?.applies == true) ApplyAction(into, enabled, onClick)
    else {
        if (choosePlace) SaveLocationSelector(run.ownPlace, { run.ownPlace = it })
        MainButton(text, onClick, enabled = enabled)
        if (choosePlace) BackToApplying()
    }
}

/** The main action of a tool that changes the PDF in the viewer. */
@Composable
fun ApplyAction(into: OpenPdf, enabled: Boolean, onApply: () -> Unit) {
    Text(
        stringResource(R.string.apply_note), style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
    MainButton(stringResource(R.string.apply), onApply, enabled = enabled)
    com.yourname.pdftoolkit.ui.design.QuietButton(stringResource(R.string.apply_new_file), { into.apart = true }, Modifier.fillMaxWidth())
}

/** Under the button that saves a new file, if the open PDF could be changed instead. */
@Composable
fun BackToApplying() {
    val into = LocalOpenPdf.current ?: return
    if (into.apart && !into.isOther) com.yourname.pdftoolkit.ui.design.QuietButton(stringResource(R.string.apply_instead), { into.apart = false }, Modifier.fillMaxWidth())
}

@Composable
fun ToolOutcome(run: ToolRun, done: String) {
    val outcome = run.outcome ?: return
    ResultDialog(
        isSuccess = outcome.success, title = if (outcome.success) done else stringResource(R.string.tool_did_not_work),
        message = outcome.message, onDismiss = { run.outcome = null }, resultUri = outcome.uri
    )
}

/** What a tool shows before it has a PDF, or when it cannot use the one it has. */
@Composable
fun ToolStart(title: String, onBack: () -> Unit, icon: ImageVector, note: String, picked: PickedPdf, problem: Int? = null) = ToolPage(
    title, onBack,
    bottom = {
        if (picked.file != null && problem == null) OperationProgress(0f, stringResource(R.string.crop_opening))
        else MainButton(stringResource(R.string.action_select_pdf), picked::pick)
    }
) {
    if (problem != null) ToolNote(stringResource(problem), wrong = true)
    else if (picked.file == null) EmptyState(icon, stringResource(R.string.tool_choose_pdf), note)
}

/** Like ToolPage, for contents that scroll by themselves, such as a grid of pages. */
@Composable
fun ToolFrame(title: String, onBack: () -> Unit, bottom: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) =
    CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
        Column(Modifier.fillMaxSize().background(Lightbox.colors.ground).navigationBarsPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            ToolTopBar(title, onBack)
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom
            )
        }
    }
