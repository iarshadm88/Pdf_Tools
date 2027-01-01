package com.yourname.pdftoolkit.ui.viewer

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileChanges
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** While it is there, every page shows how it was in the file. [pageOf] is the page it came from. */
internal class Peek(val pageOf: (Int) -> Int, val load: suspend (Int) -> Bitmap?)

internal val LocalPeek = compositionLocalOf<Peek?> { null }

/** The page as it was, over the page as it is. */
@Composable
internal fun BoxScope.PeekLayer(index: Int) {
    val peek = LocalPeek.current ?: return
    val tint = LocalPageTint.current
    val picture by produceState<Bitmap?>(null, peek, index) { value = peek.load(peek.pageOf(index)) }
    // Until it is there, the page stays as it is: a flash of white says nothing.
    picture?.takeIf { !it.isRecycled }?.let {
        Image(
            it.asImageBitmap(), stringResource(R.string.peek_page, peek.pageOf(index) + 1), Modifier.matchParentSize().background(tint.paper).testTag("Original"),
            contentScale = ContentScale.Fit, colorFilter = tint.filter
        )
    }
}

/** Shows the PDF as it was for as long as it is held. */
@Composable
internal fun PeekButton(holding: Boolean, onHold: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(onHold)
    val context = LocalContext.current
    var toggled by remember { mutableStateOf(false) }
    // For those who cannot hold it, such as with a screen reader: once on, once off.
    FloatingSurface(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                now(true)
                val up = try { waitForUpOrCancellation() } finally { toggled = false; now(false) }
                if (up != null && up.uptimeMillis - down.uptimeMillis < 300) Toast.makeText(context, R.string.peek_how, Toast.LENGTH_SHORT).show()
            }
        }.semantics(mergeDescendants = true) { role = Role.Button; onClick { toggled = !toggled; now(toggled); true } },
        CircleShape
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(LightboxIcons.Show, null, tint = if (holding) Lightbox.colors.accentLine else Lightbox.colors.ink)
            Text(stringResource(if (holding) R.string.peek_now else R.string.peek_hold), style = MaterialTheme.typography.labelLarge, color = Lightbox.colors.ink)
        }
    }
}

/** One line with something to do, and a way to send it away. */
@Composable
internal fun SuggestionBar(suggestion: Suggestion, size: String, onUse: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) =
    FloatingSurface(modifier, RoundedCornerShape(26.dp)) {
        Row(Modifier.padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(suggestion.text, size), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.ink,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = 10.dp)
            )
            QuietButton(stringResource(suggestion.action), onUse)
            LightboxIconButton(LightboxIcons.Close, stringResource(R.string.suggest_dismiss), onDismiss, tint = Lightbox.colors.muted)
        }
    }

/** What can be done with a copy that was just saved. */
@Composable
internal fun SavedBar(name: String, onOpen: () -> Unit, onShare: () -> Unit, onFolder: (() -> Unit)?, onDismiss: () -> Unit, modifier: Modifier = Modifier) =
    FloatingSurface(modifier, RoundedCornerShape(26.dp)) {
        Column(Modifier.padding(start = 8.dp, bottom = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(LightboxIcons.Check, null, Modifier.padding(start = 10.dp).size(20.dp), tint = Lightbox.colors.accentLine)
                Text(
                    stringResource(R.string.saved_as, name), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.ink, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 10.dp)
                )
                LightboxIconButton(LightboxIcons.Close, stringResource(R.string.action_close), onDismiss, tint = Lightbox.colors.muted)
            }
            Row {
                QuietButton(stringResource(R.string.action_open), onOpen)
                QuietButton(stringResource(R.string.action_share), onShare)
                if (onFolder != null) QuietButton(stringResource(R.string.saved_folder), onFolder)
            }
        }
    }

/** Opens the phone's own Files app where something was saved. */
internal object Folders {
    private const val STORAGE = "com.android.externalstorage.documents"
    private const val DOWNLOADS = "com.android.providers.downloads.documents"

    /** Null if nobody can say where [uri] is, such as in an online drive. */
    fun intent(context: Context, uri: Uri): Intent? {
        if (uri.authority == DOWNLOADS) return Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
        val folder = try {
            if (uri.authority == STORAGE) DocumentsContract.getDocumentId(uri).let { if ('/' in it) it.substringBeforeLast('/') else it.substringBefore(':') + ":" }
            else {
                @Suppress("DEPRECATION") val root = Environment.getExternalStorageDirectory()
                FileChanges.fileOf(context, uri)?.parentFile?.takeIf { it.startsWith(root) }?.let { "primary:" + it.relativeTo(root).path }
            }
        } catch (e: Exception) {
            null
        } ?: return null
        return Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildDocumentUri(STORAGE, folder), DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun show(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }
}
