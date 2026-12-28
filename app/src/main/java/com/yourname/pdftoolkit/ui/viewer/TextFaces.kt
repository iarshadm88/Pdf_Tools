package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import java.io.InputStream
import kotlin.math.abs

/** One style of a font that comes with the app. */
internal class Face(
    val file: String, val kind: Kind, val weight: Int, val slanted: Boolean,
    /** What the original is called in PDFs, in small letters without gaps. */
    val names: List<String>,
    /** Has accents of all kinds, Greek, Cyrillic and most signs. */
    val broad: Boolean,
    /** How wide its letters are, for a letter size of one. */
    val widths: Map<String, Float>
) {
    enum class Kind { SANS, SERIF, FIXED }

    companion object {
        private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

        /** Reads the list of fonts, one to a line. */
        fun list(input: InputStream): List<Face> = input.bufferedReader().useLines { lines ->
            lines.map { line ->
                val part = line.split('\t')
                val widths = part[6].split(' ').map { it.toInt() / 1000f }
                Face(
                    part[0], Kind.valueOf(part[1]), part[2].toInt(), part[3] == "1", part[4].split('|'), part[5] == "1",
                    LETTERS.indices.filter { widths[it] > 0f }.associate { LETTERS[it].toString() to widths[it] }
                )
            }.toList()
        }
    }
}

/**
 * Stand-ins for a PDF's fonts. A stand-in is always stored in the PDF, so that every app shows the same
 * letters: PDF viewers do not agree on what to use for a font that is only named.
 *
 * A font is recognised by its name, or by the widths of its letters: PDFs made from web pages often leave
 * out the name, and a dozen widths are as good as a fingerprint.
 *
 * @param open opens one of the app's font files by name, such as "FolixSans-Bold.ttf"
 */
internal class TextFaces(private val document: PDDocument, private val open: (String) -> InputStream) {
    private val faces by lazy { Face.list(open("index.tsv")) }
    private val loaded = HashMap<String, PDFont?>()

    /** [known] is how wide the font's own letters are, for a letter size of one. */
    fun choose(font: PDFont, known: Map<String, Float>): Face {
        val about = try { font.fontDescriptor } catch (e: Exception) { null }
        val full = (font.name ?: about?.fontName).orEmpty().substringAfter('+')
        val name = full.lowercase().filter { it.isLetterOrDigit() }
        val weight = weight(full) ?: about?.let { if (it.fontWeight >= 100f) it.fontWeight.toInt() else if (it.isForceBold) 700 else null }
        val slanted = listOf("italic", "oblique", "cmti", "slant").any { it in name } || about?.isItalic == true

        faces.firstOrNull { it.file.lowercase().filter { c -> c.isLetterOrDigit() } == name }?.let { return it }
        // The longest name wins: "Roboto Condensed" is not "Roboto".
        val longest = faces.flatMap { it.names }.distinct().filter { name.startsWith(it) }.maxByOrNull { it.length }
        if (longest != null) {
            val family = faces.filter { longest in it.names }
            val best = family.minByOrNull {
                val off = difference(it, known)
                val lighter = abs(it.weight - (weight ?: 400))
                // Widths that agree to a hair settle the weight. If none do, what the PDF says has to.
                (if (off < 0.004f) off * 1000f + lighter / 1000f else 1000f + lighter + off * 1000f) + if (it.slanted != slanted) 500f else 0f
            }!!
            // Narrow and condensed kinds are often named after the plain one.
            if (difference(best, known) < 0.035f) return best
        }

        val fixed = listOf("mono", "consol", "typewriter", "cmtt", "code").any { it in name } || about?.isFixedPitch == true
        val sans = listOf("sans", "gothic", "grotesk", "verdana", "tahoma", "aptos").any { it in name }
        val serif = !sans && (listOf("serif", "roman", "garamond", "bookman", "palatino", "cmr", "cmbx", "cmti").any { it in name } || about?.isSerif == true)
        val kind = if (fixed) Face.Kind.FIXED else if (serif) Face.Kind.SERIF else Face.Kind.SANS
        val nameless = name.isEmpty() && about == null
        return faces.minByOrNull { face ->
            var off = difference(face, known)
            // The widths decide, and what the PDF says about its font tips the scale.
            if (off > 0.004f) {
                if (!nameless && face.kind != kind) off += 0.2f
                // Text that is called neither bold nor light is neither.
                if (!nameless) off += abs(face.weight - (weight ?: 400)) / 100f * 0.04f
                if ("slab" !in name && face.names.any { it in SLABS }) off += 0.05f
            }
            if (face.slanted != slanted) off += if (nameless) 0.001f else 0.05f
            if (known.size < 4 && !face.broad) off += 0.02f
            off
        }!!
    }

    private fun weight(name: String): Int? {
        val style = name.lowercase().filter { it.isLetterOrDigit() }
        return WEIGHTS.firstOrNull { (words, _) -> words.any { it in style } }?.second
    }

    private fun difference(face: Face, known: Map<String, Float>): Float {
        val gaps = known.mapNotNull { (letter, width) -> face.widths[letter]?.let { abs(it - width) } }
        return if (gaps.isEmpty()) 0f else gaps.sum() / gaps.size
    }

    /** A font for [letter]: the person's [own], or [face], or else one of the same kind and weight. Null if none has it. */
    fun fontFor(letter: String, face: Face, own: OwnFace? = null): PDFont? {
        own?.let(::load)?.takeIf { width(it, letter) != null }?.let { return it }
        val others = faces.asSequence().filter { it.broad }.sortedBy {
            (if (it.kind == face.kind) 0 else 2000) + abs(it.weight - face.weight) + if (it.slanted == face.slanted) 0 else 500
        }
        return (sequenceOf(face) + others).firstNotNullOfOrNull { load(it)?.takeIf { font -> width(font, letter) != null } }
    }

    fun width(font: PDFont, letter: String): Float? = try {
        font.encode(letter)
        (font.getStringWidth(letter) / 1000f).takeIf { it > 0f }
    } catch (e: Exception) {
        null
    }

    private fun load(own: OwnFace): PDFont? = loaded.getOrPut("own ${own.name}") {
        // Some fonts may only be stored whole.
        listOf(true, false).firstNotNullOfOrNull { part ->
            try { own.open().use { PDType0Font.load(document, it, part) } } catch (e: Exception) { null }
        }
    }

    private fun load(face: Face): PDFont? = loaded.getOrPut(face.file) {
        try {
            open(face.file + ".ttf").use { PDType0Font.load(document, it, true) }
        } catch (e: Exception) {
            null
        }
    }

    /** Stores the letters that were used. */
    fun finish(used: Collection<PDFont>) = used.distinct().filter { it in loaded.values && it.willBeSubset() }.forEach { it.subset() }

    private companion object {
        /** Serifs like blocks. They stand out next to any other kind. */
        val SLABS = setOf("robotoslab", "bitter")

        /** In this order, as "ExtraBold" is also "Bold". */
        val WEIGHTS = listOf(
            listOf("extrabold", "ultrabold") to 800, listOf("semibold", "semibd", "demibold", "demi") to 600, listOf("black", "heavy") to 900,
            listOf("bold", "cmbx") to 700, listOf("medium") to 500, listOf("extralight", "ultralight", "light", "thin") to 300
        )
    }
}
