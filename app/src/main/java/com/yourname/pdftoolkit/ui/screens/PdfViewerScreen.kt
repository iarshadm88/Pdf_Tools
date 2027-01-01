/*
 * Rewritten for the Lightbox redesign. Based on PdfViewerScreen.kt of PDF Toolkit
 * (Apache License 2.0). The page, bars, sheets and dialogs are in ui/viewer.
 */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.picker.rememberPicturePicker
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.ui.components.openInViewer
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.data.StoredDocument
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.components.PageMoves
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.crop.CropPane
import com.yourname.pdftoolkit.ui.crop.CropState
import com.yourname.pdftoolkit.ui.crop.CropWriter
import com.yourname.pdftoolkit.ui.viewer.*
import com.yourname.pdftoolkit.util.PrintUtils
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class PdfReadingMode(val titleRes: Int) {
    VERTICAL(R.string.viewer_mode_scroll),
    HORIZONTAL(R.string.viewer_mode_single),
    DUAL(R.string.viewer_mode_double)
}

private enum class Panel { NONE, PAGES, SHARE, TOOLS, CHAPTERS, CROP }

private sealed interface Dialog {
    object GoToPage : Dialog
    object Mode : Dialog
    object Ink : Dialog
    object Details : Dialog
    data class Link(val address: String) : Dialog
    data class NameChapter(val edit: ChapterEdit) : Dialog
    object ClearAll : Dialog
    object Unsaved : Dialog
    object SaveFirst : Dialog
    object AboutRedact : Dialog
    object Changes : Dialog
    data class WhichPage(val left: Int, val degrees: Int) : Dialog
    data class Note(val page: Int, val x: Float, val y: Float, val index: Int?, val text: String) : Dialog
    data class Text(val page: Int, val x: Float, val y: Float, val existing: PdfTextOverlay?) : Dialog
    data class Stamp(val page: Int, val x: Float, val y: Float, val existing: PdfTextOverlay?) : Dialog
    data class Risk(val title: Int, val text: Int, val go: () -> Unit) : Dialog
    data class MovePages(val pages: Set<Int>) : Dialog
    data class Saved(val result: ViewerOutput.Saved) : Dialog
    class Font(val font: FontFile, val typing: Typing, val kept: Boolean) : Dialog
}

/** The last rotation, so it can be undone from the bar that reports it. */
private data class Turn(val pages: Set<Int>, val degrees: Int)

/**
 * The PDF viewer.
 *
 * @param onLeave closes the viewer: back to the app that opened the PDF, or to the screen
 *   inside this app. The arrow and the back gesture both end up here.
 * @param onOpenTool opens a tool with the PDF as it looks now.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun PdfViewerScreen(
    document: StoredDocument,
    onLeave: () -> Unit,
    onOpenTool: (ToolItem, Uri) -> Unit,
    /** A tool to open as soon as the PDF is there. */
    startTool: String? = null,
    viewModel: PdfViewerViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val output = remember(context) { ViewerOutput(context) }
    val title = document.title

    val uiState by viewModel.uiState.collectAsState()
    val toolState by viewModel.toolState.collectAsState()
    val searchState by viewModel.searchState.collectAsState()
    val saveState by viewModel.saveState.collectAsState()
    val annotationTool by viewModel.selectedAnnotationTool.collectAsState()
    val color by viewModel.selectedColor.collectAsState()
    val annotations by viewModel.annotations.collectAsState()
    val textNotes by viewModel.textNotes.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val canRedo by viewModel.canRedo.collectAsState()
    val highlighterWidth by viewModel.highlighterWidth.collectAsState()
    val markerWidth by viewModel.markerWidth.collectAsState()
    val eraserWidth by viewModel.eraserWidth.collectAsState()
    val chapters by viewModel.chapters.collectAsState()
    val attachments by viewModel.attachments.collectAsState()
    var placesTab by rememberSaveable { mutableStateOf(PlacesTab.CONTENTS) }
    val pageVersions by viewModel.pageVersions.collectAsState()
    val unsaved by viewModel.hasUnsavedChanges.collectAsState()
    val selectedItem by viewModel.selectedItem.collectAsState()
    val editing = remember { TextEditing() }
    LaunchedEffect(annotationTool, toolState) { editing.reset() }
    val isLocked by viewModel.isLocked.collectAsState()
    val isSigned by viewModel.isSigned.collectAsState()

    val prefs = remember(context) { context.getSharedPreferences("pdf_viewer_prefs", Context.MODE_PRIVATE) }
    val pageKey = "last_page_${document.key}"
    var panel by rememberSaveable { mutableStateOf(Panel.NONE) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf(emptySet<Int>()) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var lastTurn by remember { mutableStateOf<Turn?>(null) }
    // What cropping, moving or removing pages did, while it is the last thing that was done.
    var lastChange by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toolState, lastTurn, saveState) { if ((toolState !is PdfTool.None && toolState !is PdfTool.Search) || lastTurn != null || saveState is SaveState.Success) lastChange = null }
    val applied by viewModel.applied.collectAsState()
    val news by viewModel.news.collectAsState()
    LaunchedEffect(news) {
        val said = news ?: return@LaunchedEffect
        lastTurn = null
        lastChange = said
        panel = Panel.NONE
        viewModel.news.value = null
    }
    // The copy that was saved last, until something else happens.
    var saved by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    LaunchedEffect(unsaved, toolState) { if (unsaved || toolState is PdfTool.Edit) saved = null }
    val suggestion by viewModel.suggestion.collectAsState()
    var holding by remember { mutableStateOf(false) }
    val peek = if (holding) remember { Peek(viewModel::originalIndex, viewModel::originalPage) } else null
    var busy by remember { mutableStateOf<Int?>(null) }
    var busyProgress by remember { mutableStateOf<Float?>(null) }
    var leaveAfterSaving by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var signedAccepted by rememberSaveable { mutableStateOf(false) }
    var lockedAccepted by rememberSaveable { mutableStateOf(false) }
    var coveredAccepted by rememberSaveable { mutableStateOf(false) }
    var signingAccepted by rememberSaveable { mutableStateOf(0) }
    var redactExplained by rememberSaveable { mutableStateOf(false) }

    var readingMode by remember {
        mutableStateOf(
            PdfReadingMode.entries.firstOrNull { it.name == prefs.getString("reading_mode", null) } ?: PdfReadingMode.VERTICAL
        )
    }
    var tint by remember { mutableStateOf(PageTint.named(prefs.getString("page_tint", null))) }
    var bookmarks by remember(document.key) { mutableStateOf(Bookmarks.load(context, document.key)) }
    // Bookmarks and the last page belong to the PDF as it was opened, also while its pages are in another order here.
    val origins by viewModel.origins.collectAsState()
    val marked = origins?.let { from -> bookmarks.map(from::indexOf).filter { it >= 0 }.sorted() } ?: bookmarks
    val shortcuts = rememberShortcutAsker()
    // A page that was held to share only that one.
    var shareOnly by remember { mutableStateOf(emptySet<Int>()) }
    var showStrip by remember { mutableStateOf(prefs.getBoolean("page_strip", true)) }
    fun toggleBookmark(index: Int) {
        bookmarks = Bookmarks.toggled(bookmarks, origins?.getOrNull(index) ?: index)
        Bookmarks.save(context, document.key, bookmarks)
    }
    var keepScreenOn by remember { mutableStateOf(prefs.getBoolean("keep_screen_on", false)) }
    val view = LocalView.current
    DisposableEffect(keepScreenOn, view) {
        val before = view.keepScreenOn
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = before }
    }

    // region Position on the page

    val zoom = remember { ViewerZoom() }

    val pageCount = (uiState as? PdfViewerUiState.Loaded)?.totalPages ?: 0
    val listState = rememberLazyListState()
    val pagerState = rememberPagerState(pageCount = {
        (if (readingMode == PdfReadingMode.DUAL) (pageCount + 1) / 2 else pageCount).coerceAtLeast(1)
    })
    val page by remember(readingMode, pageCount) {
        derivedStateOf {
            when (readingMode) {
                PdfReadingMode.VERTICAL -> visiblePage(listState, zoom) + 1
                PdfReadingMode.HORIZONTAL -> pagerState.currentPage + 1
                PdfReadingMode.DUAL -> pagerState.currentPage * 2 + 1
            }.coerceIn(1, pageCount.coerceAtLeast(1))
        }
    }

    suspend fun goTo(index: Int, animate: Boolean) {
        val target = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        when (readingMode) {
            PdfReadingMode.VERTICAL -> {
                if (animate) listState.animateScrollToItem(target) else listState.scrollToItem(target)
                // Zoomed in, only part of the list's viewport is on screen: bring the page's top into it.
                val info = listState.layoutInfo
                val top = info.beforeContentPadding.toFloat()
                info.visibleItemsInfo.firstOrNull { it.index == target }?.let { zoom.showAt(it.offset + top, top) }
            }
            else -> (if (readingMode == PdfReadingMode.DUAL) target / 2 else target).let {
                if (animate) pagerState.animateScrollToPage(it) else pagerState.scrollToPage(it)
            }
        }
    }

    // Where one was reading before jumping away, from 1. Shown for a while as a way back.
    var cameFrom by rememberSaveable { mutableStateOf<Int?>(null) }
    var jumps by remember { mutableIntStateOf(0) }
    LaunchedEffect(cameFrom, jumps) {
        if (cameFrom != null) {
            delay(12_000)
            cameFrom = null
        }
    }

    /** Several jumps in a row are one search for a place, so the first starting point stays. */
    fun leavingPage() {
        if (cameFrom == null) cameFrom = page
        jumps++
    }

    /** [target] counts from 1. */
    fun jumpTo(target: Int) {
        if (kotlin.math.abs(target - page) > 2) leavingPage()
        scope.launch { goTo(target - 1, animate = false) }
    }

    var seeking by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun seek(at: Float) {
        viewModel.skimming()
        jumps++
        seeking?.cancel()
        seeking = scope.launch {
            val index = at.toInt().coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            if (readingMode != PdfReadingMode.VERTICAL) goTo(kotlin.math.round(at).toInt(), animate = false)
            else {
                val height = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
                listState.scrollToItem(index, ((at - index) * height).toInt())
            }
        }
    }

    val currentPageCount by rememberUpdatedState(pageCount)
    val turnTo by rememberUpdatedState<(Int) -> Unit>({ index -> scope.launch { if (page != index + 1) goTo(index, animate = false) } })
    val reader = remember {
        ReadAloud(
            context, scope, { currentPageCount },
            textOf = { index -> viewModel.getPageText(index)?.chars.orEmpty().joinToString("") { it.text } },
            onPage = { turnTo(it) },
            onEnd = { end ->
                val said = when (end) {
                    ReadAloud.End.FINISHED -> null
                    ReadAloud.End.NO_TEXT -> R.string.viewer_read_no_text
                    ReadAloud.End.NO_VOICE -> R.string.viewer_read_no_voice
                }
                if (said != null) Toast.makeText(context, said, Toast.LENGTH_LONG).show()
            }
        )
    }
    DisposableEffect(reader) { onDispose { reader.stop() } }
    val readingAloud = reader.state != ReadAloud.State.OFF

    LaunchedEffect(document) {
        viewModel.open(context, document, savedPage = prefs.getInt(pageKey, 0))
    }
    // On first opening, go to the page read last. Coming back from a tool, the list still knows.
    var positioned by rememberSaveable(document.key) { mutableStateOf(false) }
    LaunchedEffect(pageCount) {
        if (pageCount > 0 && !positioned) {
            goTo(prefs.getInt(pageKey, 0), animate = false)
            positioned = true
        }
    }
    LaunchedEffect(pageCount, readingMode, positioned) {
        if (pageCount > 0 && positioned) snapshotFlow { page }.distinctUntilChanged().collect {
            viewModel.updateCurrentPage(it - 1)
            prefs.edit().putInt(pageKey, viewModel.origins.value?.getOrNull(it - 1) ?: (it - 1)).apply()
        }
    }
    LaunchedEffect(searchState.currentMatchIndex, searchState.matches) {
        searchState.matches.getOrNull(searchState.currentMatchIndex)?.let { goTo(it.pageIndex, animate = true) }
    }

    val scrollHidesControls = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (viewModel.toolState.value is PdfTool.None && zoom.scale <= 1f && source == NestedScrollSource.Drag) {
                    if (available.y < -10f) showControls = false else if (available.y > 10f) showControls = true
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(toolState, readingAloud) { showControls = true }

    // endregion

    // region Getting the PDF out

    fun failed(e: Throwable) {
        android.util.Log.e("PdfViewer", "Could not finish", e)
        Toast.makeText(context, R.string.viewer_failed, Toast.LENGTH_LONG).show()
    }

    /** Runs [work] with the PDF as it looks now: rotations, drawings and all. */
    fun withCurrentPdf(work: suspend (File) -> Unit) {
        if (busy != null) return
        busy = R.string.viewer_preparing
        busyProgress = null
        scope.launch {
            try {
                work(viewModel.currentFile(context) { busyProgress = it })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed(e)
            } finally {
                busy = null
            }
        }
    }

    /** Asks once before anything that breaks a signature or drops a password. */
    fun afterWarnings(changes: Boolean, drops: Boolean, go: () -> Unit) {
        when {
            changes && isSigned && !signedAccepted -> dialog = Dialog.Risk(
                R.string.viewer_signed_title, R.string.viewer_signed_explanation
            ) { signedAccepted = true; afterWarnings(changes, drops, go) }
            drops && isLocked && !lockedAccepted -> dialog = Dialog.Risk(
                R.string.viewer_locked_title, R.string.viewer_locked_explanation
            ) { lockedAccepted = true; afterWarnings(changes, drops, go) }
            else -> go()
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) viewModel.saveCopy(context, uri) else leaveAfterSaving = false
    }
    fun saveCopy(thenLeave: Boolean = false) = afterWarnings(changes = true, drops = true) {
        leaveAfterSaving = thenLeave
        saveLauncher.safeLaunch("$title.pdf", context)
    }
    LaunchedEffect(saveState) {
        when (val state = saveState) {
            is SaveState.Success -> {
                SafUriManager.addRecentFile(context, state.uri)
                val name = withContext(Dispatchers.IO) { OpenDocumentStore.queryName(context, state.uri) } ?: "$title.pdf"
                lastTurn = null
                if (leaveAfterSaving) {
                    Toast.makeText(context, context.getString(R.string.saved_as, name), Toast.LENGTH_SHORT).show()
                    viewModel.clearSaveState()
                    onLeave()
                } else {
                    saved = name to state.uri
                    viewModel.clearSaveState()
                }
            }
            is SaveState.Error -> {
                leaveAfterSaving = false
                Toast.makeText(context, R.string.viewer_failed, Toast.LENGTH_LONG).show()
                viewModel.clearSaveState()
            }
            else -> Unit
        }
    }

    fun shareFile(name: String) {
        fun share() = withCurrentPdf { file ->
            panel = Panel.NONE
            output.share(output.shareable(file, name), name)
        }
        when {
            // Untouched: the other person gets the very same file, password and signature included.
            viewModel.isUntouched() -> scope.launch {
                panel = Panel.NONE
                try {
                    output.share(output.shareable(document.file, name), name)
                } catch (e: java.io.IOException) {
                    failed(e)
                }
            }
            else -> afterWarnings(changes = true, drops = true) { share() }
        }
    }

    fun sharePages(pages: List<Int>, name: String) = afterWarnings(changes = true, drops = true) {
        withCurrentPdf { file ->
            val uri = output.shareablePages(file, pages, name) { busyProgress = it }
            panel = Panel.NONE
            output.share(uri, name)
        }
    }

    var filing by remember { mutableStateOf<Attachment?>(null) }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = filing
        filing = null
        if (uri != null && file != null) scope.launch {
            val copy = OpenDocumentStore.newAnyFile(context, file.name)
            try {
                viewModel.saveAttachment(file, copy)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri)).use { out -> copy.inputStream().use { it.copyTo(out) } }
                }
                Toast.makeText(context, R.string.viewer_file_saved, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
            } finally {
                copy.parentFile?.deleteRecursively()
            }
        }
    }
    fun attachment(file: Attachment, action: FileAction) {
        if (action == FileAction.SAVE) {
            filing = file
            fileLauncher.safeLaunch(file.name, context)
            return
        }
        scope.launch {
            try {
                val copy = OpenDocumentStore.newAnyFile(context, file.name)
                viewModel.saveAttachment(file, copy)
                val uri = OpenDocumentStore.uriFor(context, copy)
                if (action == FileAction.SHARE) output.share(uri, file.name, file.type)
                else if (!output.openWith(uri, file.type)) Toast.makeText(context, R.string.pdf_no_app_found, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
            }
        }
    }

    fun changeChapters(change: ChapterChange, said: Int) = afterWarnings(changes = true, drops = false) {
        if (busy == null) {
            busy = R.string.viewer_preparing
            busyProgress = null
            scope.launch {
                try {
                    // The menu closes first: its line may be about to go.
                    delay(200)
                    viewModel.changeChapters(context, change)
                    lastTurn = null
                    lastChange = context.getString(said)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failed(e)
                } finally {
                    busy = null
                }
            }
        }
    }

    fun editText() {
        panel = Panel.NONE
        afterWarnings(changes = true, drops = false) { viewModel.setAnnotationTool(AnnotationTool.EDIT_TEXT) }
    }

    fun openTool(tool: ToolItem) {
        ViewerTools.remember(context, tool.id)
        if (tool.id == "edit_text") {
            editText()
            return
        }
        if (tool.id == "redact" || tool.id == "annotate") {
            panel = Panel.NONE
            afterWarnings(changes = true, drops = false) { if (tool.id == "redact") viewModel.setAnnotationTool(AnnotationTool.REDACT) else viewModel.setTool(PdfTool.Edit) }
            return
        }
        if (tool.id == "crop_pdf" && viewModel.canCropHere()) {
            // Right here, on the page that is being read.
            afterWarnings(changes = true, drops = false) { panel = Panel.CROP }
            return
        }
        if (tool.id == "unlock") {
            // Unlock needs the protected original; every other tool gets a version it can read.
            onOpenTool(tool, document.uri)
            return
        }
        if (tool.id == "unwatermark" && !coveredAccepted && viewModel.hasCoveredPages()) {
            dialog = Dialog.Risk(R.string.covered_title, R.string.covered_text) { coveredAccepted = true; openTool(tool) }
            return
        }
        // Asked once for each time it was signed.
        val signings = applied.count { it == context.getString(R.string.done_sign) }
        if (tool.id !in ViewerTools.readOnly && tool.id != "lock" && signings > signingAccepted) {
            dialog = Dialog.Risk(R.string.signed_here_title, R.string.signed_here_text) { signingAccepted = signings; openTool(tool) }
            return
        }
        afterWarnings(changes = tool.id !in ViewerTools.readOnly, drops = tool.id !in ViewerTools.readOnly && tool.id != "lock") {
            withCurrentPdf { withContext(Dispatchers.Main) { onOpenTool(tool, OpenDocumentStore.uriFor(context, it)) } }
        }
    }

    var startedWithTool by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState is PdfViewerUiState.Loaded) {
        if (startTool != null && !startedWithTool && uiState is PdfViewerUiState.Loaded) {
            startedWithTool = true
            (ViewerTools.byId()[startTool] ?: ViewerTools.searchOnly.find { it.id == startTool })?.let { openTool(it) }
        }
    }
    // endregion

    // region Rotating

    // What the PDF holds changes only with its pages. What was drawn here since comes on top.
    var inPdf by remember { mutableStateOf(emptyList<PageMark>()) }
    LaunchedEffect(document.key, pageCount, origins) {
        if (pageCount == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        inPdf = try { viewModel.marksInPdf() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    val signs = remember(marked, inPdf, annotations, textNotes) { PageSigns.of(marked, inPdf + MarksList.drawn(annotations) { 1.4f } + MarksList.notes(textNotes)) }

    fun rotate(pages: Set<Int>, degrees: Int, remember: Boolean = true) {
        if (viewModel.mustSaveBeforeRotating(pages)) {
            dialog = Dialog.SaveFirst
            return
        }
        afterWarnings(changes = true, drops = false) {
            scope.launch {
                viewModel.rotatePages(pages, degrees)
                lastTurn = if (remember) Turn(pages, degrees) else null
            }
        }
    }

    fun rotateCurrent(degrees: Int) {
        val left = page - 1
        if (readingMode == PdfReadingMode.DUAL && left + 1 < pageCount) dialog = Dialog.WhichPage(left, degrees)
        else rotate(setOf(left), degrees)
    }

    /** Shows the pages in another order, or without some, and says so with a way back. */
    suspend fun arrange(order: List<Int>, said: String) {
        if (busy != null) return
        busy = R.string.viewer_arranging
        busyProgress = null
        try {
            viewModel.arrangePages(context, order)
            val pages = selection
            selection = order.indices.filter { order[it] in pages }.toSet()
            lastTurn = null
            lastChange = said
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed(e)
        } finally {
            busy = null
        }
    }

    fun movedText(pages: Set<Int>) =
        context.resources.getQuantityString(R.plurals.viewer_pages_moved, pages.size, PageRanges.format(pages.map { it + 1 }))

    // endregion

    val layers = ViewerLayers(
        isSaving = saveState is SaveState.Saving || busy != null,
        isPanelOpen = panel != Panel.NONE,
        isSelectingPages = panel == Panel.PAGES && selecting,
        isSearching = toolState is PdfTool.Search,
        isReadingAloud = readingAloud,
        isAnnotating = toolState is PdfTool.Edit,
        isItemSelected = selectedItem != null || editing.pick != null || editing.typing != null,
        hasUnsavedChanges = unsaved
    )

    fun back() {
        when (nextBackStep(layers)) {
            ViewerBackStep.WAIT -> Unit
            ViewerBackStep.STOP_SELECTING -> { selecting = false; selection = emptySet() }
            // Sharing a selection was opened from the page grid, so that is what it returns to.
            ViewerBackStep.CLOSE_PANEL -> panel = if (panel == Panel.SHARE && selecting) Panel.PAGES else Panel.NONE
            ViewerBackStep.CLOSE_SEARCH -> { viewModel.clearSearch(); viewModel.setTool(PdfTool.None) }
            ViewerBackStep.STOP_READING -> reader.stop()
            ViewerBackStep.LET_GO -> { viewModel.selectItem(null); editing.letGo() }
            ViewerBackStep.STOP_ANNOTATING -> viewModel.setTool(PdfTool.None)
            ViewerBackStep.ASK_TO_SAVE -> dialog = Dialog.Unsaved
            ViewerBackStep.LEAVE -> onLeave()
        }
    }
    // While nothing is open, the system handles back itself: that keeps the preview of the other app.
    BackHandler(enabled = nextBackStep(layers) != ViewerBackStep.LEAVE) { back() }

    fun openItem(item: PlacedItem) {
        if (item is PdfTextOverlay) dialog =
            if (item.isStamp) Dialog.Stamp(item.pageIndex, item.x, item.y, item) else Dialog.Text(item.pageIndex, item.x, item.y, item)
    }

    /** Puts other words into the PDF. [typed] stays in sight meanwhile, and also if it does not work out. */
    fun changeText(at: Int, changes: List<LineChange>, more: List<String>, hold: Hold?, typed: Typing?) {
        if (busy != null) return
        busy = R.string.viewer_edit_text_busy
        busyProgress = null
        typed?.finished = true
        scope.launch {
            try {
                viewModel.rewriteText(context, at, changes, more, hold)
                editing.choose(null, emptyList())
                // If the page never comes, for want of memory say, the words must not stay for good.
                if (typed != null) scope.launch { delay(5000); if (editing.typing === typed) editing.typing = null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                typed?.finished = false
                val reason = (e as? CannotEditException)?.reason
                if (reason == null) android.util.Log.w("PdfViewer", "A line could not be changed", e)
                Toast.makeText(
                    context,
                    when (reason) {
                        CannotEditException.Reason.SCRIPT -> context.getString(R.string.viewer_edit_text_script)
                        CannotEditException.Reason.LETTER -> context.getString(R.string.viewer_edit_text_letter, (e as CannotEditException).letter)
                        CannotEditException.Reason.NO_ROOM -> context.getString(R.string.viewer_typing_no_room)
                        else -> context.getString(R.string.viewer_edit_text_failed)
                    },
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                busy = null
            }
        }
    }

    fun startTyping(caret: Int?) {
        val pick = editing.pick ?: return
        val rows = editing.rows
        if (busy != null || rows.isEmpty()) return
        scope.launch {
            val first = rows.first()
            val look = viewModel.typingLook(context, pick.page, first.line.number, first.from, first.to)
            if (editing.pick != pick) return@launch
            if (look == null) Toast.makeText(context, R.string.viewer_edit_text_failed, Toast.LENGTH_LONG).show()
            else editing.typing = Typing(pick.page, rows, look, caret, pageVersions[pick.page] ?: 0).apply { useOwnFont(context) }
        }
    }

    // A font file for text whose font the PDF only names. Android's own picker: fonts are not in Folix's list.
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val typing = editing.typing
        if (uri != null && typing != null) scope.launch {
            try {
                dialog = Dialog.Font(OwnFonts.bringIn(context, uri), typing, kept = false)
            } catch (e: FontFile.CannotUse) {
                Toast.makeText(
                    context,
                    when (e.problem) {
                        FontFile.Problem.UNREADABLE -> R.string.viewer_font_unreadable
                        FontFile.Problem.COLLECTION -> R.string.viewer_font_collection
                        FontFile.Problem.OUTLINES -> R.string.viewer_font_outlines
                        FontFile.Problem.FORBIDDEN -> R.string.viewer_font_forbidden
                    },
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun changeFont(typing: Typing) {
        val kept = OwnFonts.fileOf(context, typing.look.font.name)
        if (kept == null) fontPicker.safeLaunch(arrayOf("*/*"), context)
        else scope.launch {
            try {
                dialog = Dialog.Font(withContext(Dispatchers.IO) { FontFile.read(kept) }, typing, kept = true)
            } catch (e: FontFile.CannotUse) {
                OwnFonts.remove(context, typing.look.font.name)
                typing.useOwnFont(context)
            }
        }
    }

    fun finishTyping() {
        val typing = editing.typing ?: return
        if (typing.finished || busy != null) return
        if (!typing.changed) editing.typing = null
        else if (typing.fit < LineEditor.NARROWEST) Toast.makeText(context, R.string.viewer_typing_no_room, Toast.LENGTH_LONG).show()
        else typing.changes().let { (changes, more) -> changeText(typing.page, changes, more, typing.hold, typing) }
    }
    SideEffect {
        editing.onType = ::startTyping
        editing.onDone = ::finishTyping
        editing.onNothing = { Toast.makeText(context, R.string.viewer_edit_text_none, Toast.LENGTH_LONG).show() }
    }

    var pickPage by remember { mutableIntStateOf(-1) }
    var pickAt by remember { mutableStateOf(Offset.Zero) }
    val picturePicker = rememberPicturePicker { uri ->
        if (uri != null && pickPage >= 0) viewModel.placePicture(context, pickPage, pickAt, uri)
    }

    var selectedPage by remember { mutableIntStateOf(-1) }
    var selectedFrom by remember { mutableIntStateOf(-1) }
    var selectedTo by remember { mutableIntStateOf(-1) }
    LaunchedEffect(toolState, annotationTool, pageVersions) { selectedPage = -1; selectedFrom = -1; selectedTo = -1 }
    var stroke by remember { mutableStateOf(emptyList<Offset>()) }
    var strokePage by remember { mutableIntStateOf(-1) }

    LaunchedEffect(annotationTool) {
        if (annotationTool == AnnotationTool.REDACT && !redactExplained) {
            redactExplained = true
            dialog = Dialog.AboutRedact
        }
    }

    CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink, LocalPageTint provides tint, LocalPeek provides peek) { Box(
        Modifier.fillMaxSize().background(Lightbox.colors.ground).nestedScroll(scrollHidesControls).testTag("PdfViewer")
    ) {
        when (val state = uiState) {
            is PdfViewerUiState.Loaded -> ViewerPager(
                totalPages = state.totalPages,
                readingMode = readingMode,
                pagerState = pagerState,
                loadPage = viewModel::loadPage,
                onReleasePage = viewModel::releasePage,
                zoom = zoom,
                listState = listState,
                onNavigateToPage = { jumpTo(it + 1) },
                onOpenAddress = { dialog = Dialog.Link(it) },
                isEditMode = toolState is PdfTool.Edit,
                selectedTool = annotationTool,
                selectedColor = color,
                annotations = annotations,
                currentStroke = stroke,
                onCurrentStrokeChange = { stroke = it },
                onAddAnnotation = { viewModel.addAnnotation(it); stroke = emptyList() },
                currentDrawingPageIndex = strokePage,
                onDrawingPageIndexChange = { strokePage = it },
                searchState = searchState,
                highlighterWidth = highlighterWidth,
                markerWidth = markerWidth,
                eraserWidth = eraserWidth,
                textNotes = textNotes,
                onAddNoteTap = { index, x, y -> dialog = Dialog.Note(index, x, y, null, "") },
                onEditNoteTap = { index, note, text -> dialog = Dialog.Note(index, 0f, 0f, note, text) },
                onAddTextTap = { index, x, y ->
                    dialog = if (annotationTool == AnnotationTool.STAMP) Dialog.Stamp(index, x, y, null) else Dialog.Text(index, x, y, null)
                },
                onAddImageTap = { index, x, y ->
                    pickPage = index
                    pickAt = Offset(x, y)
                    picturePicker.safeLaunch(arrayOf("image/*"), context)
                },
                onOpenItem = ::openItem,
                editing = editing,
                selectPageIndex = selectedPage,
                selectStartCharIndex = selectedFrom,
                selectEndCharIndex = selectedTo,
                onSelectionChange = { index, from, to -> selectedPage = index; selectedFrom = from; selectedTo = to },
                viewModel = viewModel,
                pageVersions = pageVersions,
                bookmarks = marked,
                contentPadding = WindowInsets.systemBars.asPaddingValues().let {
                    PaddingValues(top = it.calculateTopPadding() + 66.dp, bottom = it.calculateBottomPadding() + 170.dp)
                },
                onTap = { if (toolState is PdfTool.None) showControls = !showControls }
            )
            is PdfViewerUiState.Error -> ViewerMessage(
                stringResource(R.string.viewer_open_failed_title), stringResource(R.string.viewer_open_failed_broken),
                stringResource(R.string.action_go_back), onLeave
            )
            is PdfViewerUiState.PasswordRequired -> PasswordDialog(
                state.isIncorrect, onOpen = { viewModel.unlock(context, it) }, onCancel = onLeave
            )
            else -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Lightbox.colors.accentLine)
        }

        if (pageCount >= LONG_DOCUMENT) Scoped {
            // Stays a moment after scrolling, so that there is time to reach for it.
            var recent by remember { mutableStateOf(false) }
            LaunchedEffect(listState, pagerState) {
                snapshotFlow { listState.isScrollInProgress || pagerState.isScrollInProgress }.collectLatest { moving ->
                    if (moving) recent = true else { delay(1800); recent = false }
                }
            }
            PageScroller(
                (showControls || recent) && toolState !is PdfTool.Edit, page, pageCount, chapters,
                place = {
                    when (readingMode) {
                        PdfReadingMode.VERTICAL -> placeInList(listState, zoom, pageCount)
                        PdfReadingMode.HORIZONTAL -> placeInPager(pagerState, 1)
                        PdfReadingMode.DUAL -> placeInPager(pagerState, 2)
                    }
                },
                onStart = ::leavingPage, onSeek = ::seek,
                modifier = Modifier.systemBarsPadding().padding(top = 74.dp, bottom = 168.dp)
            )
        }
        Scoped {
            val from = cameFrom
            AnimatedVisibility(
                from != null && from != page && toolState !is PdfTool.Edit,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(bottom = if (showControls && toolState !is PdfTool.Search) 160.dp else 16.dp),
                enter = fadeIn(tween(LightboxMotion.SHEET)), exit = fadeOut(tween(LightboxMotion.QUICK))
            ) {
                // Keeps its words while it fades.
                val shown = remember { from ?: 1 }
                BackToPage(shown, { cameFrom = null; scope.launch { goTo(shown - 1, animate = false) } }, { cameFrom = null })
            }
        }

        // Each in its own scope, so that bars and page numbers never redraw the pages.
        Scoped {
        AnimatedVisibility(
            showControls && uiState !is PdfViewerUiState.Error, Modifier.align(Alignment.TopCenter),
            enter = fadeIn(tween(LightboxMotion.QUICK)) + slideInVertically(tween(LightboxMotion.SHEET)) { -it },
            exit = fadeOut(tween(LightboxMotion.QUICK)) + slideOutVertically(tween(LightboxMotion.SHEET)) { -it }
        ) {
            Box(Modifier.statusBarsPadding().widthIn(max = 760.dp)) {
                if (toolState is PdfTool.Search) ViewerSearchBar(
                    searchState, viewModel::search, viewModel::prevMatch, viewModel::nextMatch, ::back
                ) else ViewerTopBar(
                    title, page, pageCount,
                    onBack = ::back,
                    onGoToPage = { if (chapters.isEmpty() && marked.isEmpty()) dialog = Dialog.GoToPage else { placesTab = PlacesTab.CONTENTS; panel = Panel.CHAPTERS } },
                    onSearch = { viewModel.setTool(PdfTool.Search) },
                    menu = { dismiss ->
                        @Composable
                        fun item(text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector?, action: () -> Unit) = DropdownMenuItem(
                            text = { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge) },
                            onClick = { dismiss(); action() },
                            trailingIcon = icon?.let { { Icon(it, null) } }
                        )
                        if (unsaved) item(R.string.viewer_save_copy, LightboxIcons.Save) { saveCopy() }
                        if (applied.isNotEmpty()) item(R.string.applied_title, LightboxIcons.ListRows) { dialog = Dialog.Changes }
                        if (pageCount > 0) {
                            val isMarked = page - 1 in marked
                            item(
                                if (isMarked) R.string.viewer_bookmark_remove else R.string.viewer_bookmark_add,
                                if (isMarked) LightboxIcons.Bookmarked else LightboxIcons.Bookmark
                            ) { toggleBookmark(page - 1) }
                            item(R.string.viewer_places, LightboxIcons.ListRows) { placesTab = PlacesTab.CONTENTS; panel = Panel.CHAPTERS }
                            item(R.string.viewer_marks_all, LightboxIcons.Highlighter) { placesTab = PlacesTab.MARKS; panel = Panel.CHAPTERS }
                            if (attachments.isNotEmpty()) item(R.string.viewer_files, LightboxIcons.Folder) { placesTab = PlacesTab.FILES; panel = Panel.CHAPTERS }
                            if (!readingAloud) item(R.string.viewer_read_aloud, LightboxIcons.Speak) {
                                viewModel.setTool(PdfTool.None)
                                reader.start(page - 1)
                            }
                        }
                        item(R.string.shortcut_menu, LightboxIcons.Phone) { shortcuts.ask(document.uri, document.file.name) }
                        item(R.string.pdf_print, LightboxIcons.Print) {
                            withCurrentPdf { PrintUtils.printPdf(context, OpenDocumentStore.uriFor(context, it), title) }
                        }
                        item(R.string.pdf_open_with, LightboxIcons.Extract) {
                            withCurrentPdf {
                                if (!output.openWith(output.shareable(it, "$title.pdf"))) {
                                    Toast.makeText(context, R.string.pdf_no_app_found, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        item(R.string.viewer_reading_mode, LightboxIcons.Pages) { dialog = Dialog.Mode }
                        if (pageCount > 1) item(R.string.viewer_strip, if (showStrip) LightboxIcons.Check else null) {
                            showStrip = !showStrip
                            prefs.edit().putBoolean("page_strip", showStrip).apply()
                        }
                        item(R.string.viewer_keep_on, if (keepScreenOn) LightboxIcons.Check else null) {
                            keepScreenOn = !keepScreenOn
                            prefs.edit().putBoolean("keep_screen_on", keepScreenOn).apply()
                        }
                        if (zoom.scale > 1.01f) item(R.string.pdf_reset_zoom, null) { zoom.reset() }
                        if (annotations.isNotEmpty() || textNotes.isNotEmpty()) {
                            item(R.string.pdf_clear_all_annotations, LightboxIcons.Delete) { dialog = Dialog.ClearAll }
                        }
                        item(R.string.viewer_details, LightboxIcons.Info) { dialog = Dialog.Details }
                    }
                )
            }
        }

        }
        Scoped {
        AnimatedVisibility(
            showControls && uiState !is PdfViewerUiState.Error && pageCount > 0 && toolState !is PdfTool.Search, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(LightboxMotion.QUICK)) + slideInVertically(tween(LightboxMotion.SHEET)) { it },
            exit = fadeOut(tween(LightboxMotion.QUICK)) + slideOutVertically(tween(LightboxMotion.SHEET)) { it }
        ) {
            Column(Modifier.navigationBarsPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                val typing = editing.typing
                if (typing != null) TypingBar(typing, onFont = { changeFont(typing) }, onDone = ::finishTyping, onCancel = { editing.typing = null })
                else if (editing.pick != null) PickBar(
                    onEdit = { startTyping(editing.pick?.caret) },
                    onDelete = { editing.pick?.let { changeText(it.page, Typing.without(editing.rows), emptyList(), null, null) } },
                    onCancel = { editing.letGo() }
                )
                else if (toolState is PdfTool.Edit) {
                    val width = when (annotationTool) {
                        AnnotationTool.HIGHLIGHTER -> highlighterWidth
                        AnnotationTool.MARKER, AnnotationTool.RECTANGLE, AnnotationTool.CIRCLE, AnnotationTool.ARROW -> markerWidth
                        AnnotationTool.ERASER -> eraserWidth
                        else -> null
                    }
                    Row(
                        Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
                    ) {
                        if (unsaved) FloatingSurface(shape = CircleShape) {
                            QuietButton(stringResource(R.string.viewer_save_copy), { saveCopy() }, Modifier.padding(horizontal = 8.dp))
                        }
                        FloatingSurface(shape = CircleShape) {
                            QuietButton(stringResource(R.string.action_done), ::back, Modifier.padding(horizontal = 8.dp))
                        }
                    }
                    val item = selectedItem
                    if (item != null) ItemBar(
                        canUndo, canRedo, viewModel::undoAnnotation, viewModel::redoAnnotation,
                        onEdit = if (viewModel.itemById(item) is PdfTextOverlay) { { viewModel.itemById(item)?.let { openItem(it) } ?: Unit } } else null,
                        onScale = { by -> viewModel.adjustItem(item) { it, size -> it.placed(size, it.box(size).middle, scale = by) } },
                        onTurn = { by -> viewModel.adjustItem(item) { it, size -> it.placed(size, it.box(size).middle, turn = it.turn + by) } },
                        onDuplicate = { viewModel.duplicateItem(item) },
                        onDelete = { viewModel.changeItem(viewModel.itemById(item), null) }
                    ) else if (annotationTool == AnnotationTool.EDIT_TEXT) EditTextBar(
                        canUndo, canRedo, viewModel::undoAnnotation, viewModel::redoAnnotation
                    ) else AnnotateBar(
                        annotationTool, color, width,
                        if (annotationTool == AnnotationTool.MARKER || annotationTool in SHAPES) 2f..28f else 5f..50f,
                        onTool = { tool ->
                            // Yellow is right for highlighting and hardly visible as a thin line.
                            val line = tool in SHAPES || tool in TEXT_LINES
                            if (line && color == HighlighterYellow) viewModel.setColor(LineRed)
                            if (tool == AnnotationTool.HIGHLIGHTER && color == LineRed) viewModel.setColor(HighlighterYellow)
                            viewModel.setAnnotationTool(tool)
                        },
                        onColor = { dialog = Dialog.Ink },
                        onWidth = {
                            when (annotationTool) {
                                AnnotationTool.HIGHLIGHTER -> viewModel.setHighlighterWidth(it)
                                AnnotationTool.MARKER, AnnotationTool.RECTANGLE, AnnotationTool.CIRCLE, AnnotationTool.ARROW ->
                                    viewModel.setMarkerWidth(it)
                                else -> viewModel.setEraserWidth(it)
                            }
                        },
                        canUndo, canRedo, viewModel::undoAnnotation, viewModel::redoAnnotation
                    )
                } else if (readingAloud) ReadAloudBar(reader, page, pageCount) { reader.stop() }
                else {
                val turned = lastTurn
                val isQuiet = panel == Panel.NONE && lastChange == null && lastTurn == null
                val pill = isQuiet && unsaved
                val done = saved
                val idea = suggestion
                if (unsaved && !pill && panel == Panel.NONE) PeekButton(holding, { holding = it }, Modifier.align(Alignment.End).padding(horizontal = 12.dp, vertical = 8.dp))
                if (done != null && isQuiet && !unsaved) SavedBar(
                    done.first, onOpen = { openInViewer(context, done.second) },
                    onShare = { scope.launch { try { output.share(output.shareable(done.second, done.first), done.first) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) } } },
                    onFolder = remember(done) { Folders.intent(context, done.second) }?.let { there -> {
                        if (!Folders.show(context, there)) Toast.makeText(context, R.string.saved_folder_failed, Toast.LENGTH_LONG).show()
                    } },
                    onDismiss = { saved = null }, Modifier.widthIn(max = 640.dp).padding(horizontal = 12.dp)
                )
                else if (idea != null && isQuiet && !unsaved && applied.isEmpty()) SuggestionBar(
                    idea, FileManager.formatFileSize(document.file.length()),
                    onUse = { viewModel.settleSuggestion(context, refused = false); ViewerTools.byId()[idea.tool]?.let(::openTool) },
                    onDismiss = { viewModel.settleSuggestion(context, refused = true) }, Modifier.widthIn(max = 640.dp).padding(horizontal = 12.dp)
                )
                if (turned != null && lastChange == null && panel == Panel.NONE) ChangeBar(
                    stringResource(if (turned.pages.size == 1) R.string.viewer_page_rotated else R.string.viewer_pages_rotated, PageRanges.format(turned.pages.map { it + 1 })),
                    onUndo = { rotate(turned.pages, -turned.degrees, remember = false) }, onSave = { saveCopy() }, Modifier.widthIn(max = 640.dp).padding(horizontal = 12.dp)
                )
                val cropped = lastChange
                if (cropped != null && panel == Panel.NONE) ChangeBar(
                    cropped, onUndo = { lastChange = null; viewModel.undoAnnotation() }, onSave = { saveCopy() },
                    Modifier.widthIn(max = 640.dp).padding(horizontal = 12.dp)
                )
                // Always in sight, so that nobody forgets to save.
                if (pill) FlowRow(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp)) { FloatingSurface(shape = CircleShape) {
                    Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (applied.isNotEmpty()) QuietButton(context.resources.getQuantityString(R.plurals.applied_count, applied.size, applied.size), { dialog = Dialog.Changes })
                        QuietButton(stringResource(R.string.viewer_save_copy), { saveCopy() })
                    }
                }
                PeekButton(holding, { holding = it }) }
                ViewerBottomBar(
                    page, pageCount, pageVersions, viewModel::loadThumbnail,
                    onPage = { jumpTo(it + 1) },
                    onPages = { selecting = false; selection = emptySet(); panel = Panel.PAGES },
                    onAnnotate = { afterWarnings(changes = true, drops = false) { viewModel.setTool(PdfTool.Edit) } },
                    onShare = { selecting = false; selection = emptySet(); shareOnly = emptySet(); panel = Panel.SHARE },
                    onTools = { panel = Panel.TOOLS },
                    showStrip = showStrip, signs = signs,
                    onAct = { index, act ->
                        when (act) {
                            PageAct.LEFT -> rotate(setOf(index), 270)
                            PageAct.RIGHT -> rotate(setOf(index), 90)
                            PageAct.BOOKMARK -> toggleBookmark(index)
                            PageAct.SHARE -> { selecting = false; selection = emptySet(); shareOnly = setOf(index); panel = Panel.SHARE }
                            PageAct.DELETE -> afterWarnings(changes = true, drops = false) {
                                scope.launch { arrange((0 until pageCount) - index, context.resources.getQuantityString(R.plurals.viewer_pages_removed, 1, "${index + 1}")) }
                            }
                        }
                    }
                )
                }
            }
        }

        }
        if (pageCount > 0) Scoped {
            val turn = lastTurn
            ViewerPagesPanel(
                visible = panel == Panel.PAGES || (panel == Panel.SHARE && selecting),
                page = page, pageCount = pageCount, pageVersions = pageVersions,
                loadThumbnail = viewModel::loadThumbnail,
                ids = origins ?: (0 until pageCount).toList(),
                selecting = selecting, selection = selection,
                onSelecting = { selecting = it; if (!it) selection = emptySet() },
                onSelection = { selection = it },
                onBack = ::back,
                onOpenPage = { panel = Panel.NONE; jumpTo(it + 1) },
                onRotateCurrent = ::rotateCurrent,
                onRotateSelection = { rotate(selection, 90) },
                onMoved = { order, moved ->
                    if (isSigned && !signedAccepted) afterWarnings(changes = true, drops = false) { scope.launch { arrange(order, movedText(moved)) } }
                    else arrange(order, movedText(moved))
                },
                onMove = { dialog = Dialog.MovePages(selection) },
                onExtract = {
                    val pages = selection.map { it + 1 }.sorted()
                    afterWarnings(changes = true, drops = true) {
                        withCurrentPdf { file -> dialog = Dialog.Saved(output.extract(file, title, pages) { busyProgress = it }) }
                    }
                },
                onDelete = {
                    val gone = selection
                    afterWarnings(changes = true, drops = false) {
                        scope.launch {
                            arrange(
                                (0 until pageCount) - gone,
                                context.resources.getQuantityString(R.plurals.viewer_pages_removed, gone.size, PageRanges.format(gone.map { it + 1 }))
                            )
                        }
                    }
                },
                onShare = { panel = Panel.SHARE },
                signs = signs,
                changeBar = if (turn == null) lastChange?.let { said ->
                    { ChangeBar(said, onUndo = { lastChange = null; selection = emptySet(); viewModel.undoAnnotation() }, onSave = { saveCopy() }) }
                } else ({
                    val pages = PageRanges.format(turn.pages.map { it + 1 })
                    ChangeBar(
                        stringResource(if (turn.pages.size == 1) R.string.viewer_page_rotated else R.string.viewer_pages_rotated, pages),
                        onUndo = { rotate(turn.pages, -turn.degrees, remember = false) },
                        onSave = { saveCopy() }
                    )
                })
            )
            ViewerShareSheet(
                panel == Panel.SHARE, title, page, pageCount, if (selecting) selection else shareOnly, pageVersions,
                viewModel::loadThumbnail, onDismiss = ::back, onShareFile = ::shareFile, onSharePages = ::sharePages
            )
            PlacesSheet(
                panel == Panel.CHAPTERS, page, pageCount, chapters, marked, attachments, placesTab, { placesTab = it }, viewModel::marks, viewModel::getPageText,
                PlacesActions(
                    onBookmark = ::toggleBookmark, onGo = { panel = Panel.NONE; jumpTo(it) },
                    onChapter = { edit ->
                        if (edit.remove) changeChapters(ChapterChange.Remove(edit.index!!), R.string.viewer_chapter_removed) else dialog = Dialog.NameChapter(edit)
                    },
                    onFile = ::attachment
                ), ::back
            )
            if (panel == Panel.CROP) CropHere(
                page - 1, viewModel, onBack = ::back, onFailed = ::failed,
                onDone = { text ->
                    panel = Panel.NONE
                    lastTurn = null
                    zoom.reset()
                    lastChange = text
                }
            )
            ViewerToolsSheet(panel == Panel.TOOLS, title, onDismiss = ::back) { tool ->
                panel = Panel.NONE
                openTool(tool)
            }
        }

        val saving = saveState as? SaveState.Saving
        if (saving != null) BusyLayer(stringResource(R.string.viewer_saving), saving.progress)
        else {
            // Quick work should not flash a box at people.
            var show by remember { mutableStateOf(false) }
            LaunchedEffect(busy != null) { show = false; if (busy != null) { delay(350); show = true } }
            busy?.let { if (show) BusyLayer(stringResource(it), busyProgress) }
        }
    } }

    val close = { dialog = null }
    when (val open = dialog) {
        null -> Unit
        Dialog.GoToPage -> GoToPageDialog(page, pageCount, { close(); jumpTo(it) }, close)
        is Dialog.Link -> LightboxDialog(
            stringResource(R.string.viewer_link_title), close,
            stringResource(R.string.action_open), {
                close()
                try {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(open.address)))
                } catch (e: android.content.ActivityNotFoundException) {
                    Toast.makeText(context, R.string.pdf_no_app_found, Toast.LENGTH_SHORT).show()
                }
            },
            stringResource(R.string.action_cancel),
            extraText = stringResource(R.string.action_copy), extraDanger = false, onExtra = {
                close()
                context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText(null, open.address))
            }
        ) {
            Text(open.address, style = MaterialTheme.typography.bodyLarge, maxLines = 8, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Explanation(stringResource(R.string.viewer_link_text))
        }
        is Dialog.NameChapter -> WriteDialog(
            stringResource(if (open.edit.index == null) R.string.viewer_chapter_new else R.string.viewer_chapter_rename), open.edit.title,
            stringResource(R.string.viewer_chapter_hint), stringResource(if (open.edit.index == null) R.string.action_add else R.string.action_rename), null,
            onConfirm = { text, _ ->
                close()
                val index = open.edit.index
                if (index == null) changeChapters(ChapterChange.Add(text, open.edit.page), R.string.viewer_chapter_added)
                else if (text != open.edit.title) changeChapters(ChapterChange.Rename(index, text), R.string.viewer_chapter_renamed)
            },
            onDelete = null, onDismiss = close
        )
        Dialog.Mode -> ReadingModeDialog(readingMode, { mode ->
            val at = page - 1
            readingMode = mode
            zoom.reset()
            prefs.edit().putString("reading_mode", mode.name).apply()
            close()
            scope.launch { goTo(at, animate = false) }
        }, tint, {
            tint = it
            prefs.edit().putString("page_tint", it.name).apply()
        }, close)
        Dialog.Ink -> InkDialog(color, { viewModel.setColor(it); close() }, close)
        Dialog.ClearAll -> LightboxDialog(
            stringResource(R.string.pdf_clear_all_dialog_title), close,
            stringResource(R.string.action_clear_all), { viewModel.clearAnnotations(); close() },
            stringResource(R.string.action_cancel), danger = true
        ) { Explanation(stringResource(R.string.pdf_clear_annotations_confirm)) }
        Dialog.Unsaved -> LightboxDialog(
            stringResource(R.string.viewer_unsaved_title), close,
            stringResource(R.string.viewer_save_copy), { close(); saveCopy(thenLeave = true) },
            stringResource(R.string.action_cancel),
            extraText = stringResource(R.string.viewer_discard), onExtra = { close(); onLeave() }
        ) { Explanation(stringResource(R.string.viewer_unsaved_explanation)) }
        Dialog.SaveFirst -> LightboxDialog(
            stringResource(R.string.viewer_save_first_title), close,
            stringResource(R.string.viewer_save_copy), { close(); saveCopy() },
            stringResource(R.string.action_cancel)
        ) { Explanation(stringResource(R.string.viewer_save_first_explanation)) }
        Dialog.AboutRedact -> LightboxDialog(
            stringResource(R.string.viewer_redact_title), close, stringResource(R.string.action_ok), close
        ) { Explanation(stringResource(R.string.viewer_redact_explanation)) }
        is Dialog.Font -> OwnFontDialog(
            open.font, open.typing.look.font, open.kept, OwnFonts.find(context, open.typing.look.font.name)?.everywhere ?: true,
            onUse = { everywhere ->
                close()
                scope.launch {
                    OwnFonts.keep(context, open.typing.look.font.name, open.font, everywhere)
                    open.typing.useOwnFont(context)
                    open.typing.storesFont = everywhere
                }
            },
            onRemove = {
                close()
                OwnFonts.remove(context, open.typing.look.font.name)
                open.typing.useOwnFont(context)
                open.typing.storesFont = false
            },
            onDismiss = close
        )
        Dialog.Details -> LightboxDialog(
            title, close, stringResource(R.string.action_close), close,
            stringResource(R.string.viewer_details_more), { close(); ViewerTools.byId()["metadata"]?.let(::openTool) }
        ) {
            Explanation(androidx.compose.ui.res.pluralStringResource(R.plurals.viewer_page_count, pageCount, pageCount))
            Explanation(stringResource(R.string.viewer_details_size, FileManager.formatFileSize(document.file.length())))
            if (isLocked) Explanation(stringResource(R.string.viewer_details_locked))
            if (isSigned) Explanation(stringResource(R.string.viewer_details_signed))
        }
        is Dialog.WhichPage -> LightboxDialog(
            stringResource(R.string.viewer_which_page), close,
            stringResource(R.string.cd_page_number, open.left + 2), { close(); rotate(setOf(open.left + 1), open.degrees) },
            stringResource(R.string.cd_page_number, open.left + 1), { close(); rotate(setOf(open.left), open.degrees) }
        ) { Explanation(stringResource(R.string.viewer_which_page_explanation)) }
        is Dialog.Note -> WriteDialog(
            stringResource(if (open.index == null) R.string.pdf_add_note else R.string.pdf_edit_note), open.text,
            stringResource(R.string.pdf_note_hint), stringResource(R.string.action_done), null,
            onConfirm = { text, _ ->
                if (open.index == null) viewModel.addTextNote(open.page, open.x, open.y, text)
                else viewModel.updateTextNote(open.page, open.index, text)
                close()
            },
            onDelete = open.index?.let { index -> { viewModel.deleteTextNote(open.page, index); close() } },
            onDismiss = close
        )
        is Dialog.Text -> WriteDialog(
            stringResource(if (open.existing == null) R.string.viewer_add_text else R.string.viewer_edit_text),
            open.existing?.text.orEmpty(), stringResource(R.string.viewer_text_hint), stringResource(R.string.action_done),
            open.existing?.fontSizePt ?: 16f,
            onConfirm = { text, size ->
                val ink = if (color == HighlighterYellow) androidx.compose.ui.graphics.Color.Black else color
                if (open.existing != null) viewModel.adjustItem(open.existing.id) { it, page ->
                    it.reworded(text, size, open.existing.color, page)
                } else viewModel.placeText(open.page, Offset(open.x, open.y), text, size, ink, isStamp = false)
                close()
            },
            onDelete = open.existing?.let { item -> { viewModel.changeItem(viewModel.itemById(item.id), null); close() } },
            onDismiss = close
        )
        is Dialog.Stamp -> StampDialog(
            open.existing?.text, open.existing?.fontSizePt ?: 28f,
            onConfirm = { text, ink, size ->
                if (open.existing != null) viewModel.adjustItem(open.existing.id) { it, page -> it.reworded(text, size, ink, page) }
                else viewModel.placeText(open.page, Offset(open.x, open.y), text, size, ink, isStamp = true)
                close()
            },
            onDelete = open.existing?.let { item -> { viewModel.changeItem(viewModel.itemById(item.id), null); close() } },
            onDismiss = close
        )
        is Dialog.Changes -> LightboxDialog(
            stringResource(R.string.applied_title), close, stringResource(R.string.viewer_save_copy), { close(); saveCopy() }, stringResource(R.string.action_close)
        ) { AppliedList(applied, unsaved) { close(); lastChange = null; viewModel.undoApplied(it) } }
        is Dialog.Risk -> LightboxDialog(
            stringResource(open.title), close, stringResource(R.string.viewer_continue), { close(); open.go() },
            stringResource(R.string.action_cancel)
        ) { Explanation(stringResource(open.text)) }
        is Dialog.MovePages -> MovePagesDialog(open.pages, pageCount, { place ->
            close()
            afterWarnings(changes = true, drops = false) {
                scope.launch { arrange(PageMoves.placed((0 until pageCount).toList(), open.pages, place - 1), movedText(open.pages)) }
            }
        }, close)
        is Dialog.Saved -> ResultDialog(
            isSuccess = true,
            title = stringResource(R.string.viewer_saved_title),
            message = androidx.compose.ui.res.pluralStringResource(R.plurals.viewer_page_count, open.result.pages, open.result.pages),
            onDismiss = close,
            resultUri = open.result.uri
        )
    }
}

/** The part of the list that is on screen between the bars, in the list's own measure. */
private fun betweenBars(info: androidx.compose.foundation.lazy.LazyListLayoutInfo, zoom: ViewerZoom): Pair<Float, Float> {
    val before = info.beforeContentPadding
    return (before - zoom.offset.y) / zoom.scale - before to
        (info.viewportSize.height - info.afterContentPadding - zoom.offset.y) / zoom.scale - before
}

private fun placeInList(state: androidx.compose.foundation.lazy.LazyListState, zoom: ViewerZoom, pageCount: Int): ReadingPlace {
    val info = state.layoutInfo
    val (start, end) = betweenBars(info, zoom)
    return readingPlace(info.visibleItemsInfo.map { PageSpan(it.index, it.offset, it.size) }, start, end, pageCount)
}

/** Sideways, a screen is a page, or two of them. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun placeInPager(state: androidx.compose.foundation.pager.PagerState, perScreen: Int): ReadingPlace {
    val at = (state.currentPage + state.currentPageOffsetFraction).coerceAtLeast(0f)
    return ReadingPlace(at * perScreen, (state.pageCount - 1 - at).coerceAtLeast(0f) * perScreen)
}

/** The page shown most completely between the bars; the upper one if two fit whole. */
private fun visiblePage(state: androidx.compose.foundation.lazy.LazyListState, zoom: ViewerZoom): Int {
    val info = state.layoutInfo
    val (from, to) = betweenBars(info, zoom)
    val start = from.toInt().coerceAtLeast(0)
    val end = to.toInt()
    return info.visibleItemsInfo.filter { it.size > 0 }.maxByOrNull { item ->
        val shown = minOf(item.offset + item.size, end) - maxOf(item.offset, start)
        // A page taller than the screen counts by how much of the screen it fills.
        shown.toFloat() / minOf(item.size, (end - start).coerceAtLeast(1))
    }?.index ?: state.firstVisibleItemIndex
}

/** Reads inside [content] only redo [content]. */
@Composable
private fun Scoped(content: @Composable () -> Unit) = content()

/** A full-screen explanation with one way on. */
@Composable
fun ViewerMessage(
    title: String, text: String, button: String, onButton: () -> Unit,
    detail: String? = null, otherButton: String? = null, onOther: () -> Unit = {}
) {
    Column(
        Modifier.fillMaxSize().background(Lightbox.colors.ground).systemBarsPadding().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
    ) {
        Text(title, style = MaterialTheme.typography.headlineLarge, color = Lightbox.colors.ink)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
        Spacer(Modifier.height(8.dp))
        MainButton(button, onButton, Modifier.widthIn(max = 420.dp))
        if (otherButton != null) QuietButton(otherButton, onOther, Modifier.widthIn(max = 420.dp).fillMaxWidth())
    }
}

/** Cropping without leaving the viewer. The result is shown at once, and can be undone until it is saved. */
@Composable
private fun CropHere(page: Int, viewModel: PdfViewerViewModel, onBack: () -> Unit, onFailed: (Throwable) -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pages by remember { mutableStateOf<CropPages?>(null) }
    var state by remember { mutableStateOf<CropState?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    val turns = remember { viewModel.turns }
    LaunchedEffect(Unit) {
        var opened: CropPages? = null
        try {
            opened = CropPages.open(checkNotNull(viewModel.currentFile()), turns)
            state = CropState(opened.sizes, page)
            pages = opened
            kotlinx.coroutines.awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onFailed(e)
            onBack()
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { opened?.close() }
        }
    }
    fun remake(done: String, work: suspend (java.io.File, java.io.File) -> Unit) {
        if (progress != null) return
        progress = 0f
        scope.launch {
            try {
                viewModel.remake(context, work)
                onDone(done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onFailed(e)
            } finally {
                progress = null
            }
        }
    }
    BackHandler(enabled = progress != null) { /* It is nearly done. */ }
    // Nothing behind it may be touched.
    Box(Modifier.fillMaxSize().background(Lightbox.colors.ground).pointerInput(Unit) { detectTapGestures { } }, Alignment.Center) {
        val nowPages = pages
        val nowState = state
        if (nowPages == null || nowState == null) CircularProgressIndicator(color = Lightbox.colors.accentLine)
        else CropPane(
            nowState, nowPages, { if (progress == null) onBack() },
            onUncover = { remake(context.getString(R.string.crop_uncovered)) { source, target -> CropWriter.uncover(source, target) } }
        ) {
            val now = progress
            if (now != null) com.yourname.pdftoolkit.ui.components.OperationProgress(now, stringResource(R.string.crop_working))
            else MainButton(stringResource(R.string.crop_here), {
                val frames = nowState.result().orEmpty()
                val forGood = nowState.forGood
                if (frames.isNotEmpty()) remake(context.getString(R.string.crop_result, frames.size)) { source, target ->
                    CropWriter(context).crop(source, target, frames, forGood, turns) { progress = it }
                }
            }, enabled = !nowState.result().isNullOrEmpty())
        }
    }
}
