package com.yourname.pdftoolkit.domain.operations

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColorSpace
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import android.graphics.Bitmap
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import java.io.ByteArrayInputStream
import java.util.ArrayDeque
import java.util.IdentityHashMap

/**
 * Takes the colours out of a PDF. Text stays text: every colour that is set becomes the grey of the same brightness, and so
 * do pictures. What cannot be changed like that, such as colours that run into each other, gets a grey sheet over the page.
 */
object Grey {
    /** Returns how many pages had colours. [onProgress] ends the work by throwing. */
    fun write(source: java.io.File, target: java.io.File, onProgress: (Float) -> Unit = {}): Int = PDDocument.load(source, MemoryUsageSetting.setupMixed(60_000_000L)).use { document ->
        val seen = IdentityHashMap<COSBase, Found>()
        val count = document.numberOfPages
        var coloured = 0
        document.pages.forEachIndexed { i, page ->
            onProgress(0.9f * i / count)
            if (page(document, page, seen)) coloured++
        }
        document.isAllSecurityToBeRemoved = document.isEncrypted
        document.save(target)
        coloured
    }

    fun of(red: Float, green: Float, blue: Float) = 0.299f * red + 0.587f * green + 0.114f * blue

    /** What was found while going through a page. */
    private class Found { var colour = false; var left = false; fun add(other: Found) { colour = colour || other.colour; left = left || other.left } }

    private fun page(document: PDDocument, page: PDPage, seen: IdentityHashMap<COSBase, Found>): Boolean {
        val found = Found()
        val bytes = try { page.contents?.use { it.readBytes() } } catch (e: java.io.IOException) { found.left = true; null }
        if (bytes != null) stream(document, bytes, page.resources ?: PDResources(), seen, found)?.let { changed ->
            page.setContents(PDStream(document, ByteArrayInputStream(changed), COSName.FLATE_DECODE))
        }
        (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.dictionaries()?.forEach { note ->
            for (key in listOf(COSName.C, COSName.IC)) grey(note.getDictionaryObject(key) as? COSArray)?.let { note.setItem(key, it); found.colour = true }
            fun look(of: COSBase?) { if (of is COSStream) form(document, of, page.resources, seen, found) else if (of is COSDictionary) of.keySet().toList().forEach { look(of.getDictionaryObject(it)) } }
            look(note.getDictionaryObject(COSName.AP))
        }
        if (found.left) cover(document, page)
        return found.colour || found.left
    }

    /** Colours the reader mixes itself: whatever is below this sheet keeps its brightness and loses its colour. */
    private fun cover(document: PDDocument, page: PDPage) {
        val box = page.cropBox
        page.ownResources()
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.PREPEND, true, false).use { it.saveGraphicsState(); it.setNonStrokingColor(1f); it.addRect(box.lowerLeftX, box.lowerLeftY, box.width, box.height); it.fill(); it.restoreGraphicsState() }
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
            it.setGraphicsStateParameters(PDExtendedGraphicsState().apply { blendMode = BlendMode.SATURATION; nonStrokingAlphaConstant = 1f })
            it.setNonStrokingColor(0.5f); it.addRect(box.lowerLeftX, box.lowerLeftY, box.width, box.height); it.fill()
        }
    }

    /** The colour of a note, as an array of its own. Null if it has none or is grey already. */
    private fun grey(colour: COSArray?): COSArray? {
        val parts = colour?.toFloatArray() ?: return null
        val value = when (parts.size) { 3 -> of(parts[0], parts[1], parts[2]); 4 -> cmyk(parts); else -> return null }
        // Three parts again: not every reader expects one.
        return COSArray().apply { repeat(3) { add(COSFloat(value)) } }.takeIf { parts.size != 3 || parts[0] != parts[1] || parts[1] != parts[2] }
    }

    private fun cmyk(p: FloatArray) = of((1 - p[0]) * (1 - p[3]), (1 - p[1]) * (1 - p[3]), (1 - p[2]) * (1 - p[3]))

    private fun form(document: PDDocument, form: COSStream, outer: PDResources?, seen: IdentityHashMap<COSBase, Found>, found: Found) {
        seen[form]?.let { return found.add(it) }
        val inside = Found().also { seen[form] = it }
        val resources = (form.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.let(::PDResources) ?: outer ?: PDResources()
        try {
            stream(document, form.createInputStream().use { it.readBytes() }, resources, seen, inside)?.let { changed ->
                form.removeItem(COSName.DECODE_PARMS)
                form.createOutputStream(COSName.FLATE_DECODE).use { it.write(changed) }
            }
        } catch (e: java.io.IOException) { inside.left = true }
        found.add(inside)
    }

    private class State(var fill: PDColorSpace?, var line: PDColorSpace?)

    /** The instructions again, with greys. Null if nothing in them has to change. */
    private fun stream(document: PDDocument, bytes: ByteArray, resources: PDResources, seen: IdentityHashMap<COSBase, Found>, found: Found): ByteArray? {
        val tokens = PDFStreamParser(bytes).also { it.parse() }.tokens
        val out = ArrayList<Any>(tokens.size)
        val operands = ArrayList<COSBase>()
        val states = ArrayDeque<State>()
        var now = State(null, null)
        var changed = false
        fun put(value: Float, line: Boolean) { out += COSFloat(value.coerceIn(0f, 1f)); out += Operator.getOperator(if (line) "G" else "g"); changed = true; found.colour = true }
        fun numbers() = FloatArray(operands.size) { (operands[it] as? COSNumber)?.floatValue() ?: 0f }
        for (token in tokens) {
            if (token !is Operator) { operands += token as COSBase; continue }
            var keep = true
            when (val name = token.name) {
                "q" -> states.push(State(now.fill, now.line))
                "Q" -> states.pollFirst()?.let { now = it }
                "g" -> now.fill = null
                "G" -> now.line = null
                "rg", "RG", "k", "K" -> {
                    val line = name[0].isUpperCase()
                    val parts = numbers()
                    if (line) now.line = null else now.fill = null
                    if (parts.size == name.lowercase().let { if (it == "k") 4 else 3 }) { put(if (parts.size == 3) of(parts[0], parts[1], parts[2]) else cmyk(parts), line); keep = false }
                }
                "cs", "CS" -> {
                    val line = name == "CS"
                    val isPattern = isPattern(resources, operands.firstOrNull() as? COSName)
                    val space = try { (operands.firstOrNull() as? COSName)?.takeIf { !isPattern }?.let(resources::getColorSpace) } catch (e: Exception) { null }
                    if (line) now.line = space else now.fill = space
                    if (isPattern) Unit
                    else if (space == null) found.left = true
                    else try { put(bright(space.initialColor.toRGB()), line); keep = false } catch (e: Exception) { found.left = true }
                }
                "sc", "SC", "scn", "SCN" -> {
                    val line = name[0] == 'S'
                    val space = if (line) now.line else now.fill
                    val last = operands.lastOrNull()
                    if (last is COSName) pattern(document, resources, last, operands.size > 1, seen, found)
                    else if (space != null) try { put(bright(PDColor(numbers(), space).toRGB()), line); keep = false } catch (e: Exception) { found.left = true }
                    else if (operands.size == 3 || operands.size == 4) { val parts = numbers(); put(if (parts.size == 3) of(parts[0], parts[1], parts[2]) else cmyk(parts), line); keep = false }
                }
                "sh" -> found.left = true
                "BI" -> token.imageParameters?.let { about ->
                    val kind = about.getItem(COSName.CS) ?: about.getItem(COSName.COLORSPACE)
                    if (!about.getBoolean(COSName.IM, COSName.IMAGE_MASK, false) && kind !in setOf<COSBase?>(COSName.G, COSName.DEVICEGRAY)) found.left = true
                }
                "Do" -> (operands.firstOrNull() as? COSName)?.let { which ->
                    val item = (resources.cosObject.getDictionaryObject(COSName.XOBJECT) as? COSDictionary)?.getDictionaryObject(which) as? COSStream
                    if (item != null) if (item.getCOSName(COSName.SUBTYPE) == COSName.IMAGE) picture(document, item, resources, seen, found) else form(document, item, resources, seen, found)
                }
                "Tf" -> (operands.firstOrNull() as? COSName)?.let { which ->
                    val font = (resources.cosObject.getDictionaryObject(COSName.FONT) as? COSDictionary)?.getDictionaryObject(which) as? COSDictionary
                    // Letters that are little drawings, with colours of their own.
                    if (font?.getCOSName(COSName.SUBTYPE) == COSName.TYPE3) letters(document, font!!, resources, seen, found)
                }
            }
            if (keep) { out.addAll(operands); out.add(token) }
            operands.clear()
        }
        if (!changed) return null
        val made = java.io.ByteArrayOutputStream(bytes.size)
        ContentStreamWriter(made).writeTokens(out)
        return made.toByteArray()
    }

    /** Its colours are drawings. This library does not know it as a kind of colour. */
    private fun isPattern(resources: PDResources, name: COSName?): Boolean {
        if (name?.name == "Pattern") return true
        val space = (resources.cosObject.getDictionaryObject(COSName.COLORSPACE) as? COSDictionary)?.getDictionaryObject(name ?: return false)
        return ((space as? COSArray)?.takeIf { it.size() > 0 }?.getObject(0) as? COSName ?: space as? COSName)?.name == "Pattern"
    }

    private fun bright(rgb: FloatArray) = of(rgb[0], rgb[1], rgb[2])
    private fun bright(rgb: Int) = of((rgb shr 16 and 255) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f)

    private fun letters(document: PDDocument, font: COSDictionary, outer: PDResources, seen: IdentityHashMap<COSBase, Found>, found: Found) {
        seen[font]?.let { return found.add(it) }
        val inside = Found().also { seen[font] = it }
        val resources = (font.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.let(::PDResources) ?: outer
        val all = font.getDictionaryObject(COSName.getPDFName("CharProcs")) as? COSDictionary ?: return
        all.keySet().toList().forEach { name ->
            val letter = all.getDictionaryObject(name) as? COSStream ?: return@forEach
            stream(document, letter.createInputStream().use { it.readBytes() }, resources, seen, inside)?.let { changed -> letter.removeItem(COSName.DECODE_PARMS); letter.createOutputStream(COSName.FLATE_DECODE).use { it.write(changed) } }
        }
        found.add(inside)
    }

    private fun pattern(document: PDDocument, resources: PDResources, name: COSName, hasColour: Boolean, seen: IdentityHashMap<COSBase, Found>, found: Found) {
        val item = (resources.cosObject.getDictionaryObject(COSName.PATTERN) as? COSDictionary)?.getDictionaryObject(name)
        // One that repeats is a drawing like a form. All others are colours that run.
        if (item is COSStream && !hasColour) form(document, item, resources, seen, found) else found.left = true
    }

    private fun picture(document: PDDocument, item: COSStream, resources: PDResources, seen: IdentityHashMap<COSBase, Found>, found: Found) {
        seen[item]?.let { return found.add(it) }
        val inside = Found().also { seen[item] = it }
        if (item.getBoolean(COSName.IMAGE_MASK, false)) return
        val space = item.getDictionaryObject(COSName.COLORSPACE)
        if (space == COSName.DEVICEGRAY || space == COSName.G) return
        if (space is COSArray && space.size() > 0 && (space.getObject(0) as? COSName)?.name == "CalGray") return
        // Dots of one colour that are not there, or colours that were mixed with what is behind: better not touched.
        val soft = item.getDictionaryObject(COSName.SMASK) as? COSStream
        if (item.getDictionaryObject(COSName.MASK) is COSArray || soft?.containsKey(COSName.getPDFName("Matte")) == true) { inside.left = true; found.left = true; return }
        try {
            val image = PDImageXObject(PDStream(item), resources).let { if (soft == null && item.getDictionaryObject(COSName.MASK) == null) it.picture() else it.opaqueImage } ?: throw java.io.IOException()
            val grey = greyOf(image)
            val photo = item.filters().any { it == COSName.DCT_DECODE || it == COSName.JPX_DECODE }
            listOf("DecodeParms", "DP", "Decode", "Filter", "F", "Metadata", "Intent", "Alternates", "OPI", "PieceInfo", "SMaskInData").forEach { item.removeItem(COSName.getPDFName(it)) }
            // Always a JPEG, but a very fine one if it was dot for dot before: this library cannot show plain grey ones again.
            item.createRawOutputStream().use { GreyJpeg.write(grey, image.width, image.height, if (photo) 90 else 97, it) }
            item.setItem(COSName.FILTER, COSName.DCT_DECODE)
            val size = image.width to image.height
            image.recycle()
            item.setInt(COSName.WIDTH, size.first); item.setInt(COSName.HEIGHT, size.second)
            item.setInt(COSName.BITS_PER_COMPONENT, 8)
            item.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY)
            inside.colour = true
        } catch (e: Exception) { inside.left = true }
        found.add(inside)
    }

    private fun greyOf(image: Bitmap): ByteArray {
        val row = IntArray(image.width)
        val out = ByteArray(image.width * image.height)
        for (y in 0 until image.height) {
            image.getPixels(row, 0, image.width, 0, y, image.width, 1)
            for (x in row.indices) { val d = row[x]; out[y * image.width + x] = (((d shr 16 and 255) * 299 + (d shr 8 and 255) * 587 + (d and 255) * 114 + 500) / 1000).toByte() }
        }
        return out
    }

    private fun COSStream.filters(): List<COSName> = when (val filter = getDictionaryObject(COSName.FILTER)) { is COSName -> listOf(filter); is COSArray -> (0 until filter.size()).mapNotNull { filter.getObject(it) as? COSName }; else -> emptyList() }
}
