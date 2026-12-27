package com.yourname.pdftoolkit.ui.picker

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.request.ImageRequest
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.DevicePicture
import com.yourname.pdftoolkit.data.DevicePictures
import com.yourname.pdftoolkit.ui.screens.ago
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** The albums, and the pictures of the chosen one. [album] is null for all of them. */
@Composable
fun PictureGrid(
    /** Null while they are being looked up. */
    pictures: List<DevicePicture>?, album: String?, onAlbum: (String?) -> Unit,
    /** The place of a picture among the chosen ones, from 0, or -1. Null when only one can be chosen. */
    placeOf: ((Uri) -> Int)?, onPick: (Uri) -> Unit, modifier: Modifier = Modifier
) = Column(modifier) {
    val context = LocalContext.current
    val albums = remember(pictures) { DevicePictures.albums(pictures.orEmpty()) }
    val shown = remember(pictures, album) { pictures.orEmpty().filter { album == null || it.album == album } }
    val grid = rememberLazyGridState()
    LaunchedEffect(album) { if (grid.firstVisibleItemIndex > 0) grid.scrollToItem(0) }

    if (albums.size > 1) Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        Arrangement.spacedBy(8.dp)
    ) {
        Album(stringResource(R.string.files_all), album == null) { onAlbum(null) }
        albums.forEach { name -> Album(name, album == name) { onAlbum(name) } }
    }
    if (pictures == null) Box(Modifier.fillMaxWidth().padding(top = 72.dp), Alignment.Center) {
        CircularProgressIndicator(color = Lightbox.colors.accentLine)
    }
    else if (shown.isEmpty()) Text(
        stringResource(R.string.picker_no_pictures), style = MaterialTheme.typography.titleLarge, color = Lightbox.colors.ink,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 56.dp)
    )
    else LazyVerticalGrid(
        GridCells.Adaptive(104.dp), Modifier.weight(1f).fillMaxWidth(), grid,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(shown, key = { it.path }) { picture ->
            val uri = remember(picture.path) { DevicePictures.shareable(context, picture) }
            Cell(picture, placeOf?.invoke(uri)) { onPick(uri) }
        }
    }
}

@Composable
private fun Album(name: String, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(CircleShape).background(if (on) Lightbox.colors.ink else Lightbox.colors.surface)
        .selectable(on, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 18.dp),
    Alignment.Center
) {
    Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, color = if (on) Lightbox.colors.surface else Lightbox.colors.ink)
}

@Composable
private fun Cell(picture: DevicePicture, place: Int?, onClick: () -> Unit) {
    val context = LocalContext.current
    val chosen = place != null && place >= 0
    val name = "${picture.name}, ${ago(picture.changed)}"
    // Android keeps small versions ready. Where it has none, the picture itself is read.
    var small by remember(picture.path) { mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) }
    val request = remember(picture.path, picture.changed, small) {
        val builder = ImageRequest.Builder(context).data(picture.uri).size(SMALL)
            .memoryCacheKey("${picture.path}|${picture.changed}|$small")
        if (small && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.fetcherFactory(SmallVersion.Maker(context.applicationContext), Uri::class.java)
        builder.build()
    }
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Lightbox.colors.surface)
            .then(
                if (place != null) Modifier.toggleable(chosen, role = Role.Checkbox) { onClick() }
                else Modifier.clickable(role = Role.Button, onClick = onClick)
            )
            .semantics { contentDescription = name }
    ) {
        AsyncImage(
            request, null, Modifier.fillMaxSize().padding(if (chosen) 9.dp else 0.dp).clip(RoundedCornerShape(if (chosen) 8.dp else 14.dp)),
            onError = { small = false }, contentScale = ContentScale.Crop
        )
        if (chosen) Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(30.dp).background(Lightbox.colors.accent, CircleShape), Alignment.Center
        ) { Text("${(place ?: 0) + 1}", style = MaterialTheme.typography.labelLarge, color = Color.White) }
    }
}

private const val SMALL = 320

/** The small version of a picture that Android keeps, or makes. A few at a time, so scrolling stays smooth. */
@RequiresApi(Build.VERSION_CODES.Q)
private class SmallVersion(private val context: Context, private val uri: Uri) : Fetcher {
    override suspend fun fetch() = AT_ONCE.withPermit {
        val bitmap = runInterruptible { context.contentResolver.loadThumbnail(uri, Size(SMALL, SMALL), CancellationSignal()) }
        DrawableResult(BitmapDrawable(context.resources, bitmap), true, DataSource.DISK)
    }

    class Maker(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: coil.request.Options, imageLoader: coil.ImageLoader): Fetcher = SmallVersion(context, data)
    }

    private companion object {
        val AT_ONCE = Semaphore(4)
    }
}
