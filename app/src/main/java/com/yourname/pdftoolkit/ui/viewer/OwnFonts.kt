package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.net.Uri
import com.yourname.pdftoolkit.data.OpenDocumentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The font files the person added, for PDFs that only name their font. They stay on the phone, in the
 * app's own storage, and are used again wherever a PDF asks for that font.
 */
internal object OwnFonts {
    private const val LARGEST = 20L * 1024 * 1024

    private fun folder(context: Context) = File(context.filesDir, "own_fonts")
    private fun file(context: Context, wanted: String) = File(folder(context), FontNames.plain(wanted).filter { it.isLetterOrDigit() } + ".ttf")
    private fun notes(context: Context) = context.getSharedPreferences("own_fonts", Context.MODE_PRIVATE)

    fun of(context: Context): (String) -> OwnFace? = { wanted -> find(context.applicationContext, wanted) }

    fun find(context: Context, wanted: String): OwnFace? {
        val key = FontNames.plain(wanted)
        val file = file(context, wanted)
        if (key.isEmpty() || !file.isFile) return null
        val notes = notes(context)
        return OwnFace(notes.getString("name_$key", null) ?: FontNames.shown(wanted), notes.getBoolean("everywhere_$key", true)) { file.inputStream() }
    }

    fun fileOf(context: Context, wanted: String): File? = file(context, wanted).takeIf { it.isFile }

    /** Copies in a file that was chosen, and looks whether it can be used. It is not kept yet. */
    suspend fun bringIn(context: Context, uri: Uri): FontFile = withContext(Dispatchers.IO) {
        val target = File(context.cacheDir, "chosen_font.ttf")
        val input = try { OpenDocumentStore.open(context, uri) } catch (e: java.io.IOException) { null } ?: throw FontFile.CannotUse(FontFile.Problem.UNREADABLE)
        input.use { from ->
            target.outputStream().use { to ->
                val buffer = ByteArray(64 * 1024)
                var length = 0L
                while (true) {
                    val read = from.read(buffer)
                    if (read < 0) break
                    length += read
                    if (length > LARGEST) throw FontFile.CannotUse(FontFile.Problem.UNREADABLE)
                    to.write(buffer, 0, read)
                }
            }
        }
        FontFile.read(target)
    }

    /** Uses [font] from now on for what PDFs call [wanted]. */
    suspend fun keep(context: Context, wanted: String, font: FontFile, everywhere: Boolean) = withContext(Dispatchers.IO) {
        val target = file(context, wanted)
        if (font.file != target) {
            target.parentFile?.mkdirs()
            font.file.copyTo(target, overwrite = true)
            font.file.delete()
        }
        val key = FontNames.plain(wanted)
        notes(context).edit().putString("name_$key", font.name).putBoolean("everywhere_$key", everywhere).commit()
        Unit
    }

    fun remove(context: Context, wanted: String) {
        file(context, wanted).delete()
        val key = FontNames.plain(wanted)
        notes(context).edit().remove("name_$key").remove("everywhere_$key").apply()
    }
}
