/*
 * Modified from the original PDF Toolkit (Apache License 2.0): page rotation, positions that
 * follow it, saving through PdfEditWriter, and working copies held by OpenDocumentStore.
 */
package com.yourname.pdftoolkit.ui.screens

import com.yourname.pdftoolkit.ui.viewer.Suggestion
import com.yourname.pdftoolkit.ui.viewer.Suggestions
import com.yourname.pdftoolkit.ui.viewer.LineEditor
import com.yourname.pdftoolkit.ui.viewer.LineOnPage
import com.yourname.pdftoolkit.ui.viewer.FontStoring
import com.yourname.pdftoolkit.ui.viewer.OwnFonts
import com.yourname.pdftoolkit.ui.viewer.Rehearsal
import com.yourname.pdftoolkit.ui.viewer.TypingLook
import com.yourname.pdftoolkit.ui.viewer.Hold
import com.yourname.pdftoolkit.ui.viewer.LineChange
import com.yourname.pdftoolkit.ui.viewer.LineReader
import com.yourname.pdftoolkit.ui.viewer.Pictures
import com.yourname.pdftoolkit.ui.viewer.BundledFaces
import com.yourname.pdftoolkit.ui.viewer.placed
import com.yourname.pdftoolkit.ui.viewer.inside
import com.yourname.pdftoolkit.ui.viewer.box
import com.yourname.pdftoolkit.ui.viewer.Chapter
import com.yourname.pdftoolkit.ui.viewer.Attachment
import com.yourname.pdftoolkit.ui.viewer.Attachments
import com.yourname.pdftoolkit.ui.viewer.ChapterChange
import com.yourname.pdftoolkit.ui.viewer.MarksList
import com.yourname.pdftoolkit.ui.viewer.PageMark
import com.yourname.pdftoolkit.ui.viewer.WebLinks
import com.yourname.pdftoolkit.ui.viewer.Chapters
import com.yourname.pdftoolkit.ui.viewer.distanceToLine
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.graphics.pdf.PdfRenderer as AndroidPdfRenderer
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.StoredDocument
import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageArranger
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import com.yourname.pdftoolkit.ui.viewer.moved
import com.yourname.pdftoolkit.ui.viewer.PageText
import com.yourname.pdftoolkit.ui.viewer.PageTextReader
import com.yourname.pdftoolkit.ui.viewer.PdfEditWriter
import com.yourname.pdftoolkit.ui.viewer.PdfEdits
import com.yourname.pdftoolkit.ui.viewer.QuarterTurn
import com.yourname.pdftoolkit.ui.viewer.rotated
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

data class PdfPageLink(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** From 0, or -1 if it leads out of the PDF. */
    val targetPageIndex: Int,
    /** A website, an address to write to, or a number to call. */
    val address: String? = null
)

// Moved from PdfViewerScreen.kt
enum class AnnotationTool(val displayName: String) {
    NONE("Select"),
    HIGHLIGHTER("Highlighter"),
    MARKER("Marker"),
    UNDERLINE("Underline"),
    STRIKETHROUGH("Strikethrough"),
    RECTANGLE("Rectangle"),
    CIRCLE("Circle"),
    ARROW("Arrow"),
    STAMP("Stamp"),
    EDIT_TEXT("Edit text"),
    TEXT("Text"),
    IMAGE("Image"),
    REDACT("Redact"),
    NOTE("Note"),
    ERASER("Eraser")
}

data class TextNote(
    val text: String,
    val x: Float,
    val y: Float
)

/**
 * Something put on a page that can be moved, sized and turned: a stamp, typed text or a picture.
 * [x] and [y] are the top left corner before turning, as a share of the page.
 */
sealed interface PlacedItem {
    val id: String
    val pageIndex: Int
    val x: Float
    val y: Float
    /** Degrees clockwise, around the middle. */
    val turn: Float
}

data class PdfTextOverlay(
    override val id: String = java.util.UUID.randomUUID().toString(),
    override val pageIndex: Int,
    override val x: Float,
    override val y: Float,
    val text: String,
    val fontSizePt: Float = 16f,
    val color: Color = Color.Black,
    /** Bold and in a frame, like a rubber stamp. */
    val isStamp: Boolean = false,
    override val turn: Float = 0f,
    /** Longer lines are broken here. In letter sizes, so that it grows with the text. */
    val wrapAt: Float = Float.MAX_VALUE
) : PlacedItem

data class PdfImageOverlay(
    override val id: String = java.util.UUID.randomUUID().toString(),
    override val pageIndex: Int,
    override val x: Float,
    override val y: Float,
    val widthNorm: Float = 0.35f,
    val heightNorm: Float = 0.2f,
    val uri: Uri,
    override val turn: Float = 0f
) : PlacedItem

data class PdfRedactionBox(
    val id: String = java.util.UUID.randomUUID().toString(),
    val pageIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class AnnotationStroke(
    val pageIndex: Int,
    val tool: AnnotationTool,
    val color: Color,
    val points: List<Offset>,
    val strokeWidth: Float
)

data class SearchMatch(
    val pageIndex: Int,
    /** Boxes on the shown page, 0..1. */
    val rects: List<PageBox>
)

data class SearchState(
    val query: String = "",
    val matches: List<SearchMatch> = emptyList(),
    val currentMatchIndex: Int = 0,
    val isLoading: Boolean = false
)

sealed class SaveState {
    object Idle : SaveState()
    data class Saving(val progress: Float) : SaveState()
    data class Success(val uri: Uri) : SaveState()
    data class Error(val message: String) : SaveState()
}

// Sealed class for mutually exclusive tool states
sealed class PdfTool {
    object None : PdfTool()
    object Search : PdfTool()
    object Edit : PdfTool() // General Edit mode (shows annotation toolbar)
}

sealed class PdfViewerUiState {
    object Idle : PdfViewerUiState()
    object Loading : PdfViewerUiState()
    data class PasswordRequired(val isIncorrect: Boolean) : PdfViewerUiState()
    data class Error(val message: String) : PdfViewerUiState()
    data class Loaded(val totalPages: Int) : PdfViewerUiState()
}

open class PdfViewerViewModel : ViewModel() {

    companion object {
        const val RENDER_SCALE = 1.5f  // At least 108 DPI
        private const val MAX_RENDER_SCALE = 4f
        private const val MAX_ANNOTATIONS = 5000
        private const val SKIM_PAUSE_MS = 140L
        private const val MAX_RENDER_WIDTH_PX = 1440
        private const val MAX_RENDER_DIMENSION_PX = 2048
        private const val PEEK_PX = 1200f
        private const val THUMBNAIL_PX = 320f
        private const val NOTE = OpenDocumentStore.CHANGES
        private const val MOST_VERSIONS = 10
        private const val MOST_BYTES = 1_000_000_000L
    }

    private val _uiState = MutableStateFlow<PdfViewerUiState>(PdfViewerUiState.Idle)
    open val uiState: StateFlow<PdfViewerUiState> = _uiState.asStateFlow()

    private val _toolState = MutableStateFlow<PdfTool>(PdfTool.None)
    open val toolState: StateFlow<PdfTool> = _toolState.asStateFlow()

    private val _searchState = MutableStateFlow(SearchState())
    open val searchState: StateFlow<SearchState> = _searchState.asStateFlow()

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    open val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val _selectedAnnotationTool = MutableStateFlow(AnnotationTool.NONE)
    open val selectedAnnotationTool: StateFlow<AnnotationTool> = _selectedAnnotationTool.asStateFlow()

    private val _selectedColor = MutableStateFlow(Color(0xFFFFEE00))
    open val selectedColor: StateFlow<Color> = _selectedColor.asStateFlow()

    private val _annotations = MutableStateFlow<List<AnnotationStroke>>(emptyList())
    open val annotations: StateFlow<List<AnnotationStroke>> = _annotations.asStateFlow()

    private val _textNotes = MutableStateFlow<Map<Int, List<TextNote>>>(emptyMap())
    open val textNotes: StateFlow<Map<Int, List<TextNote>>> = _textNotes.asStateFlow()

    private val _textOverlays = MutableStateFlow<List<PdfTextOverlay>>(emptyList())
    open val textOverlays: StateFlow<List<PdfTextOverlay>> = _textOverlays.asStateFlow()

    private val _imageOverlays = MutableStateFlow<List<PdfImageOverlay>>(emptyList())
    open val imageOverlays: StateFlow<List<PdfImageOverlay>> = _imageOverlays.asStateFlow()

    private val _redactions = MutableStateFlow<List<PdfRedactionBox>>(emptyList())
    open val redactions: StateFlow<List<PdfRedactionBox>> = _redactions.asStateFlow()

    private sealed class EditHistoryEntry {
        data class Stroke(val stroke: AnnotationStroke) : EditHistoryEntry()
        data class Note(val pageIndex: Int, val note: TextNote) : EditHistoryEntry()
        /** Added if there was nothing [before], deleted if there is nothing [after]. */
        data class Placed(val before: PlacedItem?, val after: PlacedItem?) : EditHistoryEntry()
        data class RedactItem(val item: PdfRedactionBox) : EditHistoryEntry()
        /** A line of [page] was changed: the PDF [before] and [after]. Null is the PDF as it was opened. */
        data class Line(
            val page: Int, val before: File?, val after: File?,
            /** The change can be seen on other pages too. */ val everywhere: Boolean = false
        ) : EditHistoryEntry()
        /** The pages were put in another [order], or some left out, with all that was [dropped] along with them. */
        data class Arrange(
            val before: File?, val after: File?, val order: List<Int>, val dropped: PdfEdits,
            val droppedNotes: Map<Int, List<TextNote>>, val origins: List<Int>
        ) : EditHistoryEntry()
        /** Tools made another PDF of it. [said] is what each of them did. */
        class Applied(val before: Look, val after: Look, val said: List<String>) : EditHistoryEntry()
    }

    /** All that makes up what is shown. */
    private class Look(val edits: PdfEdits, val originalNotes: Map<Int, List<TextNote>>, val origins: List<Int>?, val pages: Int)

    private val _applied = MutableStateFlow<List<String>>(emptyList())
    /** What tools did to the PDF, in this order. */
    val applied: StateFlow<List<String>> = _applied.asStateFlow()

    /** What a tool has just done, or that changes are back from last time. To be said once. */
    val news = MutableStateFlow<String?>(null)

    private val _suggestion = MutableStateFlow<Suggestion?>(null)
    /** A tool that fits the PDF as it was opened. */
    val suggestion: StateFlow<Suggestion?> = _suggestion.asStateFlow()

    private val _origins = MutableStateFlow<List<Int>?>(null)
    /** Which page of the opened PDF each page is, from 0. Null while all are where they were. */
    open val origins: StateFlow<List<Int>?> = _origins.asStateFlow()

    private val undoStack = mutableListOf<EditHistoryEntry>()
    private val redoStack = mutableListOf<EditHistoryEntry>()

    private val _canUndo = MutableStateFlow(false)
    open val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    open val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private fun syncUndoRedoFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
        _applied.value = undoStack.filterIsInstance<EditHistoryEntry.Applied>().flatMap { it.said }
        keepNote()
    }

    // Stroke width configurations for each drawing tool
    private val _highlighterWidth = MutableStateFlow(20f)
    open val highlighterWidth: StateFlow<Float> = _highlighterWidth.asStateFlow()

    private val _markerWidth = MutableStateFlow(8f)
    open val markerWidth: StateFlow<Float> = _markerWidth.asStateFlow()

    private val _eraserWidth = MutableStateFlow(15f)
    open val eraserWidth: StateFlow<Float> = _eraserWidth.asStateFlow()

    fun setHighlighterWidth(width: Float) {
        _highlighterWidth.value = width
    }

    fun setMarkerWidth(width: Float) {
        _markerWidth.value = width
    }

    fun setEraserWidth(width: Float) {
        _eraserWidth.value = width
    }

    // Document management
    private var document: PDDocument? = null
    private var pdfRenderer: PDFRenderer? = null
    private var androidPdfRenderer: AndroidPdfRenderer? = null
    private var androidPdfPfd: ParcelFileDescriptor? = null
    private val documentMutex = Mutex()
    private var stored: StoredDocument? = null
    private var unlockedFile: File? = null
    private var writtenVersion: Pair<File, PdfEdits>? = null
    private var originalNotes: Map<Int, List<TextNote>> = emptyMap()

    private val _rotations = MutableStateFlow<Map<Int, Int>>(emptyMap())
    /** Extra degrees clockwise per page, not saved yet. */
    val rotations: StateFlow<Map<Int, Int>> = _rotations.asStateFlow()

    private val _pageVersions = MutableStateFlow<Map<Int, Int>>(emptyMap())
    /** Goes up when a page has to be drawn again. */
    val pageVersions: StateFlow<Map<Int, Int>> = _pageVersions.asStateFlow()

    private val _pageShapes = MutableStateFlow<List<Float>>(emptyList())
    private val _chapters = MutableStateFlow<List<Chapter>>(emptyList())
    /** The PDF's own table of contents, if it has one. */
    val chapters: StateFlow<List<Chapter>> = _chapters.asStateFlow()

    /** Width divided by height of every page as shown. */
    val pageShapes: StateFlow<List<Float>> = _pageShapes.asStateFlow()

    /** The PDF with the lines changed so far. Null while no line has been changed. */
    private val _rewritten = MutableStateFlow<File?>(null)
    private var rewrittenCount = 0

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private val _isSigned = MutableStateFlow(false)
    val isSigned: StateFlow<Boolean> = _isSigned.asStateFlow()

    private val _lastSaved = MutableStateFlow(PdfEdits())

    /** True while there are changes that are in no saved file yet. */
    val hasUnsavedChanges: StateFlow<Boolean> = combine(
        combine(_annotations, _textNotes, _textOverlays) { a, b, c -> Triple(a, b, c) },
        combine(_imageOverlays, _redactions, _rotations, _rewritten) { a, b, c, d -> PdfEdits(images = a, redactions = b, rotations = c, rewritten = d) },
        _lastSaved
    ) { first, second, saved ->
        second.copy(strokes = first.first, notes = first.second, texts = first.third) != saved
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val thumbnails = object : LruCache<Int, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    // Search Cache with LRU eviction (max 20 pages) to prevent OOM
    private val extractedTextCache = object : LinkedHashMap<Int, PageText>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Int, PageText>) = size > 20
    }

    // Cached internal page links per page
    private val pageLinksCache = mutableMapOf<Int, List<PdfPageLink>>()

    // Search Job Control
    private var searchJob: Job? = null
    
    // Page state tracking for error handling
    sealed class PageRenderState {
        object Idle : PageRenderState()
        object Loading : PageRenderState()
        data class Loaded(val bitmap: Bitmap) : PageRenderState()
        data class Error(val pageIndex: Int, val message: String) : PageRenderState()
    }
    private val _pageStates = MutableStateFlow<Map<Int, PageRenderState>>(emptyMap())
    
    // Current page tracking for memory management
    private var _currentPage: Int = 0
    
    // Safe bitmap lifecycle management - prevents recycled bitmap crashes
    private val activeBitmaps = Collections.synchronizedSet(mutableSetOf<Bitmap>())
    private val uiBitmapRefs = mutableMapOf<Int, Bitmap>()
    
    private fun safeRecycle(bitmap: Bitmap?) {
        bitmap ?: return
        if (!bitmap.isRecycled && !activeBitmaps.contains(bitmap)) {
            bitmap.recycle()
        }
    }
    
    private fun registerActiveBitmap(pageIndex: Int, bitmap: Bitmap) {
        if (bitmap.isRecycled) {
            Log.w("PdfViewerVM", "Skipping active registration for recycled bitmap on page $pageIndex")
            bitmapCache.remove(pageIndex)
            return
        }

        synchronized(activeBitmaps) {
            // Remove old bitmap from active set if exists
            uiBitmapRefs[pageIndex]?.let { oldBitmap ->
                if (oldBitmap !== bitmap) {
                    activeBitmaps.remove(oldBitmap)
                    // Do not call safeRecycle(oldBitmap) here to prevent throwIfCannotDraw crashes,
                    // as Compose may still be drawing the old bitmap asynchronously.
                    // GC will naturally reclaim it once Compose drops its reference.
                }
            }
            // Register new bitmap
            activeBitmaps.add(bitmap)
            uiBitmapRefs[pageIndex] = bitmap
        }
    }
    
    private fun unregisterBitmap(pageIndex: Int) {
        synchronized(activeBitmaps) {
            uiBitmapRefs.remove(pageIndex)?.let { oldBitmap ->
                activeBitmaps.remove(oldBitmap)
            }
        }
    }

    fun releasePage(pageIndex: Int) {
        unregisterBitmap(pageIndex)
    }

    /**
     * Opens [stored] once. Coming back from a tool finds the document, and any unsaved
     * changes, still here.
     */
    fun open(context: Context, stored: StoredDocument, savedPage: Int = 0) {
        if (this.stored?.uri == stored.uri && (loadJob?.isActive == true || document != null)) return
        this.stored?.let { OpenDocumentStore.release(it.key) }
        // Only what nobody else has open can be left over from last time.
        isAlone = !OpenDocumentStore.isInUse(stored.key)
        OpenDocumentStore.acquire(stored.key)
        this.stored = stored
        load(context.applicationContext, stored, "", savedPage)
    }

    /** Tries [password] on the document that is already chosen. It is only ever held in memory. */
    fun unlock(context: Context, password: String) {
        stored?.let { load(context.applicationContext, it, password, _currentPage) }
    }

    private fun load(context: Context, stored: StoredDocument, password: String, savedPage: Int) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = PdfViewerUiState.Loading
            try {
                if (!PDFBoxResourceLoader.isReady()) PDFBoxResourceLoader.init(context)
                withContext(Dispatchers.IO) {
                    closeDocument()
                    val doc = withTimeoutOrNull(30000) {
                        try {
                            PDDocument.load(stored.file, password, MemoryUsageSetting.setupTempFileOnly())
                        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
                            _uiState.value = PdfViewerUiState.PasswordRequired(isIncorrect = password.isNotEmpty())
                            null
                        }
                    }
                    if (doc == null) {
                        if (_uiState.value is PdfViewerUiState.PasswordRequired) return@withContext
                        throw IllegalStateException("Timed out")
                    }
                    val pageCount = doc.numberOfPages
                    // Saving the unlocked copy clears this on the document, so remember it first.
                    val locked = doc.isEncrypted
                    documentMutex.withLock {
                        document = doc
                        pdfRenderer = PDFRenderer(doc)
                        var renderFile = stored.file
                        if (locked) {
                            // Tools and the page renderer cannot take a password, so they work on an
                            // unlocked copy in private storage. It is deleted with the viewer.
                            try {
                                val copy = OpenDocumentStore.versionFile(context, stored, "unlocked")
                                doc.isAllSecurityToBeRemoved = true
                                doc.save(copy)
                                doc.isAllSecurityToBeRemoved = false
                                unlockedFile = copy
                                renderFile = copy
                            } catch (e: Exception) {
                                doc.isAllSecurityToBeRemoved = false
                                Log.w("PdfViewerVM", "No unlocked copy, using the slower renderer", e)
                            }
                        }
                        try {
                            androidPdfPfd = ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY)
                            androidPdfRenderer = AndroidPdfRenderer(androidPdfPfd!!)
                        } catch (e: Throwable) {
                            androidPdfRenderer = null
                            Log.e("PdfViewerVM", "Page renderer unavailable, using PDFBox", e)
                        }
                    }
                    _isLocked.value = locked
                    _isSigned.value = try {
                        doc.signatureDictionaries.isNotEmpty()
                    } catch (e: Exception) {
                        false
                    }
                    _pageShapes.value = shapesOf(doc)
                    peekCount = pageCount
                    val existing = readNotes(doc, pageCount)
                    originalNotes = existing
                    _textNotes.value = existing
                    _lastSaved.value = currentEdits()
                    _currentPage = savedPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                    _uiState.value = PdfViewerUiState.Loaded(pageCount)
                    if (isAlone && !locked) try {
                        bringBack(context, stored)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("PdfViewerVM", "What was changed last time is not there any more: ${e.javaClass.simpleName}")
                    }
                    isAlone = false
                    // After the pages: a long contents list must not hold them up.
                    documentMutex.withLock {
                        document?.let { now ->
                            _chapters.value = Chapters.read(now)
                            _attachments.value = Attachments.list(now)
                        }
                    }
                    // Last of all, and only for what nobody has changed yet.
                    _suggestion.value = null
                    if (_rewritten.value == null && !doc.signatureDictionaries.isNotEmpty()) documentMutex.withLock {
                        if (document === doc) _suggestion.value = Suggestions.of(doc, stored.file.length()) { index ->
                            getPageTextInternal(doc, index)?.chars.orEmpty().count { it.text.isNotBlank() }
                        }?.takeIf { Suggestions.isWanted(context, stored.key, it) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                _uiState.value = PdfViewerUiState.Error("Out of memory")
            } catch (e: Exception) {
                Log.e("PdfViewerVM", "Error loading PDF", e)
                _uiState.value = PdfViewerUiState.Error(e.message ?: "Failed to load PDF")
            }
        }
    }

    private fun readNotes(doc: PDDocument, pageCount: Int): Map<Int, List<TextNote>> {
        val found = mutableMapOf<Int, List<TextNote>>()
        for (i in 0 until pageCount) {
            try {
                val page = doc.getPage(i)
                val annotations = page.annotations
                if (annotations.isEmpty()) continue
                val geometry = PageGeometry.of(page)
                val notes = annotations
                    .filterIsInstance<com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText>()
                    .mapNotNull { note ->
                        val text = note.contents?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val rect = note.rectangle ?: return@mapNotNull null
                        val box = geometry.boxFromPage(
                            rect.lowerLeftX, rect.lowerLeftY, rect.upperRightX, rect.upperRightY
                        )
                        TextNote(text, box.left.coerceIn(0f, 1f), box.top.coerceIn(0f, 1f))
                    }
                if (notes.isNotEmpty()) found[i] = notes
            } catch (e: Exception) {
                Log.w("PdfViewerVM", "Notes on page $i could not be read", e)
            }
        }
        return found
    }

    // region Changes, rotation and working copies

    private fun currentEdits() = PdfEdits(
        strokes = _annotations.value,
        notes = _textNotes.value,
        texts = _textOverlays.value,
        images = _imageOverlays.value,
        redactions = _redactions.value,
        rotations = _rotations.value,
        rewritten = _rewritten.value
    )

    /** The size of the shown page in points, after rotation. */
    suspend fun pageSize(pageIndex: Int): androidx.compose.ui.geometry.Size? = withContext(Dispatchers.IO) {
        documentMutex.withLock {
            val doc = document ?: return@withLock null
            if (pageIndex !in 0 until doc.numberOfPages) return@withLock null
            PageGeometry.of(doc.getPage(pageIndex)).let { androidx.compose.ui.geometry.Size(it.width, it.height) }
        }
    }?.also { pageSizes[pageIndex] = it }

    /** Sizes already asked for, so that moving something never waits for a page being drawn. */
    private fun shapesOf(doc: PDDocument): List<Float> = doc.pages.map { page ->
        try {
            PageGeometry.of(page).let { it.width / it.height }.takeIf { it.isFinite() && it > 0f }
        } catch (e: Exception) {
            null
        } ?: (1f / 1.414f)
    }

    private val pageSizes = java.util.concurrent.ConcurrentHashMap<Int, androidx.compose.ui.geometry.Size>()

    private suspend fun knownPageSize(pageIndex: Int) = pageSizes[pageIndex] ?: pageSize(pageIndex)

    /** True if this page has typed text or a picture that is not saved yet. Those cannot be turned. */
    fun mustSaveBeforeRotating(pages: Collection<Int>): Boolean = currentEdits().let { edits ->
        pages.any { edits.hasFixedItemsOn(it) }
    }

    /** Turns [pages] at once, along with their drawings, notes and search marks. */
    suspend fun rotatePages(pages: Collection<Int>, degrees: Int) {
        if (degrees % 360 == 0 || mustSaveBeforeRotating(pages)) return
        withContext(Dispatchers.IO) {
            documentMutex.withLock {
                val doc = document ?: return@withLock
                var edits = currentEdits()
                for (index in pages.filter { it in 0 until doc.numberOfPages }) {
                    val page = doc.getPage(index)
                    val before = PageGeometry.of(page)
                    val aspect = before.width / before.height
                    edits = edits.rotated(index, degrees, aspect)
                    originalNotes = originalNotes.mapValues { (i, notes) ->
                        if (i == index) notes.map { it.rotated(degrees) } else notes
                    }
                    turnHistory(index, degrees, aspect)
                    page.rotation = QuarterTurn.normalize(page.rotation + degrees)
                    extractedTextCache.remove(index)
                    pageLinksCache.remove(index)
                    pageSizes.remove(index)
                    bitmapCache.remove(index)
                    synchronized(thumbnails) { thumbnails.remove(index) }
                }
                _annotations.value = edits.strokes
                _textNotes.value = edits.notes
                _redactions.value = edits.redactions
                _rotations.value = edits.rotations
                _searchState.update { state ->
                    state.copy(matches = state.matches.map { match ->
                        if (match.pageIndex in pages) {
                            match.copy(rects = match.rects.map { QuarterTurn.box(it, degrees) })
                        } else match
                    })
                }
                if (degrees % 180 != 0) _pageShapes.update { shapes ->
                    shapes.mapIndexed { index, shape -> if (index in pages) 1f / shape else shape }
                }
                _pageVersions.update { versions ->
                    versions + pages.associateWith { (versions[it] ?: 0) + 1 }
                }
            }
        }
    }

    private fun turnHistory(page: Int, degrees: Int, aspect: Float) {
        fun turn(entry: EditHistoryEntry, page: Int): EditHistoryEntry = when (entry) {
            is EditHistoryEntry.Stroke ->
                if (entry.stroke.pageIndex == page) entry.copy(stroke = entry.stroke.rotated(QuarterTurn.normalize(degrees), aspect)) else entry
            is EditHistoryEntry.Note ->
                if (entry.pageIndex == page) entry.copy(note = entry.note.rotated(degrees)) else entry
            is EditHistoryEntry.RedactItem ->
                if (entry.item.pageIndex == page) entry.copy(item = entry.item.rotated(degrees)) else entry
            else -> entry
        }
        // From the latest step backwards: before pages were moved, this one had another number.
        fun turnAll(steps: MutableList<EditHistoryEntry>, across: (EditHistoryEntry.Arrange, Int) -> Int?) {
            var number: Int? = page
            for (i in steps.indices.reversed()) {
                val at = number ?: return
                val step = steps[i]
                // What was there before a tool is kept with it, as it was.
                if (step is EditHistoryEntry.Applied) return
                if (step is EditHistoryEntry.Arrange) number = across(step, at) else steps[i] = turn(step, at)
            }
        }
        turnAll(undoStack) { step, at -> step.order.getOrNull(at) }
        turnAll(redoStack) { step, at -> step.order.indexOf(at).takeIf { it >= 0 } }
    }

    /**
     * The PDF as it looks now, for sharing, printing and every tool. This is the original when
     * nothing changed, the unlocked copy if it had a password, or a new file with the changes.
     */
    suspend fun currentFile(context: Context, onProgress: (Float) -> Unit = {}): File {
        val stored = checkNotNull(stored) { "No document" }
        val edits = currentEdits()
        val base = edits.rewritten ?: unlockedFile ?: stored.file
        if (!hasChanges(edits)) return base
        writtenVersion?.let { (file, written) -> if (written == edits && file.exists()) return file }
        val target = OpenDocumentStore.versionFile(context, stored, "edited")
        val changed = edits.redactions.map { it.pageIndex }.toSet()
        // Only pages whose notes changed are rewritten; the others keep theirs untouched.
        val notes = (edits.notes.keys + originalNotes.keys)
            .filter { it in changed || edits.notes[it].orEmpty() != originalNotes[it].orEmpty() }
            .associateWith { edits.notes[it].orEmpty() }
        PdfEditWriter(context.applicationContext).write(base, edits.copy(notes = notes), target, onProgress = onProgress)
        writtenVersion = target to edits
        return target
    }

    private fun hasChanges(edits: PdfEdits) = edits.copy(notes = emptyMap()) != PdfEdits() || edits.notes != originalNotes

    /** True if the PDF is exactly the file that was opened. */
    fun isUntouched(): Boolean = !hasChanges(currentEdits())

    fun saveCopy(context: Context, outputUri: Uri) {
        viewModelScope.launch {
            _saveState.value = SaveState.Saving(0f)
            try {
                val edits = currentEdits()
                val file = currentFile(context) { _saveState.value = SaveState.Saving(it) }
                withContext(Dispatchers.IO) {
                    val out = checkNotNull(context.contentResolver.openOutputStream(outputUri)) { "No output" }
                    out.use { file.inputStream().use { input -> input.copyTo(it) } }
                }
                _lastSaved.value = edits
                // What is saved needs no bringing back.
                linesFolder?.let { File(it, NOTE).delete() }
                _saveState.value = SaveState.Success(outputUri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("PdfViewerVM", "Saving failed", e)
                _saveState.value = SaveState.Error(e.message ?: "Unknown error")
            }
        }
    }

    fun clearSaveState() {
        _saveState.value = SaveState.Idle
    }

    /** A small picture of a page for the page strip and the page grid. */
    suspend fun loadThumbnail(pageIndex: Int): Bitmap? {
        synchronized(thumbnails) { thumbnails.get(pageIndex) }?.let { return it }
        untilCalm()
        return withContext(Dispatchers.IO) {
            documentMutex.withLock {
                synchronized(thumbnails) { thumbnails.get(pageIndex) }?.let { return@withLock it }
                try {
                    val picture = androidPdfRenderer?.let { renderer -> try {
                        renderer.openPage(pageIndex).use { page ->
                            val scale = THUMBNAIL_PX / maxOf(page.width, page.height)
                            val bitmap = Bitmap.createBitmap(
                                (page.width * scale).toInt().coerceAtLeast(1),
                                (page.height * scale).toInt().coerceAtLeast(1),
                                Bitmap.Config.ARGB_8888
                            )
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            PdfEditWriter.turned(bitmap, _rotations.value[pageIndex] ?: 0)
                        }
                    } catch (e: Exception) {
                        null
                    } } ?: pdfRenderer?.renderImage(pageIndex, 0.35f)
                    picture?.also { synchronized(thumbnails) { thumbnails.put(pageIndex, it) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w("PdfViewerVM", "No thumbnail for page $pageIndex: ${e.javaClass.simpleName}")
                    null
                }
            }
        }
    }

    // endregion

    // Update current page for memory management
    fun updateCurrentPage(pageIndex: Int) {
        _currentPage = pageIndex
    }
    
    // Retry a failed page render
    fun retryPage(pageIndex: Int) {
        unregisterBitmap(pageIndex)
        bitmapCache.remove(pageIndex)
    }
    
    fun getPageState(pageIndex: Int): PageRenderState {
        return _pageStates.value[pageIndex] ?: PageRenderState.Idle
    }

    fun setTool(tool: PdfTool) {
        // Bolt: Logic Conflict Fix - Ensure state cleanup on transition

        // 1. If leaving Search mode
        if (_toolState.value is PdfTool.Search && tool !is PdfTool.Search) {
            stopSearch() // Stop any active search
        }

        // 2. If entering Search mode
        if (tool is PdfTool.Search) {
            // Ensure edit tools are deactivated to prevent ghost interactions
            _selectedAnnotationTool.value = AnnotationTool.NONE
        }

        // 3. If entering Edit mode
        if (tool is PdfTool.Edit) {
            clearSearch() // Clear search results entirely
        }

        // 4. Update tool state
        _toolState.value = tool

        // 5. Reset specific annotation tool if we leave Edit mode
        if (tool !is PdfTool.Edit) {
            _selectedAnnotationTool.value = AnnotationTool.NONE
            _selectedItem.value = null
        }
    }

    fun setAnnotationTool(tool: AnnotationTool) {
        _selectedAnnotationTool.value = tool
        _selectedItem.value = null
        if (tool != AnnotationTool.NONE && _toolState.value !is PdfTool.Edit) {
            setTool(PdfTool.Edit)
        }
    }

    fun setColor(color: Color) {
        _selectedColor.value = color
    }

    fun addAnnotation(stroke: AnnotationStroke) {
        if (_annotations.value.size >= MAX_ANNOTATIONS) return
        _annotations.value = _annotations.value + stroke
        undoStack.add(EditHistoryEntry.Stroke(stroke))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    // region What tools made of it

    private var isAlone = false

    fun settleSuggestion(context: Context, refused: Boolean) {
        val now = _suggestion.value ?: return
        _suggestion.value = null
        stored?.let { Suggestions.settle(context, it.key, now, refused) }
    }

    // How it was when it was opened, for looking back. Apart from the rest, so that neither waits for the other.
    private val peekMutex = Mutex()
    private var peekRenderer: AndroidPdfRenderer? = null
    private var peekFile: ParcelFileDescriptor? = null
    private var peekCount = 0
    private val peeked = object : android.util.LruCache<Int, Bitmap>(3) {}

    /** The page [index] came from in the file, as far as that can be said. */
    fun originalIndex(index: Int): Int {
        _origins.value?.getOrNull(index)?.let { return it }
        val now = (_uiState.value as? PdfViewerUiState.Loaded)?.totalPages ?: return index
        // Halved pages come in pairs. Nothing else changes how many there are without saying which.
        return if (peekCount == 0 || peekCount == now) index else (index.toLong() * peekCount / now).toInt()
    }

    suspend fun originalPage(index: Int): Bitmap? = withContext(Dispatchers.IO) {
        peekMutex.withLock {
            peeked.get(index)?.let { return@withLock it }
            val file = unlockedFile ?: stored?.file ?: return@withLock null
            try {
                val renderer = try {
                    peekRenderer ?: ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { opened ->
                        peekFile = opened
                        AndroidPdfRenderer(opened).also { peekRenderer = it }
                    }
                } catch (e: Throwable) {
                    null
                }
                val drawn = if (renderer == null) null else try { renderer.openPage(index).use { page ->
                    val scale = (PEEK_PX / page.width).coerceAtMost(4f)
                    Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(android.graphics.Color.WHITE)
                        page.render(it, null, null, AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                } } catch (e: Exception) { null }
                // Slower, but copes with some files Android refuses.
                val picture = drawn ?: PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { PDFRenderer(it).renderImage(index, 1.5f) }
                picture?.also { peeked.put(index, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("PdfViewerVM", "The original page cannot be shown", e)
                null
            }
        }
    }

    private suspend fun closePeek() = peekMutex.withLock {
        peeked.evictAll()
        runCatching { peekRenderer?.close() }
        runCatching { peekFile?.close() }
        peekRenderer = null
        peekFile = null
    }
    /** Several viewers may have the same PDF open. */
    private var ownFolder = "lines/${System.nanoTime()}"

    private fun newVersion(context: Context, stored: StoredDocument): File =
        OpenDocumentStore.versionFile(context, stored, "$ownFolder/${rewrittenCount++}").also { linesFolder = it.parentFile?.parentFile }

    /** Whether there is a PDF whose place something can take. */
    val isOpen get() = stored != null && _uiState.value is PdfViewerUiState.Loaded

    private fun look() = Look(currentEdits(), originalNotes, _origins.value, (_uiState.value as? PdfViewerUiState.Loaded)?.totalPages ?: 0)

    /** How a [file] looks that nothing was done to yet. Fails if it does not open. */
    private suspend fun freshLook(file: File): Look = withContext(Dispatchers.IO) {
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val count = doc.numberOfPages
            check(count > 0) { "No pages" }
            val notes = readNotes(doc, count)
            Look(PdfEdits(notes = notes, rewritten = file), notes, null, count)
        }
    }

    /**
     * Takes [made], which a tool has made of [currentFile], in the place of the PDF. One undo brings back all as it was before.
     * The PDF that was opened is not touched, and nothing is saved.
     */
    suspend fun applyMade(context: Context, made: File, said: String) {
        val stored = checkNotNull(stored) { "No document" }
        val target = newVersion(context, stored)
        val before = look()
        val after = try {
            withContext(Dispatchers.IO) { if (!made.renameTo(target)) made.copyTo(target, overwrite = true) }
            // With as many pages, they are still the same ones, for bookmarks and the last page.
            freshLook(target).let { if (it.pages == before.pages) Look(it.edits, it.originalNotes, before.origins, it.pages) else it }
        } catch (e: Throwable) {
            target.parentFile?.deleteRecursively()
            throw e
        }
        // From here on it is done as a whole, also if the tool is left meanwhile.
        withContext(NonCancellable) {
            undoStack.add(EditHistoryEntry.Applied(before, after, listOf(said)))
            redoStack.clear()
            show(after)
            thin()
            syncUndoRedoFlags()
            news.value = said
        }
    }

    private suspend fun show(look: Look) {
        clearSearch()
        _annotations.value = look.edits.strokes
        _textNotes.value = look.edits.notes
        _textOverlays.value = look.edits.texts
        _imageOverlays.value = look.edits.images
        _redactions.value = look.edits.redactions
        _rotations.value = look.edits.rotations
        originalNotes = look.originalNotes
        _origins.value = look.origins
        _selectedItem.value = null
        // Never more pages on the screen than there are in the PDF.
        val shrinks = look.pages < ((_uiState.value as? PdfViewerUiState.Loaded)?.totalPages ?: 0)
        if (shrinks) _uiState.value = PdfViewerUiState.Loaded(look.pages)
        showVersion(look.edits.rewritten, 0, everywhere = true)
        if (!shrinks) _uiState.value = PdfViewerUiState.Loaded(look.pages)
    }

    private fun showSoon(look: Look) {
        // At once, so that saving starts from the right one.
        _rewritten.value = look.edits.rewritten
        viewModelScope.launch {
            try {
                show(look)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("PdfViewerVM", "The other version cannot be shown", e)
            }
        }
    }

    /** Takes back what is at [index] in [applied], and all that came after it. One redo brings all of that back. */
    fun undoApplied(index: Int) {
        var seen = 0
        val at = undoStack.indexOfFirst { step -> step is EditHistoryEntry.Applied && run { seen += step.said.size; seen > index } }
        val step = undoStack.getOrNull(at) as? EditHistoryEntry.Applied ?: return
        val gone = undoStack.subList(at, undoStack.size)
        val again = EditHistoryEntry.Applied(step.before, look(), gone.filterIsInstance<EditHistoryEntry.Applied>().flatMap { it.said })
        gone.clear()
        redoStack.clear()
        redoStack.add(again)
        showSoon(step.before)
        syncUndoRedoFlags()
    }

    /** True if pages were covered for good, or are about to be. Those are pictures then. */
    fun hasCoveredPages() = _redactions.value.isNotEmpty() || undoStack.any { it is EditHistoryEntry.Applied && it.before.edits.redactions.isNotEmpty() }

    /** Lets go of the oldest steps when there are many versions, or very large ones. */
    private fun thin() {
        fun tools() = undoStack.count { it is EditHistoryEntry.Applied }
        fun bytes() = versions().sumOf { it.length() }
        while (tools() > 1 && (tools() > MOST_VERSIONS || bytes() > MOST_BYTES)) {
            while (undoStack.removeAt(0) !is EditHistoryEntry.Applied) Unit
        }
        val kept = versions()
        linesFolder?.listFiles()?.filter { it.isDirectory && kept.none { file -> file.parentFile == it } }?.forEach { it.deleteRecursively() }
    }

    private fun versions(): Set<File> = (undoStack + redoStack).flatMap {
        when (it) {
            is EditHistoryEntry.Line -> listOf(it.before, it.after)
            is EditHistoryEntry.Arrange -> listOf(it.before, it.after)
            is EditHistoryEntry.Applied -> listOf(it.before.edits.rewritten, it.after.edits.rewritten)
            else -> emptyList()
        }
    }.plus(_rewritten.value).filterNotNull().toSet()

    /** Android may stop the app at any time. With this note the changed version is found again. Never for a PDF with a password. */
    private fun keepNote() {
        val folder = linesFolder ?: return
        val now = _rewritten.value
        val note = File(folder, NOTE)
        try {
            if (now == null || now == _lastSaved.value.rewritten || _isLocked.value) { note.delete(); return }
            val said = org.json.JSONObject().put("version", now.parentFile?.name).put("said", org.json.JSONArray(_applied.value))
            _origins.value?.let { said.put("origins", org.json.JSONArray(it)) }
            val fresh = File(folder, "$NOTE.new")
            fresh.writeText(said.toString())
            fresh.renameTo(note)
        } catch (e: java.io.IOException) {
            Log.w("PdfViewerVM", "No note of the changes: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun bringBack(context: Context, stored: StoredDocument) {
        val all = File(stored.file.parentFile, "lines").listFiles().orEmpty().filter { it.isDirectory }
        val folder = all.filter { File(it, NOTE).isFile }.maxByOrNull { File(it, NOTE).lastModified() }
        all.forEach { if (it != folder) it.deleteRecursively() }
        if (folder == null) return
        val note = org.json.JSONObject(File(folder, NOTE).readText())
        val file = File(File(folder, note.getString("version")), stored.file.name)
        if (!file.isFile) { folder.deleteRecursively(); return }
        val said = note.getJSONArray("said").let { list -> List(list.length()) { list.getString(it) } }.ifEmpty { listOf(context.getString(com.yourname.pdftoolkit.R.string.applied_before)) }
        val before = look()
        val after = freshLook(file).let { Look(it.edits, it.originalNotes, note.optJSONArray("origins")?.let { list -> List(list.length()) { i -> list.getInt(i) } }?.takeIf { from -> from.size == it.pages }, it.pages) }
        ownFolder = "lines/${folder.name}"
        linesFolder = folder
        rewrittenCount = (folder.listFiles().orEmpty().mapNotNull { it.name.toIntOrNull() }.maxOrNull() ?: 0) + 1
        undoStack.add(EditHistoryEntry.Applied(before, after, said))
        show(after)
        syncUndoRedoFlags()
        news.value = context.getString(com.yourname.pdftoolkit.R.string.applied_back)
    }

    // endregion

    // region The page's own text

    private var linesFolder: File? = null

    /** The lines of a page that can be changed, by their number. Empty for a scan, null if it cannot be read. */
    suspend fun editableLines(pageIndex: Int): List<LineOnPage>? = withContext(Dispatchers.IO) {
        documentMutex.withLock {
            val doc = document ?: return@withLock null
            try {
                val geometry = PageGeometry.of(doc.getPage(pageIndex))
                LineReader.read(doc, pageIndex).lines.mapIndexedNotNull { number, line ->
                    // Scans often carry their words invisibly. Changing those would change nothing to see.
                    if (line.first.invisible) null else LineOnPage.of(pageIndex, number, line, geometry)
                }
            } catch (e: Exception) {
                Log.w("PdfViewerVM", "Lines of page $pageIndex cannot be read: ${e.javaClass.simpleName}")
                null
            }
        }
    }

    /** How a part of a line looks, for typing in its place. Null if that cannot be told. */
    suspend fun typingLook(context: Context, page: Int, line: Int, start: Int, end: Int): TypingLook? = withContext(Dispatchers.IO) {
        documentMutex.withLock {
            try {
                document?.let { LineEditor(it, BundledFaces.of(context), OwnFonts.of(context)).look(page, line, start, end) }
            } catch (e: Exception) {
                Log.w("PdfViewerVM", "The look of a line cannot be told: ${e.javaClass.simpleName}")
                null
            }
        }
    }

    /** The page by itself, to try changes of its words on. Null if that does not work: then they are shown in letters that are alike. */
    internal suspend fun rehearsal(context: Context, page: Int): Rehearsal? = withContext(Dispatchers.IO) {
        if (QuarterTurn.normalize(_rotations.value[page] ?: 0) != 0) return@withContext null
        documentMutex.withLock {
            try {
                document?.let { Rehearsal.of(context, it, page) }
            } catch (e: Exception) {
                Log.w("PdfViewerVM", "No rehearsal for page $page: ${e.javaClass.simpleName}")
                null
            }
        }
    }

    /**
     * Writes the PDF again with other words in some lines of [page] and shows that. Nothing the user opened is touched:
     * this is a private copy until it is saved.
     */
    internal suspend fun rewriteText(context: Context, page: Int, changes: List<LineChange>, more: List<String> = emptyList(), hold: Hold? = null) {
        val stored = checkNotNull(stored) { "No document" }
        val before = _rewritten.value
        val target = newVersion(context, stored)
        var everywhere = false
        withContext(Dispatchers.IO) {
            val own = OwnFonts.of(context)
            var source = before ?: unlockedFile ?: stored.file
            val withFont = File(target.parentFile, "with_font.pdf")
            try {
                // A font for all of the PDF goes in first. Then the new words can simply be written in it.
                PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    val added = LineEditor(doc, BundledFaces.of(context), own).missingFonts(page, changes.map { it.number }).sumOf { name ->
                        own(name)?.takeIf { it.everywhere }?.let { FontStoring.store(doc, it, name) } ?: 0
                    }
                    if (added > 0) {
                        doc.save(withFont)
                        source = withFont
                        everywhere = true
                    }
                }
                PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    LineEditor(doc, BundledFaces.of(context), own).replace(page, changes, more, hold)
                    doc.save(target)
                }
            } catch (e: Throwable) {
                target.parentFile?.deleteRecursively()
                throw e
            } finally {
                withFont.delete()
            }
        }
        showVersion(target, page, everywhere)
        undoStack.add(EditHistoryEntry.Line(page, before, target, everywhere))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    /** The PDF as it is now, but without what was only drawn or placed on it, and with [turns] still to be made. */
    fun currentFile(): File? = _rewritten.value ?: unlockedFile ?: stored?.file
    val turns: Map<Int, Int> get() = _rotations.value

    /** False if something lies on the pages that would not move along when they are cropped. */
    fun canCropHere(): Boolean = currentEdits().let {
        it.strokes.isEmpty() && it.texts.isEmpty() && it.images.isEmpty() && it.redactions.isEmpty() && it.notes.values.all { notes -> notes.isEmpty() }
    }

    /** Makes another version of the PDF that looks different on all pages, and shows it. Undo brings back the one before. */
    suspend fun remake(context: Context, work: suspend (source: File, target: File) -> Unit) {
        val stored = checkNotNull(stored) { "No document" }
        val before = _rewritten.value
        val source = checkNotNull(currentFile())
        val target = newVersion(context, stored)
        try {
            work(source, target)
        } catch (e: Throwable) {
            target.parentFile?.deleteRecursively()
            throw e
        }
        clearSearch()
        showVersion(target, 0, everywhere = true)
        undoStack.add(EditHistoryEntry.Line(0, before, target, everywhere = true))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    /**
     * Shows the pages in this [order], from 0, without those that are missing in it. Drawings and notes go along.
     * Undo puts everything back.
     */
    suspend fun arrangePages(context: Context, order: List<Int>) {
        val stored = checkNotNull(stored) { "No document" }
        val count = (_uiState.value as? PdfViewerUiState.Loaded)?.totalPages ?: return
        if (order == (0 until count).toList()) return
        val before = _rewritten.value
        val target = newVersion(context, stored)
        try {
            PageArranger.arrange(checkNotNull(currentFile()), target, order)
        } catch (e: Throwable) {
            target.parentFile?.deleteRecursively()
            throw e
        }
        val kept = order.toSet()
        val entry = EditHistoryEntry.Arrange(
            before, target, order, currentEdits().moved { it.takeIf { page -> page !in kept } }, originalNotes.filterKeys { it !in kept },
            _origins.value ?: (0 until count).toList()
        )
        undoStack.add(entry)
        redoStack.clear()
        syncUndoRedoFlags()
        showArranged(entry, forward = true)
    }

    private suspend fun showArranged(step: EditHistoryEntry.Arrange, forward: Boolean) {
        clearSearch()
        val place = HashMap<Int, Int>().apply { step.order.forEachIndexed { now, was -> if (forward) put(was, now) else put(now, was) } }
        var edits = currentEdits().moved(place::get)
        originalNotes = originalNotes.moved(place::get)
        if (!forward) {
            edits += step.dropped
            originalNotes = originalNotes + step.droppedNotes
        }
        _annotations.value = edits.strokes
        _textNotes.value = edits.notes
        _textOverlays.value = edits.texts
        _imageOverlays.value = edits.images
        _redactions.value = edits.redactions
        _rotations.value = edits.rotations
        _selectedItem.value = null
        _origins.value = (if (forward) step.order.map { step.origins[it] } else step.origins).takeIf { it != it.indices.toList() }
        val count = if (forward) step.order.size else step.origins.size
        val pictures = synchronized(thumbnails) { place.mapNotNull { (was, now) -> thumbnails.get(was)?.let { now to it } } }
        // Never more pages on the screen than there are in the PDF.
        val shrinks = count < ((_uiState.value as? PdfViewerUiState.Loaded)?.totalPages ?: 0)
        if (shrinks) _uiState.value = PdfViewerUiState.Loaded(count)
        showVersion(if (forward) step.after else step.before, 0, everywhere = true) {
            synchronized(thumbnails) { pictures.forEach { (now, picture) -> thumbnails.put(now, picture) } }
        }
        if (!shrinks) _uiState.value = PdfViewerUiState.Loaded(count)
    }

    private fun arrangeAgain(step: EditHistoryEntry.Arrange, forward: Boolean) {
        // At once, so that saving starts from the right one.
        _rewritten.value = if (forward) step.after else step.before
        viewModelScope.launch {
            try {
                showArranged(step, forward)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("PdfViewerVM", "The other order cannot be shown", e)
            }
        }
    }

    private fun goTo(version: File?, page: Int, everywhere: Boolean) {
        // At once, so that saving and further changes start from the right one.
        _rewritten.value = version
        viewModelScope.launch {
            try {
                showVersion(version, page, everywhere)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("PdfViewerVM", "The other version cannot be shown", e)
            }
        }
    }

    /** Swaps the PDF behind the pages. Unless the change is [everywhere], only [page] is drawn again. */
    private suspend fun showVersion(file: File?, page: Int, everywhere: Boolean, before: () -> Unit = {}) {
        _rewritten.value = file
        withContext(Dispatchers.IO) {
            documentMutex.withLock {
                val stored = stored ?: return@withLock
                val source = file ?: unlockedFile ?: stored.file
                val new = PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly())
                _rotations.value.forEach { (index, degrees) ->
                    new.getPage(index).let { it.rotation = QuarterTurn.normalize(it.rotation + degrees) }
                }
                document?.close()
                document = new
                pdfRenderer = PDFRenderer(new)
                try {
                    androidPdfRenderer?.close()
                    androidPdfPfd?.close()
                } catch (e: Exception) {
                    Log.w("PdfViewerVM", "Closing the old version: ${e.javaClass.simpleName}")
                }
                androidPdfRenderer = null
                androidPdfPfd = null
                try {
                    androidPdfPfd = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
                    androidPdfRenderer = AndroidPdfRenderer(androidPdfPfd!!)
                } catch (e: Throwable) {
                    Log.e("PdfViewerVM", "Page renderer unavailable, using PDFBox", e)
                }
                val changed = if (everywhere) 0 until maxOf(new.numberOfPages, _pageShapes.value.size) else page..page
                changed.forEach {
                    extractedTextCache.remove(it)
                    bitmapCache.remove(it)
                    synchronized(thumbnails) { thumbnails.remove(it) }
                }
                if (everywhere) {
                    // Cropped pages have another size, and their links are elsewhere.
                    pageLinksCache.clear()
                    pageSizes.clear()
                    _pageShapes.value = shapesOf(new)
                }
                before()
                _chapters.value = Chapters.read(new)
                if (_attachments.value.isNotEmpty()) _attachments.value = Attachments.list(new)
                _pageVersions.update { versions -> versions + changed.associateWith { (versions[it] ?: 0) + 1 } }
            }
        }
    }

    // endregion

    // region Contents, marks and attached files

    private val _attachments = MutableStateFlow<List<Attachment>>(emptyList())
    /** The files inside the PDF. */
    val attachments: StateFlow<List<Attachment>> = _attachments.asStateFlow()

    /** Changes the PDF's own contents. This is a new version like any other: it can be undone, and is only here until it is saved. */
    suspend fun changeChapters(context: Context, change: ChapterChange) {
        val stored = checkNotNull(stored) { "No document" }
        val before = _rewritten.value
        val source = checkNotNull(currentFile())
        val target = newVersion(context, stored)
        try {
            withContext(Dispatchers.IO) {
                PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    Chapters.change(doc, change)
                    doc.save(target)
                }
            }
        } catch (e: Throwable) {
            target.parentFile?.deleteRecursively()
            throw e
        }
        showVersion(target, _currentPage, everywhere = false)
        undoStack.add(EditHistoryEntry.Line(_currentPage, before, target))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    /** Highlights, lines on words and notes, in the order of the pages. */
    internal suspend fun marks(): List<PageMark> = withContext(Dispatchers.IO) {
        val shapes = _pageShapes.value
        val inPdf = documentMutex.withLock { document?.let(MarksList::inPdf).orEmpty() }
        val drawn = MarksList.drawn(_annotations.value) { page -> 1f / (shapes.getOrNull(page) ?: 0.7071f) }
        (inPdf + drawn + MarksList.notes(_textNotes.value)).sortedWith(compareBy({ it.page }, { it.top }))
    }

    /** Only those in the PDF. For a long one this takes a moment. */
    internal suspend fun marksInPdf(): List<PageMark> = withContext(Dispatchers.IO) { documentMutex.withLock { document?.let(MarksList::inPdf).orEmpty() } }

    suspend fun saveAttachment(attachment: Attachment, target: File) = withContext(Dispatchers.IO) {
        documentMutex.withLock { Attachments.copy(checkNotNull(document), attachment.index, target) }
    }

    // endregion

    // region Stamps, typed text and pictures

    private val _selectedItem = MutableStateFlow<String?>(null)
    /** The id of the stamp, text or picture that shows its handles. */
    open val selectedItem: StateFlow<String?> = _selectedItem.asStateFlow()

    fun selectItem(id: String?) {
        _selectedItem.value = id
    }

    /** Puts a stamp around the spot that was tapped, or text to the right of it. */
    fun placeText(page: Int, at: Offset, text: String, fontSizePt: Float, color: Color, isStamp: Boolean) {
        if (text.isBlank()) return
        viewModelScope.launch {
            val size = knownPageSize(page) ?: return@launch
            val item = PdfTextOverlay(
                pageIndex = page, x = at.x, y = at.y, text = text.trim(), fontSizePt = fontSizePt, color = color, isStamp = isStamp,
                wrapAt = if (isStamp) Float.MAX_VALUE else ((1f - at.x) * size.width / fontSizePt - 1f).coerceAtLeast(6f)
            )
            val middle = Offset(at.x * size.width, at.y * size.height)
            add((if (isStamp) item.placed(size, middle) else item).inside(size))
        }
    }

    /** Puts a picture around the spot that was tapped, in its own proportions. */
    fun placePicture(context: Context, page: Int, at: Offset, uri: Uri) {
        val resolver = context.applicationContext
        viewModelScope.launch {
            val size = knownPageSize(page) ?: return@launch
            val shape = withContext(Dispatchers.IO) { Pictures.shape(resolver, uri) }
            // As large as fits a frame of 40 by 30 percent of the page.
            val width = minOf(size.width * 0.4f, size.height * 0.3f * shape)
            val item = PdfImageOverlay(
                pageIndex = page, x = 0f, y = 0f, widthNorm = width / size.width, heightNorm = width / shape / size.height, uri = uri
            )
            add(item.placed(size, Offset(at.x * size.width, at.y * size.height)).inside(size))
        }
    }

    /** What was just placed can be moved at once, and the next tap does not place another. */
    private fun add(item: PlacedItem) {
        changeItem(null, item)
        _selectedAnnotationTool.value = AnnotationTool.NONE
        _selectedItem.value = item.id
    }

    /** One step that can be undone. Nothing [before] adds, nothing [after] deletes. */
    fun changeItem(before: PlacedItem?, after: PlacedItem?) {
        if (before == after) return
        show(before, after)
        undoStack.add(EditHistoryEntry.Placed(before, after))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    /** Sizes and turns the item around its middle, or whatever else [change] does with it. */
    fun adjustItem(id: String, change: (PlacedItem, page: androidx.compose.ui.geometry.Size) -> PlacedItem) {
        viewModelScope.launch {
            val page = itemById(id)?.pageIndex ?: return@launch
            val size = knownPageSize(page) ?: return@launch
            itemById(id)?.let { changeItem(it, change(it, size)) }
        }
    }

    fun duplicateItem(id: String) {
        viewModelScope.launch {
            val item = itemById(id) ?: return@launch
            val size = knownPageSize(item.pageIndex) ?: return@launch
            val new = java.util.UUID.randomUUID().toString()
            val copy = when (item) {
                is PdfTextOverlay -> item.copy(id = new)
                is PdfImageOverlay -> item.copy(id = new)
            }
            add(copy.placed(size, copy.box(size).middle + Offset(18f, 18f)))
        }
    }

    fun itemById(id: String?): PlacedItem? =
        _textOverlays.value.firstOrNull { it.id == id } ?: _imageOverlays.value.firstOrNull { it.id == id }

    private fun show(before: PlacedItem?, after: PlacedItem?) {
        when (after) {
            null -> {
                _textOverlays.value = _textOverlays.value.filterNot { it.id == before?.id }
                _imageOverlays.value = _imageOverlays.value.filterNot { it.id == before?.id }
                if (_selectedItem.value == before?.id) _selectedItem.value = null
            }
            is PdfTextOverlay -> _textOverlays.value = _textOverlays.value.with(after)
            is PdfImageOverlay -> _imageOverlays.value = _imageOverlays.value.with(after)
        }
    }

    private fun <T : PlacedItem> List<T>.with(item: T): List<T> =
        if (any { it.id == item.id }) map { if (it.id == item.id) item else it } else this + item

    // endregion

    fun addRedaction(box: PdfRedactionBox) {
        _redactions.value = _redactions.value + box
        undoStack.add(EditHistoryEntry.RedactItem(box))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    fun undoAnnotation() {
        if (undoStack.isNotEmpty()) {
            val entry = undoStack.removeAt(undoStack.lastIndex)
            redoStack.add(if (entry is EditHistoryEntry.Applied) EditHistoryEntry.Applied(entry.before, look(), entry.said) else entry)
            when (entry) {
                is EditHistoryEntry.Applied -> showSoon(entry.before)
                is EditHistoryEntry.Stroke -> {
                    val list = _annotations.value.toMutableList()
                    val idx = list.lastIndexOf(entry.stroke)
                    if (idx >= 0) list.removeAt(idx)
                    _annotations.value = list
                }
                is EditHistoryEntry.Note -> {
                    val notes = _textNotes.value.toMutableMap()
                    val list = notes[entry.pageIndex]?.toMutableList()
                    if (list != null) {
                        val idx = list.lastIndexOf(entry.note)
                        if (idx >= 0) list.removeAt(idx)
                        if (list.isEmpty()) notes.remove(entry.pageIndex) else notes[entry.pageIndex] = list
                        _textNotes.value = notes
                    }
                }
                is EditHistoryEntry.Placed -> show(entry.after, entry.before)
                is EditHistoryEntry.Line -> goTo(entry.before, entry.page, entry.everywhere)
                is EditHistoryEntry.Arrange -> arrangeAgain(entry, forward = false)
                is EditHistoryEntry.RedactItem -> {
                    _redactions.value = _redactions.value.filterNot { it.id == entry.item.id }
                }
            }
            syncUndoRedoFlags()
            return
        }
    }

    fun redoAnnotation() {
        if (redoStack.isEmpty()) return
        val entry = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(entry)
        when (entry) {
            is EditHistoryEntry.Stroke -> _annotations.value = _annotations.value + entry.stroke
            is EditHistoryEntry.Note -> {
                val updated = _textNotes.value.toMutableMap()
                val list = updated[entry.pageIndex]?.toMutableList() ?: mutableListOf()
                list.add(entry.note)
                updated[entry.pageIndex] = list
                _textNotes.value = updated
            }
            is EditHistoryEntry.Placed -> show(entry.before, entry.after)
            is EditHistoryEntry.Line -> goTo(entry.after, entry.page, entry.everywhere)
            is EditHistoryEntry.Arrange -> arrangeAgain(entry, forward = true)
            is EditHistoryEntry.Applied -> showSoon(entry.after)
            is EditHistoryEntry.RedactItem -> _redactions.value = _redactions.value + entry.item
        }
        syncUndoRedoFlags()
    }

fun eraseAnnotations(pageIndex: Int, eraserPoints: List<Offset>, eraserNormWidth: Float) {
    val currentList = _annotations.value.toMutableList()
    val threshold = (eraserNormWidth * 3f).coerceAtLeast(0.01f)
    currentList.removeAll { stroke ->
        if (stroke.pageIndex != pageIndex) return@removeAll false
        // The whole line counts, not only its ends: an underline has nothing but ends.
        eraserPoints.any { distanceToLine(it, stroke.points) < threshold }
    }
    _annotations.value = currentList
    (_textOverlays.value + _imageOverlays.value).filter { it.pageIndex == pageIndex }.forEach { item ->
        val page = pageSizes[pageIndex] ?: return@forEach
        val box = item.box(page)
        if (eraserPoints.any { box.contains(Offset(it.x * page.width, it.y * page.height)) }) changeItem(item, null)
    }
    _redactions.value = _redactions.value.filterNot { box ->
        box.pageIndex == pageIndex && eraserPoints.any { ep ->
            ep.x in box.left..box.right && ep.y in box.top..box.bottom
        }
    }
    val notes = _textNotes.value[pageIndex] ?: run {
        syncUndoRedoFlags()
        return
    }
    val remaining = notes.filter { note ->
        eraserPoints.none { ep ->
            val dx = note.x - ep.x
            val dy = note.y - ep.y
            dx * dx + dy * dy < threshold * threshold
        }
    }
    if (remaining.size != notes.size) {
        val updated = _textNotes.value.toMutableMap()
        if (remaining.isEmpty()) updated.remove(pageIndex) else updated[pageIndex] = remaining
        _textNotes.value = updated
    }
    syncUndoRedoFlags()
}

    fun clearAnnotations() {
        _annotations.value = emptyList()
        _textNotes.value = emptyMap()
        _textOverlays.value = emptyList()
        _imageOverlays.value = emptyList()
        _selectedItem.value = null
        _redactions.value = emptyList()
        undoStack.clear()
        redoStack.clear()
        syncUndoRedoFlags()
    }

    fun addTextNote(pageIndex: Int, x: Float, y: Float, text: String) {
        if (text.isBlank()) return
        val updated = _textNotes.value.toMutableMap()
        val list = updated[pageIndex]?.toMutableList() ?: mutableListOf()
        val note = TextNote(text.trim(), x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        list.add(note)
        updated[pageIndex] = list
        _textNotes.value = updated
        undoStack.add(EditHistoryEntry.Note(pageIndex, note))
        redoStack.clear()
        syncUndoRedoFlags()
    }

    fun updateTextNote(pageIndex: Int, index: Int, newText: String) {
        val list = _textNotes.value[pageIndex] ?: return
        if (index !in list.indices) return
        val updated = _textNotes.value.toMutableMap()
        val mutable = list.toMutableList()
        mutable[index] = mutable[index].copy(text = newText.trim())
        updated[pageIndex] = mutable
        _textNotes.value = updated
    }

    fun deleteTextNote(pageIndex: Int, index: Int) {
        val list = _textNotes.value[pageIndex] ?: return
        if (index !in list.indices) return
        val updated = _textNotes.value.toMutableMap()
        val mutable = list.toMutableList()
        mutable.removeAt(index)
        if (mutable.isEmpty()) updated.remove(pageIndex) else updated[pageIndex] = mutable
        _textNotes.value = updated
    }

    // Bitmap cache dynamically sized to a fifth of the device's maximum available heap memory
    private val cacheSize = try {
        val maxMemory = Runtime.getRuntime().maxMemory()
        val optimalSize = (maxMemory / 5).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        optimalSize.coerceAtLeast(30 * 1024 * 1024) // Fallback to 30 MB minimum
    } catch (e: Exception) {
        30 * 1024 * 1024
    }
    private val bitmapCache = object : LruCache<Int, Bitmap>(cacheSize) {
        override fun sizeOf(key: Int, bitmap: Bitmap): Int {
            return bitmap.byteCount
        }
        
        override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) {
            if (oldValue !== newValue && !activeBitmaps.contains(oldValue)) {
                safeRecycle(oldValue)
            }
        }
    }
    
    private var loadJob: Job? = null

    private fun calculateCappedRenderScale(pageIndex: Int): Float {
        val page = document?.getPage(pageIndex) ?: return RENDER_SCALE
        val box = page.cropBox ?: page.mediaBox ?: return RENDER_SCALE
        val turned = page.rotation % 180 != 0
        val width = (if (turned) box.height else box.width).coerceAtLeast(1f)
        val height = (if (turned) box.width else box.height).coerceAtLeast(1f)
        // As many pixels as the screen is wide, so an unzoomed page is as sharp as the phone allows.
        val scale = (screenWidth / width).coerceIn(RENDER_SCALE, MAX_RENDER_SCALE)
        return minOf(scale, MAX_RENDER_DIMENSION_PX / maxOf(width, height))
    }

    private val screenWidth: Int = android.content.res.Resources.getSystem().displayMetrics
        .let { minOf(it.widthPixels, it.heightPixels) }.coerceAtMost(MAX_RENDER_WIDTH_PX)

    /**
     * Draws [part] of a page that is [width] by [height] pixels on screen, one pixel for one.
     * Returns null where only the slower renderer works.
     */
    suspend fun renderPart(
        pageIndex: Int, part: androidx.compose.ui.geometry.Rect, width: Float, height: Float
    ): Bitmap? = withContext(Dispatchers.IO) {
        documentMutex.withLock {
            ensureActive()
            val renderer = androidPdfRenderer ?: return@withLock null
            try {
                renderer.openPage(pageIndex).use { page ->
                    val turn = QuarterTurn.normalize(_rotations.value[pageIndex] ?: 0)
                    val w = page.width.toFloat()
                    val h = page.height.toFloat()
                    val matrix = android.graphics.Matrix().apply {
                        postRotate(turn.toFloat())
                        when (turn) {
                            90 -> postTranslate(h, 0f)
                            180 -> postTranslate(w, h)
                            270 -> postTranslate(0f, w)
                        }
                        if (turn % 180 == 0) postScale(width / w, height / h) else postScale(width / h, height / w)
                        postTranslate(-part.left, -part.top)
                    }
                    val bitmap = Bitmap.createBitmap(
                        part.width.toInt().coerceAtLeast(1), part.height.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
                    )
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, matrix, AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            } catch (e: Exception) {
                Log.w("PdfViewerVM", "No sharp part for page $pageIndex: ${e.message}")
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        }
    }

    @Volatile
    private var lastSkim = 0L

    /** Pages fly by under the scroll handle. None is drawn until it rests for a moment. */
    fun skimming() { lastSkim = System.nanoTime() }

    private suspend fun untilCalm() {
        while (lastSkim != 0L && (System.nanoTime() - lastSkim) / 1_000_000 < SKIM_PAUSE_MS) kotlinx.coroutines.delay(40)
    }

    suspend fun loadPage(pageIndex: Int): Bitmap? {
        val totalPages = (_uiState.value as? PdfViewerUiState.Loaded)?.totalPages ?: return null
        if (pageIndex < 0 || pageIndex >= totalPages) return null

        // Check cache first
        bitmapCache.get(pageIndex)?.let { cached ->
            if (!cached.isRecycled) {
                registerActiveBitmap(pageIndex, cached)
                return if (!cached.isRecycled) cached else null
            }
            bitmapCache.remove(pageIndex)
        }

        untilCalm()
        // Render directly - no inner launch/join, no deadlock
        return try {
            val bitmap = withContext(Dispatchers.IO) {
                documentMutex.withLock {
                    // Double-check cache inside lock
                    bitmapCache.get(pageIndex)?.let { cached ->
                        if (!cached.isRecycled) {
                            return@withLock cached
                        }
                        bitmapCache.remove(pageIndex)
                    }

                    val androidRenderer = androidPdfRenderer
                    if (androidRenderer != null) {
                        try {
                            val page = androidRenderer.openPage(pageIndex)
                            val renderScale = calculateCappedRenderScale(pageIndex)
                            val width = (page.width * renderScale).toInt().coerceAtLeast(1)
                            val height = (page.height * renderScale).toInt().coerceAtLeast(1)
                            val bm = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            bm.eraseColor(android.graphics.Color.WHITE)
                            page.render(bm, null, null, AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            page.close()
                            PdfEditWriter.turned(bm, _rotations.value[pageIndex] ?: 0)
                                .also { bitmapCache.put(pageIndex, it) }
                        } catch (oom: OutOfMemoryError) {
                            Log.e("PdfViewerVM", "OOM rendering page $pageIndex, clearing cache and retrying at lower scale", oom)
                            bitmapCache.evictAll()
                            System.gc()
                            try {
                                val page = androidRenderer.openPage(pageIndex)
                                val renderScale = calculateCappedRenderScale(pageIndex) * 0.5f
                                val width = (page.width * renderScale).toInt().coerceAtLeast(1)
                                val height = (page.height * renderScale).toInt().coerceAtLeast(1)
                                val bm = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                bm.eraseColor(android.graphics.Color.WHITE)
                                page.render(bm, null, null, AndroidPdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                page.close()
                                PdfEditWriter.turned(bm, _rotations.value[pageIndex] ?: 0)
                                    .also { bitmapCache.put(pageIndex, it) }
                            } catch (t: Throwable) {
                                Log.e("PdfViewerVM", "Failed to render page $pageIndex even at lower scale", t)
                                null
                            }
                        } catch (e: Exception) {
                            Log.w("PdfViewerVM", "Render failed page $pageIndex, trying PDFBox: ${e.message}")
                            renderWithPdfBox(pageIndex)
                        }
                    } else {
                        renderWithPdfBox(pageIndex)
                    }
                }
            }
            if (bitmap == null || bitmap.isRecycled) {
                if (bitmap?.isRecycled == true) {
                    bitmapCache.remove(pageIndex)
                }
                return null
            }
            registerActiveBitmap(pageIndex, bitmap)
            if (!bitmap.isRecycled) bitmap else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("PdfViewerVM", "loadPage error page $pageIndex: ${e.message}")
            null
        }
    }

    /** Slower, but copes with some files Android refuses. Call with the document lock held. */
    private fun renderWithPdfBox(pageIndex: Int): Bitmap? = try {
        // PDFBox reads the page's rotation itself, unsaved turns included.
        pdfRenderer?.renderImage(pageIndex, calculateCappedRenderScale(pageIndex))
            ?.also { bitmapCache.put(pageIndex, it) }
    } catch (e: Throwable) {
        Log.e("PdfViewerVM", "PDFBox could not draw page $pageIndex: ${e.message}")
        null
    }

    fun stopSearch() {
        searchJob?.cancel()
        searchJob = null
        val currentState = _searchState.value
        if (currentState.isLoading) {
            _searchState.value = currentState.copy(isLoading = false)
        }
    }

    /**
     * Internal text extraction helper. Assumes documentMutex lock is already held.
     */
    private suspend fun getPageTextInternal(doc: PDDocument, pageIndex: Int): PageText? {
        extractedTextCache[pageIndex]?.let { return it }
        return withTimeoutOrNull(5000) {
            PageTextReader.read(doc, pageIndex, PageGeometry.of(doc.getPage(pageIndex)))
        }?.also { extractedTextCache[pageIndex] = it }
    }

    /**
     * Exposes page text data in a thread-safe way. Lock-safe for external selection.
     */
    suspend fun getPageText(pageIndex: Int): PageText? {
        return withContext(Dispatchers.IO) {
            documentMutex.withLock {
                val doc = document ?: return@withLock null
                getPageTextInternal(doc, pageIndex)
            }
        }
    }

    /**
     * Check if a page has extractable text (not a scanned/image PDF)
     */
    private fun hasExtractableText(doc: PDDocument, pageIndex: Int): Boolean {
        return try {
            val page = doc.getPage(pageIndex)
            val contentStream = page.contentStreams
            contentStream != null && contentStream.hasNext()
        } catch (e: Exception) {
            false
        }
    }

    fun search(query: String) {
        // Cancel previous search
        stopSearch()

        if (query.length < 2) {
            _searchState.value = SearchState(query = query)
            return
        }

        val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            if (e is OutOfMemoryError) {
                _uiState.update {
                    PdfViewerUiState.Error("Not enough memory. Close other apps and try again.")
                }
            } else throw e
        }
        searchJob = viewModelScope.launch(Dispatchers.IO + exceptionHandler) {
            _searchState.value = _searchState.value.copy(query = query, isLoading = true)

            val matches = mutableListOf<SearchMatch>()
            val scannedPages = mutableListOf<Int>()

            documentMutex.withLock {
                val doc = document ?: return@withLock
                val totalPages = doc.numberOfPages

                for (pageIndex in 0 until totalPages) {
                    ensureActive() // Allow cancellation
                    yield()

                    try {
                        val lowerQuery = query.lowercase()

                        // Check if page has extractable text
                        if (!hasExtractableText(doc, pageIndex)) {
                            scannedPages.add(pageIndex)
                            continue // Skip pages that can't be searched
                        }

                        val pageData = getPageTextInternal(doc, pageIndex)
                        if (pageData == null) {
                            Log.w("PdfViewerVM", "Text extraction timed out for page $pageIndex")
                            continue
                        }

                        val sb = StringBuilder()
                        val positionMap = mutableListOf<Int>()
                        pageData.chars.forEachIndexed { index, char ->
                            // Lower-casing can change the length, so map what is actually searched.
                            val lower = char.text.lowercase()
                            sb.append(lower)
                            repeat(lower.length) { positionMap.add(index) }
                        }
                        val rawText = sb.toString()
                        var pos = 0

                        while (true) {
                            val found = rawText.indexOf(lowerQuery, pos)
                            if (found == -1) break
                            val matchRects = (found until found + lowerQuery.length)
                                .map { positionMap[it] }.distinct()
                                .map { pageData.chars[it].box }
                            matches.add(SearchMatch(pageIndex, matchRects))
                            pos = found + 1
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("PdfViewerVM", "Error searching page $pageIndex", e)
                    }
                }
            }

            // Log scanned pages that couldn't be searched
            if (scannedPages.isNotEmpty()) {
                Log.d("PdfViewerVM", "Search skipped ${scannedPages.size} scanned pages: $scannedPages")
            }

            _searchState.value = SearchState(
                query = query,
                matches = matches,
                isLoading = false
            )
        }
    }

    fun nextMatch() {
        val currentState = _searchState.value
        if (currentState.matches.isNotEmpty()) {
            val nextIndex = (currentState.currentMatchIndex + 1) % currentState.matches.size
            _searchState.value = currentState.copy(currentMatchIndex = nextIndex)
        }
    }

    fun prevMatch() {
        val currentState = _searchState.value
        if (currentState.matches.isNotEmpty()) {
            val prevIndex = if (currentState.currentMatchIndex > 0) currentState.currentMatchIndex - 1 else currentState.matches.size - 1
            _searchState.value = currentState.copy(currentMatchIndex = prevIndex)
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchJob = null
        _searchState.value = SearchState()
        // Optionally keep tool state or reset it.
        // If we clear search, we likely exit search mode.
        // But maybe user just wants to clear text.
        // Screen logic handles "Close search" via setTool(PdfTool.None).
    }

    private suspend fun closeDocument() {
        closePeek()
        documentMutex.withLock {
            try {
                // Clear any in-memory bitmap/page cache
                bitmapCache.evictAll()
                _annotations.value = emptyList()
                _textNotes.value = emptyMap()
                _textOverlays.value = emptyList()
                _imageOverlays.value = emptyList()
                _selectedItem.value = null
                pageSizes.clear()
                _redactions.value = emptyList()
                undoStack.clear()
                redoStack.clear()
                syncUndoRedoFlags()
                extractedTextCache.clear()
                pageLinksCache.clear()
                _rotations.value = emptyMap()
                _pageVersions.value = emptyMap()
                originalNotes = emptyMap()
                writtenVersion = null
                _lastSaved.value = PdfEdits()
                synchronized(thumbnails) { thumbnails.evictAll() }

                document?.close()
            } catch (e: Throwable) {
                Log.e("PdfViewerVM", "Error closing document", e)
            } finally {
                 document = null
                 pdfRenderer = null
                 try {
                     androidPdfRenderer?.close()
                     androidPdfRenderer = null
                 } catch (e: Exception) {}
                 try {
                     androidPdfPfd?.close()
                     androidPdfPfd = null
                 } catch (e: Exception) {}
                 extractedTextCache.clear()
                pageLinksCache.clear()
                 // When navigating away from a PDF, trim cache to 0 immediately
                 bitmapCache.trimToSize(0)
                 
                 unlockedFile?.parentFile?.deleteRecursively()
                 unlockedFile = null
                 linesFolder?.deleteRecursively()
                 linesFolder = null
                 _rewritten.value = null
            }
        }
    }

    suspend fun getPageLinks(pageIndex: Int): List<PdfPageLink> {
        pageLinksCache[pageIndex]?.let { return it }
        return withContext(Dispatchers.IO) {
            documentMutex.withLock {
                pageLinksCache[pageIndex]?.let { return@withLock it }
                val doc = document ?: return@withLock emptyList()
                if (pageIndex < 0 || pageIndex >= doc.numberOfPages) return@withLock emptyList()
                try {
                    val page = doc.getPage(pageIndex)
                    val geometry = PageGeometry.of(page)
                    val links = page.annotations
                        ?.filterIsInstance<com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink>()
                        ?.mapNotNull { link ->
                            val rect = link.rectangle ?: return@mapNotNull null
                            val box = geometry.boxFromPage(rect.lowerLeftX, rect.lowerLeftY, rect.upperRightX, rect.upperRightY)
                            WebLinks.address((link.action as? com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI)?.uri)?.let {
                                return@mapNotNull PdfPageLink(box.left, box.top, box.right, box.bottom, -1, it)
                            }
                            val rawDest = link.destination
                                ?: (link.action as? com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo)?.destination
                                ?: return@mapNotNull null
                            val pageDest = when (rawDest) {
                                is com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination -> rawDest
                                is com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination ->
                                    doc.documentCatalog?.findNamedDestinationPage(rawDest)
                                else -> null
                            } ?: return@mapNotNull null
                            val targetIndex = pageDest.retrievePageNumber().takeIf { it >= 0 }
                                ?: pageDest.page?.let { doc.pages.indexOf(it) }?.takeIf { it >= 0 }
                                ?: return@mapNotNull null
                            if (targetIndex !in 0 until doc.numberOfPages) return@mapNotNull null
                            PdfPageLink(
                                left = box.left,
                                top = box.top,
                                right = box.right,
                                bottom = box.bottom,
                                targetPageIndex = targetIndex
                            )
                        } ?: emptyList()
                    pageLinksCache[pageIndex] = links
                    links
                } catch (e: Exception) {
                    Log.w("PdfViewerVM", "Failed to read links for page $pageIndex", e)
                    emptyList()
                }
            }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCleared() {
        super.onCleared()
        val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            if (e is OutOfMemoryError) {
                _uiState.update {
                    PdfViewerUiState.Error("Not enough memory. Close other apps and try again.")
                }
            } else throw e
        }
        GlobalScope.launch(Dispatchers.IO + NonCancellable + exceptionHandler) {
            synchronized(activeBitmaps) {
                uiBitmapRefs.values.forEach { if (!it.isRecycled) it.recycle() }
                uiBitmapRefs.clear()
                activeBitmaps.clear()
            }
            bitmapCache.evictAll()
            closeDocument()
            stored?.let {
                java.io.File(it.file.parentFile, "edited").deleteRecursively()
                OpenDocumentStore.release(it.key)
            }
        }
    }
}
