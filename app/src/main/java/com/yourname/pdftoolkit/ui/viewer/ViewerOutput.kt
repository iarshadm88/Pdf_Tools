package com.yourname.pdftoolkit.ui.viewer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.HistoryManager
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.PdfOrganizer
import com.yourname.pdftoolkit.domain.operations.PdfSplitter
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** Hands the current PDF, or some of its pages, to other apps, and saves new files from it. */
internal class ViewerOutput(private val context: Context) {
    /** A copy under [name] that stays readable after the viewer closes. */
    suspend fun shareable(file: File, name: String): Uri = withContext(Dispatchers.IO) {
        val copy = OpenDocumentStore.newSharedFile(context, name)
        file.copyTo(copy, overwrite = true)
        OpenDocumentStore.uriFor(context, copy)
    }

    suspend fun shareable(source: Uri, name: String): Uri = withContext(Dispatchers.IO) {
        val copy = OpenDocumentStore.newSharedFile(context, name)
        checkNotNull(context.contentResolver.openInputStream(source)) { "Not readable" }.use { input ->
            copy.outputStream().use { input.copyTo(it) }
        }
        OpenDocumentStore.uriFor(context, copy)
    }

    /** Pages count from 1. */
    suspend fun shareablePages(file: File, pages: List<Int>, name: String, onProgress: (Float) -> Unit): Uri {
        val target = OpenDocumentStore.newSharedFile(context, name)
        withContext(Dispatchers.IO) { target.outputStream() }.use { out ->
            PdfSplitter().extractPages(context, Uri.fromFile(file), pages, out, onProgress).getOrThrow()
        }
        return OpenDocumentStore.uriFor(context, target)
    }

    fun share(uri: Uri, title: String, kind: String = "application/pdf") {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = kind
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, title)
            clipData = ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null))
    }

    fun openWith(uri: Uri, kind: String = "application/pdf"): Boolean = try {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, kind)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(view, context.getString(R.string.pdf_open_with)))
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    data class Saved(val uri: Uri, val name: String, val pages: Int)

    suspend fun extract(file: File, title: String, pages: List<Int>, onProgress: (Float) -> Unit): Saved =
        save(title, context.getString(R.string.viewer_suffix_pages, PageRanges.format(pages)), pages.size, OperationType.EXTRACT) {
            PdfSplitter().extractPages(context, Uri.fromFile(file), pages, it, onProgress).getOrThrow()
        }

    suspend fun delete(file: File, title: String, pages: Set<Int>, pageCount: Int, onProgress: (Float) -> Unit): Saved =
        save(title, context.getString(R.string.viewer_suffix_shorter), pageCount - pages.size, OperationType.ORGANIZE) {
            PdfOrganizer().removePages(context, Uri.fromFile(file), it, pages, onProgress).getOrThrow()
        }

    private suspend fun save(
        title: String, suffix: String, pages: Int, type: OperationType, write: suspend (OutputStream) -> Unit
    ): Saved {
        val name = OpenDocumentStore.safeFileName("$title $suffix.pdf")
        val output = withContext(Dispatchers.IO) { OutputFolderManager.createOutputStream(context, name) }
            ?: error("No output folder")
        output.outputStream.use { write(it) }
        val uri = output.outputFile.contentUri
        HistoryManager.recordSuccess(context, type, "$title.pdf", uri, outputFileName = output.outputFile.fileName)
        return Saved(uri, output.outputFile.fileName, pages)
    }
}
