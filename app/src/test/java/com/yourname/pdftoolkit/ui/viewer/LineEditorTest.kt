package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Changing words inside a PDF: the old ones are gone, the new ones sit in their place, the rest stays put. */
@RunWith(RobolectricTestRunner::class)
class LineEditorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = PDFBoxResourceLoader.init(context)

    private fun PDPageContentStream.put(text: String, x: Float, y: Float, font: PDFont = PDType1Font.HELVETICA, size: Float = 12f) {
        beginText()
        setFont(font, size)
        newLineAtOffset(x, y)
        showText(text)
        endText()
    }

    private fun source(rotation: Int = 0): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            val page = PDPage().apply { this.rotation = rotation }
            document.addPage(page)
            PDPageContentStream(document, page).use { cs ->
                cs.put("Agreement with Mr Sharma of 14 March", 72f, 700f, PDType1Font.TIMES_ROMAN, 14f)
                listOf("12,500.00", "950.00", "13,450.00").forEachIndexed { row, amount ->
                    cs.put("Item $row", 72f, 600f - 20 * row)
                    cs.put(amount, 500f - PDType1Font.HELVETICA.getStringWidth(amount) / 1000f * 12f, 600f - 20 * row)
                }
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA_BOLD, 20f)
                cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(30.0), 200f, 300f))
                cs.showText("Slanted 55")
                cs.endText()
            }
            document.save(file)
        }
    }

    private fun lines(file: File) = PDDocument.load(file).use { LineReader.read(it, 0).lines }

    private fun change(file: File, from: String, to: String): File = folder.newFile().also { target ->
        PDDocument.load(file).use { document ->
            val lines = LineReader.read(document, 0).lines
            val number = lines.indexOfFirst { from in it.text }
            LineEditor(document, BundledFaces.of(context)).replace(0, listOf(LineChange(number, lines[number].text, lines[number].text.replace(from, to))))
            document.save(target)
        }
    }

    @Test
    fun `only the changed line changes, and the old words are gone from the file`() {
        val before = source()
        val after = change(before, "Mr Sharma", "Ms Quigley-Rao")
        val old = lines(before)
        val new = lines(after)
        assertTrue(new.any { it.text == "Agreement with Ms Quigley-Rao of 14 March" })
        assertEquals(old.size, new.size)
        old.zip(new).filter { (a, _) -> "Sharma" !in a.text }.forEach { (a, b) ->
            assertEquals(a.text, b.text)
            assertEquals(a.start, b.start, 0.05f)
            assertEquals(a.across, b.across, 0.05f)
        }
        PDDocument.load(after).use {
            assertFalse(PDFTextStripper().getText(it).contains("Sharma"))
            assertFalse(String(it.getPage(0).contents.readBytes(), Charsets.ISO_8859_1).contains("Sharma"))
        }
    }

    @Test
    fun `amounts stay lined up on the right`() {
        val before = source()
        val after = lines(change(before, "950.00", "1,00,950.00"))
        val right = lines(before).first { it.text == "12,500.00" }.end
        assertEquals(right, after.first { it.text == "1,00,950.00" }.end, 0.3f)
    }

    @Test
    fun `text at an angle and on a turned page keeps its angle and its start`() {
        listOf(0, 90, 270).forEach { rotation ->
            val before = source(rotation)
            val after = lines(change(before, "55", "7"))
            val old = lines(before).first { "Slanted" in it.text }
            val new = after.first { it.text == "Slanted 7" }
            assertEquals(old.start, new.start, 0.05f)
            assertEquals(old.first.alongY, new.first.alongY, 0.01f)
            assertTrue(new.end < old.end)
        }
    }

    @Test
    fun `a line can be changed again, and removed`() {
        val twice = change(change(source(), "14 March", "2 May"), "2 May", "3 June")
        assertTrue(lines(twice).any { it.text == "Agreement with Mr Sharma of 3 June" })
        val without = lines(change(twice, "Agreement with Mr Sharma of 3 June", ""))
        assertEquals(lines(twice).size - 1, without.size)
    }

    @Test
    fun `accents work, and what cannot be written is refused`() {
        assertTrue(lines(change(source(), "Sharma", "Zoë Łukasz")).any { "Zoë Łukasz" in it.text })
        fun reason(text: String) = try {
            change(source(), "Sharma", text)
            null
        } catch (e: CannotEditException) {
            e.reason
        }
        assertEquals(CannotEditException.Reason.SCRIPT, reason("शर्मा"))
        assertEquals(CannotEditException.Reason.LETTER, reason("\uE123"))
    }

    private fun paragraph(font: PDFont, vararg rows: String): File = folder.newFile().also { file ->
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { cs -> rows.forEachIndexed { row, text -> cs.put(text, 72f, 700f - 15 * row, font) } }
            document.save(file)
        }
    }

    private val rows = arrayOf(
        "The water supply will be switched off on Monday between nine and noon while the tank",
        "is cleaned. Please store enough water beforehand and keep all of your taps closed so",
        "that nothing overflows."
    )

    /** Gives the lines from [first] on other words, more than there are lines if need be. */
    private fun rewrite(file: File, first: Int, count: Int, vararg typed: String, hold: Hold? = null): File = folder.newFile().also { target ->
        PDDocument.load(file).use { document ->
            val lines = LineReader.read(document, 0).lines
            LineEditor(document, BundledFaces.of(context)).replace(
                0, (0 until count).map { LineChange(first + it, lines[first + it].text, typed[it]) }, typed.drop(count), hold
            )
            document.save(target)
        }
    }

    @Test
    fun `one line changes and its neighbours do not`() {
        val before = paragraph(PDType1Font.HELVETICA, *rows)
        val after = lines(change(before, "enough water", "water"))
        assertEquals(listOf(rows[0], rows[1].replace("enough water", "water"), rows[2]), after.map { it.text })
        lines(before).zip(after).forEach { (a, b) -> assertEquals(a.start, b.start, 0.05f); assertEquals(a.across, b.across, 0.05f) }
    }

    @Test
    fun `words run on through the lines that were chosen, and no further`() {
        val before = paragraph(PDType1Font.HELVETICA, *rows, "Thank you.")
        val long = rows[0].replace("Monday", "Wednesday the fifteenth of January")
        val after = lines(rewrite(before, 0, 3, long, rows[1], rows[2]))
        assertEquals(4, after.size)
        assertEquals((listOf(long) + rows.drop(1)).joinToString(" "), after.take(3).joinToString(" ") { it.text })
        assertTrue(after.take(3).all { it.end <= lines(before).maxOf { line -> line.end } + 1f })
        assertEquals("Thank you.", after[3].text)
        // Below the last line there is another one, so there is no room for more.
        try {
            rewrite(before, 0, 3, long, rows[1] + " " + long, rows[2] + " " + long)
            fail("It ran over the next line")
        } catch (e: CannotEditException) {
            assertEquals(CannotEditException.Reason.NO_ROOM, e.reason)
        }
        assertEquals(5, lines(rewrite(paragraph(PDType1Font.HELVETICA, *rows), 2, 1, rows[2], "A new line.", "And another.")).size)
    }

    private fun table(): File = paragraph(
        PDType1Font.COURIER_BOLD,
        "Basic Pay             |   41025.00| Pension Fund          |   4127.00",
        "Special Allowance     |    1900.00| Income Tax            |   2300.00",
        "SR A/C Debit          |       0.48| Prof Tax              |    200.00",
        "                      |           | Festival Adv (1/10)   |   7300.00"
    )

    @Test
    fun `a cell of a table changes and every other cell stays`() {
        for ((from, to) in listOf(
            "41025.00" to "141025.00", "41025.00" to "7.50", "Basic Pay" to "Basic Pay and Grade", "Pension Fund" to "Fund",
            "0.48" to "12345.67", "Festival Adv (1/10)" to "Festival (2/10)", "7300.00" to "17300.00"
        )) {
            val before = table()
            val old = lines(before)
            val new = lines(change(before, from, to))
            /** Every cell with its place, by what it says. */
            fun cells(lines: List<EditableLine>) = lines.flatMap { line ->
                line.stretches.map { Triple(line.chars.subList(it.first, it.last + 1).joinToString("") { c -> c.text }, line.from(it.first), line.to(it.last)) to line.across }
            }
            val were = cells(old)
            val are = cells(new)
            assertEquals("$from to $to", were.map { it.first.first.replace(from, to) }.sorted(), are.map { it.first.first }.sorted())
            were.filter { it.first.first != from }.forEach { (cell, across) ->
                assertTrue("${cell.first} moved for $to", are.any { (now, at) ->
                    now.first == cell.first && kotlin.math.abs(now.second - cell.second) < 0.1f && kotlin.math.abs(at - across) < 0.1f
                })
            }
            // Amounts end where they did, names begin where they did.
            val was = were.first { it.first.first == from }.first
            val now = are.first { it.first.first == to }.first
            if (from[0].isDigit()) assertEquals(was.third, now.third, 0.2f) else assertEquals(was.second, now.second, 0.1f)
        }
    }

    @Test
    fun `text can be held by its middle or its right edge`() {
        val before = paragraph(PDType1Font.HELVETICA_BOLD, "Annual General Meeting")
        val old = lines(before).single()
        val middle = lines(rewrite(before, 0, 1, "Meeting", hold = Hold.MIDDLE)).single()
        assertEquals(old.start + old.end, middle.start + middle.end, 0.5f)
        assertEquals(old.end, lines(rewrite(before, 0, 1, "Meeting", hold = Hold.RIGHT)).single().end, 0.3f)
    }

    @Test
    fun `a line that is straight on both sides stays so`() {
        val file = folder.newFile()
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { cs ->
                rows.forEachIndexed { row, text ->
                    val spare = 440f - PDType1Font.TIMES_ROMAN.getStringWidth(text) / 1000f * 12f
                    cs.beginText()
                    cs.setFont(PDType1Font.TIMES_ROMAN, 12f)
                    if (row < 2) cs.setWordSpacing(spare / text.count { it == ' ' })
                    cs.newLineAtOffset(72f, 700f - 15 * row)
                    cs.showText(text)
                    cs.endText()
                }
                // A third straight line, so that it is not by chance.
                val above = "Dear residents of all four buildings, this is to let every one of you know that"
                cs.beginText()
                cs.setWordSpacing((440f - PDType1Font.TIMES_ROMAN.getStringWidth(above) / 1000f * 12f) / above.count { it == ' ' })
                cs.newLineAtOffset(72f, 715f)
                cs.showText(above)
                cs.endText()
            }
            document.save(file)
        }
        val old = lines(file)
        val new = lines(change(file, "enough water", "plenty of water"))
        assertEquals(old[2].end, new[2].end, 0.4f)
        assertEquals(old[2].start, new[2].start, 0.05f)
    }

    @Test
    fun `a list and an address are separate lines`() {
        assertEquals(3, lines(paragraph(PDType1Font.HELVETICA, "Asha Kulkarni", "Secretary", "Flat 12, Lake View")).size)
    }

    @Test
    fun `new letters come in a look-alike that is stored in the file`() {
        fun fontOf(font: PDFont, letter: String): PDFont {
            val after = change(paragraph(font, "Plain words"), "words", "words $letter")
            return PDDocument.load(after).use { document ->
                LineReader.read(document, 0).glyphs.first { it.text == letter }.font.also { assertTrue(it.isEmbedded) }
            }
        }
        assertTrue("FolixSans-Regular" in fontOf(PDType1Font.HELVETICA, "Q").name)
        assertTrue("FolixSans-Bold" in fontOf(PDType1Font.HELVETICA_BOLD, "Q").name)
        assertTrue("FolixSerif-Italic" in fontOf(PDType1Font.TIMES_ITALIC, "Q").name)
        assertTrue("FolixMono-Regular" in fontOf(PDType1Font.COURIER, "Q").name)
        assertTrue("Folix" in fontOf(PDType1Font.HELVETICA, "₹").name)
        // Calibri's stand-in has Calibri's widths.
        PDDocument().use { document ->
            val calibri = com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(document, BundledFaces.of(context)("FolixHumanist-Regular.ttf"), false)
            assertEquals("FolixHumanist-Regular", TextFaces(document, BundledFaces.of(context)).choose(calibri, emptyMap()).file)
        }
    }

    @Test
    fun `a font is known by its letters, and only missing ones are borrowed`() {
        // Atkinson Hyperlegible Next ExtraBold, with nothing but the letters of one word, under a name that says nothing.
        val file = folder.newFile()
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            val font = com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(document, BundledFaces.of(context)("FolixF03-800.ttf"), true)
            PDPageContentStream(document, page).use { it.put("Transliteration", 72f, 700f, font, 40f) }
            document.save(file)
        }
        val renamed = folder.newFile()
        PDDocument.load(file).use { document ->
            val font = document.getPage(0).resources.let { it.getFont(it.fontNames.first()) }.cosObject
            fun rename(dictionary: com.tom_roush.pdfbox.cos.COSDictionary) {
                dictionary.setName("BaseFont", "ABCDEF+Unknown")
                (dictionary.getDictionaryObject("FontDescriptor") as? com.tom_roush.pdfbox.cos.COSDictionary)?.setName("FontName", "ABCDEF+Unknown")
            }
            rename(font)
            rename((font.getDictionaryObject("DescendantFonts") as com.tom_roush.pdfbox.cos.COSArray).getObject(0) as com.tom_roush.pdfbox.cos.COSDictionary)
            document.save(renamed)
        }
        PDDocument.load(change(renamed, "Transliteration", "Transliteration in English")).use { document ->
            val fonts = LineReader.read(document, 0).glyphs.filter { it.text.isNotBlank() }.groupBy({ it.text }, { it.font.name.substringAfter('+') })
            listOf("n", "l", "i", "s").forEach { assertEquals(setOf("Unknown"), fonts[it]!!.toSet()) }
            listOf("E", "g", "h").forEach { assertEquals(setOf("FolixF03-800"), fonts[it]!!.toSet()) }
        }
    }

    @Test
    fun `a font nobody knows gets letters of its own kind and weight`() {
        PDDocument().use { document ->
            val faces = Face.list(BundledFaces.of(context)("index.tsv"))
            val chosen = TextFaces(document, BundledFaces.of(context))
            // Times is a serif of ordinary weight, whatever its widths happen to resemble.
            val known = mapOf("a" to 0.53f, "b" to 0.59f, "c" to 0.47f, "d" to 0.6f, "e" to 0.49f)
            val plain = chosen.choose(PDType1Font.TIMES_ROMAN, known)
            assertEquals(Face.Kind.SERIF, plain.kind)
            assertEquals(400, plain.weight)
            assertTrue(faces.size > 300)
        }
    }

    @Test
    fun `text in a font that is only named comes in one font after a change`() {
        val after = change(paragraph(PDType1Font.HELVETICA_BOLD, "Flood plain"), "plain", "risk")
        PDDocument.load(after).use { document ->
            assertEquals(setOf(true), LineReader.read(document, 0).glyphs.filter { it.text.isNotBlank() }.map { it.font.isEmbedded }.toSet())
        }
    }

    @Test
    fun `two cells changed at once each keep their place`() {
        val before = table()
        val all = lines(before)
        val row = all.first { "Basic" in it.text }
        val after = lines(rewrite(before, all.indexOf(row), 1, row.text.replace("41025.00", "1410250.00").replace("Pension Fund", "Fund for all"))).first { "Basic" in it.text }
        fun bars(line: EditableLine) = line.stretches.filter { line.isBar(it.first) }.map { line.from(it.first) }
        assertEquals(3, bars(after).size)
        bars(row).zip(bars(after)).forEach { (a, b) -> assertEquals(a, b, 0.1f) }
        assertTrue("1410250.00" in after.text && "Fund for all" in after.text)
    }

    private fun ownFont(everywhere: Boolean) = OwnFace("My Mono", everywhere) { BundledFaces.of(context)("FolixMono-Bold.ttf") }

    @Test
    fun `an added font goes into the PDF for all its text, and nothing moves`() {
        val before = table()
        val stored = folder.newFile()
        PDDocument.load(before).use { document ->
            assertEquals(setOf("Courier-Bold"), LineEditor(document, BundledFaces.of(context)).missingFonts(0, listOf(0)))
            assertEquals(1, FontStoring.store(document, ownFont(true), "Courier-Bold"))
            document.save(stored)
        }
        PDDocument.load(stored).use { document -> assertTrue(LineReader.read(document, 0).glyphs.all { it.font.isEmbedded }) }
        val old = lines(before)
        val new = lines(stored)
        assertEquals(old.map { it.text }, new.map { it.text })
        old.zip(new).forEach { (a, b) -> assertEquals(a.start, b.start, 0.05f); assertEquals(a.end, b.end, 0.05f) }
        // New letters come from the same font from then on.
        PDDocument.load(change(stored, "Pension Fund", "Quota Zone")).use { document ->
            assertEquals(1, LineReader.read(document, 0).glyphs.filter { it.text.isNotBlank() }.map { it.font.name }.distinct().size)
        }
    }

    @Test
    fun `an added font can be for the changed words only`() {
        val target = folder.newFile()
        PDDocument.load(table()).use { document ->
            val line = LineReader.read(document, 0).lines[0]
            LineEditor(document, BundledFaces.of(context), { name -> ownFont(false).takeIf { FontNames.plain(name) == "courierbold" } })
                .replace(0, listOf(LineChange(0, line.text, line.text.replace("Pension Fund", "Quota"))))
            document.save(target)
        }
        PDDocument.load(target).use { document ->
            val fonts = LineReader.read(document, 0).glyphs.filter { it.text.isNotBlank() }.groupBy({ it.font.name.substringAfter('+') }, { it.text }).mapValues { it.value.joinToString("") }
            assertEquals("Quota", fonts.filterKeys { "Folix" in it }.values.single())
            assertTrue("Courier-Bold" in fonts)
        }
    }

    @Test
    fun `fonts are known by all of their names`() {
        assertEquals(FontNames.plain("Courier-Bold"), FontNames.plain("ABCDEF+CourierNewPS-BoldMT"))
        assertEquals(FontNames.plain("Helvetica"), FontNames.plain("ArialMT"))
        assertEquals(FontNames.plain("Times-Roman"), FontNames.plain("TimesNewRomanPSMT"))
        assertNotEquals(FontNames.plain("Courier"), FontNames.plain("Courier-Bold"))
        assertEquals("Courier New Bold", FontNames.shown("ABCDEF+CourierNewPS-BoldMT"))
        val file = folder.newFile().apply { writeText("%PDF-1.4 not a font") }
        try {
            FontFile.read(file)
            fail("That is not a font")
        } catch (e: FontFile.CannotUse) {
            assertEquals(FontFile.Problem.UNREADABLE, e.problem)
        }
    }
}
