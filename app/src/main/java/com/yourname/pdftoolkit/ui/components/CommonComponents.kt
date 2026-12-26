/*
 * Modified from the original PDF Toolkit (Apache License 2.0): the parts every tool screen
 * shares, redrawn in the Lightbox design.
 */
package com.yourname.pdftoolkit.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** The top of a tool screen: back, and what the tool does. */
@Composable
fun ToolTopBar(title: String, onNavigateBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Lightbox.colors.ground)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LightboxIconButton(LightboxIcons.Back, stringResource(R.string.action_back), onNavigateBack)
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = Lightbox.colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }
        )
    }
}

/** The one main action of a tool. While it works, it says so and cannot be pressed twice. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    @Suppress("UNUSED_PARAMETER") icon: ImageVector? = null,
    modifier: Modifier = Modifier
) = MainButton(
    if (isLoading) stringResource(R.string.action_processing) else text,
    onClick, modifier, enabled = enabled && !isLoading
)

/** Progress of longer work. */
@Composable
fun OperationProgress(progress: Float, message: String, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), tween(300), label = "progress")
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, style = MaterialTheme.typography.titleSmall, color = Lightbox.colors.ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = shown,
            color = Lightbox.colors.accentLine,
            trackColor = Lightbox.colors.outline.copy(alpha = 0.25f),
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
        )
        Spacer(Modifier.height(8.dp))
        Text("${(shown * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
    }
}

/** A blank sheet of paper that says what goes here. */
@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Paper(Modifier.size(132.dp, 176.dp)) {
            Icon(icon, contentDescription = null, tint = PaperMuted, modifier = Modifier.align(Alignment.Center).size(40.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted, textAlign = TextAlign.Center)
    }
}

/** A chosen file, with a way to take it out again. */
@Composable
fun FileItemCard(fileName: String, fileSize: String, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Lightbox.colors.surface, RoundedCornerShape(22.dp))
            .padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                fileName, style = MaterialTheme.typography.titleSmall, color = Lightbox.colors.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(fileSize, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
        }
        LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_remove), onRemove)
    }
}

/** Material's dialog on our own surface, for screens that build their dialogs from parts. It shows no icon. */
@Composable
fun SurfaceDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null
) = AlertDialog(
    onDismissRequest = onDismissRequest,
    confirmButton = confirmButton,
    modifier = modifier,
    dismissButton = dismissButton,
    title = title,
    text = text,
    shape = RoundedCornerShape(30.dp),
    containerColor = Lightbox.colors.surface,
    titleContentColor = Lightbox.colors.ink,
    textContentColor = Lightbox.colors.ink,
    tonalElevation = 0.dp
)
