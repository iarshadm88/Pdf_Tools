package folix

import androidx.compose.ui.awt.ComposeWindow
import folix.desk.*
import folix.doc.MarkKind
import folix.doc.PageTint
import folix.doc.Spot
import kotlinx.coroutines.delay
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/** Uses the window as a person would, with the mouse and the keyboard, and looks at the files that come out of it. */
class Tour(private val desk: Desk, private val window: ComposeWindow, private val folder: File) {
    private val robot = Robot()
    private val report = StringBuilder()
    private val files = File(folder, "files").apply { deleteRecursively(); mkdirs() }

    private fun say(good: Boolean, text: String) {
        val line = (if (good) "OK    " else "WRONG ") + text
        println(line)
        report.appendLine(line)
        File(folder, "report.txt").writeText(report.toString())
    }

    private suspend fun step(name: String, run: suspend () -> Unit) {
        val start = System.nanoTime()
        try { run(); say(true, "$name (${(System.nanoTime() - start) / 1_000_000} ms)") } catch (e: Throwable) {
            say(false, "$name: $e")
            e.stackTrace.take(5).forEach { report.appendLine("        at $it") }
            photo("problem-${name.take(20).replace(' ', '-')}")
        }
    }

    private suspend fun photo(name: String, wait: Long = 900) {
        delay(wait)
        val at = window.locationOnScreen
        ImageIO.write(robot.createScreenCapture(Rectangle(at.x, at.y, window.width, window.height)), "png", File(folder, "$name.png"))
    }

    private suspend fun until(what: String, seconds: Int = 20, good: () -> Boolean) {
        repeat(seconds * 50) { if (good()) return; delay(20) }
        error("Waited for: $what. ${desk.message ?: ""}")
    }

    private suspend fun ready() { delay(60); until("being ready", 60) { desk.busy == null } }

    private fun size(width: Int, height: Int) {
        val room = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        window.setSize(minOf(width, room.width), minOf(height, room.height))
        window.setLocation(room.x, room.y)
    }

    /** Dots of the window's content to the screen. */
    private fun move(x: Float, y: Float) {
        val at = window.contentPane.locationOnScreen
        robot.mouseMove(at.x + (x / desk.density).roundToInt(), at.y + (y / desk.density).roundToInt())
    }

    private fun spot(tab: Tab, page: Int, at: Spot): Pair<Float, Float> {
        val ref = tab.content.pages[page]
        val (x, y, scale) = tab.places.getValue(ref.id)
        return ref.toShown(at).let { x + it.x * scale to y + it.y * scale }
    }

    private suspend fun pull(points: List<Pair<Float, Float>>, stop: (suspend () -> Unit)? = null) {
        move(points[0].first, points[0].second); delay(80)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); delay(60)
        points.zipWithNext().forEach { (a, b) -> for (i in 1..8) { move(a.first + (b.first - a.first) * i / 8, a.second + (b.second - a.second) * i / 8); delay(14) } }
        delay(60)
        stop?.invoke()
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); delay(200)
    }

    private suspend fun click(at: Pair<Float, Float>, button: Int = InputEvent.BUTTON1_DOWN_MASK, times: Int = 1) {
        move(at.first, at.second); delay(80)
        repeat(times) { robot.mousePress(button); delay(30); robot.mouseRelease(button); delay(50) }
        delay(150)
    }

    private suspend fun press(vararg keys: Int) {
        keys.forEach { robot.keyPress(it); delay(20) }
        keys.reversed().forEach { robot.keyRelease(it); delay(20) }
        delay(160)
    }

    private suspend fun type(text: String) = text.forEach { c -> if (c == ' ') press(KeyEvent.VK_SPACE) else if (c.isUpperCase()) press(KeyEvent.VK_SHIFT, KeyEvent.getExtendedKeyCodeForChar(c.code)) else press(KeyEvent.getExtendedKeyCodeForChar(c.code)) }

    private fun words(file: File, password: String = "") = PDDocument.load(file, password).use { document -> (1..document.numberOfPages).map { page -> PDFTextStripper().apply { startPage = page; endPage = page }.getText(document).trim() } }

    private var saveTo: File? = null
    private var openThis: File? = null

    suspend fun run() {
        desk.chooser = object : Chooser {
            override suspend fun open(title: String, kinds: List<String>, many: Boolean) = openThis?.let(::listOf)
            override suspend fun save(title: String, folder: File?, name: String) = saveTo
            override suspend fun folder(title: String): File? = null
        }
        val survey = File(files, "Riverside survey.pdf")
        val lease = File(files, "Lease agreement.pdf")
        val orchard = File(files, "Orchard plan.pdf")
        Samples.long(survey, 12, 300)
        Samples.long(lease, 24, 0)
        PDDocument.load(lease).use { document ->
            document.documentCatalog.documentOutline = PDDocumentOutline().apply {
                listOf("1. The house" to 0, "2. Rent and costs" to 4, "3. Repairs" to 11, "4. Moving out" to 19).forEach { (name, page) -> addLast(PDOutlineItem().apply { title = name; destination = PDPageFitDestination().apply { this.page = document.getPage(page) } }) }
            }
            document.save(File(files, "l.pdf"))
        }
        File(files, "l.pdf").renameTo(lease)
        Samples.letter(orchard)
        window.toFront()
        size(1280, 800)
        delay(800)
        say(true, "The tabs are ${if (desk.tabsInTitle) "in the title bar" else "below the title bar"}, on ${System.getProperty("java.vendor")} ${System.getProperty("java.version")}")
        desk.store.change { it.copy(theme = Theme.LIGHT, folders = listOf(files.path)) }
        photo("home-empty")

        lateinit var tab: Tab
        step("Open three files as tabs") {
            desk.open(listOf(lease, orchard, survey))
            until("three tabs") { desk.tabs.size == 3 && desk.busy == null }
            tab = desk.tab!!
            require(tab.name == survey.name)
        }
        photo("read-scroll", 1500)

        step("Pull over words, copy them") {
            val page = tab.content.pages[0]
            val text = page.source!!.text(0)
            val start = text.text.indexOf("Riverside")
            val a = text.box(start)
            val b = text.box(start + "Riverside survey".length - 1)
            pull(listOf(spot(tab, 0, Spot(a.left + 1, a.middle.y)), spot(tab, 0, Spot(b.right - 1, b.middle.y))))
            require(tab.chosen?.let(tab::text) == "Riverside survey") { "Chosen: ${tab.chosen?.let(tab::text)}" }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_C)
            val copied = java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor)
            require(copied == "Riverside survey") { "Copied: $copied" }
        }
        step("The menu of the right button") {
            val box = tab.content.pages[0].source!!.text(0).box(3)
            click(spot(tab, 0, box.middle), InputEvent.BUTTON3_DOWN_MASK)
        }
        photo("read-menu", 500)
        step("Escape closes the menu") { press(KeyEvent.VK_ESCAPE); delay(200); require(desk.menus == 0) }

        step("Fit page: the arrow keys turn pages") {
            desk.store.change { it.copy(layout = Layout.FIT) }
            delay(500)
            listOf(KeyEvent.VK_RIGHT, KeyEvent.VK_DOWN, KeyEvent.VK_RIGHT, KeyEvent.VK_LEFT).forEach { press(it) }
            require(tab.page == 2) { "On page ${tab.page + 1}" }
        }
        photo("read-fit")
        step("Two pages, Home and End") {
            desk.store.change { it.copy(twoPages = true) }
            press(KeyEvent.VK_END); require(tab.page == 11) { "On ${tab.page}" }
            press(KeyEvent.VK_HOME); require(tab.page == 0)
            press(KeyEvent.VK_RIGHT); require(tab.page == 2)
        }
        size(1900, 1000)
        photo("read-two-large", 1200)
        desk.store.change { it.copy(layout = Layout.SCROLL, twoPages = false) }
        size(1280, 800)

        step("Zoom with the keyboard and the wheel") {
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_0)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_MINUS)
            require(desk.store.settings.zoom < 0.9f) { "${desk.store.settings.zoom}" }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_0)
            tab.go(0, false); delay(600)
            spot(tab, 0, Spot(300f, 200f)).let { move(it.first, it.second) }
            robot.keyPress(KeyEvent.VK_CONTROL); delay(60); robot.mouseWheel(-2); delay(200); robot.keyRelease(KeyEvent.VK_CONTROL)
            until("a larger page") { desk.store.settings.zoom > 1.05f }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_0)
            tab.go(0, false); delay(700)
        }

        step("Annotate with the mouse") {
            tab.mode = Mode.ANNOTATE
            delay(300)
            val text = tab.content.pages[0].source!!.text(0)
            val line = text.text.indexOf('\n') + 1
            fun at(i: Int) = text.box(i).middle
            desk.tool = MarkKind.HIGHLIGHT
            pull(listOf(spot(tab, 0, at(line)), spot(tab, 0, at(line + 24))))
            desk.tool = MarkKind.UNDERLINE
            val second = text.text.indexOf('\n', line) + 1
            pull(listOf(spot(tab, 0, at(second)), spot(tab, 0, at(second + 18))))
            desk.tool = MarkKind.PEN
            pull(listOf(Spot(330f, 240f), Spot(380f, 212f), Spot(440f, 240f), Spot(390f, 272f), Spot(332f, 245f)).map { spot(tab, 0, it) })
            desk.tool = MarkKind.ARROW
            pull(listOf(Spot(500f, 292f), Spot(440f, 257f)).map { spot(tab, 0, it) })
            desk.tool = MarkKind.RECTANGLE
            pull(listOf(Spot(60f, 280f), Spot(220f, 316f)).map { spot(tab, 0, it) })
            require(tab.marks(tab.content.pages[0]).map { it.kind } == listOf(MarkKind.HIGHLIGHT, MarkKind.UNDERLINE, MarkKind.PEN, MarkKind.ARROW, MarkKind.RECTANGLE)) { "${tab.marks(tab.content.pages[0]).map { it.kind }}" }
        }
        step("Type on the page, stamp it, add a note") {
            desk.tool = MarkKind.TEXT
            click(spot(tab, 0, Spot(330f, 90f)))
            type("Ask Sam about this")
            photo("annotate-typing", 200)
            press(KeyEvent.VK_ESCAPE)
            desk.stamp = folix.doc.Mark(MarkKind.STAMP, folix.doc.STAMPS[0].second, box = folix.doc.Lettering.stampBox("APPROVED", 22f, Spot(0f, 0f)), text = "APPROVED", size = 22f)
            click(spot(tab, 0, Spot(470f, 150f)))
            val stamp = tab.pickedMark()!!.second
            val grip = folix.ui.Grips.of(stamp, tab.places.getValue(tab.content.pages[0].id).third / desk.density)[4]
            pull(listOf(spot(tab, 0, grip), spot(tab, 0, Spot(grip.x - 14f, grip.y + 2f))))
            require(tab.pickedMark()!!.second.turn != 0f) { "The stamp did not turn" }
            photo("annotate", 300)
            press(KeyEvent.VK_ESCAPE)
            desk.tool = MarkKind.NOTE
            click(spot(tab, 0, Spot(540f, 60f)))
            type("Which gate")
            photo("annotate-note", 200)
            press(KeyEvent.VK_ESCAPE)
            require(tab.marks(tab.content.pages[0]).takeLast(3).map { it.text } == listOf("Ask Sam about this", "APPROVED", "Which gate")) { "${tab.marks(tab.content.pages[0]).takeLast(3).map { it.text }}" }
        }
        step("Undo and redo") {
            val all = tab.marks(tab.content.pages[0]).size
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z); press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z)
            require(tab.marks(tab.content.pages[0]).size < all)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Y); press(KeyEvent.VK_CONTROL, KeyEvent.VK_Y)
            require(tab.marks(tab.content.pages[0]).size == all)
        }
        step("Unsaved work is kept for after a crash") {
            until("a rescue file") { desk.store.recovery.listFiles().orEmpty().any { it.extension == "json" && it.readText().contains("Ask Sam") } }
        }
        step("Save asks first, and the marks are in the file") {
            val before = words(survey)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_S)
            until("the question") { desk.ask is Ask.Choice }
            photo("question-replace", 500)
            press(KeyEvent.VK_ENTER)
            until("saving", 60) { !tab.isChanged && desk.busy == null }
            require(words(survey) == before) { "The words of the file changed" }
            PDDocument.load(survey).use { require(it.getPage(0).annotations.size == 8) { "${it.getPage(0).annotations.size} marks" } }
            require(files.listFiles()!!.none { it.name.endsWith(".tmp") })
            require(desk.store.recovery.listFiles().orEmpty().none { it.extension == "json" }) { "The rescue file is still there" }
        }
        step("The eraser takes off what was saved") {
            desk.erasing = true
            click(spot(tab, 0, Spot(60f, 298f)))
            require(tab.marks(tab.content.pages[0]).none { it.kind == MarkKind.RECTANGLE }) { "It is still there" }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z)
            require(!tab.isChanged)
            desk.erasing = false
        }
        size(1900, 1000)
        photo("annotate-large", 1500)
        desk.store.change { it.copy(theme = Theme.DARK) }
        photo("annotate-large-dark", 700)
        size(1280, 800)
        tab.mode = Mode.READ
        desk.store.change { it.copy(tint = PageTint.DARK) }
        photo("read-dark-pages", 1200)
        desk.store.change { it.copy(theme = Theme.LIGHT, tint = PageTint.WARM) }
        photo("read-warm-pages")
        desk.store.change { it.copy(tint = PageTint.WHITE) }

        step("Search") {
            desk.show(desk.tabs[0])
            delay(500)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_F)
            type("page 2")
            val leaseTab = desk.tab!!
            until("the results") { leaseTab.search?.done == 1f }
            val hits = leaseTab.search!!.hits.size
            require(hits == 6) { "$hits places" }
            press(KeyEvent.VK_ENTER)
            require(leaseTab.page == 19) { "On page ${leaseTab.page + 1}" }
        }
        photo("search", 1000)
        press(KeyEvent.VK_ESCAPE)
        step("After searching, the arrow keys turn pages again") { val t = desk.tab!!; val was = t.page; press(KeyEvent.VK_RIGHT); delay(300); require(t.page == was + 1) { "From $was to ${t.page}" } }
        step("Contents of the file") { val t = desk.tab!!; require(t.chapters.map { it.title }.size == 4); t.go(12); until("page 13") { t.page == 12 && t.wanted == null } }
        desk.toolsOpen = true
        photo("tools")
        desk.toolsOpen = false

        step("Pages: put in another order with the mouse") {
            desk.show(tab)
            tab.mode = Mode.PAGES
            delay(1200)
            val ids = tab.content.pages.map { it.id }
            fun cell(i: Int) = tab.places.getValue(ids[i]).let { it.first to it.second }
            click(cell(1))
            pull(listOf(cell(1), cell(3).let { it.first + 40 to it.second })) { photo("pages-moving", 250) }
            require(tab.content.pages.map { it.id }.take(5) == listOf(ids[0], ids[2], ids[3], ids[1], ids[4])) { "Order: ${tab.content.pages.map { ids.indexOf(it.id) }}" }
            val state = "field ${desk.fieldFocused}, menus ${desk.menus}, picked ${tab.pages.map { id -> ids.indexOf(id) }}, focus ${window.mostRecentFocusOwner?.javaClass?.simpleName}"
            press(KeyEvent.VK_ALT, KeyEvent.VK_LEFT)
            require(tab.content.pages.map { it.id }.take(4) == listOf(ids[0], ids[2], ids[1], ids[3])) { "$state. Order after the keys: ${tab.content.pages.map { ids.indexOf(it.id) }}" }
        }
        step("Pages: copy to the PDF beside") {
            val other = desk.tabs.first { it.name == lease.name }
            other.page = 0
            desk.beside = other
            size(1900, 1000)
            delay(1500)
            val from = tab.content.pages.map { it.id }
            fun cell(t: Tab, i: Int) = t.places.getValue(t.content.pages[i].id).let { it.first to it.second }
            click(cell(tab, 0))
            robot.keyPress(KeyEvent.VK_CONTROL); delay(40); click(cell(tab, 4)); robot.keyRelease(KeyEvent.VK_CONTROL); delay(100)
            require(tab.pages.size == 2) { "${tab.pages.size} picked" }
            pull(listOf(cell(tab, 4), cell(other, 1).let { it.first + 30 to it.second })) { photo("pages-beside", 400) }
            require(other.content.pages.size == 26 && tab.content.pages.map { it.id } == from) { "${other.content.pages.size} pages there" }
            photo("pages-beside-after", 900)
            desk.store.change { it.copy(replaceQuietly = true) }
            desk.save(other).join()
        }
        step("Both PDFs are saved and right") {
            ready()
            val pages = words(lease)
            require(pages.size == 26 && pages[2].contains("page 1") && pages[3].contains("page 5") && pages[0].contains("page 1") && pages[4].contains("page 3")) { pages.map { it.lines().first() }.toString() }
            PDDocument.load(lease).use { require(it.getPage(2).annotations.size == 8) { "The marks did not come along: ${it.getPage(2).annotations.size}" } }
            val stamp = tab.marks(tab.content.pages[0]).first { it.kind == MarkKind.STAMP }.extent.middle
            desk.turn(tab, setOf(tab.content.pages[0].id), 1)
            val wanted = tab.content.pages[0].toShown(stamp)
            desk.drop(tab, setOf(tab.content.pages[11].id))
            desk.save(tab).join()
            until("the saved page") { tab.source!!.isRead(0) }
            val now = tab.marks(tab.content.pages[0]).first { it.kind == MarkKind.STAMP }.extent.middle
            require(kotlin.math.hypot(now.x - wanted.x, now.y - wanted.y) < 1f) { "The stamp is at $now and not $wanted" }
            require(words(survey).map { it.filter { c -> c != '\n' && c != '\r' }.substringAfter("page ").takeWhile(Char::isDigit) } == listOf("1", "3", "2", "4", "5", "6", "7", "8", "9", "10", "11")) { words(survey).map { it.lines().first() }.toString() }
        }
        desk.store.change { it.copy(theme = Theme.DARK) }
        photo("pages-dark", 1500)
        size(1280, 800)
        desk.store.change { it.copy(theme = Theme.LIGHT) }
        desk.beside = null
        step("Take pages out into a new PDF") {
            saveTo = File(files, "Two pages.pdf")
            desk.extract(tab, tab.content.pages.take(2).map { it.id }.toSet()).join()
            require(words(saveTo!!).size == 2)
        }
        tab.mode = Mode.READ

        step("Print window") {
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_P)
            until("the window") { desk.ask is Ask.Print }
        }
        photo("print", 1500)
        press(KeyEvent.VK_ESCAPE)
        desk.ask = null

        step("A locked PDF asks for its password, and does not keep it") {
            val locked = File(files, "Locked.pdf")
            Samples.letter(locked)
            PDDocument.load(locked).use { it.protect(org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "sesame", org.apache.pdfbox.pdmodel.encryption.AccessPermission())); it.save(File(files, "x.pdf")) }
            java.nio.file.Files.move(File(files, "x.pdf").toPath(), locked.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            desk.open(locked)
            until("the question") { desk.ask is Ask.Password }
            type("wrong"); press(KeyEvent.VK_ENTER)
            until("the second question") { (desk.ask as? Ask.Password)?.wrong == true }
            photo("password", 300)
            type("sesame"); press(KeyEvent.VK_ENTER)
            until("the file") { desk.tab?.name == "Locked.pdf" }
            delay(1000)
            require(File(folder, "data").walkTopDown().filter { it.isFile && it.name != "running" }.none { it.readBytes().toString(Charsets.ISO_8859_1).contains("sesame") }) { "The password is on the disk" }
        }
        step("Closing with changes asks") {
            val open = desk.tab!!
            open.add(open.content.pages[0], folix.doc.Mark(MarkKind.LINE, Desk.RED, 2f, listOf(Spot(10f, 10f), Spot(90f, 90f))))
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_W)
            until("the question") { desk.ask is Ask.Choice }
            photo("question-close", 400)
            press(KeyEvent.VK_ESCAPE)
            until("staying") { desk.ask == null }
            require(open in desk.tabs)
            open.undo()
            desk.close(open).join()
            require(open !in desk.tabs)
        }
        step("What was not saved comes back") {
            val open = desk.tabs.first { it.name == lease.name }
            desk.show(open)
            open.mode = Mode.READ
            open.add(open.content.pages[1], folix.doc.Mark(MarkKind.LINE, Desk.RED, 2f, listOf(Spot(10f, 10f), Spot(90f, 90f)), id = "came-back"))
            desk.rescue(open)
            until("a rescue file") { desk.store.recovery.listFiles().orEmpty().any { it.extension == "json" } }
            delay(300)
            // As if the app had stopped here.
            val next = Desk(desk.store)
            val job = next.recover()
            until("the question") { next.ask is Ask.Choice }
            (next.ask as Ask.Choice).answer.complete(0 to false)
            job.join()
            val back = next.tabs.single()
            require(back.isChanged && back.marks(back.content.pages[1]).any { it.id == "came-back" })
            back.sources().forEach { it.release() }
            open.undo()
        }
        step("Word file to PDF") {
            val word = File(files, "Workshop notes.docx").also(Samples::word)
            desk.open(word).join()
            until("the PDF", 60) { desk.tab?.name == "Workshop notes.pdf" }
        }
        photo("word", 1200)

        desk.store.settings.recents.forEachIndexed { i, recent -> desk.store.remember(recent.file) { it.copy(page = if (i % 2 == 0) minOf(3, it.pages - 2).coerceAtLeast(0) else 1.coerceAtMost(it.pages - 2).coerceAtLeast(0), pinned = i == 0) } }
        desk.show(null)
        photo("home", 2500)
        size(1900, 1000)
        photo("home-large", 1200)
        desk.store.change { it.copy(theme = Theme.DARK) }
        size(1280, 800)
        photo("home-dark", 1000)
        desk.settingsOpen = true
        photo("settings-dark", 500)
        desk.settingsOpen = false
        step("A 1,200 page PDF") {
            val large = File(files, "Large.pdf")
            Samples.long(large, 1200, 200)
            desk.open(large).join()
            val open = desk.tab!!
            val start = System.nanoTime()
            open.go(900)
            until("page 901") { open.page == 900 && open.wanted == null }
            desk.search(open, "page 1187")
            until("the word", 60) { open.search?.hits?.isNotEmpty() == true }
            say(true, "Going to page 901 and finding a word on page 1187 took ${(System.nanoTime() - start) / 1_000_000} ms")
            open.add(open.content.pages[1186], folix.doc.Mark(MarkKind.LINE, Desk.RED, 2f, listOf(Spot(10f, 10f), Spot(90f, 90f))))
            val save = System.nanoTime()
            desk.save(open).join()
            require(!open.isChanged)
            say(true, "Saving ${large.length() / 1_000_000} MB took ${(System.nanoTime() - save) / 1_000_000} ms")
        }
        photo("large", 1200)
        step("Closing everything") { require(desk.closeAll()); require(desk.tabs.isEmpty()); File(files, "Large.pdf").delete() }
        println("DONE")
        report.appendLine("DONE")
        File(folder, "report.txt").writeText(report.toString())
    }

}
