package com.yourname.pdftoolkit.ui.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.yourname.pdftoolkit.ui.viewer.Pictures
import java.io.File
import java.io.IOException

/** A scanned page. [cleaned] pages come straightened and clean from Google's scanner. */
data class ScanPage(val file: File, val cleaned: Boolean) {
    val uri: Uri get() = Uri.fromFile(file)
}

/**
 * The pages scanned so far, kept as files. Cameras need a lot of memory, and Android may close Folix while
 * one is in front, so nothing may live in memory only.
 *
 * Every change makes a new file: pictures are remembered by their name, and an old one would go on showing.
 */
class ScanDraft(context: Context) {
    private val context = context.applicationContext
    private val folder = File(context.cacheDir, "scan_draft").apply { mkdirs() }
    private val order = File(folder, "pages.txt")

    fun pages(): List<ScanPage> = if (!order.exists()) emptyList() else order.readLines().mapNotNull { line ->
        val file = File(folder, line.substringBefore('\t'))
        if (line.isBlank() || !file.exists()) null else ScanPage(file, line.endsWith("\tcleaned"))
    }

    private fun keep(pages: List<ScanPage>): List<ScanPage> {
        order.writeText(pages.joinToString("\n") { it.file.name + if (it.cleaned) "\tcleaned" else "\tphoto" })
        val names = pages.map { it.file.name }.toSet()
        folder.listFiles()?.filter { it != order && it.name !in names }?.forEach { it.delete() }
        return pages
    }

    private var count = 0
    private fun newFile() = File(folder, "${System.currentTimeMillis()}_${count++}.jpg")

    private fun copied(uri: Uri, cleaned: Boolean): ScanPage {
        val file = newFile()
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Nothing to read")
        input.use { from -> file.outputStream().use { from.copyTo(it) } }
        return ScanPage(file, cleaned)
    }

    fun add(uris: List<Uri>, cleaned: Boolean) = keep(pages() + uris.map { copied(it, cleaned) })

    /** Puts another picture in the place of [page], or several. */
    fun replace(page: ScanPage, uris: List<Uri>, cleaned: Boolean): List<ScanPage> {
        val new = uris.map { copied(it, cleaned) }
        return keep(pages().flatMap { if (it == page) new else listOf(it) })
    }

    fun remove(page: ScanPage) = keep(pages() - page)

    fun move(page: ScanPage, to: Int): List<ScanPage> {
        val others = pages() - page
        return keep(others.toMutableList().apply { add(to.coerceIn(0, size), page) })
    }

    /** A quarter turn to the right. */
    fun turn(page: ScanPage): List<ScanPage> {
        val file = newFile()
        page.file.copyTo(file)
        try {
            // Only the note of which way is up changes, so nothing gets lost however often it is turned.
            ExifInterface(file).run {
                // Most scans have no such note, and turning nothing leaves nothing.
                if (getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) == ExifInterface.ORIENTATION_UNDEFINED) resetOrientation()
                rotate(90)
                saveAttributes()
            }
        } catch (e: IOException) {
            // Some kinds of pictures cannot carry that note.
            Log.w("ScanDraft", "Turning the picture itself: ${e.javaClass.simpleName}")
            val upright = Pictures.load(context, page.uri, MAX_PX) ?: throw e
            val turned = Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, Matrix().apply { setRotate(90f) }, true)
            file.outputStream().use { turned.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }
        return keep(pages().map { if (it == page) ScanPage(file, page.cleaned) else it })
    }

    fun clear() = keep(emptyList())

    companion object {
        const val MAX_PX = 4000f
    }
}
