package folix.tools

import folix.AppFiles
import folix.edit.Face
import folix.edit.FontFile
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import java.io.File

/**
 * A font for words that Folix puts on pages. [name] is what people see. [bold] is null if there is no bold one.
 */
internal class LetterFont(val name: String, val regular: File, val bold: File?) {
    fun file(isBold: Boolean) = if (isBold) bold ?: regular else regular
}

/** The fonts to choose from: those that come with the app, those of this computer, and files of one's own. */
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
    private val folder get() = File(AppFiles.installed, "text_faces")

    /** Keys and fonts that come with the app, the ordinary ones first. */
    val own: List<Pair<String, LetterFont>> by lazy {
        val faces = Face.list(AppFiles.face("index.tsv")).filter { !it.slanted }.groupBy { it.file.substringBefore('-') }
        ALIKE.mapNotNull { (family, name) ->
            val all = faces[family] ?: return@mapNotNull null
            val regular = all.firstOrNull { it.weight == 400 } ?: return@mapNotNull null
            "$APP$family" to LetterFont(name, File(folder, regular.file + ".ttf"), all.firstOrNull { it.weight == 700 }?.let { File(folder, it.file + ".ttf") })
        }
    }

    /** Keys and fonts of this computer, by name. The first time takes a moment. */
    val installed: List<Pair<String, LetterFont>> by lazy {
        Fonts.styles.groupBy { it.family }.mapNotNull { (family, all) ->
            val regular = all.firstOrNull { it.isRegular } ?: return@mapNotNull null
            "$FILE${regular.file.path}" to LetterFont(family, regular.file, all.firstOrNull { it.isBold }?.file)
        }.sortedBy { it.second.name.lowercase() }
    }

    /** The key for a font file that was chosen. Throws if it cannot be used. */
    fun keyOf(file: File): String { Fonts.checked(file); return FILE + file.absolutePath }

    /** Null is the plain one that every PDF app has. */
    fun find(key: String): LetterFont? = when {
        key.startsWith(APP) -> own.firstOrNull { it.first == key }?.second
        key.startsWith(FILE) -> File(key.removePrefix(FILE)).takeIf { it.isFile }?.let { file -> installed.firstOrNull { it.first == key }?.second ?: LetterFont(runCatching { FontFile.read(file).name }.getOrDefault(file.nameWithoutExtension), file, null) }
        else -> null
    }
}

/** One font in one PDF. It is put in once, with only the letters that are used. */
internal class FontInPdf(private val document: PDDocument, val file: File) {
    val font: PDFont by lazy { file.inputStream().use { PDType0Font.load(document, it, true) } }
    /** For letters that have to be joined, or are drawn for other reasons. */
    val drawn: java.awt.Font by lazy { java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, file) }
}
