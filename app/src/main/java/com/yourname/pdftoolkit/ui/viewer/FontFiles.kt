package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.fontbox.ttf.TTFParser
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDFontFactory
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.font.PDTrueTypeFont
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import com.tom_roush.pdfbox.pdmodel.font.encoding.WinAnsiEncoding
import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.IdentityHashMap

/** What fonts are called: in PDFs, in their own files, and by people. */
internal object FontNames {
    private val PARTS = Regex("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
    private val TAGS = setOf("PS", "MT", "PSMT")

    private fun parts(name: String) = name.substringAfter('+').split(PARTS).filter { it.isNotEmpty() && it !in TAGS }

    /** "ABCDEF+CourierNewPS-BoldMT" is "Courier New Bold". */
    fun shown(name: String): String = parts(name).joinToString(" ")

    /** The same for names that mean the same: PDFs call Courier New "Courier", and Arial "Helvetica". */
    fun plain(name: String): String {
        val words = parts(name).map { it.lowercase() }.map { if (it == "oblique") "italic" else it }.filter { it !in setOf("regular", "normal", "book") }
        return words.joinToString("").replace(Regex("^couriernew"), "courier").replace(Regex("^times(newroman|roman)"), "times").replace(Regex("^arial"), "helvetica")
    }
}

/** A font file the person added. [everywhere] if all text in that font is to use it, and not only what is typed. */
internal class OwnFace(val name: String, val everywhere: Boolean, val open: () -> InputStream)

/** Looks into a font file before it is used. */
internal class FontFile private constructor(val file: File, val name: String, private val names: Set<String>) {
    /** Why a file cannot be used: not a font, several in one, letters drawn in a way that cannot be stored, or its maker forbids it. */
    enum class Problem { UNREADABLE, COLLECTION, OUTLINES, FORBIDDEN }

    class CannotUse(val problem: Problem) : Exception(problem.name)

    /** Whether this is the font a PDF calls [wanted]. */
    fun isCalled(wanted: String) = FontNames.plain(wanted) in names

    companion object {
        fun read(file: File): FontFile {
            val start = ByteArray(4)
            file.inputStream().use { it.read(start) }
            when (String(start, Charsets.ISO_8859_1)) {
                "ttcf" -> throw CannotUse(Problem.COLLECTION)
                "OTTO" -> throw CannotUse(Problem.OUTLINES)
                "\u0000\u0001\u0000\u0000", "true" -> Unit
                else -> throw CannotUse(Problem.UNREADABLE)
            }
            try {
                TTFParser().parse(file).use { font ->
                    val rights = font.getOS2Windows()?.fsType?.toInt() ?: 0
                    // The same rules as everywhere: 2 forbids storing it, 0x200 allows only pictures of its letters.
                    if (rights and 0xF == 2 || rights and 0x200 != 0) throw CannotUse(Problem.FORBIDDEN)
                    font.unicodeCmapLookup
                    val table = font.naming
                    val own = table?.postScriptName ?: font.name
                    val family = listOfNotNull(table?.fontFamily, table?.fontSubFamily).joinToString(" ")
                    val shown = family.removeSuffix(" Regular").ifBlank { FontNames.shown(own.orEmpty()) }.ifBlank { file.nameWithoutExtension }
                    return FontFile(file, shown, listOfNotNull(own, family).filter { it.isNotBlank() }.map(FontNames::plain).toSet())
                }
            } catch (e: CannotUse) {
                throw e
            } catch (e: Exception) {
                throw CannotUse(Problem.UNREADABLE)
            }
        }
    }
}

/** Stores a font in a PDF that only names it, for all text that is set in it. */
internal object FontStoring {
    /** Fonts whose letters say what they are. Others count glyphs of one certain edition of a font. */
    fun isPossible(font: PDFont) = font is PDSimpleFont && font !is PDType3Font && !font.isEmbedded

    /**
     * Every letter keeps its place: only its shape comes from the file. Returns how many fonts of the PDF
     * have changed. The PDF has to be saved and opened again before it is read.
     */
    fun store(document: PDDocument, face: OwnFace, wanted: String): Int {
        val seen: MutableSet<COSDictionary> = Collections.newSetFromMap(IdentityHashMap())
        fun add(item: COSBase?) {
            if (item is COSDictionary && item.getDictionaryObject(COSName.TYPE) == COSName.FONT) seen += item
        }
        document.document.objects.forEach { add(it.`object`) }
        document.pages.forEach { page ->
            (page.resources?.cosObject?.getDictionaryObject(COSName.FONT) as? COSDictionary)?.let { fonts -> fonts.keySet().forEach { add(fonts.getDictionaryObject(it)) } }
        }
        var descriptor: COSBase? = null
        var name: COSBase? = null
        var count = 0
        seen.forEach { dictionary ->
            if (FontNames.plain(dictionary.getNameAsString(COSName.BASE_FONT).orEmpty()) != FontNames.plain(wanted)) return@forEach
            val font = try { PDFontFactory.createFont(dictionary) } catch (e: Exception) { return@forEach }
            if (font !is PDSimpleFont || !isPossible(font)) return@forEach
            if (descriptor == null) face.open().use { input ->
                val made = PDTrueTypeFont.load(document, input, WinAnsiEncoding.INSTANCE).cosObject
                descriptor = made.getItem(COSName.FONT_DESC)
                name = made.getItem(COSName.BASE_FONT)
            }
            // As it was read until now, so that nothing moves and nothing says something else.
            val widths = COSArray()
            val differences = COSArray()
            var last = -2
            for (code in 0..255) {
                widths.add(COSFloat(try { font.getWidth(code) } catch (e: Exception) { 0f }))
                val letter = try { font.encoding?.getName(code) } catch (e: Exception) { null } ?: continue
                if (letter == ".notdef" || letter == WinAnsiEncoding.INSTANCE.getName(code)) continue
                if (code != last + 1) differences.add(COSInteger.get(code.toLong()))
                differences.add(COSName.getPDFName(letter))
                last = code
            }
            val encoding = COSDictionary()
            encoding.setItem(COSName.TYPE, COSName.ENCODING)
            encoding.setItem(COSName.BASE_ENCODING, COSName.WIN_ANSI_ENCODING)
            if (differences.size() > 0) encoding.setItem(COSName.DIFFERENCES, differences)
            dictionary.setItem(COSName.SUBTYPE, COSName.TRUE_TYPE)
            dictionary.setItem(COSName.BASE_FONT, name)
            dictionary.setItem(COSName.FONT_DESC, descriptor)
            dictionary.setItem(COSName.FIRST_CHAR, COSInteger.get(0))
            dictionary.setItem(COSName.LAST_CHAR, COSInteger.get(255))
            dictionary.setItem(COSName.WIDTHS, widths)
            dictionary.setItem(COSName.ENCODING, encoding)
            count++
        }
        return count
    }
}
