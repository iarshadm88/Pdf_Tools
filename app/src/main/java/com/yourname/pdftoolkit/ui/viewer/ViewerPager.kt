/*
 * Moved out of PdfViewerScreen.kt and modified (Apache License 2.0).
 */
package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.screens.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.util.PrintUtils
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag


@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ViewerPager(
    totalPages: Int,
    readingMode: PdfReadingMode,
    pagerState: PagerState,
    loadPage: suspend (Int) -> Bitmap?,
    onReleasePage: (Int) -> Unit,
    zoom: ViewerZoom,
    listState: LazyListState,
    onNavigateToPage: (Int) -> Unit,
    onOpenAddress: (String) -> Unit,
    isEditMode: Boolean,
    selectedTool: AnnotationTool,
    selectedColor: Color,
    annotations: List<AnnotationStroke>,
    currentStroke: List<Offset>,
    onCurrentStrokeChange: (List<Offset>) -> Unit,
    onAddAnnotation: (AnnotationStroke) -> Unit,
    currentDrawingPageIndex: Int,
    onDrawingPageIndexChange: (Int) -> Unit,
    // Search params
    searchState: SearchState,
    
    // New parameters
    highlighterWidth: Float,
    markerWidth: Float,
    eraserWidth: Float,
    textNotes: Map<Int, List<TextNote>>,
    onAddNoteTap: (Int, Float, Float) -> Unit,
    onEditNoteTap: (Int, Int, String) -> Unit,
    onAddTextTap: (Int, Float, Float) -> Unit,
    onAddImageTap: (Int, Float, Float) -> Unit,
    onOpenItem: (PlacedItem) -> Unit,
    editing: TextEditing,
    selectPageIndex: Int,
    selectStartCharIndex: Int,
    selectEndCharIndex: Int,
    onSelectionChange: (Int, Int, Int) -> Unit,
    viewModel: PdfViewerViewModel,
    pageVersions: Map<Int, Int>,
    bookmarks: List<Int>,
    contentPadding: PaddingValues,
    onTap: () -> Unit
) {
    val scope = rememberCoroutineScope()
    // A pen needs the page to hold still. What is placed with a tap does not.
    val drawing = isEditMode && selectedTool != AnnotationTool.NONE && selectedTool !in TAP_TOOLS
    val zoomed by remember(zoom) { derivedStateOf { zoom.scale > 1f } }
    val scroll: ((Float) -> Float)? = remember(readingMode, listState) {
        if (readingMode == PdfReadingMode.VERTICAL) { by -> listState.dispatchRawDelta(by) } else null
    }

    SideEffect { zoom.scroll = scroll }

    // Wrapper box to clip the scaled content so it doesn't bleed outside container bounds
    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { zoom.viewport = it }
            .then(
                if (drawing) {
                    Modifier // No gesture handling when drawing
                } else {
                    Modifier.pointerInput(zoom, scroll) { zoom.detectGestures(this, scope, scroll) }
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y - zoom.lift
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f) // Top-center anchor
                }
        ) {
            val renderPage: @Composable (Int, Modifier) -> Unit = { index, pageModifier ->
                val pageMatches = remember(searchState.matches, index) {
                    searchState.matches.filter { it.pageIndex == index }
                }
                val currentMatchIndexOnPage = remember(searchState.currentMatchIndex, searchState.matches, pageMatches, index) {
                    val currentGlobalResult = searchState.matches.getOrNull(searchState.currentMatchIndex)
                    if (currentGlobalResult != null && currentGlobalResult.pageIndex == index) {
                        pageMatches.indexOf(currentGlobalResult)
                    } else {
                        -1
                    }
                }
                val pageAnnotations = remember(annotations, index) {
                    annotations.filter { it.pageIndex == index }
                }
                Box(modifier = pageModifier) {
                    PdfPageWithAnnotations(
                        pageIndex = index,
                        loadPage = loadPage,
                        isEditMode = isEditMode,
                        selectedTool = selectedTool,
                        selectedColor = selectedColor,
                        annotations = pageAnnotations,
                        currentStroke = if (currentDrawingPageIndex == index) currentStroke else emptyList(),
                        onCurrentStrokeChange = { stroke ->
                            onDrawingPageIndexChange(index)
                            onCurrentStrokeChange(stroke)
                        },
                        onAddAnnotation = onAddAnnotation,
                        pageMatches = pageMatches,
                        currentMatchIndexOnPage = currentMatchIndexOnPage,
                        onRelease = onReleasePage,
                        highlighterWidth = highlighterWidth,
                        markerWidth = markerWidth,
                        eraserWidth = eraserWidth,
                        pageNotes = textNotes[index] ?: emptyList(),
                        onAddNoteTap = { x, y -> onAddNoteTap(index, x, y) },
                        onEditNoteTap = { noteIndex, text -> onEditNoteTap(index, noteIndex, text) },
                        onAddTextTap = { x, y -> onAddTextTap(index, x, y) },
                        onAddImageTap = { x, y -> onAddImageTap(index, x, y) },
                        onOpenItem = onOpenItem,
                        editing = editing,
                        selectPageIndex = selectPageIndex,
                        selectStartCharIndex = selectStartCharIndex,
                        selectEndCharIndex = selectEndCharIndex,
                        onSelectionChange = onSelectionChange,
                        viewModel = viewModel,
                        zoom = zoom,
                        position = { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset },
                        isScrolling = { listState.isScrollInProgress || pagerState.isScrollInProgress },
                        onNavigateToPage = onNavigateToPage,
                        onOpenAddress = onOpenAddress,
                        version = pageVersions[index] ?: 0,
                        onPageTap = onTap,
                        onPageDoubleTap = { zoom.toggle(scope, zoom.lastTouch, scroll) }
                    )
                    if (index in bookmarks) Icon(
                        LightboxIcons.Bookmarked, stringResource(R.string.viewer_bookmarked),
                        Modifier.align(Alignment.TopEnd).padding(end = 20.dp).size(30.dp), tint = Lightbox.colors.accent
                    )
                }
            }

            when (readingMode) {
                PdfReadingMode.VERTICAL -> {
                    LazyColumn(
                        state = listState,
                        // ViewerZoom moves the list while zoomed in.
                        userScrollEnabled = !drawing && !zoomed,
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(
                            top = contentPadding.calculateTopPadding(),
                            bottom = contentPadding.calculateBottomPadding()
                        )
                    ) {
                        items(
                            count = totalPages,
                            key = { it }
                        ) { index ->
                            renderPage(index, Modifier.fillMaxWidth())
                        }
                    }
                }
                PdfReadingMode.HORIZONTAL -> {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !drawing && !zoomed,
                        modifier = Modifier.fillMaxSize(),
                        key = { it }
                    ) { index ->
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            renderPage(index, Modifier.fillMaxWidth())
                        }
                    }
                }
                PdfReadingMode.DUAL -> {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !drawing && !zoomed,
                        modifier = Modifier.fillMaxSize(),
                        key = { it }
                    ) { spreadIndex ->
                        val leftIdx = spreadIndex * 2
                        val rightIdx = leftIdx + 1
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (leftIdx < totalPages) {
                                renderPage(leftIdx, Modifier.weight(1f))
                            }
                            if (rightIdx < totalPages) {
                                renderPage(rightIdx, Modifier.weight(1f))
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
    }
}
