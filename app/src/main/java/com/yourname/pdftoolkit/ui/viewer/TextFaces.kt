package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import java.io.InputStream
import kotlin.math.abs

/** A font that comes with the app. The look-alikes are as wide as the originals, letter by letter. */
internal enum class Face(val file: String, val kind: Kind, vararg val names: String) {
    HUMANIST("FolixHumanist", Kind.SANS, "calibri", "carlito"),
    SANS("FolixSans", Kind.SANS, "arial", "helvetica", "liberationsans", "arimo", "nimbussan"),
    GOTHIC("FolixGothic", Kind.SANS, "roboto"),
    OPEN("FolixOpen", Kind.SANS, "opensans", "segoeui", "notosans"),
    SERIF("FolixSerif", Kind.SERIF, "timesnewroman", "times", "liberationserif", "tinos", "nimbusrom"),
    BOOK("FolixBook", Kind.SERIF, "cambria", "caladea"),
    TEXT("FolixText", Kind.SERIF, "georgia", "gelasio"),
    MONO("FolixMono", Kind.FIXED, "couriernew", "courier", "liberationmono", "cousine", "nimbusmon");

    enum class Kind { SANS, SERIF, FIXED }
}

/**
 * Stand-ins for a PDF's fonts. A stand-in is always stored in the PDF, so that every app shows the same
 * letters: PDF viewers do not agree on what to use for a font that is only named.
 *
 * @param open opens one of the app's font files by name, such as "FolixSans-Bold.ttf"
 */
internal class TextFaces(private val document: PDDocument, private val open: (String) -> InputStream) {
    class Choice(val face: Face, val bold: Boolean, val slanted: Boolean, /** Looks the same, so both can stand in one word. */ val same: Boolean)

    private val loaded = HashMap<String, PDFont>()

    /** [known] is how wide the font's own letters are, for a letter size of one. */
    fun choose(font: PDFont, known: Map<String, Float>): Choice {
        val name = font.name.orEmpty().substringAfter('+').lowercase().filter { it.isLetterOrDigit() }
        val about = try { font.fontDescriptor } catch (e: Exception) { null }
        val bold = listOf("bold", "black", "heavy", "semibd", "demi", "cmbx").any { it in name } ||
            about != null && (about.isForceBold || about.fontWeight >= 600f)
        val slanted = listOf("italic", "oblique", "cmti", "slant").any { it in name } || about?.isItalic == true
        Face.values().firstOrNull { face -> name.startsWith(face.file.lowercase()) || face.names.any { name.startsWith(it) } }
            // Narrow and condensed kinds are named after the plain one.
            ?.takeIf { difference(it, bold, slanted, known) < 0.03f }
            ?.let { return Choice(it, bold, slanted, true) }

        val fixed = "mono" in name || "consol" in name || "typewriter" in name || "cmtt" in name || about?.isFixedPitch == true
        val sans = "sans" in name || "gothic" in name || "grotesk" in name || "verdana" in name || "tahoma" in name
        val serif = !sans && (listOf("serif", "roman", "garamond", "bookman", "palatino", "cmr", "cmbx", "cmti").any { it in name } || about?.isSerif == true)
        val kind = if (fixed) Face.Kind.FIXED else if (serif) Face.Kind.SERIF else Face.Kind.SANS
        // With no name to go by, the letters' widths tell.
        val candidates = if (name.isEmpty() && about == null) Face.values().toList() else Face.values().filter { it.kind == kind }
        // Without a name nobody says whether it is bold either.
        val styles = if (name.isEmpty()) listOf(false to false, true to false) else listOf(bold to slanted)
        return candidates.flatMap { face -> styles.map { (b, s) -> Choice(face, b, s, false) } }
            .minByOrNull { difference(it.face, it.bold, it.slanted, known) }!!
            .let { best -> Choice(best.face, best.bold, best.slanted, difference(best.face, best.bold, best.slanted, known) < 0.006f && known.size > 12) }
    }

    private fun difference(face: Face, bold: Boolean, slanted: Boolean, known: Map<String, Float>): Float {
        val font = load(face, bold, slanted) ?: return 1f
        val gaps = known.mapNotNull { (letter, width) -> width(font, letter)?.let { abs(it - width) } }
        return if (gaps.isEmpty()) 0f else gaps.sum() / gaps.size
    }

    /** A font for [letter]: the chosen one, or else one of the same kind. Null if none has it. */
    fun fontFor(letter: String, choice: Choice): PDFont? {
        val others = Face.values().filter { it != choice.face }.sortedBy { if (it.kind == choice.face.kind) 0 else 1 }
        return (listOf(choice.face) + others).firstNotNullOfOrNull { face ->
            load(face, choice.bold, choice.slanted)?.takeIf { width(it, letter) != null }
        }
    }

    fun width(font: PDFont, letter: String): Float? = try {
        font.encode(letter)
        (font.getStringWidth(letter) / 1000f).takeIf { it > 0f }
    } catch (e: Exception) {
        null
    }

    private fun load(face: Face, bold: Boolean, slanted: Boolean): PDFont? {
        val file = face.file + "-" + (if (bold && slanted) "BoldItalic" else if (bold) "Bold" else if (slanted) "Italic" else "Regular") + ".ttf"
        loaded[file]?.let { return it }
        return try {
            PDType0Font.load(document, open(file), true).also { loaded[file] = it }
        } catch (e: Exception) {
            null
        }
    }

    /** Stores the letters that were used. */
    fun finish(used: Collection<PDFont>) = used.distinct().filter { it in loaded.values && it.willBeSubset() }.forEach { it.subset() }
}
