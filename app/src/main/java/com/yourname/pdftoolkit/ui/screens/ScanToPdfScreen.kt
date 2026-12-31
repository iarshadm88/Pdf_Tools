/* Rewritten for Folix. Parts come from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.picker.rememberPicturesPicker
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFiles
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.domain.operations.PdfOcrProcessor
import com.yourname.pdftoolkit.domain.operations.PdfScanner
import com.yourname.pdftoolkit.domain.operations.ScanColorMode
import com.yourname.pdftoolkit.domain.operations.ScanConfig
import com.yourname.pdftoolkit.domain.operations.ScanPageSize
import com.yourname.pdftoolkit.domain.operations.ScanQuality
import com.yourname.pdftoolkit.scan.SmartDocScanner
import com.yourname.pdftoolkit.ui.components.OperationProgress
import com.yourname.pdftoolkit.ui.components.ResultDialog
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.scan.CameraScreen
import com.yourname.pdftoolkit.ui.scan.PerspectiveCropDialog
import com.yourname.pdftoolkit.ui.scan.ScanDraft
import com.yourname.pdftoolkit.ui.scan.ScanPage
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.util.CropHelper
import com.yourname.pdftoolkit.util.OutputFolderManager
import com.yourname.pdftoolkit.util.ToolSettingsStore
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class ScanSettings(
    val pageSize: ScanPageSize = ScanPageSize.AUTO,
    val colorMode: ScanColorMode = ScanColorMode.COLOR,
    val quality: ScanQuality = ScanQuality.MEDIUM,
    /** Only for photos. Pages from Google's scanner are clean already. */
    val enhanceContrast: Boolean = true,
    val contrastStrength: Float = 1.2f,
    val bwAutoThreshold: Boolean = true,
    val bwThreshold: Int = 128,
    val searchable: Boolean = true
)

data class ScanToPdfUiState(
    /** Null until the pages of an unfinished scan have been looked for. */
    val pages: List<ScanPage>? = null,
    val name: String = "",
    val settings: ScanSettings = ScanSettings(),
    val progress: Int? = null,
    val readingText: Boolean = false,
    val result: Uri? = null,
    val pagesSaved: Int = 0,
    /** The text could not be recognised, but the PDF is fine. */
    val withoutText: Boolean = false,
    val problem: Int? = null
)

class ScanToPdfViewModel : ViewModel() {
    private val _state = MutableStateFlow(ScanToPdfUiState())
    val state: StateFlow<ScanToPdfUiState> = _state.asStateFlow()
    private val order = Mutex()
    private var draft: ScanDraft? = null

    fun start(context: Context) {
        if (draft != null) return
        val draft = ScanDraft(context).also { draft = it }
        viewModelScope.launch {
            val settings = load(context)
            val pages = withContext(Dispatchers.IO) { draft.pages() }
            _state.update { it.copy(pages = pages, settings = settings, name = it.name.ifEmpty { defaultName() }) }
        }
    }

    /** Changes to the pages, one after the other and away from the screen's thread. */
    fun change(work: ScanDraft.() -> List<ScanPage>) {
        val draft = draft ?: return
        viewModelScope.launch {
            order.withLock {
                try {
                    val pages = withContext(Dispatchers.IO) { draft.work() }
                    _state.update { it.copy(pages = pages) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Scan", "A page could not be changed: ${e.javaClass.simpleName}")
                    _state.update { it.copy(problem = R.string.scan_unreadable) }
                }
            }
        }
    }

    fun setName(name: String) = _state.update { it.copy(name = name) }

    fun setSettings(context: Context, settings: ScanSettings) {
        _state.update { it.copy(settings = settings) }
        viewModelScope.launch { store(context, settings) }
    }

    fun tell(problem: Int?) = _state.update { it.copy(problem = problem) }

    fun save(context: Context) {
        val now = _state.value
        val pages = now.pages.orEmpty()
        if (pages.isEmpty() || now.progress != null) return
        _state.update { it.copy(progress = 0, readingText = false, problem = null) }
        viewModelScope.launch {
            val work = File(context.cacheDir, "scan_work").apply { mkdirs() }
            val plain = File(work, "scan.pdf")
            val withText = File(work, "scan_text.pdf")
            try {
                val chosen = now.settings
                val share = if (chosen.searchable) 0.5f else 0.95f
                val made = PdfScanner(context).imagesToPdf(
                    pages.map { it.uri }, Uri.fromFile(plain),
                    ScanConfig(
                        pageSize = chosen.pageSize, colorMode = chosen.colorMode, quality = chosen.quality,
                        enhanceContrast = chosen.enhanceContrast, contrastStrength = chosen.contrastStrength,
                        bwThreshold = if (chosen.bwAutoThreshold) null else chosen.bwThreshold,
                        maxDpi = DOTS.getValue(chosen.quality),
                        cleanedPages = pages.indices.filter { pages[it].cleaned }.toSet()
                    )
                ) { done -> _state.update { it.copy(progress = (done * share).roundToInt()) } }
                // A page that cannot be read must not go missing without a word.
                check(made.success && made.pagesScanned == pages.size) { made.errorMessage ?: "A page is missing" }

                var source = plain
                if (chosen.searchable) {
                    _state.update { it.copy(readingText = true) }
                    val read = PdfOcrProcessor(context).makeSearchable(Uri.fromFile(plain), Uri.fromFile(withText)) { done ->
                        _state.update { it.copy(progress = 50 + (done * 0.45f).roundToInt()) }
                    }
                    if (read.success && withText.length() > 0) source = withText
                }
                val fileName = OpenDocumentStore.safeFileName("${now.name.trim().ifEmpty { defaultName() }}.pdf")
                val saved = withContext(Dispatchers.IO) {
                    val target = checkNotNull(OutputFolderManager.createOutputStream(context, fileName)) { "No place to save" }
                    target.outputStream.use { out -> source.inputStream().use { it.copyTo(out) } }
                    target.outputFile
                }
                SafUriManager.addRecentFile(context, saved.contentUri)
                HistoryManager.recordSuccess(
                    context = context, operationType = OperationType.SCAN_TO_PDF, inputFileName = saved.fileName,
                    outputFileUri = saved.contentUri, outputFileName = saved.fileName, details = "Scanned ${pages.size} pages to PDF"
                )
                _state.update {
                    it.copy(
                        progress = null, result = saved.contentUri, pagesSaved = pages.size,
                        withoutText = chosen.searchable && source == plain
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("Scan", "The scan could not be saved", e)
                _state.update { it.copy(progress = null, problem = R.string.scan_not_saved) }
                HistoryManager.recordFailure(context, OperationType.SCAN_TO_PDF, now.name, e.message)
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { work.deleteRecursively() }
            }
        }
    }

    /** The scan is saved: what follows is a new one. */
    fun finish() {
        _state.update { it.copy(result = null, name = defaultName(), withoutText = false) }
        change { clear() }
    }

    private suspend fun load(context: Context): ScanSettings {
        val usual = ScanSettings()
        suspend fun text(field: String) = ToolSettingsStore.loadString(context, STORE, field)
        return ScanSettings(
            text("pageSize")?.let { name -> ScanPageSize.values().firstOrNull { it.name == name } } ?: usual.pageSize,
            text("colorMode")?.let { name -> ScanColorMode.values().firstOrNull { it.name == name } } ?: usual.colorMode,
            text("quality")?.let { name -> ScanQuality.values().firstOrNull { it.name == name } } ?: usual.quality,
            ToolSettingsStore.loadBoolean(context, STORE, "enhanceContrast") ?: usual.enhanceContrast,
            text("contrastStrength")?.toFloatOrNull()?.coerceIn(1f, 2f) ?: usual.contrastStrength,
            ToolSettingsStore.loadBoolean(context, STORE, "bwAutoThreshold") ?: usual.bwAutoThreshold,
            text("bwThreshold")?.toIntOrNull()?.coerceIn(0, 255) ?: usual.bwThreshold,
            ToolSettingsStore.loadBoolean(context, STORE, "searchable") ?: usual.searchable
        )
    }

    private suspend fun store(context: Context, settings: ScanSettings) {
        ToolSettingsStore.saveString(context, STORE, "pageSize", settings.pageSize.name)
        ToolSettingsStore.saveString(context, STORE, "colorMode", settings.colorMode.name)
        ToolSettingsStore.saveString(context, STORE, "quality", settings.quality.name)
        ToolSettingsStore.saveBoolean(context, STORE, "enhanceContrast", settings.enhanceContrast)
        ToolSettingsStore.saveString(context, STORE, "contrastStrength", settings.contrastStrength.toString())
        ToolSettingsStore.saveBoolean(context, STORE, "bwAutoThreshold", settings.bwAutoThreshold)
        ToolSettingsStore.saveString(context, STORE, "bwThreshold", settings.bwThreshold.toString())
        ToolSettingsStore.saveBoolean(context, STORE, "searchable", settings.searchable)
    }

    companion object {
        private const val STORE = "scan2"

        /** Dots per inch. Text stays readable at the smallest. */
        val DOTS = mapOf(ScanQuality.LOW to 120, ScanQuality.MEDIUM to 170, ScanQuality.HIGH to 230, ScanQuality.BEST to 300)

        fun defaultName(now: Date = Date()) = "Scan " + SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(now)
    }
}

/** What to do with the pictures that come back. */
private const val ADD = ""

/**
 * Scan to PDF. Google's scanner opens at once where there is one; its pages come here to be put in order,
 * named and saved. Folix's own camera and pictures from the phone work everywhere.
 */
@Composable
fun ScanToPdfScreen(onNavigateBack: () -> Unit, viewModel: ScanToPdfViewModel = viewModel()) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.start(context.applicationContext) }
    val pages = state.pages

    // The page a new picture replaces, by its file, or ADD. Saved: the camera may push Folix out of memory.
    var target by rememberSaveable { mutableStateOf(ADD) }
    var camera by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var corners by remember { mutableStateOf<ScanPage?>(null) }
    var options by rememberSaveable { mutableStateOf(false) }
    val page = pages?.firstOrNull { it.file.name == selected }
    val doubles by produceState(emptyList<ScanPage>(), pages) { value = withContext(Dispatchers.IO) { pages.orEmpty().filter(ScanDraft::isDouble) } }
    // Asked once. Some pages are just wide.
    var keepWide by rememberSaveable { mutableStateOf(false) }

    fun arrived(uris: List<Uri>, cleaned: Boolean) {
        if (uris.isEmpty()) return
        val replaced = target
        target = ADD
        selected = null
        viewModel.tell(null)
        viewModel.change {
            val old = pages().firstOrNull { it.file.name == replaced }
            if (old == null) add(uris, cleaned) else replace(old, uris, cleaned)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) camera = true else viewModel.tell(R.string.scan_camera_needed)
    }
    fun openCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true
        else permission.safeLaunch(Manifest.permission.CAMERA, context)
    }
    val gallery = rememberPicturesPicker { arrived(it, cleaned = false) }
    val scanner = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) arrived(SmartDocScanner.pages(result.data), cleaned = true)
    }

    // Until it fails: it needs Google Play services and enough memory.
    var hasScanner by rememberSaveable { mutableStateOf(SmartDocScanner.isAvailable) }
    fun scan() {
        val activity = context.activity()
        if (!hasScanner || activity == null) {
            openCamera()
            return
        }
        SmartDocScanner.startScan(
            activity, if (target == ADD) 100 else 1,
            onLaunch = { scanner.launch(IntentSenderRequest.Builder(it).build()) },
            onError = {
                Log.w("Scan", "No Google scanner: ${it.javaClass.simpleName}")
                hasScanner = false
                viewModel.tell(R.string.scan_no_google)
            }
        )
    }
    // Whoever opens this tool wants to scan, unless there are pages waiting.
    var greeted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pages != null) {
        if (pages == null || greeted) return@LaunchedEffect
        greeted = true
        if (pages.isEmpty() && hasScanner) scan()
    }

    val cropper = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val cropped = CropHelper.getResultUri(result.resultCode, result.data)
        if (cropped != null) arrived(listOf(cropped), cleaned = pages?.firstOrNull { it.file.name == target }?.cleaned == true)
    }

    if (camera) {
        BackHandler { camera = false; target = ADD }
        CameraScreen(
            count = if (target == ADD) pages.orEmpty().size else null,
            onImageCaptured = {
                val again = target != ADD
                arrived(listOf(it), cleaned = false)
                if (again) camera = false
            },
            onClose = { camera = false; target = ADD }
        )
        return
    }

    BackHandler(enabled = options || page != null) { if (options) options = false else selected = null }

    CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
        Box(Modifier.fillMaxSize().background(Lightbox.colors.ground)) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    ToolTopBar(stringResource(R.string.tool_scan_to_pdf), onNavigateBack)
                    if (!pages.isNullOrEmpty()) LightboxIconButton(
                        LightboxIcons.Settings, stringResource(R.string.scan_options), { options = true },
                        Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 6.dp)
                    )
                }
                state.problem?.let { problem ->
                    Row(
                        Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp).fillMaxWidth()
                            .background(Lightbox.colors.surface, RoundedCornerShape(20.dp)).padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(problem), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                        LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_close), { viewModel.tell(null) })
                    }
                }
                if (doubles.isNotEmpty() && !keepWide && state.progress == null && page == null) Row(
                    Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp).fillMaxWidth()
                        .background(Lightbox.colors.surface, RoundedCornerShape(20.dp)).padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(pluralStringResource(R.plurals.scan_doubles, doubles.size, doubles.size), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                    QuietButton(stringResource(R.string.scan_halve), { viewModel.change { halve(doubles) } })
                    LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_close), { keepWide = true })
                }
                when {
                    pages == null -> Unit
                    pages.isEmpty() -> StartScanning(
                        hasScanner, onScan = { target = ADD; scan() }, onCamera = { target = ADD; openCamera() },
                        onGallery = { target = ADD; gallery.safeLaunch(arrayOf("image/*"), context) }
                    )
                    else -> {
                        ScanPages(
                            pages, page, onSelect = { selected = if (selected == it.file.name) null else it.file.name },
                            onAdd = { target = ADD; selected = null; scan() },
                            onMove = { moved, to -> viewModel.change { move(moved, to) } },
                            modifier = Modifier.weight(1f)
                        )
                        if (page != null) {
                            val at = pages.indexOf(page)
                            PageActions(
                                at + 1, first = at == 0, last = at == pages.lastIndex,
                                // The page gets a new file, so it is found again by its place.
                                onTurn = { viewModel.change { turn(page).also { selected = it.getOrNull(at)?.file?.name } } },
                                onCrop = {
                                    target = page.file.name
                                    cropper.safeLaunch(CropHelper.getCropIntent(context, page.uri, null, 3000), context)
                                },
                                onCorners = { corners = page },
                                onHalve = { selected = null; viewModel.change { halve(listOf(page)) } },
                                onAgain = { target = page.file.name; scan() },
                                onEarlier = { viewModel.change { move(page, at - 1) } },
                                onLater = { viewModel.change { move(page, at + 1) } },
                                onDelete = { selected = null; viewModel.change { remove(page) } },
                                onClose = { selected = null }
                            )
                        } else SaveScan(
                            state, viewModel::setName, { viewModel.setSettings(context.applicationContext, it) },
                            hasScanner, onCamera = { target = ADD; openCamera() },
                            onGallery = { target = ADD; gallery.safeLaunch(arrayOf("image/*"), context) },
                            onSave = { viewModel.save(context.applicationContext) }
                        )
                    }
                }
            }
            LightboxSheet(options, stringResource(R.string.scan_options), { options = false }) {
                ScanOptions(state.settings, { viewModel.setSettings(context.applicationContext, it) }) {
                    options = false
                    viewModel.change { clear() }
                }
            }
        }
    }

    corners?.let { cornered ->
        PerspectiveCropDialog(cornered.uri, { corners = null }) { straight ->
            corners = null
            target = cornered.file.name
            arrived(listOf(straight), cornered.cleaned)
        }
    }

    state.result?.let { uri ->
        ResultDialog(
            isSuccess = true, title = stringResource(R.string.scan_saved),
            message = pluralStringResource(R.plurals.scan_pages, state.pagesSaved, state.pagesSaved) + "\n" + stringResource(
                if (state.withoutText) R.string.scan_text_failed else if (state.settings.searchable) R.string.scan_text_found else R.string.scan_text_off
            ),
            onDismiss = viewModel::finish, resultUri = uri
        )
    }
}

@Composable
private fun ColumnScope.StartScanning(hasScanner: Boolean, onScan: () -> Unit, onCamera: () -> Unit, onGallery: () -> Unit) = Column(
    Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally
) {
    Spacer(Modifier.weight(1f))
    Box(
        Modifier.size(150.dp, 200.dp).background(Color.White, RoundedCornerShape(6.dp))
            .border(1.dp, Lightbox.colors.outline.copy(alpha = 0.4f), RoundedCornerShape(6.dp)),
        Alignment.Center
    ) { Icon(LightboxIcons.Scan, null, Modifier.size(64.dp), tint = Lightbox.colors.accent) }
    Text(
        stringResource(R.string.scan_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 24.dp).semantics { heading() }
    )
    Text(
        stringResource(if (hasScanner) R.string.scan_text_google else R.string.scan_text_camera),
        style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)
    )
    Spacer(Modifier.weight(1f).heightIn(min = 24.dp))
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (hasScanner) PillButton(LightboxIcons.Phone, stringResource(R.string.scan_own_camera), onCamera, Modifier.weight(1f))
        PillButton(LightboxIcons.Image, stringResource(R.string.scan_from_photos), onGallery, Modifier.weight(1f))
    }
    MainButton(stringResource(R.string.scan_start), onScan)
}

/** The pages in order. A tap picks one, and a long press carries it somewhere else. */
@Composable
private fun ScanPages(
    pages: List<ScanPage>, chosen: ScanPage?, onSelect: (ScanPage) -> Unit, onAdd: () -> Unit, onMove: (ScanPage, Int) -> Unit, modifier: Modifier
) {
    val grid = rememberLazyGridState()
    var carried by remember { mutableStateOf<ScanPage?>(null) }
    var by by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val current by rememberUpdatedState(pages)
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp), modifier.widthIn(max = 840.dp).fillMaxWidth().pointerInput(Unit) {
            detectDragGesturesAfterLongPress(
                onDragStart = { at ->
                    val hit = grid.layoutInfo.visibleItemsInfo.firstOrNull {
                        at.x.toInt() in it.offset.x..(it.offset.x + it.size.width) && at.y.toInt() in it.offset.y..(it.offset.y + it.size.height)
                    }
                    carried = hit?.let { current.getOrNull(it.index) }
                    by = androidx.compose.ui.geometry.Offset.Zero
                },
                onDrag = { change, amount -> if (carried != null) { change.consume(); by += amount } },
                onDragCancel = { carried = null },
                onDragEnd = {
                    val page = carried
                    val from = current.indexOf(page)
                    val start = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == from }
                    if (page != null && start != null) {
                        val middle = start.offset.toOffset() + androidx.compose.ui.geometry.Offset(start.size.width / 2f, start.size.height / 2f) + by
                        val to = grid.layoutInfo.visibleItemsInfo.minByOrNull {
                            (it.offset.toOffset() + androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f) - middle).getDistance()
                        }?.index?.coerceAtMost(current.lastIndex)
                        if (to != null && to != from) onMove(page, to)
                    }
                    carried = null
                }
            )
        },
        grid, PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(pages, key = { _, page -> page.file.name }) { index, page ->
            val on = page == chosen
            val label = stringResource(R.string.cd_page_number, index + 1)
            Column(
                Modifier.graphicsLayer {
                    if (page == carried) { translationX = by.x; translationY = by.y; scaleX = 1.06f; scaleY = 1.06f; alpha = 0.9f }
                },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(0.72f).clip(RoundedCornerShape(8.dp)).background(Lightbox.colors.surface)
                        .border(if (on) 3.dp else 1.dp, if (on) Lightbox.colors.accentLine else Lightbox.colors.outline.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { onSelect(page) }
                        .semantics { contentDescription = label; selected = on },
                    Alignment.Center
                ) { AsyncImage(ImageRequest.Builder(LocalContext.current).data(page.file).allowHardware(false).build(), null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit) }
                Text("${index + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
            }
        }
        item(key = "add") {
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.72f).clip(RoundedCornerShape(8.dp))
                    .border(2.dp, Lightbox.colors.outline.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAdd),
                Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(LightboxIcons.Plus, null)
                    Text(stringResource(R.string.scan_add_page), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun PageActions(
    number: Int, first: Boolean, last: Boolean, onTurn: () -> Unit, onCrop: () -> Unit, onCorners: () -> Unit, onHalve: () -> Unit, onAgain: () -> Unit,
    onEarlier: () -> Unit, onLater: () -> Unit, onDelete: () -> Unit, onClose: () -> Unit
) = FloatingSurface(
    Modifier.navigationBarsPadding().padding(12.dp).widthIn(max = 640.dp).fillMaxWidth(), RoundedCornerShape(30.dp)
) {
    Column(Modifier.padding(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cd_page_number, number), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 14.dp))
            LightboxIconButton(LightboxIcons.Delete, stringResource(R.string.action_delete), onDelete)
            QuietButton(stringResource(R.string.action_done), onClose)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            val wide = Modifier.widthIn(min = 74.dp)
            LabeledAction(LightboxIcons.TurnRight, stringResource(R.string.viewer_rotate), onTurn, wide)
            LabeledAction(LightboxIcons.Crop, stringResource(R.string.action_crop), onCrop, wide)
            LabeledAction(LightboxIcons.Resize, stringResource(R.string.scan_corners), onCorners, wide)
            LabeledAction(LightboxIcons.Halve, stringResource(R.string.scan_halve), onHalve, wide)
            LabeledAction(LightboxIcons.Scan, stringResource(R.string.scan_again), onAgain, wide)
            LabeledAction(LightboxIcons.Back, stringResource(R.string.scan_earlier), onEarlier, wide, enabled = !first)
            LabeledAction(LightboxIcons.Next, stringResource(R.string.scan_later), onLater, wide, enabled = !last)
        }
    }
}

@Composable
private fun SaveScan(
    state: ScanToPdfUiState, onName: (String) -> Unit, onSettings: (ScanSettings) -> Unit,
    hasScanner: Boolean, onCamera: () -> Unit, onGallery: () -> Unit, onSave: () -> Unit
) = Column(
    Modifier.widthIn(max = 640.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(Lightbox.colors.surface)
        .imePadding().navigationBarsPadding().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
) {
    val progress = state.progress
    if (progress != null) {
        OperationProgress(progress / 100f, stringResource(if (state.readingText) R.string.scan_reading else R.string.scan_saving), Modifier.padding(vertical = 24.dp))
    } else {
        FileNameField(state.name, onName)
        SwitchRow(stringResource(R.string.scan_searchable), stringResource(R.string.scan_searchable_hint), state.settings.searchable) {
            onSettings(state.settings.copy(searchable = it))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (hasScanner) QuietButton(stringResource(R.string.scan_own_camera), onCamera)
            QuietButton(stringResource(R.string.scan_from_photos), onGallery)
        }
        MainButton(stringResource(R.string.scan_save), onSave)
    }
}

@Composable
private fun SwitchRow(title: String, hint: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Switch) { onChange(!on) }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    }
    Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = Lightbox.colors.accent, checkedThumbColor = Color.White))
}

@Composable
private fun ColumnScope.ScanOptions(settings: ScanSettings, onSettings: (ScanSettings) -> Unit, onClear: () -> Unit) = Column(
    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)
) {
    @Composable
    fun title(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp).semantics { heading() })
    val track = Modifier.background(Lightbox.colors.ground, RoundedCornerShape(50))

    title(R.string.scan_quality)
    Segments(
        listOf(
            ScanQuality.LOW to stringResource(R.string.scan_quality_small), ScanQuality.MEDIUM to stringResource(R.string.scan_quality_normal),
            ScanQuality.HIGH to stringResource(R.string.scan_quality_sharp), ScanQuality.BEST to stringResource(R.string.scan_quality_best)
        ), settings.quality, { onSettings(settings.copy(quality = it)) }, track
    )
    Text(stringResource(R.string.scan_quality_hint), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    title(R.string.scan_colours)
    Segments(
        listOf(
            ScanColorMode.COLOR to stringResource(R.string.scan_colour), ScanColorMode.GRAYSCALE to stringResource(R.string.scan_grey),
            ScanColorMode.BLACK_AND_WHITE to stringResource(R.string.scan_bw)
        ), settings.colorMode, { onSettings(settings.copy(colorMode = it)) }, track
    )
    if (settings.colorMode == ScanColorMode.BLACK_AND_WHITE) {
        SwitchRow(stringResource(R.string.scan_bw_auto), null, settings.bwAutoThreshold) { onSettings(settings.copy(bwAutoThreshold = it)) }
        if (!settings.bwAutoThreshold) Slider(settings.bwThreshold.toFloat(), { onSettings(settings.copy(bwThreshold = it.roundToInt())) }, valueRange = 0f..255f)
    }
    SwitchRow(stringResource(R.string.scan_contrast), stringResource(R.string.scan_contrast_hint), settings.enhanceContrast) { onSettings(settings.copy(enhanceContrast = it)) }
    if (settings.enhanceContrast) Slider(settings.contrastStrength, { onSettings(settings.copy(contrastStrength = it)) }, valueRange = 1f..2f, steps = 9)
    title(R.string.scan_page_size)
    ScanPageSize.values().forEach { size ->
        val name = when (size) {
            ScanPageSize.AUTO -> stringResource(R.string.settings_auto)
            ScanPageSize.FIT_IMAGE -> stringResource(R.string.scan_fit)
            else -> size.displayName
        }
        ChoiceRow(name, settings.pageSize == size, { onSettings(settings.copy(pageSize = size)) })
    }
    QuietButton(stringResource(R.string.scan_clear), onClear, danger = true)
}

private fun Context.activity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
