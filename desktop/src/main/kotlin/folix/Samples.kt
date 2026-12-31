package folix

import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import org.apache.pdfbox.pdmodel.interactive.form.*
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** Made-up files for testing. Nothing in them is about anyone. */
object Samples {
    private val WORDS = ("river field gate track water stone path hill season morning report survey culvert ditch lane orchard bridge meadow " +
        "fence north south upper lower repair visit drawing measure level ground silt spring autumn plan clear build check").split(" ")

    private fun sentence(random: Random) = List(9 + random.nextInt(6)) { WORDS[random.nextInt(WORDS.size)] }.joinToString(" ").replaceFirstChar(Char::uppercase) + "."

    /** A long PDF. Every third page has a photo-like picture of about [pictureKb]. */
    fun long(target: File, pages: Int, pictureKb: Int) = PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { document ->
        val random = Random(7)
        val font = PDType0Font.load(document, AppFiles.face("FolixBook-Regular.ttf"), true)
        repeat(pages) { index ->
            val page = PDPage(PDRectangle.A4)
            document.addPage(page)
            val picture = if (index % 3 == 1 && pictureKb > 0) PDImageXObject(document, ByteArrayInputStream(noise(random, pictureKb)), COSName.DCT_DECODE, SIDE, SIDE, 8, PDDeviceRGB.INSTANCE) else null
            PDPageContentStream(document, page).use { content ->
                content.beginText()
                content.setFont(font, 20f)
                content.newLineAtOffset(60f, 760f)
                content.showText("Riverside survey, page ${index + 1}")
                content.setFont(font, 11f)
                content.setLeading(16f)
                content.newLineAtOffset(0f, -34f)
                repeat(if (picture == null) 40 else 12) { content.showText(sentence(random).take(86)); content.newLine() }
                content.endText()
                if (picture != null) content.drawImage(picture, 60f, 60f, 440f, 440f)
            }
        }
        document.save(target)
    }

    /** A sheet with text on it, lying crooked on a dark lid. */
    private fun sheet(degrees: Double, seed: Long): BufferedImage {
        val random = Random(seed)
        val image = BufferedImage(1240, 1700, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            color = Color(38, 38, 41); fillRect(0, 0, image.width, image.height)
            rotate(Math.toRadians(degrees), 620.0, 850.0)
            color = Color(247, 246, 241); fillRect(120, 145, 1000, 1414)
            val face = AppFiles.face("FolixBook-Regular.ttf").use { Font.createFont(Font.TRUETYPE_FONT, it) }
            color = Color(35, 35, 40); font = face.deriveFont(46f); drawString("Orchard report", 210, 290)
            font = face.deriveFont(25f)
            repeat(26) { i -> if (i % 7 != 6) drawString(sentence(random).take(62), 210, 380 + i * 40) }
            dispose()
        }
        return image
    }

    fun crooked(target: File) {
        val writer = ImageIO.getImageWritersByFormatName("tiff").next()
        ImageIO.createImageOutputStream(target).use { out ->
            writer.output = out; writer.prepareWriteSequence(null)
            listOf(sheet(3.0, 1), sheet(-2.2, 2)).forEach { writer.writeToSequence(IIOImage(it, null, null), null) }
            writer.endWriteSequence()
        }
        writer.dispose()
    }

    /** A cover, and three scans of an open book. */
    fun book(target: File) = PDDocument().use { document ->
        val face = AppFiles.face("FolixBook-Regular.ttf").use { Font.createFont(Font.TRUETYPE_FONT, it) }
        val random = Random(6)
        repeat(4) { i ->
            val image = BufferedImage(if (i == 0) 620 else 1240, 877, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                color = Color(246, 243, 234); fillRect(0, 0, image.width, 877); color = Color(40, 38, 36)
                if (i == 0) { font = face.deriveFont(50f); drawString("The river path", 130, 400) } else {
                    font = face.deriveFont(19f)
                    for (side in listOf(80, 690)) { repeat(24) { line -> drawString(sentence(random).take(52), side, 110 + line * 29) }; drawString("${i * 2 + if (side == 80) 0 else 1}", side + 230, 835) }
                    for (x in 596..644) { color = Color(0f, 0f, 0f, 0.4f * (1 - kotlin.math.abs(x - 620) / 24f)); fillRect(x, 0, 1, 877) }
                }
                dispose()
            }
            val page = PDPage(PDRectangle(image.width * 0.68f, image.height * 0.68f)).also(document::addPage)
            PDPageContentStream(document, page).use { it.drawImage(org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromImage(document, image, 0.85f), 0f, 0f, page.mediaBox.width, page.mediaBox.height) }
        }
        document.save(target)
    }

    /** Two versions of a contract with five differences: two changed words, one sentence more, one less, and a line in a drawing. */
    fun contract(target: File, isNew: Boolean) = PDDocument().use { document ->
        val font = PDType0Font.load(document, AppFiles.face("FolixBook-Regular.ttf"), true)
        val random = Random(12)
        repeat(3) { i ->
            val page = PDPage(PDRectangle.A4).also(document::addPage)
            PDPageContentStream(document, page).use { cs ->
                fun line(text: String, y: Float, size: Float = 12f) { cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(64f, y); cs.showText(text); cs.endText() }
                line(listOf("Garden contract", "What it costs", "Plan of the garden")[i], 770f, 22f)
                val lines = List(if (i == 2) 6 else 24) { sentence(random).take(74) }.toMutableList()
                if (i == 0) { lines[4] = "The garden is let from the first of ${if (isNew) "April" else "March"} on, for one year."; if (isNew) lines.add(9, "Hens and bees are welcome, dogs only on a lead.") else Unit }
                if (i == 1) { lines[3] = "The rent is ${if (isNew) "1,350" else "1,200"} for each month, paid ahead."; if (!isNew) lines.add(12, "Water is paid for by whoever lets the garden.") }
                lines.forEachIndexed { k, text -> line(text, 726f - k * 26) }
                if (i == 2) { cs.setLineWidth(3f); cs.addRect(90f, 180f, 400f, 300f); cs.stroke(); cs.addRect(130f, 220f, 120f, 90f); cs.stroke(); if (isNew) { cs.addRect(330f, 330f, 110f, 90f); cs.stroke() } }
            }
        }
        document.save(target)
    }

    /** Hills with grain, so that it takes as much room as a real photo. */
    internal fun noise(random: Random, kb: Int): ByteArray {
        val image = BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB)
        val row = IntArray(SIDE)
        val phase = random.nextInt(1000)
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) {
                val hill = SIDE / 2 + (Math.sin((x + phase) / 170.0) * 160).toInt()
                val grain = random.nextInt(60) - 30
                val base = if (y < hill) intArrayOf(150, 190, 215) else intArrayOf(90, 120, 80)
                row[x] = base.fold(0) { all, part -> (all shl 8) or (part + grain).coerceIn(0, 255) }
            }
            image.setRGB(0, y, SIDE, 1, row, 0, SIDE)
        }
        val out = ByteArrayOutputStream(kb * 1024)
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(image, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.93f })
        }
        writer.dispose()
        return out.toByteArray()
    }

    /** A form to join a club, with each kind of field. */
    fun form(target: File) = PDDocument().use { document ->
        val page = PDPage(PDRectangle.A4).also(document::addPage)
        val font = PDType0Font.load(document, AppFiles.face("FolixBook-Regular.ttf"), true)
        val form = PDAcroForm(document).also { document.documentCatalog.acroForm = it }
        form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
        form.defaultAppearance = "/Helv 12 Tf 0 g"
        fun place(field: PDTerminalField, x: Float, y: Float, w: Float, h: Float) = field.widgets[0].let { it.rectangle = PDRectangle(x, y, w, h); it.page = page; it.isPrinted = true; page.annotations = page.annotations + it }
        fun look(square: Boolean) = PDAppearanceStream(document).apply { bBox = PDRectangle(16f, 16f); resources = PDResources() }.also { look -> PDPageContentStream(document, look, look.stream.createOutputStream()).use { if (square) { it.addRect(4f, 4f, 8f, 8f); it.fill() } } }
        PDPageContentStream(document, page).use { content ->
            fun line(text: String, x: Float, y: Float, size: Float = 12f) { content.beginText(); content.setFont(font, size); content.newLineAtOffset(x, y); content.showText(text); content.endText() }
            line("Join the orchard club", 72f, 750f, 24f)
            line("Please fill in every line and bring this page to the spring meeting.", 72f, 720f)
            line("Name", 72f, 676f); line("Street", 72f, 640f); line("Day", 72f, 604f); line("Why you would like to join", 72f, 568f)
            line("I can bring tools", 96f, 440f); line("I have read the rules", 96f, 414f)
            content.setLineWidth(0.7f)
            listOf(670f, 634f, 598f).forEach { y -> content.addRect(170f, y, 330f, 22f) }
            content.addRect(72f, 470f, 428f, 90f); content.addRect(72f, 437f, 16f, 16f); content.addRect(72f, 411f, 16f, 16f)
            content.stroke()
        }
        fun text(name: String, label: String, many: Boolean = false) = PDTextField(form).apply { partialName = name; alternateFieldName = label; defaultAppearance = "/Helv 12 Tf 0 g"; isMultiline = many }
        fun tick(name: String, label: String) = PDCheckBox(form).apply {
            partialName = name; alternateFieldName = label
            val looks = COSDictionary().apply { setItem(COSName.getPDFName("Yes"), look(true)); setItem(COSName.OFF, look(false)) }
            widgets[0].cosObject.setItem(COSName.AP, COSDictionary().apply { setItem(COSName.N, looks) }); widgets[0].cosObject.setItem(COSName.AS, COSName.OFF)
        }
        val name = text("name", "Name"); val street = text("street", "Street"); val why = text("why", "Why you would like to join", true)
        val day = PDComboBox(form).apply { partialName = "day"; alternateFieldName = "Day"; defaultAppearance = "/Helv 12 Tf 0 g"; setOptions(listOf("Monday", "Wednesday", "Saturday")) }
        val tools = tick("tools", "I can bring tools"); val rules = tick("rules", "I have read the rules")
        form.fields = listOf(name, street, day, why, tools, rules)
        place(name, 170f, 670f, 330f, 22f); place(street, 170f, 634f, 330f, 22f); place(day, 170f, 598f, 330f, 22f); place(why, 72f, 470f, 428f, 90f); place(tools, 72f, 437f, 16f, 16f); place(rules, 72f, 411f, 16f, 16f)
        document.save(target)
    }

    /** Pages with what trial versions leave on them: slanted words many times, and a line with a link at the bottom. */
    fun trial(target: File) {
        val plain = File(target.path + ".plain")
        long(plain, 6, 60)
        PDDocument.load(plain).use { document ->
            document.pages.forEach { page ->
                PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
                    fun words(text: String, x: Float, y: Float, size: Float, turn: Double) { content.beginText(); content.setFont(PDType1Font.HELVETICA_BOLD, size); content.setTextMatrix(org.apache.pdfbox.util.Matrix.getRotateInstance(Math.toRadians(turn), x, y)); content.showText(text); content.endText() }
                    content.setNonStrokingColor(225, 150, 150)
                    for (x in 0..1) for (y in 0..3) words("Made with PaperMill Trial", 60f + x * 250, 90f + y * 195, 20f, 35.0)
                    content.setNonStrokingColor(90, 90, 90)
                    words("Get the full version at www.example.com", 170f, 22f, 10f, 0.0)
                }
            }
            document.save(target)
        }
        plain.delete()
    }

    fun letter(target: File) = PDDocument().use { document ->
        val page = PDPage(PDRectangle.A4)
        document.addPage(page)
        val font = PDType0Font.load(document, AppFiles.face("FolixBook-Regular.ttf"), true)
        PDPageContentStream(document, page).use { content ->
            fun line(text: String, y: Float, size: Float = 12f) {
                content.beginText(); content.setFont(font, size); content.newLineAtOffset(72f, y); content.showText(text); content.endText()
            }
            line("Orchard plan", 740f, 24f)
            line("The gate will be repaired on 14 March by the parish team.", 690f)
            line("Bring the drawings of the upper field to the meeting.", 668f)
            line("Costs are shared equally between both sides.", 646f)
        }
        document.save(target)
    }

    val scanText = listOf(
        "Bridge inspection", "The deck was walked from the north side in dry weather.", "Photographs were taken every ten metres.",
        "The bearings on the east side show light surface rust.", "No movement was found at the joints.",
        "The next visit should look again at the drainage outlets,", "which were partly blocked by leaves.", "Total cost of repairs: 4,350.00"
    )

    /** A page as a scanner sees it: grey, grainy and a little askew. There is no text in the PDF, only a picture. */
    fun scan(target: File) = PDDocument().use { document ->
        val image = BufferedImage(1654, 2339, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = Color(244, 242, 236); fillRect(0, 0, image.width, image.height)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            rotate(Math.toRadians(0.6))
            color = Color(45, 45, 50)
            val face = AppFiles.face("FolixBook-Regular.ttf").use { Font.createFont(Font.TRUETYPE_FONT, it) }
            scanText.forEachIndexed { i, text -> font = face.deriveFont(if (i == 0) 62f else 36f); drawString(text, 170, 260 + i * 92) }
            dispose()
        }
        val random = Random(3)
        for (y in 0 until image.height) for (x in 0 until image.width) if (random.nextInt(5) == 0) {
            val change = random.nextInt(50) - 25
            val old = image.getRGB(x, y)
            image.setRGB(x, y, listOf(16, 8, 0).fold(0) { all, at -> (all shl 8) or ((old shr at and 255) + change).coerceIn(0, 255) })
        }
        val page = PDPage(PDRectangle.A4)
        document.addPage(page)
        PDPageContentStream(document, page).use {
            it.drawImage(org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory.createFromImage(document, image, 0.75f, 200), 0f, 0f, page.mediaBox.width, page.mediaBox.height)
        }
        document.save(target)
    }

    val wordText = listOf("Workshop notes", "Tools on the bench", "Second page", "Plane", "Marking gauge")

    fun word(target: File) {
        fun run(text: String, look: String = "") = "<w:r><w:rPr>$look</w:rPr><w:t xml:space=\"preserve\">$text</w:t></w:r>"
        fun par(content: String, look: String = "") = "<w:p><w:pPr>$look</w:pPr>$content</w:p>"
        val borders = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"6\" w:color=\"808080\"/>" }
        fun row(vararg cells: String) = "<w:tr>" + cells.joinToString("") { "<w:tc><w:tcPr><w:tcW w:w=\"3000\" w:type=\"dxa\"/></w:tcPr>${par(run(it))}</w:tc>" } + "</w:tr>"
        val body = par(run("Workshop notes", "<w:b/><w:color w:val=\"1B3FE0\"/><w:sz w:val=\"48\"/>")) +
            par(run("These notes are made up. They have ") + run("bold", "<w:b/>") + run(", ") + run("italic", "<w:i/>") + run(" and ") + run("underlined", "<w:u w:val=\"single\"/>") + run(" words, so that each can be checked.")) +
            par(run("Tools on the bench", "<w:b/><w:sz w:val=\"30\"/>")) +
            "<w:tbl><w:tblPr><w:tblW w:w=\"9000\" w:type=\"dxa\"/><w:tblBorders>$borders</w:tblBorders></w:tblPr><w:tblGrid><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"3000\"/></w:tblGrid>" +
            row("Tool", "Used for", "Where it is") + row("Plane", "Smoothing", "Left shelf") + row("Marking gauge", "Straight lines", "Drawer 2") + "</w:tbl>" +
            par(run("This line stands on the right.", "<w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\"/>"), "<w:jc w:val=\"right\"/>") +
            par("<w:r><w:br w:type=\"page\"/></w:r>" + run("Second page", "<w:b/><w:sz w:val=\"36\"/>")) +
            par(run(List(14) { "The glue needs a full night before the clamps come off." }.joinToString(" "))) +
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>"
        val head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        val types = "http://schemas.openxmlformats.org/package/2006/content-types"
        val relations = "http://schemas.openxmlformats.org/package/2006/relationships"
        val office = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val main = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val kind = "application/vnd.openxmlformats-officedocument.wordprocessingml"
        ZipOutputStream(target.outputStream()).use { zip ->
            fun add(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write((head + text).toByteArray()); zip.closeEntry() }
            add("[Content_Types].xml", "<Types xmlns=\"$types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"$kind.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"$kind.styles+xml\"/></Types>")
            add("_rels/.rels", "<Relationships xmlns=\"$relations\"><Relationship Id=\"rId1\" Type=\"$office/officeDocument\" Target=\"word/document.xml\"/></Relationships>")
            add("word/_rels/document.xml.rels", "<Relationships xmlns=\"$relations\"><Relationship Id=\"rId1\" Type=\"$office/styles\" Target=\"styles.xml\"/></Relationships>")
            add("word/styles.xml", "<w:styles xmlns:w=\"$main\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"160\" w:line=\"259\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults></w:styles>")
            add("word/document.xml", "<w:document xmlns:w=\"$main\"><w:body>$body</w:body></w:document>")
        }
    }

    private const val SIDE = 1500
}
