package com.yourname.pdftoolkit.ui.picker

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.domain.operations.Tiffs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Kinds of pictures that Android cannot read, or not every Android. */
object OddPictures {
    private fun typeOf(context: Context, uri: Uri) = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
    private fun endingOf(context: Context, uri: Uri) = OpenDocumentStore.queryName(context, uri).orEmpty().substringAfterLast('.', "").lowercase()

    fun isTiff(context: Context, uri: Uri) = typeOf(context, uri).let { it == "image/tiff" || it == "image/tif" } || endingOf(context, uri) in setOf("tif", "tiff")

    /** Pictures of iPhones. Android can read them since version 9. */
    fun isTooNew(context: Context, uri: Uri) = Build.VERSION.SDK_INT < Build.VERSION_CODES.P &&
        (typeOf(context, uri).let { "heic" in it || "heif" in it } || endingOf(context, uri) in setOf("heic", "heif"))

    /** Each page of a TIFF as a picture that everything can read. [most] of them at the most. */
    suspend fun pages(context: Context, uri: Uri, most: Int = Int.MAX_VALUE): List<Uri> = withContext(Dispatchers.IO) {
        val scope = this
        val source = File.createTempFile("pages_", ".tif", context.cacheDir)
        val made = mutableListOf<File>()
        try {
            (OpenDocumentStore.open(context, uri) ?: throw IOException("Nothing to read")).use { from -> source.outputStream().use { from.copyTo(it) } }
            val name = OpenDocumentStore.queryName(context, uri).orEmpty().substringBeforeLast('.').ifEmpty { "picture" }
            Tiffs.read(source, most) { index, page ->
                scope.ensureActive()
                val target = OpenDocumentStore.newPictureFile(context, if (index == 0) "$name.png" else "$name ${index + 1}.png")
                made += target
                target.outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            if (made.isEmpty()) throw IOException("No pages")
            made.map { OpenDocumentStore.uriFor(context, it) }
        } catch (e: Throwable) {
            made.forEach { it.delete() }
            throw if (e is OutOfMemoryError) IOException("Too large", e) else e
        } finally {
            source.delete()
        }
    }

    /** [uris] with everything that Android cannot read turned into something it can. Says so if that is not possible. */
    suspend fun readable(context: Context, uris: List<Uri>, most: Int = Int.MAX_VALUE): List<Uri> {
        val problems = linkedSetOf<Int>()
        val result = withContext(Dispatchers.IO) {
            uris.flatMap { uri ->
                if (isTooNew(context, uri)) emptyList<Uri>().also { problems += R.string.picture_heic_old }
                else if (!isTiff(context, uri)) listOf(uri)
                else try {
                    pages(context, uri, most)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("OddPictures", "This TIFF cannot be read: ${e.javaClass.simpleName}")
                    problems += R.string.picture_tiff_failed
                    emptyList()
                }
            }
        }
        problems.forEach { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        return result
    }
}

/** Like [PickFile], for pictures: the first page of a TIFF counts as one. */
@Composable
fun rememberPicturePicker(onResult: (Uri?) -> Unit): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val take = rememberTaker()
    val now by rememberUpdatedState(onResult)
    return rememberLauncherForActivityResult(PickFile()) { uri -> if (uri == null) now(null) else take(listOf(uri), 1) { now(it.firstOrNull()) } }
}

/** Like [PickFiles], for pictures: each page of a TIFF counts as one. */
@Composable
fun rememberPicturesPicker(onResult: (List<Uri>) -> Unit): ManagedActivityResultLauncher<Array<String>, List<@JvmSuppressWildcards Uri>> {
    val take = rememberTaker()
    val now by rememberUpdatedState(onResult)
    return rememberLauncherForActivityResult(PickFiles()) { uris -> take(uris, Int.MAX_VALUE) { now(it) } }
}

@Composable
private fun rememberTaker(): (List<Uri>, Int, (List<Uri>) -> Unit) -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember {
        { uris, most, then ->
            // Nearly always there is nothing to do, and then nothing waits.
            if (uris.none { OddPictures.isTiff(context, it) || OddPictures.isTooNew(context, it) }) then(uris)
            else scope.launch { OddPictures.readable(context, uris, most).let { if (it.isNotEmpty()) then(it) } }
        }
    }
}
