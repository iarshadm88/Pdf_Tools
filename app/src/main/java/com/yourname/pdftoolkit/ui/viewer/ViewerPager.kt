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
    currentPage: Int,
    readingMode: PdfReadingMode,
    pagerState: PagerState,
    loadPage: suspend (Int) -> Bitmap?,
    onReleasePage: (Int) -> Unit,
    scale: Float,
    onScaleChange: (Float) -> Unit,
    offsetX: Float,
    offsetY: Float,
    onOffsetChange: (Float, Float) -> Unit,
    listState: LazyListState,
    onNavigateToPage: (Int) -> Unit,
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
    onViewportSizeChange: (IntSize) -> Unit,
    
    // New parameters
    highlighterWidth: Float,
    markerWidth: Float,
    eraserWidth: Float,
    textNotes: Map<Int, List<TextNote>>,
    onAddNoteTap: (Int, Float, Float) -> Unit,
    onEditNoteTap: (Int, Int, String) -> Unit,
    onAddTextTap: (Int, Float, Float) -> Unit,
    onEditTextOverlay: (PdfTextOverlay) -> Unit,
    onAddImageTap: (Int, Float, Float) -> Unit,
    onEditImageOverlay: (PdfImageOverlay) -> Unit,
    selectPageIndex: Int,
    selectStartCharIndex: Int,
    selectEndCharIndex: Int,
    onSelectionChange: (Int, Int, Int) -> Unit,
    viewModel: PdfViewerViewModel,
    pageVersions: Map<Int, Int>,
    contentPadding: PaddingValues,
    onTap: () -> Unit,
    onDoubleTap: (Float) -> Unit
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var pageSize by remember { mutableStateOf(IntSize.Zero) }

    // Use rememberUpdatedState to get latest values inside pointerInput without restarting
    val currentScale by rememberUpdatedState(scale)
    val currentOffsetX by rememberUpdatedState(offsetX)
    val currentOffsetY by rememberUpdatedState(offsetY)
    val currentReadingMode by rememberUpdatedState(readingMode)
    val currentOnScaleChange by rememberUpdatedState(onScaleChange)
    val currentOnOffsetChange by rememberUpdatedState(onOffsetChange)
    val currentContainerSize by rememberUpdatedState(containerSize)

    // Wrapper box to clip the scaled content so it doesn't bleed outside container bounds
    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged {
                containerSize = it
                onViewportSizeChange(it)
            }
            .then(
                if (isEditMode && selectedTool != AnnotationTool.NONE) {
                    Modifier // No gesture handling when drawing
                } else {
                    // Issue 2 Fix: Custom gesture handler using awaitEachGesture
                    // Key is Unit so it never restarts. Use rememberUpdatedState for all state access.
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)

                            do {
                                val event = awaitPointerEvent()
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()

                                val newScale = (currentScale * zoomChange).coerceIn(1f, 5f)

                                val containerWidth = currentContainerSize.width.toFloat()
                                val scaledContentWidth = containerWidth * newScale
                                val maxOffsetX = ((scaledContentWidth - containerWidth) / 2f).coerceAtLeast(0f)

                                currentOnScaleChange(newScale)

                                if (newScale > 1f) {
                                    val newOffsetX = (currentOffsetX + panChange.x)
                                        .coerceIn(-maxOffsetX, maxOffsetX)
                                    if (currentReadingMode == PdfReadingMode.VERTICAL) {
                                        val containerHeight = currentContainerSize.height.toFloat()
                                        val minOffsetY = -(containerHeight * (newScale - 1f)).coerceAtLeast(0f)
                                        var newOffsetY = currentOffsetY
                                        if (panChange.y != 0f) {
                                            val desiredDelta = -panChange.y / newScale
                                            val consumed = listState.dispatchRawDelta(desiredDelta)
                                            val unconsumed = desiredDelta - consumed
                                            if (kotlin.math.abs(unconsumed) > 0.01f) {
                                                // Compensate remaining edge pan 1:1 in screen space (e.g. 1-page PDFs)
                                                newOffsetY = (newOffsetY - unconsumed * newScale)
                                                    .coerceIn(minOffsetY, 0f)
                                            }
                                        }
                                        currentOnOffsetChange(newOffsetX, newOffsetY)
                                    } else {
                                        val containerHeight = currentContainerSize.height.toFloat()
                                        val minOffsetY = -(containerHeight * (newScale - 1f)).coerceAtLeast(0f)
                                        val newOffsetY = (currentOffsetY + panChange.y)
                                            .coerceIn(minOffsetY, 0f)
                                        currentOnOffsetChange(newOffsetX, newOffsetY)
                                    }
                                } else {
                                    currentOnOffsetChange(0f, 0f)
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                }
            )
    ) {
        val density = LocalDensity.current
        val extraBottomPaddingDp = remember(scale, containerSize.height) {
            // Guard: non-finite/huge padding overflows Constraints measurement.
            if (scale.isFinite() && scale > 1f && containerSize.height > 0) {
                with(density) {
                    val px = containerSize.height.toFloat() * ((scale - 1f) / scale)
                    if (px.isFinite() && px >= 0f) {
                        px.toDp().coerceAtMost(4000.dp)
                    } else {
                        0.dp
                    }
                }
            } else {
                0.dp
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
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
                        onPageSizeChanged = { size ->
                            if (index == currentPage - 1 && size.width > 0 && size.height > 0) {
                                pageSize = size
                            }
                        },
                        onRelease = onReleasePage,
                        highlighterWidth = highlighterWidth,
                        markerWidth = markerWidth,
                        eraserWidth = eraserWidth,
                        pageNotes = textNotes[index] ?: emptyList(),
                        onAddNoteTap = { x, y -> onAddNoteTap(index, x, y) },
                        onEditNoteTap = { noteIndex, text -> onEditNoteTap(index, noteIndex, text) },
                        onAddTextTap = { x, y -> onAddTextTap(index, x, y) },
                        onEditTextOverlay = onEditTextOverlay,
                        onAddImageTap = { x, y -> onAddImageTap(index, x, y) },
                        onEditImageOverlay = onEditImageOverlay,
                        selectPageIndex = selectPageIndex,
                        selectStartCharIndex = selectStartCharIndex,
                        selectEndCharIndex = selectEndCharIndex,
                        onSelectionChange = onSelectionChange,
                        viewModel = viewModel,
                        isScrollInProgress = if (readingMode == PdfReadingMode.VERTICAL) listState.isScrollInProgress else pagerState.isScrollInProgress,
                        onNavigateToPage = onNavigateToPage,
                        version = pageVersions[index] ?: 0,
                        onPageTap = onTap,
                        onPageDoubleTap = onDoubleTap
                    )
                }
            }

            when (readingMode) {
                PdfReadingMode.VERTICAL -> {
                    LazyColumn(
                        state = listState,
                        // Keep vertical scrolling owned by LazyColumn so zoomed pages never pan into blank viewport space.
                        userScrollEnabled = (!isEditMode || selectedTool == AnnotationTool.NONE) && scale <= 1f,
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(
                            top = contentPadding.calculateTopPadding(),
                            bottom = contentPadding.calculateBottomPadding() + extraBottomPaddingDp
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
                        userScrollEnabled = (!isEditMode || selectedTool == AnnotationTool.NONE) && scale <= 1f,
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
                        userScrollEnabled = (!isEditMode || selectedTool == AnnotationTool.NONE) && scale <= 1f,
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
