package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** A font for words that Folix puts on pages. [name] is what people see. Two with the same [key] are the same. */
class LetterFont internal constructor(val key: String, val name: String, internal val hasBold: Boolean, private val opener: (Boolean) -> InputStream, private val face: (Boolean) -> Typeface) {
    internal fun open(bold: Boolean) = opener(bold && hasBold)
    internal fun typeface(bold: Boolean): Typeface = face(bold && hasBold)
    override fun equals(other: Any?) = other is LetterFont && other.key == key
    override fun hashCode() = key.hashCode()
}

/** The fonts to choose from: those that come with the app, and files of one's own. */
internal object LetterFonts {
    private const val APP = "app:"
    private const val FILE = "file:"

    /** What the app's own fonts are like. They have names of their own, as their makers wish. */
    private val ALIKE = mapOf(
        "FolixSans" to "Arial", "FolixSerif" to "Times New Roman", "FolixMono" to "Courier New", "FolixHumanist" to "Calibri", "FolixBook" to "Cambria", "FolixText" to "Georgia", "FolixOpen" to "Segoe UI", "FolixGothic" to "Roboto",
        "FolixF01" to "Archivo", "FolixF02" to "Atkinson Hyperlegible", "FolixF04" to "Barlow", "FolixF05" to "Bitter", "FolixF06" to "Cabin", "FolixF07" to "Crimson", "FolixF08" to "DM Sans", "FolixF10" to "Garamond", "FolixF11" to "Figtree",
        "FolixF12" to "Fira Sans", "FolixF13" to "Hind", "FolixF14" to "IBM Plex Mono", "FolixF15" to "IBM Plex Sans", "FolixF16" to "IBM Plex Serif", "FolixF17" to "Inter", "FolixF18" to "Josefin Sans", "FolixF19" to "Karla", "FolixF20" to "Lato",
        "FolixF21" to "Lexend", "FolixF22" to "Baskerville", "FolixF23" to "Franklin Gothic", "FolixF24" to "Lora", "FolixF25" to "Manrope", "FolixF26" to "Merriweather", "FolixF27" to "Montserrat", "FolixF28" to "Mulish", "FolixF29" to "Noto Serif",
        "FolixF30" to "Nunito", "FolixF32" to "Oswald", "FolixF33" to "Outfit", "FolixF34" to "Playfair Display", "FolixF36" to "Poppins", "FolixF37" to "PT Sans", "FolixF38" to "PT Serif", "FolixF39" to "Public Sans", "FolixF40" to "Quicksand",
        "FolixF41" to "Raleway", "FolixF42" to "Roboto Condensed", "FolixF43" to "Roboto Mono", "FolixF44" to "Roboto Slab", "FolixF45" to "Rubik", "FolixF46" to "Source Sans", "FolixF47" to "Source Serif", "FolixF48" to "Space Grotesk",
        "FolixF49" to "Titillium Web", "FolixF50" to "Urbanist", "FolixF51" to "Work Sans"
    )

    private fun folder(context: Context) = File(context.filesDir, "letter_fonts")

    /** Those that come with the app, the ordinary ones first. */
    fun own(context: Context): List<LetterFont> {
        val assets = context.applicationContext.assets
        val faces = assets.open("text_faces/index.tsv").use { Face.list(it) }.filter { !it.slanted }.groupBy { it.file.substringBefore('-') }
        return ALIKE.mapNotNull { (family, name) ->
            val all = faces[family] ?: return@mapNotNull null
            val regular = all.firstOrNull { it.weight == 400 } ?: return@mapNotNull null
            val heavy = all.firstOrNull { it.weight == 700 }
            fun path(bold: Boolean) = "text_faces/${(if (bold) heavy!! else regular).file}.ttf"
            LetterFont(APP + family, name, heavy != null, { assets.open(path(it)) }, { Typeface.createFromAsset(assets, path(it)) })
        }
    }

    /** Those that were chosen before. They are copies of the app's own. */
    fun chosen(context: Context): List<LetterFont> = folder(context).listFiles().orEmpty().sortedByDescending { it.lastModified() }.mapNotNull { of(it) }

    private fun of(file: File): LetterFont? = try {
        LetterFont(FILE + file.name, FontFile.read(file).name, false, { file.inputStream() }, { Typeface.createFromFile(file) })
    } catch (e: FontFile.CannotUse) {
        null
    }

    /** Null is the plain one that every PDF viewer has. */
    fun find(context: Context, key: String): LetterFont? = when {
        key.startsWith(APP) -> own(context).firstOrNull { it.key == key }
        key.startsWith(FILE) -> File(folder(context), File(key.removePrefix(FILE)).name).takeIf { it.isFile }?.let(::of)
        else -> null
    }

    /** Keeps a copy of a font file that was picked. Throws if it cannot be used. */
    suspend fun keep(context: Context, uri: Uri): LetterFont = withContext(Dispatchers.IO) {
        val font = OwnFonts.bringIn(context, uri)
        val target = File(folder(context).apply { mkdirs() }, font.name.filter { it.isLetterOrDigit() || it == ' ' }.trim().ifEmpty { "font" } + ".ttf")
        font.file.copyTo(target, overwrite = true)
        font.file.delete()
        of(target) ?: throw FontFile.CannotUse(FontFile.Problem.UNREADABLE)
    }
}

/** One font in one PDF. It is put in once, with only the letters that are used. */
internal class FontInPdf(private val document: PDDocument, private val letters: LetterFont, private val bold: Boolean) {
    val font: PDFont by lazy { letters.open(bold).use { PDType0Font.load(document, it, true) } }
    /** For letters that have to be joined, or are drawn for other reasons. */
    val typeface: Typeface by lazy { letters.typeface(bold) }
}
