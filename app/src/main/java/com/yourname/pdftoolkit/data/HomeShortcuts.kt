package com.yourname.pdftoolkit.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.ViewerActivity
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** PDFs on the phone's home screen. The icon only knows a number: which file that is stands here, and follows it. */
object HomeShortcuts {
    private const val TAG = "HomeShortcuts"
    private const val SCHEME = "folix"
    private const val HOST = "shortcut"

    /** Goes up when icons are drawn in another way. */
    private const val LOOK = 2

    private data class Entry(val path: String, val label: String, /** The label is the file's own name. */ val own: Boolean, val size: Long, val key: String)

    private fun prefs(context: Context) = context.getSharedPreferences("home_shortcuts", Context.MODE_PRIVATE)
    private fun read(context: Context, id: String): Entry? = try {
        prefs(context).getString(id, null)?.let(::JSONObject)?.let { Entry(it.getString("path"), it.getString("label"), it.getBoolean("own"), it.getLong("size"), it.getString("key")) }
    } catch (e: org.json.JSONException) { null }
    private fun write(context: Context, id: String, entry: Entry) = prefs(context).edit()
        .putString(id, JSONObject().put("path", entry.path).put("label", entry.label).put("own", entry.own).put("size", entry.size).put("key", entry.key).toString()).apply()
    private fun all(context: Context) = prefs(context).all.keys.mapNotNull { id -> read(context, id)?.let { id to it } }

    /** Some home screens do not take icons from apps. */
    fun isPossible(context: Context) = runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }.getOrDefault(false)

    /** What fits under an icon, from the name of a file. */
    fun labelFor(name: String): String = name.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "").trim().ifEmpty { "PDF" }.take(40)

    /** Asks the home screen for an icon that opens [file]. Android asks the person once more. False if it cannot. */
    suspend fun add(context: Context, file: File, label: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val name = label.trim().ifEmpty { labelFor(file.name) }
            val print = FileChanges.printOf(file)
            // The same file a second time is the same shortcut: the home screen shows it once more if wanted.
            val id = all(context).firstOrNull { it.second.path == file.path }?.first ?: UUID.randomUUID().toString()
            write(context, id, Entry(file.path, name, name == labelFor(file.name), print.first, print.second))
            ShortcutManagerCompat.requestPinShortcut(context, info(context, id, name, icon(context, file)), null)
        } catch (e: Exception) {
            Log.w(TAG, "Not added: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun info(context: Context, id: String, label: String, icon: IconCompat?) = ShortcutInfoCompat.Builder(context, "pdf-$id")
        .setShortLabel(label).setLongLabel(label).apply { if (icon != null) setIcon(icon) }
        .setIntent(Intent(Intent.ACTION_VIEW, Uri.Builder().scheme(SCHEME).authority(HOST).appendPath(id).build()).setClass(context, ViewerActivity::class.java)).build()

    fun isOne(uri: Uri?) = uri?.scheme == SCHEME && uri.host == HOST

    /** The name the shortcut in [uri] had, for when its file is gone. */
    fun nameOf(context: Context, uri: Uri): String? = uri.lastPathSegment?.let { read(context, it) }?.label

    /** The file the shortcut stands for, also if another app has moved or renamed it. Null if it is nowhere. */
    suspend fun resolve(context: Context, uri: Uri): File? = withContext(Dispatchers.IO) {
        val id = uri.lastPathSegment ?: return@withContext null
        val entry = read(context, id) ?: return@withContext null
        val file = File(entry.path)
        if (file.isFile) {
            // It may have been changed since, and should be found again as it is now.
            if (file.length() != entry.size) runCatching { FileChanges.printOf(file).let { write(context, id, entry.copy(size = it.first, key = it.second)) } }
            return@withContext file
        }
        FileChanges.findSame(context, entry.size, entry.key, file.name)?.also { write(context, id, entry.copy(path = it.path)) }
    }

    /** [from] is called [to] now. */
    fun renamed(context: Context, from: File, to: File) = all(context).filter { it.second.path == from.path }.forEach { (id, entry) ->
        val label = if (entry.own) labelFor(to.name) else entry.label
        write(context, id, entry.copy(path = to.path, label = label))
        if (label != entry.label) runCatching { ShortcutManagerCompat.updateShortcuts(context, listOf(info(context, id, label, null))) }
    }

    /** An app cannot take an icon off the home screen. It turns grey, and says why. */
    fun deleted(context: Context, file: File) = all(context).filter { it.second.path == file.path }.forEach { (id, _) ->
        prefs(context).edit().remove(id).apply()
        runCatching { ShortcutManagerCompat.disableShortcuts(context, listOf("pdf-$id"), context.getString(R.string.shortcut_deleted)) }
    }

    /** A copy in the app's own folder, for a file that is only on loan from another app. */
    suspend fun keep(context: Context, source: Uri, name: String): File? = withContext(Dispatchers.IO) {
        try {
            val plain = if (name.endsWith(".pdf", true)) name else "$name.pdf"
            val place = OutputFolderManager.createOutputStream(context, plain) ?: return@withContext null
            place.outputStream.use { out -> (OpenDocumentStore.open(context, source) ?: return@withContext null).use { it.copyTo(out) } }
            FileChanges.fileOf(context, place.outputFile.contentUri)?.takeIf { it.isFile }
        } catch (e: Exception) {
            Log.w(TAG, "No copy: ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * The first page as an icon, as large as it gets, with Folix's own small in the corner. Of a locked PDF nothing is shown.
     *
     * Some home screens show all of this picture, others cut a good part away on each side. So what is on the page
     * nearly fills it, and its margins are what may go.
     */
    internal suspend fun icon(context: Context, file: File): IconCompat {
        val side = 432
        val made = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(made)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val first = firstPage(file)
        val page = first.picture
        if (page != null) {
            val (wide, high) = page.width.toFloat() to page.height.toFloat()
            // A page with next to nothing on it is not blown up.
            val room = first.margins ?: CropMargins(0f, 0f, 0f, 0f)
            val shown = maxOf(1 - room.left - room.right, 0.6f) * wide
            val scale = side * 0.86f / shown
            val left = side / 2f - (room.left + 1 - room.right) / 2 * wide * scale
            val tall = (1 - room.top - room.bottom) * high * scale
            // The top says what it is. The rest may run out of the picture.
            val top = (if (tall < side * 0.86f) (side - tall) / 2 else side * 0.11f) - room.top * high * scale
            canvas.drawBitmap(page, null, RectF(left, top, left + wide * scale, top + high * scale), paint)
            page.recycle()
        } else if (first.isLocked) { canvas.save(); canvas.scale(2.2f, 2.2f, side / 2f, side / 2f); lock(canvas, side / 2f, side / 2f); canvas.restore() }
        val mark = checkNotNull(androidx.core.content.ContextCompat.getDrawable(context, R.mipmap.ic_launcher))
        val corner = side / 2 + 160
        val size = 66
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(RectF((corner - size).toFloat(), (corner - size).toFloat(), corner.toFloat(), corner.toFloat()), 18f, 18f, Path.Direction.CW) })
        mark.setBounds(corner - size, corner - size, corner, corner)
        mark.draw(canvas)
        canvas.restore()
        return IconCompat.createWithAdaptiveBitmap(made)
    }

    /** Icons that are on the home screen from before get the look of today, once. */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        val seen = context.getSharedPreferences("home_shortcuts_look", Context.MODE_PRIVATE)
        if (seen.getInt("look", 1) >= LOOK) return@withContext
        try {
            for ((id, entry) in all(context)) {
                val file = File(entry.path)
                if (file.isFile) ShortcutManagerCompat.updateShortcuts(context, listOf(info(context, id, entry.label, icon(context, file))))
            }
            seen.edit().putInt("look", LOOK).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Icons not renewed: ${e.javaClass.simpleName}")
        }
    }

    private class First(val picture: Bitmap?, val margins: CropMargins?, val isLocked: Boolean)

    private suspend fun firstPage(file: File): First = try {
        val pages = CropPages.open(file, emptyMap())
        try { First(pages.picture(0, 1000), pages.content(0), false) } finally { pages.close() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Not readable, or locked: then the sheet stays white, with a lock on it.
        First(null, null, e is InvalidPasswordException)
    }

    private fun lock(canvas: Canvas, x: Float, y: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(80, 86, 91) }
        canvas.drawRoundRect(RectF(x - 32, y - 8, x + 32, y + 42), 8f, 8f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 10f
        canvas.drawArc(RectF(x - 20, y - 44, x + 20, y + 14), 180f, 180f, false, paint)
    }
}
