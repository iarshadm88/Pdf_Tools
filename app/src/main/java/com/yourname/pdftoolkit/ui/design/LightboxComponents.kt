package com.yourname.pdftoolkit.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** Calm motion: short, no bounce. */
object LightboxMotion {
    const val QUICK = 160
    const val SHEET = 240
}

/** A white surface that floats over the page. */
@Composable
fun FloatingSurface(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    content: @Composable BoxScope.() -> Unit
) {
    CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
        Box(
            modifier
                .shadow(6.dp, shape, clip = false)
                .clip(shape)
                .background(Lightbox.colors.surface)
                // A white bar over a white page needs an edge as well as a shadow.
                .border(1.dp, Lightbox.colors.outline.copy(alpha = 0.22f), shape),
            content = content
        )
    }
}

@Composable
fun LightboxIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Lightbox.colors.ink
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier.size(48.dp)) {
        Icon(icon, contentDescription = label, tint = if (enabled) tint else tint.copy(alpha = 0.35f))
    }
}

/** An icon with its name under it. The label may wrap for long translations and large text. */
@Composable
fun LabeledAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Lightbox.colors.ink
) {
    val color = if (enabled) tint else tint.copy(alpha = 0.35f)
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(
            label, color = color, style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

/** The one main action on a screen. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Lightbox.colors.accent,
            contentColor = Lightbox.colors.onAccent,
            disabledContainerColor = Lightbox.colors.outline.copy(alpha = 0.25f),
            disabledContentColor = Lightbox.colors.muted
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp)
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (danger) Lightbox.colors.danger else Lightbox.colors.ink
        ),
        modifier = modifier.heightIn(min = 48.dp)
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** One choice out of several, as a full-width row. */
@Composable
fun ChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected, onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = Lightbox.colors.accentLine, unselectedColor = Lightbox.colors.outline
            )
        )
        Spacer(Modifier.width(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = Lightbox.colors.ink, modifier = Modifier.weight(1f))
        if (detail != null) {
            Spacer(Modifier.width(8.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
        }
    }
}

/**
 * A sheet over the page. It is part of the screen, not a separate window, so the back
 * gesture reaches the viewer's own rule for what closes first.
 */
@Composable
fun BoxScope.LightboxSheet(
    visible: Boolean,
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    fullHeight: Boolean = false,
    maxWidth: Dp = 640.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    AnimatedVisibility(visible, enter = fadeIn(tween(LightboxMotion.SHEET)), exit = fadeOut(tween(LightboxMotion.QUICK))) {
        val label = stringResource(R.string.action_close)
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = label, onClick = onDismiss)
                .semantics { contentDescription = label }
        )
    }
    AnimatedVisibility(
        visible,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(tween(LightboxMotion.SHEET)) { it },
        exit = slideOutVertically(tween(LightboxMotion.QUICK)) { it }
    ) {
        var dragged by remember { mutableFloatStateOf(0f) }
        CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
            Column(
                modifier
                    .statusBarsPadding()
                    .padding(top = 12.dp)
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .then(if (fullHeight) Modifier.fillMaxHeight() else Modifier)
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(Lightbox.colors.surface)
                    // Taps on the sheet must not fall through to the page.
                    .clickable(remember { MutableInteractionSource() }, null, enabled = true, onClick = {})
                    .semantics { paneTitle = title }
                    .testTag("sheet")
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .draggable(
                            rememberDraggableState { dragged += it }, Orientation.Vertical,
                            onDragStopped = { if (dragged > 120f) onDismiss(); dragged = 0f }
                        )
                        .padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                ) {
                    Box(
                        Modifier.size(40.dp, 5.dp).align(Alignment.CenterHorizontally)
                            .background(Lightbox.colors.outline.copy(alpha = 0.6f), CircleShape)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(top = 8.dp)) {
                            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                            if (subtitle != null) Text(
                                subtitle, style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_close), onDismiss)
                    }
                }
                content()
            }
        }
    }
}

/** A short question in the middle of the screen. */
@Composable
fun LightboxDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String? = null,
    onDismissButton: () -> Unit = onDismiss,
    extraText: String? = null,
    onExtra: () -> Unit = {},
    danger: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(30.dp),
        containerColor = Lightbox.colors.surface,
        titleContentColor = Lightbox.colors.ink,
        textContentColor = Lightbox.colors.ink,
        tonalElevation = 0.dp,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) },
        confirmButton = {
            TextButton(
                onClick = onConfirm, enabled = confirmEnabled,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = if (danger) Lightbox.colors.danger else Lightbox.colors.accentLine
                ),
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(confirmText, style = MaterialTheme.typography.labelLarge) }
        },
        dismissButton = {
            Row {
                if (extraText != null) QuietButton(extraText, onExtra, danger = true)
                if (dismissText != null) QuietButton(dismissText, onDismissButton)
            }
        }
    )
}
