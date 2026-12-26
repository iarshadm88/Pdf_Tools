/*
 * Moved out of ScanToPdfScreen.kt and modified (Apache License 2.0).
 */
package com.yourname.pdftoolkit.ui.scan

import android.net.Uri
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.components.SurfaceDialog
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@Composable
internal fun PerspectiveCropDialog(
    imageUri: Uri,
    onDismiss: () -> Unit,
    onApply: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sourceBitmap = remember(imageUri) {
        runCatching {
            // The right way up: photos often lie on their side in the file.
            Pictures.load(context, imageUri, 3000f)
        }.getOrNull()
    }
    var corners by remember(imageUri) {
        mutableStateOf(
            listOf(
                androidx.compose.ui.geometry.Offset(0.08f, 0.08f),
                androidx.compose.ui.geometry.Offset(0.92f, 0.08f),
                androidx.compose.ui.geometry.Offset(0.92f, 0.92f),
                androidx.compose.ui.geometry.Offset(0.08f, 0.92f)
            )
        )
    }
    var activeCorner by remember { mutableIntStateOf(-1) }
    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var isApplying by remember { mutableStateOf(false) }
    val line = Lightbox.colors.accent

    SurfaceDialog(
        onDismissRequest = { if (!isApplying) onDismiss() },
        title = { Text(stringResource(R.string.scan_corners_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.scan_corners_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val bmp = sourceBitmap
                if (bmp != null && !bmp.isRecycled) {
                    val aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 2.2f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspect)
                            .background(androidx.compose.ui.graphics.Color.Black)
                            .onSizeChanged { boxSize = it }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        if (boxSize.width > 0 && boxSize.height > 0) {
                                            val nx = start.x / boxSize.width.toFloat()
                                            val ny = start.y / boxSize.height.toFloat()
                                            activeCorner = corners.indices.minByOrNull { idx ->
                                                val dx = corners[idx].x - nx
                                                val dy = corners[idx].y - ny
                                                dx * dx + dy * dy
                                            } ?: -1
                                        }
                                    },
                                    onDragEnd = { activeCorner = -1 },
                                    onDragCancel = { activeCorner = -1 },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        if (activeCorner in 0..3 && boxSize.width > 0 && boxSize.height > 0) {
                                            val dx = dragAmount.x / boxSize.width.toFloat()
                                            val dy = dragAmount.y / boxSize.height.toFloat()
                                            val updated = corners.toMutableList()
                                            val cur = updated[activeCorner]
                                            updated[activeCorner] = androidx.compose.ui.geometry.Offset(
                                                (cur.x + dx).coerceIn(0f, 1f),
                                                (cur.y + dy).coerceIn(0f, 1f)
                                            )
                                            corners = updated
                                        }
                                    }
                                )
                            }
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds
                        )
                        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                            val pts = corners.map {
                                androidx.compose.ui.geometry.Offset(it.x * size.width, it.y * size.height)
                            }
                            val path = androidx.compose.ui.graphics.Path().apply {
                                moveTo(pts[0].x, pts[0].y)
                                lineTo(pts[1].x, pts[1].y)
                                lineTo(pts[2].x, pts[2].y)
                                lineTo(pts[3].x, pts[3].y)
                                close()
                            }
                            drawPath(
                                path = path,
                                color = line,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx())
                            )
                            pts.forEachIndexed { idx, p ->
                                drawCircle(
                                    color = if (idx == activeCorner) androidx.compose.ui.graphics.Color.White else line,
                                    radius = 10.dp.toPx(),
                                    center = p
                                )
                            }
                        }
                    }
                } else {
                    Text(stringResource(R.string.scan_unreadable))
                }
            }
        },
        confirmButton = {
            Button(
                enabled = sourceBitmap != null && !isApplying,
                onClick = {
                    val bmp = sourceBitmap ?: return@Button
                    isApplying = true
                    scope.launch(Dispatchers.IO) {
                        val outUri = runCatching {
                            val w = bmp.width.toFloat()
                            val h = bmp.height.toFloat()
                            val src = floatArrayOf(
                                corners[0].x * w, corners[0].y * h,
                                corners[1].x * w, corners[1].y * h,
                                corners[2].x * w, corners[2].y * h,
                                corners[3].x * w, corners[3].y * h
                            )
                            val topW = kotlin.math.hypot((src[2] - src[0]).toDouble(), (src[3] - src[1]).toDouble())
                            val botW = kotlin.math.hypot((src[4] - src[6]).toDouble(), (src[5] - src[7]).toDouble())
                            val leftH = kotlin.math.hypot((src[6] - src[0]).toDouble(), (src[7] - src[1]).toDouble())
                            val rightH = kotlin.math.hypot((src[4] - src[2]).toDouble(), (src[5] - src[3]).toDouble())
                            var outW = ((topW + botW) / 2.0).roundToInt().coerceAtLeast(100)
                            var outH = ((leftH + rightH) / 2.0).roundToInt().coerceAtLeast(100)
                            val maxDim = 2480
                            if (outW > maxDim || outH > maxDim) {
                                val s = maxDim.toFloat() / maxOf(outW, outH).toFloat()
                                outW = (outW * s).roundToInt()
                                outH = (outH * s).roundToInt()
                            }
                            val dst = floatArrayOf(
                                0f, 0f,
                                outW.toFloat(), 0f,
                                outW.toFloat(), outH.toFloat(),
                                0f, outH.toFloat()
                            )
                            val matrix = android.graphics.Matrix()
                            matrix.setPolyToPoly(src, 0, dst, 0, 4)
                            val warped = android.graphics.Bitmap.createBitmap(outW, outH, android.graphics.Bitmap.Config.ARGB_8888)
                            val canvas = android.graphics.Canvas(warped)
                            canvas.drawColor(android.graphics.Color.WHITE)
                            canvas.drawBitmap(bmp, matrix, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
                            val outFile = File(context.cacheDir, "perspective_${System.currentTimeMillis()}.jpg")
                            outFile.outputStream().use { out ->
                                warped.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                            }
                            warped.recycle()
                            Uri.fromFile(outFile)
                        }.getOrNull()
                        withContext(Dispatchers.Main) {
                            isApplying = false
                            if (outUri != null) onApply(outUri) else onDismiss()
                        }
                    }
                }
            ) {
                Text(stringResource(if (isApplying) R.string.action_processing else R.string.action_done))
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    enabled = !isApplying,
                    onClick = {
                        corners = listOf(
                            androidx.compose.ui.geometry.Offset(0f, 0f),
                            androidx.compose.ui.geometry.Offset(1f, 0f),
                            androidx.compose.ui.geometry.Offset(1f, 1f),
                            androidx.compose.ui.geometry.Offset(0f, 1f)
                        )
                    }
                ) {
                    Text(stringResource(R.string.action_reset))
                }
                TextButton(enabled = !isApplying, onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}

/** Folix's own camera, for phones without Google's scanner. It stays open, so that several pages are quick. */
@Composable
internal fun CameraScreen(
    /** Pages so far. Null when a single page is taken again. */
    count: Int?,
    onImageCaptured: (Uri) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    
    var imageCapture: ImageCapture? by remember { mutableStateOf(null) }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    LaunchedEffect(flashMode, imageCapture) {
        imageCapture?.flashMode = flashMode
    }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { cameraExecutor.shutdown() } }
    
    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    
                    cameraProviderFuture.addListener({
                        val cameraProvider = cameraProviderFuture.get()
                        
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(surfaceProvider)
                        }
                        
                        imageCapture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                            .build()
                        
                        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                        
                        try {
                            cameraProvider.unbindAll()
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                cameraSelector,
                                preview,
                                imageCapture
                            )
                        } catch (e: Exception) {
                            // Handle camera binding error
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        
        // Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(32.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Close button
            FloatingActionButton(
                onClick = onClose,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                if (count == null || count == 0) Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                else Text(stringResource(R.string.scan_done_count, count), Modifier.padding(horizontal = 16.dp))
            }
            
            // Capture button
            FloatingActionButton(
                onClick = {
                    if (busy || imageCapture == null) return@FloatingActionButton
                    busy = true
                    val photoFile = File(
                        context.cacheDir,
                        "capture_${System.currentTimeMillis()}.jpg"
                    )
                    
                    val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
                    
                    imageCapture?.takePicture(
                        outputOptions,
                        cameraExecutor,
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                // This comes from the camera's own thread.
                                scope.launch(Dispatchers.Main) {
                                    busy = false
                                    onImageCaptured(Uri.fromFile(photoFile))
                                }
                            }
                            
                            override fun onError(exception: ImageCaptureException) {
                                scope.launch(Dispatchers.Main) { busy = false }
                            }
                        }
                    )
                },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(72.dp)
            ) {
                Icon(
                    Icons.Default.CameraAlt,
                    contentDescription = stringResource(R.string.cd_capture),
                    modifier = Modifier.size(32.dp)
                )
            }
            
            // Placeholder for symmetry
            // Flash toggle button
            FloatingActionButton(
                onClick = {
                    flashMode = when (flashMode) {
                        ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                        ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                        else -> ImageCapture.FLASH_MODE_OFF
                    }
                },
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Icon(
                    imageVector = when (flashMode) {
                        ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                        ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                        else -> Icons.Default.FlashOff
                    },
                    contentDescription = stringResource(R.string.scan_flash)
                )
            }
        }
    }
}
