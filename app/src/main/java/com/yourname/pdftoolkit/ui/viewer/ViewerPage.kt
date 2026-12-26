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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag


/** The highlighter's yellow is the starting colour, and unreadable as text on white. */
internal val HighlighterYellow = Color(0xFFFFEE00)

/** These are placed with a tap; the others are drawn. */
private val TAP_TOOLS = setOf(AnnotationTool.NOTE, AnnotationTool.TEXT, AnnotationTool.IMAGE, AnnotationTool.STAMP)

private fun straightened(stroke: List<Offset>): List<Offset> {
    val y = stroke.map { it.y }.average().toFloat()
    return listOf(Offset(stroke.minOf { it.x }, y), Offset(stroke.maxOf { it.x }, y))
}

private class Place { var at: LayoutCoordinates? = null }

/** A sharper picture of part of a page. The edges are fractions of the page. */
private class SharpPart(val bitmap: Bitmap, val left: Float, val top: Float, val right: Float, val bottom: Float)

private val sharpPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

@Composable
internal fun PdfPageWithAnnotations(
    pageIndex: Int,
    loadPage: suspend (Int) -> Bitmap?,
    isEditMode: Boolean,
    selectedTool: AnnotationTool,
    selectedColor: Color,
    annotations: List<AnnotationStroke>,
    currentStroke: List<Offset>,
    onCurrentStrokeChange: (List<Offset>) -> Unit,
    onAddAnnotation: (AnnotationStroke) -> Unit,
    // Search params
    pageMatches: List<SearchMatch>,
    currentMatchIndexOnPage: Int,
    // Page size callback for zoom/pan bounds
    onPageSizeChanged: ((IntSize) -> Unit)? = null,
    onRelease: (Int) -> Unit = {},
    
    // New parameters
    highlighterWidth: Float,
    markerWidth: Float,
    eraserWidth: Float,
    pageNotes: List<TextNote>,
    onAddNoteTap: (Float, Float) -> Unit,
    onEditNoteTap: (Int, String) -> Unit,
    onAddTextTap: (Float, Float) -> Unit,
    onEditTextOverlay: (PdfTextOverlay) -> Unit,
    onAddImageTap: (Float, Float) -> Unit,
    onEditImageOverlay: (PdfImageOverlay) -> Unit,
    selectPageIndex: Int,
    selectStartCharIndex: Int,
    selectEndCharIndex: Int,
    onSelectionChange: (Int, Int, Int) -> Unit,
    viewModel: PdfViewerViewModel,
    zoom: ViewerZoom,
    /** Where the page list stands. Only a change matters. */
    position: () -> Any,
    // Asked when needed: as a plain value it would redraw every page each time scrolling starts or stops.
    isScrolling: () -> Boolean,
    onNavigateToPage: (Int) -> Unit,
    version: Int,
    onPageTap: () -> Unit,
    onPageDoubleTap: () -> Unit
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    // Local copy of page text data loaded when selected or long pressed
    var pageText by remember { mutableStateOf<PageText?>(null) }

    LaunchedEffect(selectPageIndex, version) {
        if (selectPageIndex != pageIndex) {
            pageText = null
        }
    }

    var failed by remember(pageIndex) { mutableStateOf(false) }
    var attempt by remember(pageIndex) { mutableIntStateOf(0) }

    // Load bitmap lazily
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = pageIndex, key2 = version, key3 = attempt) {
        failed = false
        val loaded = loadPage(pageIndex)
        if (loaded != null) value = loaded else failed = true
    }

    // Snapshot: cache eviction can recycle the bitmap between the null check
    // and draw; zero dims would also poison scale math (Inf -> Constraints crash).
    val safeBitmap = bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }

    DisposableEffect(pageIndex) {
        onDispose {
            onRelease(pageIndex)
        }
    }

    val pageSize by produceState<Size?>(initialValue = null, pageIndex, version) {
        value = viewModel.pageSize(pageIndex)
    }
    // Known before the page is drawn, so nothing below it moves when it arrives.
    val shapes by viewModel.pageShapes.collectAsState()
    val shape = shapes.getOrNull(pageIndex) ?: (1f / 1.414f)

    // Zoomed in, the part on screen is drawn again at full sharpness once the page rests.
    val place = remember { Place() }
    var sharp by remember(pageIndex, version) { mutableStateOf<SharpPart?>(null) }
    LaunchedEffect(pageIndex, version, safeBitmap) {
        val drawn = safeBitmap ?: return@LaunchedEffect
        snapshotFlow { Triple(zoom.scale, zoom.offset, position()) }.collectLatest { (scale, _, _) ->
            if (size.width * scale < drawn.width * 1.15f) {
                sharp = null
                return@collectLatest
            }
            delay(150)
            val at = place.at?.takeIf { it.isAttached } ?: return@collectLatest
            val width = at.size.width * scale
            val height = at.size.height * scale
            val corner = at.positionInRoot()
            val visible = at.boundsInRoot().translate(-corner)
            val part = Rect(
                visible.left.coerceIn(0f, width), visible.top.coerceIn(0f, height),
                visible.right.coerceIn(0f, width), visible.bottom.coerceIn(0f, height)
            )
            if (part.width < 1f || part.height < 1f) return@collectLatest
            viewModel.renderPart(pageIndex, part, width, height)?.let { bitmap ->
                sharp = SharpPart(
                    bitmap, part.left / width, part.top / height,
                    (part.left + bitmap.width) / width, (part.top + bitmap.height) / height
                )
            }
        }
    }

    val baseViewConfig = LocalViewConfiguration.current
    val relaxedViewConfig = remember(baseViewConfig) {
        object : ViewConfiguration by baseViewConfig {
            override val longPressTimeoutMillis: Long
                get() = maxOf(baseViewConfig.longPressTimeoutMillis, 650L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .shadow(
                elevation = 2.dp,
                shape = RectangleShape,
                clip = false
            )
            .background(Lightbox.colors.paper)
    ) {
        CompositionLocalProvider(LocalViewConfiguration provides relaxedViewConfig) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(shape)
                .onGloballyPositioned { place.at = it }
                .onSizeChanged {
                    size = it
                    onPageSizeChanged?.invoke(it)
                }
                .then(
                    if ((!isEditMode || selectedTool == AnnotationTool.NONE) && safeBitmap != null) {
                        Modifier.pointerInput(pageIndex, safeBitmap, size, selectPageIndex) {
                            detectTapGestures(
                                onDoubleTap = { onPageDoubleTap() },
                                onTap = { tapOffset ->
                                    if (selectPageIndex != -1) {
                                        onSelectionChange(-1, -1, -1)
                                    } else if (size.width > 0 && size.height > 0) {
                                        val normX = tapOffset.x / size.width.toFloat()
                                        val normY = tapOffset.y / size.height.toFloat()
                                        scope.launch {
                                            val links = viewModel.getPageLinks(pageIndex)
                                            val hit = links.firstOrNull { link ->
                                                normX in (link.left - 0.015f)..(link.right + 0.015f) &&
                                                    normY in (link.top - 0.015f)..(link.bottom + 0.015f)
                                            }
                                            if (hit != null) {
                                                onNavigateToPage(hit.targetPageIndex)
                                            } else {
                                                onPageTap()
                                            }
                                        }
                                    }
                                },
                                onLongPress = { touchOffset ->
                                    if (isScrolling()) return@detectTapGestures
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        val text = viewModel.getPageText(pageIndex)
                                        if (text != null && text.chars.isNotEmpty() && size.width > 0) {
                                            pageText = text
                                            val at = Offset(touchOffset.x / size.width, touchOffset.y / size.height)
                                            val closest = findClosestCharIndex(at, text.chars)
                                            if (closest != -1) {
                                                val bounds = findWordBounds(closest, text.chars)
                                                onSelectionChange(pageIndex, bounds.first, bounds.second)
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    } else Modifier
                )
        ) {
            when {
                safeBitmap != null -> {
                    // PDF page image
                    Image(
                        bitmap = safeBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_page_number, pageIndex + 1),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds
                    )
                    sharp?.let { part ->
                        Canvas(Modifier.matchParentSize()) {
                            drawIntoCanvas {
                                it.nativeCanvas.drawBitmap(
                                    part.bitmap, null,
                                    RectF(
                                        part.left * size.width, part.top * size.height,
                                        part.right * size.width, part.bottom * size.height
                                    ),
                                    sharpPaint
                                )
                            }
                        }
                    }
                }
                else -> {
                    // A blank sheet in the right shape, so nothing jumps when the page arrives.
                    Box(
                        modifier = Modifier.fillMaxSize().background(Lightbox.colors.paper),
                        contentAlignment = Alignment.Center
                    ) {
                        if (failed) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    stringResource(R.string.pdf_failed_to_render_page, pageIndex + 1),
                                    color = Color(0xFF50565B)
                                )
                                TextButton(onClick = { attempt++ }) {
                                    Text(stringResource(R.string.action_retry), color = Color(0xFF1B3FE0))
                                }
                            }
                        } else CircularProgressIndicator(
                            modifier = Modifier.size(28.dp), strokeWidth = 2.dp, color = Color(0xFF50565B)
                        )
                    }
                }
            }

            // Search Highlights Overlay
            if (pageMatches.isNotEmpty() && safeBitmap != null) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    pageMatches.forEachIndexed { index, match ->
                        val color = if (index == currentMatchIndexOnPage) {
                            Color(0xFFFF8C00).copy(alpha = 0.5f)
                        } else {
                            Color.Yellow.copy(alpha = 0.4f)
                        }
                        match.rects.forEach { box -> drawPageBox(box, color) }
                    }
                }
            }

            val chars = pageText?.chars
            if (selectPageIndex == pageIndex && chars != null && safeBitmap != null && size.width > 0 &&
                selectStartCharIndex in chars.indices && selectEndCharIndex in (selectStartCharIndex + 1)..chars.size
            ) {
                TextSelectionLayer(
                    chars = chars,
                    start = selectStartCharIndex,
                    end = selectEndCharIndex,
                    onChange = { start, end -> onSelectionChange(pageIndex, start, end) },
                    onClear = { onSelectionChange(-1, -1, -1) },
                    onMark = { lines, tool ->
                        val aspect = size.height.toFloat() / size.width
                        val ink = if (selectedColor == HighlighterYellow) LineRed else selectedColor
                        if (tool in TEXT_LINES) lines.map { lineOn(tool, it, aspect) }.forEach {
                            viewModel.addAnnotation(AnnotationStroke(pageIndex, tool, ink, listOf(it.from, it.to), it.width))
                        } else lines.forEach { line ->
                            val middle = (line.top + line.bottom) / 2f
                            viewModel.addAnnotation(
                                AnnotationStroke(
                                    pageIndex = pageIndex,
                                    tool = AnnotationTool.HIGHLIGHTER,
                                    color = selectedColor,
                                    points = listOf(Offset(line.left, middle), Offset(line.right, middle)),
                                    strokeWidth = (line.bottom - line.top) * aspect
                                )
                            )
                        }
                    }
                )
            }

            val allTextOverlays by viewModel.textOverlays.collectAsState()
            val allImageOverlays by viewModel.imageOverlays.collectAsState()
            val allRedactions by viewModel.redactions.collectAsState()
            val pageTextOverlays = remember(allTextOverlays, pageIndex) { allTextOverlays.filter { it.pageIndex == pageIndex } }
            val pageImageOverlays = remember(allImageOverlays, pageIndex) { allImageOverlays.filter { it.pageIndex == pageIndex } }
            val pageRedactions = remember(allRedactions, pageIndex) { allRedactions.filter { it.pageIndex == pageIndex } }

            // Annotation overlay (kept same but normalized/denormalized)
            if ((isEditMode || annotations.isNotEmpty() || pageNotes.isNotEmpty() ||
                    pageTextOverlays.isNotEmpty() || pageImageOverlays.isNotEmpty() || pageRedactions.isNotEmpty()) && bitmap != null
            ) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .then(
                            if (isEditMode && selectedTool != AnnotationTool.NONE) {
                                Modifier.pointerInput(isEditMode, selectedTool, selectedColor, highlighterWidth, markerWidth, eraserWidth) {
                                    if (!isEditMode || selectedTool == AnnotationTool.NONE) return@pointerInput
                                    if (selectedTool in TAP_TOOLS) return@pointerInput

                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val startPos = down.position
                                        val localStroke = mutableListOf(startPos)
                                        var maxDistSq = 0f
                                        var multiTouch = false
                                        onCurrentStrokeChange(localStroke.toList())

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            if (event.changes.count { it.pressed } > 1) {
                                                multiTouch = true
                                                break
                                            }
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                break
                                            }
                                            if (change.position != localStroke.last()) {
                                                change.consume()
                                                localStroke.add(change.position)
                                                val dx = change.position.x - startPos.x
                                                val dy = change.position.y - startPos.y
                                                val distSq = dx * dx + dy * dy
                                                if (distSq > maxDistSq) maxDistSq = distSq
                                                onCurrentStrokeChange(localStroke.toList())
                                            }
                                        }

                                        if (!multiTouch && localStroke.isNotEmpty() &&
                                            (selectedTool == AnnotationTool.ERASER || maxDistSq >= 64f)
                                        ) {
                                            if (selectedTool == AnnotationTool.ERASER) {
                                                val normalizedPoints = localStroke.map {
                                                    Offset(
                                                        x = (it.x / size.width).coerceIn(0f, 1f),
                                                        y = (it.y / size.height).coerceIn(0f, 1f)
                                                    )
                                                }
                                                val normalizedWidth = eraserWidth / size.width
                                                viewModel.eraseAnnotations(pageIndex, normalizedPoints, normalizedWidth)
                                                onCurrentStrokeChange(emptyList())
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                return@awaitEachGesture
                                            }

                                            if (selectedTool == AnnotationTool.REDACT && size.width > 0 && size.height > 0) {
                                                val p1 = localStroke.first()
                                                val p2 = localStroke.last()
                                                val left = (minOf(p1.x, p2.x) / size.width).coerceIn(0f, 1f)
                                                val top = (minOf(p1.y, p2.y) / size.height).coerceIn(0f, 1f)
                                                val right = (maxOf(p1.x, p2.x) / size.width).coerceIn(0f, 1f)
                                                val bottom = (maxOf(p1.y, p2.y) / size.height).coerceIn(0f, 1f)
                                                if (right - left > 0.005f && bottom - top > 0.005f) {
                                                    viewModel.addRedaction(
                                                        PdfRedactionBox(
                                                            pageIndex = pageIndex,
                                                            left = left,
                                                            top = top,
                                                            right = right,
                                                            bottom = bottom
                                                        )
                                                    )
                                                }
                                                onCurrentStrokeChange(emptyList())
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                return@awaitEachGesture
                                            }

                                            val rawWidth = when (selectedTool) {
                                                AnnotationTool.HIGHLIGHTER -> highlighterWidth
                                                AnnotationTool.MARKER -> markerWidth
                                                else -> markerWidth
                                            }

                                            if (selectedTool in TEXT_LINES) {
                                                val (from, to) = straightened(localStroke)
                                                val width = size.width.toFloat()
                                                val height = size.height.toFloat()
                                                scope.launch {
                                                    val line = lineAlongText(
                                                        selectedTool, viewModel.getPageText(pageIndex)?.chars.orEmpty(),
                                                        from.x / width, to.x / width, from.y / height, height / width
                                                    ) ?: TextLine(
                                                        Offset(from.x / width, from.y / height), Offset(to.x / width, to.y / height), 2.5f / 400f
                                                    )
                                                    onAddAnnotation(
                                                        AnnotationStroke(pageIndex, selectedTool, selectedColor, listOf(line.from, line.to), line.width)
                                                    )
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                                return@awaitEachGesture
                                            }

                                            // For highlighter: snap to a clean horizontal rectangle
                                            val finalPoints = if (selectedTool == AnnotationTool.HIGHLIGHTER && localStroke.size >= 2) {
                                                val minX = localStroke.minOf { it.x }
                                                val maxX = localStroke.maxOf { it.x }
                                                val avgY = localStroke.map { it.y }.average().toFloat()
                                                // Create a straight horizontal line at the average Y
                                                listOf(Offset(minX, avgY), Offset(maxX, avgY))
                                            } else if (selectedTool in SHAPES) {
                                                shapePoints(selectedTool, localStroke.first(), localStroke.last(), markerWidth)
                                            } else {
                                                localStroke.toList()
                                            }

                                            // Normalize all coordinates to [0f, 1f] using size.width/height
                                            val normalizedPoints = finalPoints.map {
                                                Offset(
                                                    x = (it.x / size.width).coerceIn(0f, 1f),
                                                    y = (it.y / size.height).coerceIn(0f, 1f)
                                                )
                                            }
                                            val normalizedWidth = rawWidth / size.width

                                            onAddAnnotation(
                                                AnnotationStroke(
                                                    pageIndex = pageIndex,
                                                    tool = selectedTool,
                                                    color = selectedColor,
                                                    points = normalizedPoints,
                                                    strokeWidth = normalizedWidth
                                                )
                                            )
                                            onCurrentStrokeChange(emptyList())
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        } else {
                                            onCurrentStrokeChange(emptyList())
                                        }
                                    }
                                }
                            } else Modifier
                        )
                ) {
                    annotations.forEach { stroke ->
                        if (stroke.points.isNotEmpty()) {
                            val path = androidx.compose.ui.graphics.Path().apply {
                                moveTo(stroke.points.first().x * size.width, stroke.points.first().y * size.height)
                                for (i in 1 until stroke.points.size) {
                                    lineTo(stroke.points[i].x * size.width, stroke.points[i].y * size.height)
                                }
                            }
                            // Highlighter uses semi-transparent Multiply blend so text shows through
                            // Marker and other tools render opaque
                            val blendMode = if (stroke.tool == AnnotationTool.HIGHLIGHTER) BlendMode.Multiply else BlendMode.SrcOver
                            val drawColor = if (stroke.tool == AnnotationTool.HIGHLIGHTER) {
                                stroke.color.copy(alpha = 0.35f)
                            } else {
                                stroke.color
                            }
                            val drawStrokeWidth = stroke.strokeWidth * size.width
                            drawPath(
                                path = path,
                                color = drawColor,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = drawStrokeWidth,
                                    cap = StrokeCap.Round,
                                    join = androidx.compose.ui.graphics.StrokeJoin.Round
                                ),
                                blendMode = blendMode
                            )
                        }
                    }
                    // Permanent black redaction boxes
                    pageRedactions.forEach { box ->
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(box.left * size.width, box.top * size.height),
                            size = Size(
                                (box.right - box.left) * size.width,
                                (box.bottom - box.top) * size.height
                            )
                        )
                    }
                    if (currentStroke.isNotEmpty() && selectedTool == AnnotationTool.REDACT) {
                        val p1 = currentStroke.first()
                        val p2 = currentStroke.last()
                        val left = minOf(p1.x, p2.x)
                        val top = minOf(p1.y, p2.y)
                        val w = kotlin.math.abs(p2.x - p1.x)
                        val h = kotlin.math.abs(p2.y - p1.y)
                        drawRect(
                            color = Color.Black.copy(alpha = 0.75f),
                            topLeft = Offset(left, top),
                            size = Size(w, h)
                        )
                    } else if (currentStroke.isNotEmpty() && selectedTool != AnnotationTool.ERASER &&
                        selectedTool !in TAP_TOOLS
                    ) {
                        val live = when (selectedTool) {
                            in SHAPES -> shapePoints(selectedTool, currentStroke.first(), currentStroke.last(), markerWidth)
                            in TEXT_LINES -> straightened(currentStroke)
                            else -> currentStroke
                        }
                        val path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(live.first().x, live.first().y)
                            for (i in 1 until live.size) lineTo(live[i].x, live[i].y)
                        }
                        val rawStrokeWidth = when (selectedTool) {
                            AnnotationTool.HIGHLIGHTER -> highlighterWidth
                            AnnotationTool.MARKER -> markerWidth
                            else -> markerWidth
                        }
                        val liveBlendMode = if (selectedTool == AnnotationTool.HIGHLIGHTER) BlendMode.Multiply else BlendMode.SrcOver
                        val liveColor = if (selectedTool == AnnotationTool.HIGHLIGHTER) {
                            selectedColor.copy(alpha = 0.35f)
                        } else {
                            selectedColor
                        }
                        drawPath(
                            path = path,
                            color = liveColor,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = rawStrokeWidth,
                                cap = StrokeCap.Round
                            ),
                            blendMode = liveBlendMode
                        )
                    }
                }
            }
            if (isEditMode && selectedTool in TAP_TOOLS && bitmap != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(pageIndex, selectedTool) {
                            detectTapGestures(
                                onTap = { offset ->
                                    if (size.width > 0 && size.height > 0) {
                                        val nx = (offset.x / size.width).coerceIn(0f, 1f)
                                        val ny = (offset.y / size.height).coerceIn(0f, 1f)
                                        when (selectedTool) {
                                            AnnotationTool.NOTE -> onAddNoteTap(nx, ny)
                                            AnnotationTool.TEXT, AnnotationTool.STAMP -> onAddTextTap(nx, ny)
                                            AnnotationTool.IMAGE -> onAddImageTap(nx, ny)
                                            else -> {}
                                        }
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                }
                            )
                        }
                )
            }
            if (pageImageOverlays.isNotEmpty() && size.width > 0 && size.height > 0) {
                val density = LocalDensity.current
                pageImageOverlays.forEach { img ->
                    val wDp = with(density) { (img.widthNorm * size.width).toDp() }
                    val hDp = with(density) { (img.heightNorm * size.height).toDp() }
                    AsyncImage(
                        model = img.uri,
                        contentDescription = stringResource(R.string.viewer_inserted_picture),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    (img.x * size.width).roundToInt(),
                                    (img.y * size.height).roundToInt()
                                )
                            }
                            .size(wDp, hDp)
                            .border(
                                width = if (isEditMode) 1.dp else 0.dp,
                                color = if (isEditMode) Lightbox.colors.accent.copy(alpha = 0.6f) else Color.Transparent
                            )
                            .clickable(enabled = isEditMode) { onEditImageOverlay(img) }
                    )
                }
            }
            if (pageTextOverlays.isNotEmpty() && size.width > 0 && size.height > 0) {
                pageTextOverlays.forEach { txt ->
                    if (txt.isStamp) {
                        val letter = txt.fontSizePt * size.width / (pageSize?.width ?: 595f)
                        with(LocalDensity.current) {
                            Text(
                                txt.text, color = txt.color, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                fontSize = letter.toSp(), lineHeight = letter.toSp(), maxLines = 1, softWrap = false,
                                modifier = Modifier
                                    .offset { IntOffset((txt.x * size.width).roundToInt(), (txt.y * size.height).roundToInt()) }
                                    .border((letter * StampFrame.LINE).toDp(), txt.color, RoundedCornerShape((letter * 0.2f).toDp()))
                                    .clickable(enabled = isEditMode) { onEditTextOverlay(txt) }
                                    .padding(horizontal = (letter * StampFrame.SIDE).toDp(), vertical = (letter * StampFrame.TOP).toDp())
                            )
                        }
                        return@forEach
                    }
                    Text(
                        text = txt.text,
                        color = txt.color,
                        // Same size on the page as in the saved file.
                        fontSize = with(LocalDensity.current) {
                            (txt.fontSizePt * size.width / (pageSize?.width ?: 595f)).toSp()
                        },
                        lineHeight = with(LocalDensity.current) {
                            (txt.fontSizePt * 1.2f * size.width / (pageSize?.width ?: 595f)).toSp()
                        },
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    (txt.x * size.width).roundToInt(),
                                    (txt.y * size.height).roundToInt()
                                )
                            }
                            .border(
                                width = if (isEditMode) 1.dp else 0.dp,
                                color = if (isEditMode) Lightbox.colors.accent.copy(alpha = 0.5f) else Color.Transparent,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .padding(horizontal = 2.dp)
                            .clickable(enabled = isEditMode) { onEditTextOverlay(txt) }
                    )
                }
            }
            if (pageNotes.isNotEmpty() && size.width > 0 && size.height > 0) {
                pageNotes.forEachIndexed { noteIndex, note ->
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    (note.x * size.width).roundToInt() - 12,
                                    (note.y * size.height).roundToInt() - 12
                                )
                            }
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Yellow)
                            .border(1.dp, Color(0xFF8A6D00), CircleShape)
                            .clickable {
                                onEditNoteTap(noteIndex, note.text)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = stringResource(R.string.pdf_note),
                            tint = Color.Black,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
        }
    }
}
