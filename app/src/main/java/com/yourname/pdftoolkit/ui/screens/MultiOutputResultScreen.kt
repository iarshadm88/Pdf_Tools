/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.ui.components.ToolFrame
import com.yourname.pdftoolkit.ui.components.openInViewer
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.util.FileOpener
import kotlinx.coroutines.launch

private class OutputItem(val uri: Uri, val name: String, val size: String)

/** What a tool has made, if it is more than one PDF, or pictures. */
@Composable
fun MultiOutputResultScreen(title: String, outputUris: List<Uri>, isImageOutput: Boolean = false, onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember(outputUris) {
        outputUris.mapIndexed { index, uri -> FileManager.getFileInfo(context, uri).let { OutputItem(uri, it?.name ?: "${index + 1}", it?.formattedSize.orEmpty()) } }
    }
    BackHandler(onBack = onNavigateBack)
    fun open(uri: Uri) {
        if (isImageOutput) scope.launch { FileOpener.openImage(context, uri) } else openInViewer(context, uri)
    }
    ToolFrame(title, onNavigateBack, bottom = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(LightboxIcons.Share, stringResource(R.string.action_share_all), { share(context, outputUris) }, Modifier.weight(1f))
            if (isImageOutput) PillButton(
                LightboxIcons.Image, stringResource(R.string.action_open), { scope.launch { FileOpener.openMultipleImages(context, outputUris) } }, Modifier.weight(1f)
            )
        }
        MainButton(stringResource(R.string.action_done), onNavigateBack)
    }) {
        Text(
            if (isImageOutput) pluralStringResource(R.plurals.pictures_saved, items.size, items.size) else pluralStringResource(R.plurals.pdfs_saved, items.size, items.size),
            Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
        )
        if (isImageOutput) LazyVerticalGrid(
            GridCells.Adaptive(140.dp), Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items.size, key = { items[it].uri.toString() }) { index ->
                val item = items[index]
                Column(
                    Modifier.clip(RoundedCornerShape(22.dp)).background(Lightbox.colors.surface).clickable(onClickLabel = stringResource(R.string.action_open)) { open(item.uri) }
                ) {
                    AsyncImage(item.uri, null, Modifier.fillMaxWidth().aspectRatio(1f).background(Lightbox.colors.paper), contentScale = ContentScale.Fit)
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.size, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
                        }
                        LightboxIconButton(LightboxIcons.Share, stringResource(R.string.action_share), { share(context, listOf(item.uri)) })
                    }
                }
            }
        } else LazyColumn(
            Modifier.weight(1f).widthIn(max = 640.dp), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items, key = { it.uri.toString() }) { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Lightbox.colors.surface)
                        .clickable(onClickLabel = stringResource(R.string.action_open)) { open(item.uri) }.heightIn(min = 64.dp).padding(start = 18.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(LightboxIcons.Document, null)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(item.size, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
                    }
                    LightboxIconButton(LightboxIcons.Share, stringResource(R.string.action_share), { share(context, listOf(item.uri)) })
                }
            }
        }
    }
}

private fun share(context: Context, uris: List<Uri>) {
    if (uris.isEmpty()) return
    val shared = uris.map { FileManager.shareable(context, it) }
    val type = context.contentResolver.getType(shared.first()) ?: "*/*"
    val intent = if (shared.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, shared.first())
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(shared))
    intent.type = type
    intent.clipData = android.content.ClipData.newRawUri(null, shared.first()).apply { shared.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(intent, null))
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, R.string.viewer_failed, android.widget.Toast.LENGTH_LONG).show()
    }
}
