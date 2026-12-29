package folix

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import javax.print.DocFlavor
import javax.print.PrintServiceLookup
import javax.print.StreamPrintServiceFactory
import javax.print.attribute.HashPrintRequestAttributeSet
import javax.print.attribute.standard.Destination
import kotlin.system.measureNanoTime

/** Does each hard thing once with made-up files, opens the results again and writes down how it went. */
internal class SelfTest(private val folder: File, private val pages: Int, private val pictureKb: Int) {
    private val report = StringBuilder()
    private var failures = 0

    private fun say(text: String) { println(text); report.appendLine(text) }

    private fun timed(work: () -> Unit) = String.format(Locale.ROOT, "%.2f s", measureNanoTime(work) / 1e9)

    private fun check(name: String, work: () -> String) {
        try { say("OK    $name: ${work()}") } catch (e: Throwable) {
            failures++
            say("WRONG $name: $e")
            e.stackTrace.take(8).forEach { say("        at $it") }
        }
    }

    private fun words(file: File) = PDDocument.load(file).use { PDFTextStripper().getText(it) }

    private fun save(image: BufferedImage, name: String) = ImageIO.write(image, "png", File(folder, name))

    private fun picture(file: File, name: String, page: Int = 0) = Pdfium.open(file).use { document ->
        val size = document.size(page)
        document.image(page, 900, (900 * size.height / size.width).toInt()).also { save(it, name) }
    }

    fun run(): Boolean {
        folder.mkdirs()
        val long = File(folder, "long.pdf")
        if (!long.exists()) say("Made a PDF of $pages pages in " + timed { Samples.long(long, pages, pictureKb) })

        check("Open and draw a large PDF") {
            lateinit var document: Pdfium.Document
            val opening = timed { document = Pdfium.open(long) }
            document.use {
                require(it.pageCount == pages) { "${it.pageCount} pages" }
                val sizes = timed { repeat(pages) { page -> it.size(page) } }
                val shown = (0 until 60).map { step -> step * (pages - 1) / 59 }.map { page -> measureNanoTime { it.draw(page, 1240, 1754) { } } / 1e6 }.sorted()
                val picture = it.image(pages / 2 / 3 * 3 + 1, 1240, 1754)
                save(picture, "large-page.png")
                val colours = HashSet<Int>()
                for (y in 0 until picture.height step 7) for (x in 0 until picture.width step 7) colours += picture.getRGB(x, y)
                require(colours.size > 20) { "The page looks empty" }
                val ends = timed { it.draw(pages - 1, 1240, 1754) { } }
                "${long.length() / 1_000_000} MB, $pages pages. Opening $opening, size of every page $sizes, a page at 150 dots an inch: half take under " +
                    "${shown[30].toInt()} ms, slowest ${shown.last().toInt()} ms, last page $ends"
            }
        }

        check("Names in other languages") {
            val file = File(File(folder, "Ordner für größere Dinge نمونہ").apply { mkdirs() }, "نمونہ 見本 " + "long name ".repeat(10).trim() + ".pdf")
            Samples.letter(file)
            Pdfium.open(file).use { "opened, ${it.pageCount} page, path of ${file.path.length} letters" }
        }

        check("Edit one line of text") {
            val source = File(folder, "letter.pdf").also(Samples::letter)
            val before = source.readBytes()
            val target = File(folder, "letter-edited.pdf")
            val lines = TextEdit.lines(source, 0)
            val number = lines.indexOfFirst { "14 March" in it.text }
            val typed = lines[number].text.replace("14 March", "2 October")
            val time = timed { TextEdit.replace(source, target, 0, number, lines[number].text, typed) }
            val text = words(target)
            require(typed in text && "14 March" !in text) { text }
            require(lines.indices.all { it == number || lines[it].text in text }) { "Another line changed" }
            require(source.readBytes().contentEquals(before)) { "The original changed" }
            picture(source, "edit-before.png")
            picture(target, "edit-after.png")
            "$time. The old words are gone, the other lines and the original are as they were"
        }

        check("Replace a file safely") {
            val file = File(folder, "replace.pdf").also(Samples::letter)
            val before = file.readBytes()
            val failed = runCatching { SafeSave.save(file) { it.writeText("This is not a PDF") } }.isFailure
            require(failed && file.readBytes().contentEquals(before)) { "A bad file took its place" }
            SafeSave.save(file) { Samples.scan(it) }
            require(!file.readBytes().contentEquals(before))
            require(folder.listFiles().orEmpty().none { it.name.endsWith(".tmp") }) { "Something was left behind" }
            "a broken result never takes the place of the original"
        }

        check("Read a scanned page") {
            val scan = File(folder, "scan.pdf").also(Samples::scan)
            require(words(scan).isBlank())
            val image = Pdfium.open(scan).use { it.image(0, 2480, 3508) }
            save(image.getScaledCopy(900), "scan.png")
            lateinit var result: Ocr.Result
            val time = timed { Ocr().use { result = it.read(image, 300) } }
            File(folder, "scan.txt").writeText(result.text)
            val wanted = Samples.scanText.flatMap { it.split(" ") }
            val found = result.text.split(Regex("\\s+")).toMutableList()
            val right = wanted.count { found.remove(it) }
            require(right >= wanted.size * 0.95) { "$right of ${wanted.size} words: ${result.text}" }
            "$right of ${wanted.size} words right, in $time"
        }

        check("Turn a Word file into a PDF") {
            val word = File(folder, "Workshop notes.docx").also(Samples::word)
            val target = File(folder, "word.pdf")
            var count = 0
            val time = timed { count = WordToPdf.convert(word, target) }
            val text = words(target)
            Samples.wordText.forEach { require(it in text) { "Missing: $it" } }
            require(count == 2) { "$count pages in place of 2" }
            val size = Pdfium.open(target).use { it.size(0) }
            require(size.width in 594f..597f && size.height in 840f..844f) { "$size is not A4" }
            picture(target, "word-1.png")
            picture(target, "word-2.png", 1)
            "2 pages, in $time, with ${WordToPdf.browser?.name}"
        }

        check("Print") { print() }

        if (AppFiles.isWindows) try {
            val voice = folix.desk.Speaker.Voice()
            val time = timed { voice.say("The gate is open.") }
            voice.process.destroy()
            say("OK    Read aloud: a sentence in $time")
        } catch (e: Exception) { say("NOT TESTED: reading aloud, this computer has no voice or no sound (${e.message})") }

        System.gc()
        val used = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } / 1_000_000
        say("Java memory at the end: $used MB. Java ${System.getProperty("java.version")}, ${System.getProperty("os.name")}")
        say(if (failures == 0) "ALL GOOD" else "$failures WENT WRONG")
        File(folder, "report.txt").writeText(report.toString())
        return failures == 0
    }

    private fun print(): String {
        val source = File(folder, "word.pdf").takeIf { it.exists() } ?: File(folder, "letter.pdf")
        val wishes = HashPrintRequestAttributeSet()
        val printers = PrintServiceLookup.lookupPrintServices(null, null).map { it.name }
        return Pdfium.open(source).use { document ->
            if (AppFiles.isWindows) {
                val service = PrintServiceLookup.lookupPrintServices(null, null).firstOrNull { "Print to PDF" in it.name }
                    ?: return "NOT TESTED, this computer has no Print to PDF. Printers: $printers"
                val target = File(folder, "printed.pdf")
                wishes.add(Destination(target.toURI()))
                val plan = PrintPlan(List(document.pageCount) { it }, sheet = Printing.sheets(service).let { all -> all.firstOrNull { it.name == "A4" } ?: all.first() })
                val time = timed { Printing.print(document, service, plan, "Folix test", wishes) }
                // The printer goes on after Java is done.
                val end = System.currentTimeMillis() + 60_000
                while (runCatching { Pdfium.pageCount(target) }.getOrDefault(0) == 0 && System.currentTimeMillis() < end) Thread.sleep(500)
                val count = Pdfium.pageCount(target)
                require(count == document.pageCount) { "$count pages came out" }
                picture(target, "printed.png")
                "$count pages on '${service.name}' in $time, ${target.length() / 1000} KB"
            } else {
                val target = File(folder, "printed.ps")
                val factory = StreamPrintServiceFactory.lookupStreamPrintServiceFactories(DocFlavor.SERVICE_FORMATTED.PRINTABLE, "application/postscript").first()
                target.outputStream().use { out -> Printing.print(document, factory.getPrintService(out), PrintPlan(List(document.pageCount) { it }), "Folix test", wishes) }
                "to PostScript, ${target.length() / 1000} KB. Printers: $printers"
            }
        }
    }

    private fun BufferedImage.getScaledCopy(width: Int): BufferedImage {
        val copy = BufferedImage(width, width * height / this.width, BufferedImage.TYPE_INT_RGB)
        copy.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(this@getScaledCopy, 0, 0, copy.width, copy.height, null)
            dispose()
        }
        return copy
    }
}
