package com.yourname.pdftoolkit.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.yourname.pdftoolkit.BuildConfig
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.Received
import com.yourname.pdftoolkit.data.SharedFile
import com.yourname.pdftoolkit.data.SharedKind
import com.yourname.pdftoolkit.ui.components.ToolCard
import com.yourname.pdftoolkit.ui.components.ToolNote
import com.yourname.pdftoolkit.ui.components.ToolPage
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.MainButton
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** What can be done with what was shared. */
enum class SharedUse { MAKE_PDF, JOIN, READ_TEXT, COMPRESS, RESIZE, CONVERT, CLEAN }

/** Pictures, or several files, that another app shared: what should become of them? */
@Composable
fun SharedScreen(
    /** Null while the files are still coming in. */
    received: Received?, arrived: Int, total: Int,
    onUse: (SharedUse, List<SharedFile>) -> Unit, onOpen: (SharedFile) -> Unit, onLeave: () -> Unit
) {
    val files = received?.files.orEmpty()
    val pictures = files.isNotEmpty() && files.all { it.kind == SharedKind.PICTURE }
    val joinable = files.filter { it.kind != SharedKind.WORD }
    ToolPage(
        title = stringResource(R.string.shared_title), onBack = onLeave,
        bottom = {
            if (pictures) MainButton(stringResource(R.string.shared_make_pdf), { onUse(SharedUse.MAKE_PDF, files) })
            else if (joinable.size > 1) MainButton(stringResource(R.string.shared_join), { onUse(SharedUse.JOIN, joinable) })
        }
    ) {
        if (received == null) Column(
            Modifier.fillMaxWidth().padding(vertical = 64.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(color = Lightbox.colors.accentLine)
            Text(
                stringResource(R.string.shared_arriving, arrived, total),
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center
            )
        }
        if (pictures) {
            Text(pluralStringResource(R.plurals.convert_pictures, files.size, files.size), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                files.take(SHOWN).forEach {
                    AsyncImage(
                        it.uri, it.name,
                        Modifier.size(if (files.size == 1) 200.dp else 128.dp).clip(RoundedCornerShape(22.dp)).background(Lightbox.colors.surface),
                        contentScale = ContentScale.Crop
                    )
                }
            }
            ToolCard(stringResource(R.string.shared_or)) {
                if (files.size == 1 && BuildConfig.HAS_OCR) Way(LightboxIcons.Ocr, R.string.shared_read_text) { onUse(SharedUse.READ_TEXT, files) }
                Way(LightboxIcons.Compress, R.string.shared_compress) { onUse(SharedUse.COMPRESS, files) }
                Way(LightboxIcons.Resize, R.string.shared_resize) { onUse(SharedUse.RESIZE, files) }
                Way(LightboxIcons.Swap, R.string.shared_convert) { onUse(SharedUse.CONVERT, files) }
                Way(LightboxIcons.Hide, R.string.shared_clean) { onUse(SharedUse.CLEAN, files) }
            }
        } else if (files.isNotEmpty()) ToolCard(stringResource(R.string.shared_files)) {
            files.forEach { file ->
                Line(
                    when (file.kind) {
                        SharedKind.PICTURE -> LightboxIcons.Image
                        SharedKind.WORD -> LightboxIcons.Word
                        SharedKind.PDF -> LightboxIcons.Document
                    },
                    file.name, if (file.kind == SharedKind.PICTURE) null else ({ onOpen(file) })
                )
            }
        }
        if (joinable.size > 1 && joinable.size < files.size) ToolNote(stringResource(R.string.shared_no_word))
        val missing = received?.failures.orEmpty()
        if (missing.isNotEmpty()) ToolNote(
            pluralStringResource(R.plurals.shared_missing, missing.size, missing.size) + "\n" +
                stringResource(R.string.viewer_open_failed_detail, missing.first().detail),
            wrong = true
        )
    }
}

private const val SHOWN = 20

@Composable
private fun Way(icon: ImageVector, name: Int, onClick: () -> Unit) = Line(icon, stringResource(name), onClick)

@Composable
private fun Line(icon: ImageVector, text: String, onClick: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
) {
    Icon(icon, null)
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (onClick != null) Icon(LightboxIcons.Next, null, tint = Lightbox.colors.muted)
}
