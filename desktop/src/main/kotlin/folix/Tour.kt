package folix

import androidx.compose.ui.awt.ComposeWindow
import folix.desk.*
import folix.doc.MarkKind
import folix.doc.PageTint
import folix.doc.Spot
import kotlinx.coroutines.async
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
            if (AppFiles.isWindows) report.appendLine("        In front: ${FullWindow.inFront()}, with all of Folix's active: ${window.isActive}, menus open: ${desk.menus}, list of tabs open: ${desk.tabsOpen}")
            e.stackTrace.take(5).forEach { report.appendLine("        at $it") }
            photo("problem-${name.take(20).replace(' ', '-')}")
            // A question that nobody answers would stop all that comes after it.
            when (val ask = desk.ask) { is Ask.Password -> ask.answer.complete(null); is Ask.Choice -> ask.answer.complete(null); else -> Unit }
        }
    }

    private suspend fun photo(name: String, wait: Long = 900) {
        delay(wait)
        val at = window.locationOnScreen
        ImageIO.write(robot.createScreenCapture(Rectangle(at.x, at.y, window.width, window.height)), "png", File(folder, "$name.png"))
    }

    private suspend fun until(what: String, seconds: Int = 20, good: () -> Boolean) {
        repeat(seconds * 50) { if (good()) return; delay(20) }
        error("Waited for: $what. ${desk.message ?: ""} ${desk.ask?.let { "Asking: ${it::class.simpleName}" } ?: ""} ${desk.busy?.let { "Busy: $it" } ?: ""}")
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
            override suspend fun saveAny(title: String, folder: File?, name: String) = saveTo
            override suspend fun folder(title: String): File? = null
        }
        desk.store.change { it.copy(outFolder = File(folder, "made").apply { deleteRecursively(); mkdirs() }.path) }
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
        say(true, "The window was there ${java.lang.management.ManagementFactory.getRuntimeMXBean().uptime / 1000.0} s after the start, with the made-up files made in between")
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
            until("a rescue file") { desk.store.recovery.listFiles().orEmpty().any { it.extension == "json" && runCatching { String(Vault.opened(it.readBytes())) }.getOrDefault("").contains("Ask Sam") } }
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
            // The field has to have the keyboard first.
            until("the keyboard in the field") { desk.fieldFocused }; delay(250)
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

        tools(survey, lease)
        more(survey, lease)
        latest(survey, lease)
        desk.store.settings.recents.forEachIndexed { i, recent -> desk.store.remember(recent.file) { it.copy(page = if (i % 2 == 0) minOf(3, it.pages - 2).coerceAtLeast(0) else 1.coerceAtMost(it.pages - 2).coerceAtLeast(0), pinned = i == 0) } }
        desk.show(null)
        photo("home", 2500)
        size(1900, 1000)
        photo("home-large", 1200)
        desk.store.change { it.copy(theme = Theme.DARK) }
        size(1280, 800)
        photo("home-dark", 1000)
        desk.settingsOpen = true
        folix.ui.SettingsPart.entries.forEach { part -> desk.settingsPart = part; photo("settings-${part.name.lowercase()}-dark", 500) }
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

    private suspend fun easier(survey: File) {
        step("Found by what one wants, kept at the top") {
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            desk.store.change { it.copy(favourites = emptyList(), usedTools = emptyList(), refused = emptyMap(), suggests = true, recents = it.recents.map { one -> one.copy(settled = false) }) }
            desk.open(survey).join(); ready()
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_K); delay(300)
            require(desk.toolsOpen && desk.fieldFocused) { "The field is not ready to type in" }
            type("make smaller"); delay(300)
            photo("find-tool", 300)
            press(KeyEvent.VK_ENTER)
            until("Compress") { desk.toolTab?.tool == Tool.COMPRESS }
            ready(); desk.close(desk.toolTab!!).join()
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_K); delay(400)
            require(desk.store.settings.usedTools == listOf("COMPRESS")) { desk.store.settings.usedTools.toString() }
            val line = heard().filter { it.second.startsWith("Crop") }.minByOrNull { it.third.y } ?: error("No Crop: ${heard().map { it.second }}")
            robot.mouseMove(line.third.x + 30, line.third.y + line.third.height / 2); delay(300)
            pressNamed("Keep Crop at the top")
            require(desk.store.settings.favourites == listOf("CROP"))
            photo("favourites", 400)
            press(KeyEvent.VK_ESCAPE); delay(200)
            desk.toolsOpen = false
            press(KeyEvent.VK_F1); delay(300)
            require(desk.ask == Ask.Keys)
            photo("keys", 500)
            press(KeyEvent.VK_ESCAPE); delay(300)
            require(desk.ask == null) { "Escape does not close the shortcuts" }
        }
        step("A bar at chosen words, and a look back") {
            desk.store.change { it.copy(layout = Layout.SCROLL, zoom = 1f, twoPages = false) }
            val t = desk.tab!!; t.mode = Mode.READ; t.go(1); delay(700)
            suspend fun choose(words: String) {
                val text = t.content.pages[1].source!!.text(1)
                val start = text.text.indexOf(words); require(start >= 0) { "No “$words” in ${text.text.take(300)}" }
                val a = text.box(start); val b = text.box(start + words.length - 1)
                pull(listOf(spot(t, 1, Spot(a.left + 1, a.middle.y)), spot(t, 1, Spot(b.right - 1, b.middle.y)))); delay(400)
            }
            val words = t.content.pages[1].source!!.text(1).text.split(Regex("[\\r\\n]+")).first { it.length in 12..60 }
            choose(words)
            photo("chosen-bar", 400)
            pressNamed("Highlight")
            require(t.marks(t.content.pages[1]).count { it.kind == MarkKind.HIGHLIGHT } == 1 && t.chosen == null)
            delay(300)
            require(heard().none { it.second == "Redact" }) { "The bar is still there" }
            // Held, the mark is gone. Let go, it is back.
            val eye = heard().first { it.second.startsWith("Original") }.third
            robot.mouseMove(eye.x + eye.width / 2, eye.y + eye.height / 2); delay(150)
            photo("look-now", 300)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); delay(150)
            require(desk.looksBack) { "Holding does nothing" }
            require(t.original(1)!!.let { (page, marks) -> page.index == 1 && marks.isEmpty() })
            photo("look-back", 900)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); delay(200)
            require(!desk.looksBack) { "It does not let go" }
            choose(words)
            pressNamed("Redact")
            until("the boxes") { desk.toolTab?.let { it.tool == Tool.REDACT && it.boxes[1]?.isNotEmpty() == true } == true }
            require(desk.toolTab!!.page == 1)
            photo("chosen-redact", 1200)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_S)
            until("the redaction", 60) { desk.toolTab == null && t.done.size == 1 }
            until("the page") { t.content.pages[1].source?.text(1) != null }
            require(words !in t.content.pages[1].source!!.text(1).text) { "The words are still there" }
            require(words in t.original(1)!!.first.let { it.source!!.text(it.index) }.text)
            t.undo(); t.undo(); delay(200)
            require(!t.isChanged)
        }
        step("Suggestions that fit, until one says no") {
            val scan = File(files, "Just a scan.pdf")
            PDDocument().use { doc ->
                repeat(2) { n ->
                    val picture = java.awt.image.BufferedImage(620, 877, java.awt.image.BufferedImage.TYPE_INT_RGB).also { it.createGraphics().run { color = java.awt.Color(250, 248, 240); fillRect(0, 0, 620, 877); color = java.awt.Color.BLACK; font = font.deriveFont(26f); drawString("Scanned sheet ${n + 1}", 80, 120); dispose() } }
                    val page = org.apache.pdfbox.pdmodel.PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4).also(doc::addPage)
                    org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page).use { it.drawImage(org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, picture), 0f, 0f, 595f, 842f) }
                }
                doc.save(scan)
            }
            require(desk.tab!!.idea == null) { "Nothing should be suggested for ordinary text" }
            desk.open(scan).join()
            val t = desk.tab!!
            until("the suggestion") { t.idea == Idea.SCAN }
            photo("suggestion", 600)
            pressNamed("Not for this PDF")
            require(t.idea == null && desk.store.recent(scan)?.settled == true)
            desk.closeNow(t); desk.open(scan).join(); delay(1300)
            require(desk.tab!!.idea == null) { "It came back" }
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
        }
    }

    /** Runs a tool with Ctrl S and waits for what comes out. */
    private suspend fun done(tool: ToolTab, seconds: Int = 60): Outcome {
        delay(200)
        press(KeyEvent.VK_CONTROL, KeyEvent.VK_S)
        until("${tool.tool.title} to finish. Missing: ${tool.missing}", seconds) { tool.outcome != null && !tool.isBusy }
        return tool.outcome!!.also { outcome -> require(outcome.problems.isEmpty()) { outcome.problems.toString() } }
    }

    /** A tool that makes new files. Changing the open PDF has steps of its own. */
    private suspend fun open(tool: Tool, vararg files: File): ToolTab {
        val single = tool.done != null && !tool.many
        val opened = if (!single) desk.tools.start(tool, files = files.toList()) else (desk.tools.open.firstOrNull { it.tool == tool && it.apart } ?: desk.tools.start(tool).also { it.apart = true }).also { desk.showTool(it); desk.tools.add(it, files.toList()) }
        ready(); until("the files") { opened.items.size == files.size }
        return opened
    }

    /** What a screen reader finds in the window: the role, the name, and where it is. */
    private fun heard(): List<Triple<String, String, Rectangle>> {
        val found = mutableListOf<Triple<String, String, Rectangle>>()
        fun walk(what: javax.accessibility.Accessible, depth: Int) {
            val context = what.accessibleContext ?: return
            val states = context.accessibleStateSet
            val place = context.accessibleComponent?.let { part -> runCatching { Rectangle(part.locationOnScreen, part.size) }.getOrNull() } ?: Rectangle()
            if (states?.contains(javax.accessibility.AccessibleState.FOCUSABLE) == true || context.accessibleAction != null) found += Triple(context.accessibleRole?.toString().orEmpty(), listOfNotNull(context.accessibleName, context.accessibleDescription).firstOrNull { it.isNotBlank() }.orEmpty(), place)
            if (depth < 60) for (i in 0 until context.accessibleChildrenCount) context.getAccessibleChild(i)?.let { walk(it, depth + 1) }
        }
        walk(window, 0)
        return found
    }

    /** Presses what has this name, as a screen reader knows it. */
    private suspend fun pressNamed(name: String, right: Boolean = false) {
        val button = if (right) InputEvent.BUTTON3_DOWN_MASK else InputEvent.BUTTON1_DOWN_MASK
        val at = heard().firstOrNull { it.second.startsWith(name) }?.third ?: error("There is no $name. There is: ${heard().map { it.second }.filter { it.isNotBlank() }}")
        robot.mouseMove(at.x + at.width / 2, at.y + at.height / 2); delay(120)
        robot.mousePress(button); delay(40); robot.mouseRelease(button); delay(400)
    }

    private suspend fun drag(from: Pair<Float, Float>, to: Pair<Float, Float>) {
        move(from.first, from.second); delay(120)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); delay(60)
        for (i in 1..8) { move(from.first + (to.first - from.first) * i / 8, from.second + (to.second - from.second) * i / 8); delay(25) }
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); delay(200)
    }

    private suspend fun answer(which: Int) { until("the question") { desk.ask is Ask.Choice }; delay(150); (desk.ask as Ask.Choice).answer.complete(which to false); delay(150) }

    /** What came with 0.5. */
    private suspend fun latest(survey: File, lease: File) {
        val hills = File(files, "Hills.jpg")
        val gate = File(files, "Gate.jpg")
        step("A new tab, and a file that opens in its place") {
            while (desk.tools.open.isNotEmpty()) desk.tools.close(desk.tools.open.last())
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            desk.open(survey).join()
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_T)
            require(desk.front == Desk.NewTab && desk.isHome && desk.row.size == 2)
            photo("home-tab", 700)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_T)
            require(desk.row.size == 2) { "There is a second empty tab" }
            desk.open(lease).join()
            require(desk.newTab == null && desk.row.map { (it as Tab).name } == listOf(survey.name, lease.name)) { desk.row.toString() }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_T)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_W)
            require(desk.newTab == null && desk.tab?.name == lease.name) { "In front: ${desk.front}" }
        }
        step("Home is as it was left") {
            val folder = File(files, "Many").apply { mkdirs() }
            repeat(130) { n -> lease.copyTo(File(folder, "Bill ${n + 100}.pdf"), true).setLastModified(1_700_000_000_000 + n * 60_000L) }
            desk.store.change { it.copy(folders = it.folders + folder.path) }
            val look = desk.homeLook
            suspend fun to(index: Int, offset: Int = 0) = kotlinx.coroutines.withTimeout(5000) {
                // What was found last has to be on the screen first.
                delay(300)
                look.list.scrollToItem(index, offset)
                require(look.list.firstVisibleItemIndex == index) { "Sent to $index, went to ${look.list.firstVisibleItemIndex}" }
            }
            suspend fun leaveAndReturn(at: Int) {
                delay(300)
                val shelf = look.shelf; val words = look.words; val before = look.list.firstVisibleItemIndex to look.list.firstVisibleItemScrollOffset
                val shown = look.list.layoutInfo.visibleItemsInfo.map { look.entries[it.index].file }
                desk.open(look.entries[at].file).join()
                require(!desk.isHome)
                delay(300)
                desk.show(null)
                repeat(15) {
                    delay(50)
                    require(look.list.firstVisibleItemIndex to look.list.firstVisibleItemScrollOffset == before) { "It was at $before and is at ${look.list.firstVisibleItemIndex}" }
                }
                require(look.shelf == shelf && look.words == words)
                val now = look.list.layoutInfo.visibleItemsInfo.map { look.entries[it.index].file }
                // An opened file can go to the top. Those above it move down then, those below it stay.
                val below = at - before.first + 1
                require(now.drop(below) == shown.drop(below) && shown.size > below) { "Shown: $now, before: $shown" }
            }
            desk.show(null)
            look.show(folix.ui.Shelf.Folder(folder.path))
            until("the folder") { look.complete && look.entries.size == 130 }
            to(90, 7)
            leaveAndReturn(92)
            leaveAndReturn(90)
            photo("home-folder", 500)
            look.search("bill 1")
            until("the search") { look.complete && look.foundFor?.second == "bill 1" && look.entries.size == 100 }
            require(look.list.firstVisibleItemIndex == 0) { "Another list has to begin at its top" }
            // With the wheel, over the list.
            move(600 * desk.density, 400 * desk.density); delay(100)
            repeat(12) { robot.mouseWheel(3); delay(40) }
            delay(400)
            require(look.list.firstVisibleItemIndex > 5) { "The wheel does not turn the list, it is at ${look.list.firstVisibleItemIndex}" }
            to(60)
            leaveAndReturn(61)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_T)
            require(desk.newTabLook.shelf == folix.ui.Shelf.Recents && desk.newTabLook.words.isEmpty()) { "A new tab has to start afresh" }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_W)
            // The list of what was opened: the first one shown goes to the top, and must not take the view with it.
            desk.store.change { it.copy(recents = it.recents + (0 until 60).map { n -> folix.desk.Recent(File(folder, "Bill ${n + 130}.pdf").path, opened = System.currentTimeMillis() - 1000 + n, pages = 24, size = lease.length()) }) }
            desk.show(null)
            look.search(""); look.show(folix.ui.Shelf.Recents)
            until("the recent files") { look.complete && look.foundFor == folix.ui.Shelf.Recents to "" && look.entries.size > 60 }
            to(30)
            leaveAndReturn(30)
            leaveAndReturn(32)
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            desk.store.change { it.copy(folders = it.folders - folder.path, recents = it.recents.filter { recent -> !recent.path.startsWith(folder.path) }) }
            folder.deleteRecursively()
        }
        val dressed = File(files, "Dressed.pdf")
        suspend fun typeName(name: String) { until("the question") { desk.ask is Ask.Name }; delay(200); type(name) }
        suspend fun answer(button: Int?) { until("the question") { desk.ask is Ask.Choice }; (desk.ask as Ask.Choice).answer.complete(button?.let { it to false }); delay(100) }
        step("Contents list, attached files, marks as text") {
            while (desk.tools.open.isNotEmpty()) desk.tools.close(desk.tools.open.last())
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            PDDocument.load(lease).use { document ->
                fun file(name: String, bytes: ByteArray) = org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification().apply {
                    file = name; fileUnicode = name; embeddedFile = org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile(document, bytes.inputStream()).apply { size = bytes.size }
                }
                document.documentCatalog.names = org.apache.pdfbox.pdmodel.PDDocumentNameDictionary(document.documentCatalog).apply {
                    embeddedFiles = org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode().apply { names = mapOf("a" to file("Orchard plan.pdf", File(files, "Orchard plan.pdf").readBytes()), "b" to file("setup.exe", byteArrayOf(77, 90)), "c" to file("Water levels.csv", "a;b".toByteArray())) }
                }
                document.save(dressed)
            }
            desk.open(dressed).join()
            val tab = desk.tab!!
            until("the files in it") { tab.attached.size == 3 && tab.lines.size == 4 }
            desk.store.change { it.copy(sidebar = true) }
            tab.go(8); delay(400)
            // Contents is the second heading of the sidebar.
            click(90 * desk.density to (if (desk.tabsInTitle) 40 else 40) * desk.density + (52 + 8 + 17) * desk.density)
            photo("contents", 500)
            desk.addLine(tab)
            typeName("Garden")
            photo("contents-name", 300)
            press(KeyEvent.VK_ENTER)
            until("the new line") { tab.lines.map { it.title }.getOrNull(2) == "Garden" }
            desk.renameLine(tab, 0)
            typeName("Home"); press(KeyEvent.VK_ENTER)
            until("the other name") { tab.lines[0].title == "Home" }
            desk.removeLine(tab, 4)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z)
            require(tab.lines.size == 5) { "Undo did not bring the line back" }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Y)
            require(tab.lines.size == 4)
            // Marks as text.
            tab.add(tab.content.pages[3], folix.doc.Mark(MarkKind.HIGHLIGHT, 0xFFEE00, boxes = Tab.lines(tab.content.pages[3], tab.content.pages[3].source!!.text(3).text.indexOf("page").let { it until it + 4 })))
            val notes = File(files, "notes.txt")
            saveTo = notes
            desk.saveNotes(tab).join()
            require("Page 4" in notes.readText() && "- Highlight: page" in notes.readText()) { notes.readText() }
            desk.store.change { it.copy(replaceQuietly = true) }
            desk.save(tab).join()
            until("the saved contents") { desk.busy == null && !tab.isChanged && tab.chapters.map { it.title } == listOf("Home", "2. Rent and costs", "Garden", "3. Repairs") }
            PDDocument.load(dressed).use { require(it.documentCatalog.documentOutline.children().first().title == "Home") }
            until("the files again") { tab.attached.size == 3 }
            photo("contents-saved", 300)
            // Files: a PDF opens here, a program is only offered to be saved, and the rest comes out whole.
            desk.openAttached(tab, tab.attached.first { it.name == "setup.exe" })
            photo("attached-program", 500)
            answer(null)
            val out = File(files, "levels.csv")
            saveTo = out
            desk.saveAttached(tab, tab.attached.first { it.name.endsWith(".csv") }).join()
            require(out.readText() == "a;b")
            if (AppFiles.isWindows) require("ZoneId=3" in AppFiles.beside(out, "Zone.Identifier").orEmpty()) { "Windows would not know where it came from" }
            desk.openAttached(tab, tab.attached.first { it.name == "Orchard plan.pdf" }).join()
            until("the PDF from inside") { desk.tab?.name == "Orchard plan.pdf" && desk.busy == null }
            require(desk.store.settings.recents.none { "attached-" in it.path }) { "A copy of ours is in the list" }
            desk.closeNow(desk.tab!!)
        }
        step("Rename, Recycle Bin") {
            val tab = desk.tabs.single()
            tab.go(5); delay(300)
            desk.rename(dressed)
            typeName("Lease agreement")
            require((desk.ask as Ask.Name).problem("Lease agreement") != null && (desk.ask as Ask.Name).problem("a/b") != null && (desk.ask as Ask.Name).problem("CON") != null) { "A name that is taken or impossible has to be refused" }
            press(KeyEvent.VK_ENTER)
            require(desk.ask is Ask.Name) { "It went on with a name that is taken" }
            photo("rename-taken", 200)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_A)
            type("Dressed up"); press(KeyEvent.VK_ENTER)
            val now = File(files, "Dressed up.pdf")
            until("the new name") { now.exists() && !dressed.exists() && tab.name == now.name && desk.busy == null }
            require(tab.file == now.absoluteFile && tab.page == 5 && desk.store.recent(now) != null && desk.store.recent(dressed) == null)
            // It goes on as before under its new name.
            desk.turn(tab, setOf(tab.content.pages[0].id), 1)
            desk.save(tab).join()
            until("saving under the new name") { desk.busy == null && !tab.isChanged }
            // Only the case of a letter.
            desk.rename(now); typeName("dressed Up"); press(KeyEvent.VK_ENTER)
            until("small letters") { files.list().orEmpty().any { it == "dressed Up.pdf" } && desk.busy == null }
            val last = File(files, "dressed Up.pdf")
            if (!AppFiles.isWindows) desk.bin = { file -> file.renameTo(File(folder, "bin.pdf")) }
            desk.throwAway(last)
            photo("bin", 500)
            answer(null)
            require(last.exists() && desk.tabs.size == 1)
            desk.throwAway(last)
            answer(0)
            until("the bin") { !last.exists() && desk.tabs.isEmpty() && desk.busy == null }
            require(desk.store.recent(last) == null)
        }
        step("The tabs of last time") {
            val three = listOf(survey, lease, File(files, "Orchard plan.pdf"))
            three.forEach { desk.open(it).join() }
            desk.show(desk.tabs[1])
            desk.rememberSession()
            require(desk.closeAll() && desk.store.settings.session == three.map { it.absolutePath } && desk.store.settings.sessionFront == lease.absolutePath) { "${desk.store.settings.session}" }
            desk.lastSession = desk.store.settings.session
            desk.show(null)
            photo("session", 700)
            desk.openLastSession().join()
            until("all three") { desk.tabs.size == 3 && desk.tab?.file == lease.absoluteFile || desk.tabs.size == 3 && desk.busy == null }
            require(desk.lastSession.isEmpty())
        }
        step("Full screen") {
            desk.show(desk.tabs[0]); delay(500)
            val before = java.awt.Rectangle(window.bounds)
            press(KeyEvent.VK_F11)
            delay(1500)
            val screen = window.graphicsConfiguration.bounds
            photo("full", 200)
            require(desk.full && window.width >= screen.width && window.height >= screen.height) { "${window.bounds} on $screen" }
            val page = desk.tab!!.page
            press(KeyEvent.VK_PAGE_DOWN); delay(500)
            require(desk.tab!!.page > page) { "The keyboard does not turn the pages" }
            press(KeyEvent.VK_ESCAPE); delay(1200)
            require(!desk.full && kotlin.math.abs(window.width - before.width) < 3 && kotlin.math.abs(window.height - before.height) < 3) { "${window.bounds} was $before" }
            photo("full-back", 300)
            if (AppFiles.isWindows) {
                window.extendedState = java.awt.Frame.MAXIMIZED_BOTH; delay(1200)
                val large = java.awt.Rectangle(window.bounds)
                press(KeyEvent.VK_F11); delay(1200)
                require(desk.full && window.height >= screen.height) { "${window.bounds} on $screen" }
                press(KeyEvent.VK_F11); delay(1200)
                photo("full-large", 200)
                require(!desk.full && window.extendedState == java.awt.Frame.MAXIMIZED_BOTH && kotlin.math.abs(window.height - large.height) < 3) { "${window.bounds} was $large, state ${window.extendedState}" }
                window.extendedState = java.awt.Frame.NORMAL; delay(1200)
                require(kotlin.math.abs(window.width - before.width) < 3) { "${window.bounds} was $before" }
            }
        }
        step("Several tools, one PDF, one save") {
            while (desk.tools.open.isNotEmpty()) { desk.tools.open.last().outcome = Outcome(emptyList(), emptyList()); desk.tools.close(desk.tools.open.last()) }
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            // Left by another test.
            desk.store.recovery.listFiles().orEmpty().forEach { it.delete() }
            val file = File(files, "Rent paper.pdf").also(Samples::trial)
            val first = file.readBytes()
            desk.open(survey).join()
            // A tool for one PDF opens it in a tab and works on it there.
            val redact = desk.tools.start(Tool.REDACT, files = listOf(file))
            ready(); until("the PDF") { redact.items.size == 1 && redact.applies }
            val tab = desk.tabs.last()
            require(tab.file == file && redact.on === tab && desk.toolTab === redact)
            desk.open(lease).join()
            require(desk.row == listOf<Any>(desk.tabs[0], tab, redact, desk.tabs[2])) { "The tool is not next to its PDF: ${desk.row}" }
            desk.showTool(redact)
            redact.boxes = mapOf(0 to listOf(folix.edit.PageBox(0.05f, 0.06f, 0.95f, 0.14f)))
            photo("apply-redact", 900)
            suspend fun apply(tool: ToolTab) {
                delay(150); press(KeyEvent.VK_CONTROL, KeyEvent.VK_S)
                until("${tool.tool.title} to be applied. Missing: ${tool.missing}", 60) { tool !in desk.tools.open || tool.outcome != null }
                require(tool.outcome == null) { tool.outcome!!.problems.toString() }
                require(desk.tab === tab && desk.toolTab == null && tab.isChanged)
            }
            apply(redact)
            suspend fun use(tool: Tool): ToolTab = desk.tools.start(tool, tab).also { opened -> ready(); until("the PDF in ${tool.title}") { opened.items.size == 1 }; require(opened.applies) }
            val unmark = use(Tool.UNMARK)
            until("what repeats", 60) { unmark.finding != null }
            unmark.marks = unmark.finding!!.items.filter { "PaperMill" in it.title || "example.com" in it.title }.map { it.key }.toSet()
            apply(unmark)
            // By hand in between, as always.
            tab.add(tab.content.pages[2], folix.doc.Mark(MarkKind.LINE, Desk.RED, 2f, listOf(Spot(100f, 100f), Spot(400f, 100f)), id = "between"))
            val water = use(Tool.WATERMARK)
            water.water = WaterSettings(text = "FOR ADA")
            apply(water)
            require(tab.done.map { it.first } == listOf("Redacted", "Watermark removed", "Watermark added")) { tab.done.toString() }
            require(tab.marks(tab.content.pages[2]).any { it.id == "between" }) { "What was drawn in between is gone" }
            require(file.readBytes().contentEquals(first)) { "The file was changed before saving" }
            tab.go(0); photo("applied", 1200)
            pressNamed("3 changes"); photo("applied-list", 500); press(KeyEvent.VK_ESCAPE); delay(200)
            // Back over two tools, and forth again.
            val now = tab.content
            tab.backTo(tab.done[1].second)
            require(tab.done.size == 1 && tab.canRedo)
            repeat(3) { tab.redo() }
            require(tab.content === now)
            // As if the app had stopped here.
            desk.rescue(tab)
            until("a rescue file") { desk.store.recovery.listFiles().orEmpty().any { it.extension == "json" } }
            delay(400)
            val next = Desk(desk.store)
            val job = next.recover()
            until("the question") { next.ask is Ask.Choice }
            (next.ask as Ask.Choice).answer.complete(0 to false); job.join()
            val back = next.tabs.single()
            require(back.file == file && back.done.size == 3 && back.isChanged && back.content.pages.size == 6) { "${back.file} ${back.done}" }
            back.sources().forEach { it.release() }
            val quiet = desk.store.settings.replaceQuietly
            // One save, into the file itself.
            desk.store.change { it.copy(replaceQuietly = true) }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_S)
            until("saving", 30) { !tab.isChanged && desk.busy == null }
            desk.store.change { it.copy(replaceQuietly = quiet) }
            val said = words(file)
            require(said.size == 6 && "XXXX" in said[0] && said.none { "PaperMill" in it || "example.com" in it } && said.all { it.filter { c -> !c.isWhitespace() }.contains("FORADA") && "Riverside survey" in it || it === said[0] }) { said.joinToString("\n--\n") { it.take(300) } }
            require(tab.done.isEmpty() && tab.file == file)
            // Marks are read in the background.
            until("what was drawn in between") { tab.marks(tab.content.pages[2]).any { it.id == "between" } }
            until("the versions in between to go") { desk.copies.listFiles().orEmpty().none { it.name.startsWith("step-") } }
            // Undoing a tool that made more pages, and closing without applying.
            val halve = use(Tool.HALVE)
            halve.cuts = mapOf(1 to folix.tools.Halving())
            apply(halve)
            require(tab.content.pages.size == 7)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z); delay(200)
            require(tab.content.pages.size == 6 && !tab.isChanged)
            val edges = use(Tool.EDGES)
            photo("apply-edges", 1200)
            desk.close(edges).join()
            require(desk.tab === tab && !tab.isChanged)
            // Locking, and using what is locked then.
            val lock = use(Tool.LOCK); lock.password = "garden"; lock.again = "garden"
            apply(lock)
            val grey = use(Tool.GREY)
            delay(150); press(KeyEvent.VK_CONTROL, KeyEvent.VK_S); answer(0)
            until("the greys", 60) { grey !in desk.tools.open }
            desk.store.change { it.copy(replaceQuietly = true) }
            desk.save(tab).join()
            desk.store.change { it.copy(replaceQuietly = quiet) }
            require(!tab.isChanged && runCatching { words(file) }.isFailure && words(file, "garden").size == 6) { "It is not locked" }
            for (one in desk.tabs.toList()) require(desk.closeNow(one))
        }
        easier(survey)
        step("Next to the original, folders for pieces") {
            while (desk.tools.open.isNotEmpty()) desk.tools.close(desk.tools.open.last())
            val before = desk.store.settings
            desk.store.change { it.copy(outFolder = "", outBeside = null) }
            val home = File(files, "home").apply { deleteRecursively(); mkdirs() }
            val own = File(home, "Report.pdf"); lease.copyTo(own)
            val tool = desk.tools.startNew(Tool.SPLIT, listOf(own))
            until("the file") { tool.items.size == 1 && desk.busy == null }
            tool.cut = folix.desk.CutKind.EVERY; tool.every = 10
            photo("beside", 500)
            desk.tools.run(tool)!!.join()
            val pieces = File(home, "Report, split")
            require(tool.outcome!!.problems.isEmpty() && pieces.isDirectory && pieces.listFiles()!!.size == 3) { "${home.walk().toList()} ${tool.outcome?.problems}" }
            tool.outcome = null
            desk.tools.run(tool)!!.join()
            require(File(home, "Report, split (2)").isDirectory) { "${home.walk().toList()}" }
            desk.tools.close(tool)
            val grey = desk.tools.startNew(Tool.GREY, listOf(own))
            until("the file") { grey.items.size == 1 && desk.busy == null }
            photo("grey", 900)
            desk.tools.run(grey)!!.join()
            require(File(home, "Report, black and white.pdf").exists()) { "${home.list()!!.toList()}" }
            desk.tools.close(grey)
            desk.store.change { it.copy(outFolder = before.outFolder, outBeside = before.outBeside) }
        }
        step("Straighten a scan, TIFF, halves") {
            // Two crooked sheets on a dark lid, as a TIFF with two pages.
            val tiff = File(files, "Office scan.tif")
            Samples.crooked(tiff)
            val tool = open(Tool.STRAIGHT, tiff)
            until("both pages looked at") { tool.found.size == 2 }
            require(tool.found.values.all { it != null && it.hasEdges } && kotlin.math.abs(tool.found[0]!!.degrees - 3f) < 0.3f) { "${tool.found.toMap()}" }
            photo("straight", 1200)
            // A corner can be pulled.
            val (left, top, wide) = tool.sheet!!
            val was = tool.cornersOf(0).topLeft
            val high = wide * tool.items[0].source!!.sizes[0].let { it.height / it.width }
            drag(left + was.x * wide to top + was.y * high, left + was.x * wide + 40 to top + was.y * high + 30)
            until("the corner") { tool.byHand[0]?.topLeft?.let { it.x > was.x + 0.02f } == true }
            photo("straight-pulled", 900)
            tool.byHand.clear()
            desk.tools.run(tool)!!.join()
            val made = tool.outcome!!.made.single().file
            require(made.name == "Office scan, straight.pdf") { made.name }
            PDDocument.load(made).use { require(it.numberOfPages == 2 && it.getPage(0).mediaBox.width < 560) { "${it.getPage(0).mediaBox}" } }
            photo("straight-done", 400)
            desk.tools.close(tool)
            val book = File(files, "Book.pdf")
            Samples.book(book)
            val halve = open(Tool.HALVE, book)
            until("the folds") { halve.cuts.size == 3 && halve.items[0].share == null }
            require(0 !in halve.cuts && halve.cuts.values.all { it.at in 0.47f..0.55f }) { "${halve.cuts}" }
            photo("halve", 700)
            halve.sheet!!.let { (x, y, w) -> val at = halve.cuts[halve.page]!!.at; drag(x + at * w to y + 60 * desk.density, x + at * w + 30 to y + 60 * desk.density) }
            until("the line") { halve.cuts[halve.page]!!.at > 0.52f }
            desk.tools.run(halve)!!.join()
            PDDocument.load(halve.outcome!!.made.single().file).use { require(it.numberOfPages == 7) { "${it.numberOfPages} pages" } }
            desk.tools.close(halve)
            // A picture in this kind can be worked on like others.
            desk.open(listOf(tiff))
            until("the pictures") { desk.toolTab?.items?.size == 2 && desk.busy == null }
            require(desk.toolTab!!.items[1].name == "Office scan, page 2.tif") { desk.toolTab!!.items[1].name }
            photo("tiff", 500)
            desk.tools.close(desk.toolTab!!)
        }
        step("Compare, poster") {
            val old = File(files, "Contract 2025.pdf"); val new = File(files, "Contract 2026.pdf")
            Samples.contract(old, false); Samples.contract(new, true)
            val tool = desk.tools.startNew(Tool.COMPARE, listOf(old, new))
            until("the comparison") { tool.comparison != null }
            require(tool.comparison!!.changes.size == 5) { tool.comparison!!.changes.joinToString("\n") { "${it.kind} ${it.before} -> ${it.after}" } }
            photo("compare", 900)
            tool.change = 3
            photo("compare-next", 1200)
            desk.tools.run(tool)!!.join()
            require(tool.outcome!!.made.single().file.name == "Contract 2026, compared.pdf") { "${tool.outcome!!.made} ${tool.outcome!!.problems}" }
            desk.tools.close(tool)
            val poster = desk.tools.startNew(Tool.STUDIO, listOf(lease))
            until("the file") { poster.items.size == 1 && desk.busy == null }
            poster.studio = poster.studio.copy(mode = folix.tools.studio.ImpositionToolMode.POSTER, posterColumns = 2, posterPage = 0, showCropMarks = true)
            until("the sheets") { poster.sheets == 4 }
            photo("poster", 900)
            desk.tools.close(poster)
        }
        step("Signs and menu on the thumbnails") {
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            val own = File(files, "Signs.pdf"); survey.copyTo(own, true)
            desk.open(own).join()
            val tab = desk.tab!!
            desk.store.change { it.copy(sidebar = true) }
            tab.go(0)
            val page = tab.content.pages[1]
            tab.add(page, folix.doc.Mark(MarkKind.HIGHLIGHT, 0x7CE36B, boxes = listOf(folix.doc.Box(70f, 90f, 300f, 110f))))
            tab.add(page, folix.doc.Mark(MarkKind.NOTE, 0xFFEE00, box = folix.doc.Box(300f, 200f, 320f, 220f), text = "Look"))
            desk.bookmark(tab, 0)
            photo("signs", 900)
            pressNamed("Go to page 2, highlights, note", right = true)
            photo("signs-menu", 500)
            pressNamed("Turn right")
            until("the turned page") { tab.content.pages[1].turn == 1 }
            val count = tab.content.pages.size
            pressNamed("Go to page 1, bookmark", right = true)
            delay(300); pressNamed("Delete this page")
            until("one less") { tab.content.pages.size == count - 1 }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z)
            until("all again") { tab.content.pages.size == count }
            desk.copyPage(tab, tab.content.pages[1], 1).join()
            val copied = java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as List<*>
            require((copied.single() as File).name == "Signs, page 2.pdf") { "$copied" }
            while (tab.canUndo) tab.undo()
            desk.closeNow(tab)
            listOf(survey, lease, File(files, "Orchard plan.pdf")).forEach { desk.open(it).join() }
        }
        step("Forty tabs, and a title bar to hold") {
            while (desk.tools.open.isNotEmpty()) desk.tools.close(desk.tools.open.last())
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            val folder = File(files, "Crowd").apply { mkdirs() }
            val all = (1..40).map { n -> lease.copyTo(File(folder, "Bill ${n + 100} of the year.pdf"), true) }
            all.forEach { desk.open(it).join() }
            delay(700)
            val d = desk.density
            val y = 22 * d
            fun name() = desk.tab?.name.orEmpty().removePrefix("Bill ").take(3)
            suspend fun at(x: Float) = click(x to y)
            suspend fun leftmost(): String { at((52 + 26 + 40) * d); delay(400); return name() }
            suspend fun slideTo(x: Float) { move(x, y); delay(80); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); delay(5500); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); delay(200) }
            photo("tabs-40", 300)
            val free = window.contentPane.width * d - desk.stripEnd
            require(free >= (if (AppFiles.isWindows && desk.tabsInTitle) 79 + 120 else 79) * d) { "Only $free dots are left to hold the window by" }
            require(name() == "140")
            // The arrows: held to the start, then two clicks, then held to the end.
            slideTo(65 * d)
            require(leftmost() == "101") { "First after sliding left: ${name()}" }
            repeat(2) { at(desk.stripEnd - 77 * d); delay(700) }
            val later = leftmost()
            require(later.toInt() in 103..106) { "After two clicks: $later" }
            slideTo(desk.stripEnd - 77 * d)
            at(desk.stripEnd - (90 + 60) * d)
            require(name() == "140") { "Last after sliding right: ${name()}" }
            // Places by number.
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_3)
            require(name() == "103")
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_9)
            require(name() == "140")
            // The list.
            at(desk.stripEnd - 16 * d)
            require(desk.tabsOpen)
            photo("tabs-list", 500)
            type("117")
            photo("tabs-list-found", 300)
            press(KeyEvent.VK_ENTER)
            require(!desk.tabsOpen && name() == "117") { "Found: ${name()}" }
            delay(600)
            // Closing and opening again, at its page and in its place.
            desk.tab!!.go(6); delay(300)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_W)
            until("one less") { desk.tabs.size == 39 }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT, KeyEvent.VK_T)
            until("it is back") { desk.tabs.size == 40 && name() == "117" }
            require(desk.row.indexOf(desk.tab!!) == 16 && desk.tab!!.page == 6) { "At ${desk.row.indexOf(desk.tab!!)}, page ${desk.tab!!.page}" }
            // The menu of the right button on the first tab: close the others, then one of them back.
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_1); delay(600)
            click((52 + 26 + 60) * d to y, InputEvent.BUTTON3_DOWN_MASK)
            photo("tabs-menu", 400)
            // Its items are 32 high, the card has an edge of 6 and hangs 4 below the tab.
            click((52 + 26 + 60) * d to (40 + 4 + 6 + 32 + 16) * d)
            until("only one is left") { desk.tabs.size == 1 }
            require(name() == "101" && desk.lastClosed?.file?.name?.contains("140") == true)
            click((52 + 60) * d to y, InputEvent.BUTTON3_DOWN_MASK)
            photo("tabs-reopen", 400)
            click((52 + 60) * d to (40 + 4 + 6 + 3 * 32 + 11 + 16) * d)
            until("the last one is back") { desk.tabs.size == 2 && name() == "140" }
            // What was not saved is asked about, and staying keeps it and all after it.
            repeat(2) { desk.reopen()?.join() }
            desk.front(desk.row[1]); desk.turn(desk.tab!!, setOf(desk.tab!!.content.pages[0].id), 1)
            val before = desk.row
            desk.close(before.drop(1), before[0])
            until("the question") { desk.ask is Ask.Choice }
            (desk.ask as Ask.Choice).answer.complete(null)
            delay(400)
            require(desk.row == before) { "Closed although the person wanted to stay" }
            desk.close(before.drop(1), before[0])
            until("the question") { desk.ask is Ask.Choice }
            (desk.ask as Ask.Choice).answer.complete(1 to false)
            until("only the first") { desk.row.size == 1 }
            // By hand: the empty part of the bar moves the window. Only with our own title bar.
            if (desk.tabsInTitle) {
                val from = window.location
                robot.mouseMove(window.x + 500, window.y + 20); delay(200)
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); delay(100)
                for (i in 1..10) { robot.mouseMove(window.x.coerceAtMost(from.x) + 500 + i * 4, from.y + 20 + i * 3); delay(30) }
                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); delay(400)
                say(true, "Held by the bar, the window went from ${from.x}, ${from.y} to ${window.x}, ${window.y}")
                window.location = from
                delay(700)
                // Two clicks there make it as large as the screen, and two more bring it back.
                suspend fun twice() { robot.mouseMove(window.x + (desk.stripEnd / desk.density).toInt() + 40, window.y + 22); delay(250); repeat(2) { robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); delay(40); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); delay(90) }; delay(1100) }
                val wide = window.width
                twice()
                photo("twice", 100)
                require(window.extendedState == java.awt.Frame.MAXIMIZED_BOTH) { "Two clicks on the bar did not make the window large: ${window.bounds}, state ${window.extendedState}" }
                twice()
                require(window.extendedState == java.awt.Frame.NORMAL && kotlin.math.abs(window.width - wide) < 3) { "Two more clicks did not bring it back: ${window.bounds}, state ${window.extendedState}" }
            }
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            desk.store.change { it.copy(recents = it.recents.filter { recent -> !recent.path.startsWith(folder.path) }) }
            folder.deleteRecursively()
        }
        step("Opening pictures and a web page") {
            desk.open(listOf(hills))
            ready()
            val one = desk.toolTab!!
            until("the picture") { one.items.size == 1 }
            require(one.tool == Tool.PICTURE && one.title == hills.name)
            photo("tool-picture", 1200)
            desk.tools.turnInto(one, Tool.PICTURE_COMPRESS)
            until("compressing") { desk.toolTab?.tool == Tool.PICTURE_COMPRESS && desk.toolTab!!.items.size == 1 }
            desk.open(listOf(hills, gate))
            answer(0)
            until("one PDF of two") { desk.toolTab?.tool == Tool.MERGE && desk.toolTab!!.items.size == 2 }
            require(words(done(desk.toolTab!!).made.single().file).size == 2)
            val page = File(files, "Garden.html").apply { writeText("<h1>Beans</h1>") }
            desk.open(listOf(page))
            until("the web page") { desk.toolTab?.tool == Tool.WEB && "Beans" in desk.toolTab!!.html }
            File(files, "Old letter.doc").apply { writeText("old") }.let { desk.open(it).join() }
            require("docx" in desk.message.orEmpty()) { "It says: ${desk.message}" }
        }
        step("A header in another font and colour") {
            val tool = open(Tool.EDGES, lease)
            tool.clean = false
            tool.edges = EdgeSettings(texts = mapOf("TOP_LEFT" to "Orchard notes"), size = 16f, font = "app:FolixF27", bold = true, color = 0x7A2E8F)
            photo("tool-edges-font", 1500)
            // To the end of the settings, on every screen.
            window.locationOnScreen.let { robot.mouseMove(it.x + window.width - 160, it.y + 200) }
            repeat(4) { robot.mouseWheel(3); delay(60) }
            delay(400)
            heard().first { it.second.startsWith("Font, ") }.third.let { at -> repeat(3) { if (heard().first { it.second.startsWith("Font, ") }.third.y < window.locationOnScreen.y + 110) { robot.mouseWheel(-1); delay(200) } }; at }
            pressNamed("Font, ")
            require(heard().any { it.second == "Search fonts" }) { "The fonts did not open" }
            photo("choose-font", 1500)
            press(KeyEvent.VK_ESCAPE)
            pressNamed("Other colours")
            require(heard().any { it.second.startsWith("Code, like") }) { "The colours did not open" }
            photo("choose-colour", 700)
            press(KeyEvent.VK_ESCAPE)
            tool.edges = tool.edges.copy(color = 0x0B7285)
            val made = done(tool).made.single().file
            PDDocument.load(made).use { document ->
                val form = document.getPage(0).resources.let { all -> all.xObjectNames.map(all::getXObject) }.filterIsInstance<org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject>().last()
                val font = form.resources.let { it.getFont(it.fontNames.first()) }
                require(font.isEmbedded && "F27" in font.name.replace(" ", "")) { font.name }
            }
            require("Orchard notes" in words(made).first())
        }
        step("Words over two pages") {
            desk.store.change { it.copy(layout = Layout.SCROLL, zoom = 1f, twoPages = false) }
            desk.open(lease).join()
            val tab = desk.tab!!
            tab.mode = Mode.READ
            tab.go(5)
            until("page 6") { tab.wanted == null }
            delay(700)
            // Until the end of this page and the beginning of the next are in the middle.
            val scale = tab.places.getValue(tab.content.pages[5].id).third
            tab.list.dispatchRawDelta(tab.content.pages[5].size.height * scale - tab.list.layoutInfo.viewportSize.height * 0.55f)
            delay(600)
            fun middle(page: Int, line: Int): Spot { val text = tab.content.pages[page].source!!.text(page); val at = text.text.withIndex().filter { it.value == '\n' }.let { if (line >= 0) it[line].index else it[it.size + line].index }; return text.box(at + 2).let { Spot(it.left + 1, it.middle.y) } }
            pull(listOf(spot(tab, 5, middle(5, -3)), spot(tab, 6, middle(6, 1))))
            val chosen = tab.chosen!!
            require(chosen.end == tab.content.pages[6].id && chosen.page == tab.content.pages[5].id) { chosen.toString() }
            require(tab.text(chosen).lines().drop(1).any { it.startsWith("Riverside survey, page") }) { tab.text(chosen) }
            photo("two-pages", 500)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_H)
            require(tab.marks(tab.content.pages[5]).size == 1 && tab.marks(tab.content.pages[6]).size == 1)
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z)
            require(!tab.isChanged) { "One step back is not enough" }
        }
        step("Work in a tool comes back after a crash") {
            val tool = open(Tool.EDIT, File(files, "Orchard plan.pdf"))
            until("the page") { tool.edit != null }
            val line = tool.edit!!.lines(0).first { "14 March" in it.text }
            tool.edit!!.change(folix.tools.EditSession.Step(0, listOf(folix.edit.LineChange(line.number, line.text, line.text.replace("14 March", "9 June"))), emptyList(), null))
            tool.edits++
            fun kept() = desk.store.recovery.listFiles().orEmpty().filter { it.extension == "tool" }
            until("a rescue file") { kept().isNotEmpty() }
            val copy = kept().single().readBytes()
            if (Vault.canSeal) require("9 June" !in String(copy, Charsets.ISO_8859_1)) { "Anybody can read it" }
            val closing = desk.close(tool)
            answer(1)
            closing.join()
            until("nothing kept") { kept().isEmpty() }
            for (tab in desk.tabs.toList()) desk.closeNow(tab)
            // Left by another test.
            desk.store.recovery.listFiles().orEmpty().forEach { it.delete() }
            File(desk.store.recovery.apply { mkdirs() }, "crashed.tool").writeBytes(copy)
            val job = desk.recover()
            until("the question") { desk.ask is Ask.Choice }
            photo("recover", 500)
            answer(0)
            job.join()
            val back = desk.toolTab!!
            require(back.tool == Tool.EDIT && back.edit!!.lines(0).any { "9 June" in it.text } && back.isDirty)
            require("9 June" in words(done(back).made.single().file).single())
        }
        step("Everything has a name for screen readers") {
            suspend fun nameless(where: String) { delay(700); heard().let { all -> require(all.size > 8) { "$where: only ${all.size} things are heard" }; all.filter { it.second.isBlank() && it.third.width > 0 && it.first !in listOf("root pane", "layered pane", "panel") }.let { bad -> require(bad.isEmpty()) { "$where: ${bad.size} of ${all.size} have no name: ${bad.take(6)}" } } } }
            desk.show(null); nameless("Home")
            desk.settingsOpen = true; folix.ui.SettingsPart.entries.forEach { desk.settingsPart = it; nameless("Settings, ${it.title}"); photo("settings-${it.name.lowercase()}", 300) }; desk.settingsPart = folix.ui.SettingsPart.LOOK; desk.settingsOpen = false
            desk.open(lease).join(); desk.tab!!.mode = Mode.ANNOTATE; nameless("Annotate")
            desk.tab!!.mode = Mode.PAGES; nameless("Pages")
            desk.tab!!.mode = Mode.READ
            for (tool in desk.tools.open.toList()) { desk.showTool(tool); nameless(tool.title) }
        }
        step("Larger letters") {
            desk.store.change { it.copy(letters = 1.3f) }
            desk.show(null)
            photo("letters-home", 900)
            desk.showTool(desk.tools.open.first { it.tool == Tool.EDGES })
            photo("letters-tool", 900)
            desk.store.change { it.copy(letters = 1f) }
        }
        if (AppFiles.isWindows) step("The window for files that Windows has") {
            val own = folix.ui.WindowsChooser(window, desk)
            val first = desk.scope.async { own.open("Open", Desk.KINDS, true) }
            delay(3500)
            screen("dialog-open")
            press(KeyEvent.VK_ESCAPE)
            require(kotlinx.coroutines.withTimeout(15_000) { first.await() } == null)
            suspend fun name(text: String) { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null); press(KeyEvent.VK_CONTROL, KeyEvent.VK_V); delay(300); press(KeyEvent.VK_ENTER) }
            val second = desk.scope.async { own.open("Open", Desk.KINDS, true) }
            delay(2500)
            name(survey.path)
            require(kotlinx.coroutines.withTimeout(15_000) { second.await() } == listOf(survey))
            val third = desk.scope.async { own.save("Save a copy", files, "Noted.pdf") }
            delay(2500)
            screen("dialog-save")
            press(KeyEvent.VK_ENTER)
            require(kotlinx.coroutines.withTimeout(15_000) { third.await() } == File(files, "Noted.pdf"))
            val fourth = desk.scope.async { own.folder("Add a folder") }
            delay(2500)
            press(KeyEvent.VK_ESCAPE)
            require(kotlinx.coroutines.withTimeout(15_000) { fourth.await() } == null)
        }
    }

    /** All of the screen: Windows' own windows may reach out of ours. */
    private fun screen(name: String) { val at = window.locationOnScreen; ImageIO.write(robot.createScreenCapture(Rectangle(at.x, at.y, window.width, window.height)), "png", File(folder, "$name.png")) }

    private suspend fun tools(survey: File, lease: File) {
        val photo = File(files, "Hills.jpg").apply { writeBytes(Samples.noise(java.util.Random(3), 500)) }
        val photos = File(files, "Gate.jpg").apply { writeBytes(Samples.noise(java.util.Random(9), 300)) }
        val originals = listOf(survey, lease, photo).associateWith { it.readBytes().contentHashCode() }
        desk.tools.start(Tool.MERGE)
        photo("tool-empty")
        step("Merge PDFs and a picture, in another order") {
            val merge = open(Tool.MERGE, lease, photo, survey)
            photo("tool-merge", 1500)
            // Pulls the last file to the top of the list.
            pull(listOf(100f * desk.density to 304f * desk.density, 100f * desk.density to 120f * desk.density))
            require(merge.items.map { it.name } == listOf(survey.name, lease.name, photo.name)) { "${merge.items.map { it.name }}" }
            val made = done(merge).made.single().file
            val pages = words(made)
            require(pages.size == words(survey).size + words(lease).size + 1 && pages.last().isEmpty()) { "${pages.size} pages" }
            PDDocument.load(made).use { require(it.documentCatalog.documentOutline.children().count() == 4) { "The contents did not come along" } }
            photo("tool-done", 600)
        }
        step("Split at chapters") {
            val split = open(Tool.SPLIT, lease)
            split.cut = CutKind.CHAPTERS
            photo("tool-split", 1200)
            val made = done(split).made
            require(made.size == 4 && made[1].file.name == "Lease agreement, 2. Rent and costs.pdf") { made.map { it.file.name }.toString() }
            require(made.sumOf { words(it.file).size } == words(lease).size)
        }
        step("Compress, seeing the real result first") {
            val compress = open(Tool.COMPRESS, survey, photoPdf())
            until("the sizes", 90) { compress.items.all { it.ready != null } }
            photo("tool-compress", 1500)
            val expected = compress.items.map { it.ready!!.size }
            val made = done(compress).made
            require(made.map { it.file.length() } == expected) { "${made.map { it.file.length() }} and not $expected" }
            require(made[0].file.length() < survey.length() * 0.8 && words(made[0].file) == words(survey)) { "${survey.length()} to ${made[0].file.length()}" }
        }
        size(1900, 1000)
        desk.store.change { it.copy(theme = Theme.DARK) }
        desk.toolTab!!.outcome = null
        photo("tool-compress-large-dark", 1500)
        size(1280, 800)
        desk.store.change { it.copy(theme = Theme.LIGHT) }
        step("Watermark on every page but the first") {
            val water = open(Tool.WATERMARK, survey)
            water.water = water.water.copy(text = "DRAFT", color = 0xB3261E)
            water.which = Pages.NOT_FIRST
            water.page = 2
            photo("tool-watermark", 1500)
            val pages = words(done(water).made.single().file)
            require("DRAFT" !in pages[0] && "DRAFT" in pages[2]) { "Not where it should be" }
        }
        step("Header and footer, typed") {
            val edges = open(Tool.EDGES, lease)
            edges.edges = EdgeSettings(mapOf("BOTTOM_CENTER" to "Page [page] of [pages]", "TOP_LEFT" to "[chapter]", "TOP_RIGHT" to "[date]"), line = true)
            edges.page = 7
            photo("tool-edges", 1500)
            val count = words(lease).size
            val made = done(edges).made.single().file
            require("Page 8 of $count" in words(made)[7] && "2. Rent and costs" in words(made)[7]) { words(made)[7].takeLast(120) }
        }
        step("Lock, typing the password twice") {
            val lock = open(Tool.LOCK, survey)
            delay(300)
            // The first field of the settings.
            val right = window.contentPane.width * desk.density
            click(right - 160f * desk.density to 137f * desk.density)
            type("sesame")
            press(KeyEvent.VK_TAB)
            type("sesame")
            require(lock.password == "sesame" && lock.again == "sesame") { "${lock.password.length} and ${lock.again.length} letters" }
            photo("tool-lock", 500)
            val made = done(lock).made.single().file
            require(runCatching { Pdfium.open(made).close() }.exceptionOrNull() is WrongPasswordException && words(made, "sesame") == words(survey))
            require(lock.password.isEmpty()) { "The password is still there" }
            val unlock = desk.tools.start(Tool.UNLOCK, files = listOf(made))
            until("the question") { desk.ask is Ask.Password }
            // The field has to have the keyboard first.
            until("the keyboard in the field") { desk.fieldFocused }; delay(250)
            type("sesame"); press(KeyEvent.VK_ENTER)
            until("the file") { unlock.items.size == 1 }
            require(words(done(unlock).made.single().file) == words(survey))
        }
        step("Crop, pulling the frame") {
            val crop = open(Tool.CROP, lease)
            until("the page") { crop.sheet != null && crop.crop != null }
            delay(700)
            val (x, y, wide) = crop.sheet!!
            val high = wide * 842 / 595
            pull(listOf(x + wide * 0.95f to y + high * 0.95f, x + wide * 0.75f to y + high * 0.6f))
            photo("tool-crop", 500)
            val frame = crop.crop!!.frame(0)
            require(kotlin.math.abs(frame.right - 0.25f) < 0.03f && kotlin.math.abs(frame.bottom - 0.4f) < 0.03f) { "$frame" }
            val made = done(crop).made.single().file
            Pdfium.open(made).use { require(kotlin.math.abs(it.size(3).width - 595 * 0.7f) < 15) { "${it.size(3)}" } }
        }
        step("Sign, drawing with the mouse") {
            val sign = open(Tool.SIGN, lease)
            delay(600)
            val right = window.contentPane.width * desk.density
            click(right - 275f * desk.density to 138f * desk.density)
            delay(500)
            val middle = window.contentPane.width * desk.density / 2 to (window.contentPane.height / 2 + 20) * desk.density
            pull(listOf(-150f to -30f, -110f to -70f, -90f to -20f, -50f to -65f, -30f to -25f, 40f to -45f, 140f to -50f).map { (dx, dy) -> middle.first + dx * desk.density to middle.second + dy * desk.density })
            photo("tool-sign-pad", 400)
            press(KeyEvent.VK_ENTER)
            until("the signature") { sign.signature != null }
            sign.signer = "Ada Example"
            sign.withDate = true
            delay(400)
            val (x, y, wide) = sign.sheet!!
            pull(listOf(x + wide * 0.7f to y + wide * 1.18f, x + wide * 0.3f to y + wide * 1.0f))
            photo("tool-sign", 500)
            require(sign.place.across < 0.4f) { "${sign.place}" }
            Pdfium.open(done(sign).made.single().file).use { require("Ada Example" in it.words(0) && today() in it.words(0) && "Ada" !in it.words(1)) { it.words(0).takeLast(200) } }
        }
        step("Fill in a form, going on with Tab") {
            val file = File(files, "Club form.pdf").also(Samples::form)
            desk.open(file).join()
            photo("read-form", 1000)
            val form = desk.tools.start(Tool.FORM, desk.tab)
            ready()
            require(form.applies)
            form.apart = true
            until("the form") { form.form != null && form.sheet != null }
            delay(900)
            val (x, y, wide) = form.sheet!!
            val scale = wide / 595.28f
            click(x + 300 * scale to y + (842 - 681) * scale)
            type("Ada Example"); press(KeyEvent.VK_TAB)
            type("Mill Lane 4"); press(KeyEvent.VK_TAB)
            require(form.field == 2) { "At field ${form.field}" }
            click(x + 300 * scale to y + (842 - 609) * scale)
            photo("tool-form-list", 400)
            press(KeyEvent.VK_ESCAPE)
            form.values["day"] = "Saturday"
            // On a small screen it has to come into view first.
            form.field = 4
            delay(700)
            form.sheet!!.let { (x, y, _) -> click(x + 80 * scale to y + (842 - 445) * scale) }
            photo("tool-form", 500)
            require(form.filled == mapOf("name" to "Ada Example", "street" to "Mill Lane 4", "day" to "Saturday", "tools" to "on")) { "${form.filled}" }
            val made = done(form).made.single().file
            val again = folix.tools.Forms.open(folix.tools.Input(made), File(files, "blank.pdf"))
            require(again.values["name"] == "Ada Example" && again.values["day"] == "Saturday" && again.values["tools"] == "on") { "${again.values}" }
            desk.open(made).join()
            photo("read-form-filled", 1000)
        }
        step("Pictures: smaller, another kind, and nothing hidden") {
            val small = open(Tool.PICTURE_COMPRESS, photo, photos)
            small.kind = folix.tools.PictureKind.WEBP
            small.quality = 50
            until("the pictures", 60) { small.items.all { it.ready?.how == small.pictureJob } }
            photo("tool-pictures", 1200)
            val made = done(small).made
            require(made.all { it.file.extension == "webp" && it.file.length() < it.from!! / 2 }) { made.map { "${it.from} to ${it.file.length()}" }.toString() }
            val resize = open(Tool.PICTURE_RESIZE, photo)
            resize.width = "800"; resize.height = "600"
            until("the picture", 60) { resize.items.single().ready?.how == resize.pictureJob }
            photo("tool-resize", 900)
            ImageIO.read(done(resize).made.single().file).let { require(it.width <= 800 && it.height == 600) { "${it.width} x ${it.height}" } }
        }
        step("The originals are as they were, and closing works") {
            originals.forEach { (file, before) -> require(file.readBytes().contentHashCode() == before) { "${file.name} has changed" } }
            require(File(folder, "made").walkTopDown().none { it.name.startsWith(".folix") }) { "Something was left behind" }
            while (desk.tools.open.isNotEmpty()) { desk.showTool(desk.tools.open.last()); val count = desk.tools.open.size; press(KeyEvent.VK_CONTROL, KeyEvent.VK_W); until("one tool less") { desk.tools.open.size < count } }
        }
    }

    private fun photoPdf() = File(files, "Photo pages.pdf").also { target -> PDDocument().use { document -> repeat(2) { folix.tools.Images.addPage(document, File(files, "Hills.jpg")) }; document.save(target) } }

    private suspend fun more(survey: File, lease: File) {
        val letter = File(files, "Orchard plan.pdf")
        val originals = listOf(survey, lease, letter).associateWith { it.readBytes().contentHashCode() }
        /** A share of the page, in the window. */
        fun ToolTab.at(x: Float, y: Float, shape: Float) = sheet!!.let { (left, top, wide) -> left + x * wide to top + y * wide / shape }
        val a4 = 595.28f / 841.89f
        step("Edit text, clicking into the line and typing") {
            val tool = open(Tool.EDIT, letter)
            until("the page") { tool.sheet != null && tool.edit != null }
            delay(1500)
            val line = tool.edit!!.lines(0).first { "14 March" in it.text }
            val spot = line.spots[line.text.indexOf("14") + 2]
            click(tool.at(spot.x + 0.001f, spot.y - 0.006f, a4))
            until("the field") { tool.typing != null }
            delay(400)
            press(KeyEvent.VK_BACK_SPACE); press(KeyEvent.VK_BACK_SPACE)
            type("28")
            until("the PDF's own letters") { tool.typing?.live?.words?.text?.contains("28 March") == true }
            photo("tool-edit", 300)
            press(KeyEvent.VK_ENTER)
            until("the change") { tool.edits == 1 && tool.typing == null }
            // Over two words, which are then written over.
            delay(500)
            val other = tool.edit!!.lines(0).first { "upper field" in it.text }
            val from = other.spots[other.text.indexOf("upper")]; val to = other.spots[other.text.indexOf("upper") + 11]
            pull(listOf(tool.at(from.x + 0.001f, from.y - 0.006f, a4), tool.at(to.x, to.y - 0.006f, a4)))
            until("the field") { tool.typing != null }
            delay(300)
            type("lower garden")
            press(KeyEvent.VK_ENTER)
            until("the change") { tool.edits == 2 && tool.typing == null }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Z)
            until("undoing") { tool.edits == 3 }
            press(KeyEvent.VK_CONTROL, KeyEvent.VK_Y)
            until("redoing") { tool.edits == 4 }
            photo("tool-edit-after", 900)
            val text = words(done(tool).made.single().file).single()
            require("on 28 March" in text && "of the lower garden to" in text && "14 March" !in text && "upper" !in text) { text }
        }
        step("Redact, with a box and with found words") {
            val tool = open(Tool.REDACT, lease)
            until("the page") { tool.sheet != null }
            delay(800)
            pull(listOf(tool.at(0.08f, 0.115f, a4), tool.at(0.92f, 0.145f, a4)))
            require(tool.boxes[0]?.size == 1) { "${tool.boxes}" }
            tool.find = "Riverside survey, page 4"
            delay(900)
            click(window.contentPane.width * desk.density - 215f * desk.density to 225f * desk.density)
            until("the found words") { tool.boxes.keys.size == 2 }
            photo("tool-redact", 900)
            val gone = words(lease)
            val made = words(done(tool).made.single().file)
            require("XXXX" in made[0] && gone[0].lines()[1].take(20) !in made[0]) { made[0].take(200) }
            require(made.count { "page 4" in it } < gone.count { "page 4" in it })
        }
        step("Remove a watermark that is on each page many times") {
            val file = File(files, "Trial version.pdf").also(Samples::trial)
            val tool = open(Tool.UNMARK, file)
            until("what repeats", 60) { tool.finding != null }
            val mark = tool.finding!!.items.first()
            require("PaperMill" in mark.title && mark.most == 8 && mark.pages.size == 6) { "${mark.title} ${mark.most}" }
            delay(1200)
            photo("tool-unmark-found", 200)
            // One by its tick, the other by clicking it on the page.
            tool.marks += mark.key
            val line = desk.tools.marksOn(tool.items.single(), tool.page).first { "example.com" in it.title }.places.getValue(0).first()
            tool.page = tool.page
            delay(1500)
            robot.mouseWheel(0)
            val at = tool.at((line.left + line.right) / 2, (line.top + line.bottom) / 2, a4)
            if (at.second < window.contentPane.height * desk.density - 60 * desk.density) click(at) else tool.marks += desk.tools.marksOn(tool.items.single(), tool.page).first { "example.com" in it.title }.key
            until("two marks") { tool.marks.size == 2 }
            photo("tool-unmark", 1500)
            val made = words(done(tool).made.single().file)
            require(made.size == 6 && made.none { "PaperMill" in it || "example.com" in it } && made.all { "Riverside survey" in it }) { made[0] }
        }
        step("Make a scan searchable") {
            val scan = File(files, "Bridge scan.pdf").also(Samples::scan)
            val tool = open(Tool.OCR, scan)
            photo("tool-ocr", 900)
            val made = done(tool).made.single().file
            require("Photographs were taken every ten metres" in words(made).single()) { words(made).single() }
        }
        step("Text and pictures out of a PDF") {
            val text = open(Tool.TEXT, letter)
            text.headings = true
            photo("tool-text", 1200)
            val made = done(text).made.single().file
            require(made.extension == "md" && made.readText().startsWith("# Orchard plan")) { made.readText().take(80) }
            val images = open(Tool.IMAGES, letter)
            images.kind = folix.tools.PictureKind.PNG
            photo("tool-images", 900)
            require(ImageIO.read(done(images).made.single().file).width == 1240)
        }
        step("Print studio: a booklet") {
            val tool = open(Tool.STUDIO, lease)
            tool.studio = tool.studio.copy(mode = folix.tools.studio.ImpositionToolMode.BOOKLET, showPageNumbers = true)
            until("the sheets") { tool.sheets == 14 }
            photo("tool-studio", 1500)
            val made = words(done(tool).made.single().file)
            require(made.size == 14) { "${made.size}" }
            tool.outcome = null
            tool.studio = folix.tools.studio.ImpositionConfig(gridCols = 2, gridRows = 2, showCropMarks = false)
            photo("tool-studio-grid", 1500)
        }
        step("Web page from HTML") {
            if (WordToPdf.browser == null) { say(true, "NOT TESTED: there is no browser engine here"); return@step }
            val tool = desk.tools.start(Tool.WEB)
            tool.fromHtml = true
            tool.html = "<h1 style='color:#1B3FE0'>Garden work</h1><p>Two days in <b>spring</b>.</p>"
            tool.name = "Garden"
            photo("tool-web", 600)
            require("Two days in spring" in words(done(tool).made.single().file).single())
        }
        step("Repair, flatten, invert, details") {
            val broken = File(files, "Broken.pdf").apply { writeBytes(lease.readBytes().let { it.copyOfRange(0, it.size - 3000) }) }
            require(words(done(open(Tool.REPAIR, broken)).made.single().file).size == words(lease).size)
            require("Ada Example" in words(done(open(Tool.FLATTEN, File(folder, "made/Club form, filled in.pdf"))).made.single().file).single())
            val invert = open(Tool.INVERT, survey)
            invert.page = 2
            photo("tool-invert", 1500)
            require(words(done(invert).made.single().file) == words(survey))
            val details = open(Tool.DETAILS, lease)
            until("the details") { details.facts.isNotEmpty() }
            details.about = details.about.copy(title = "Lease", author = "Ada Example")
            photo("tool-details", 600)
            PDDocument.load(done(details).made.single().file).use { require(it.documentInformation.title == "Lease") }
            done(open(Tool.CLEAN, lease))
        }
        step("The originals are still as they were") {
            originals.forEach { (file, before) -> require(file.readBytes().contentHashCode() == before) { "${file.name} has changed" } }
            while (desk.tools.open.isNotEmpty()) { desk.showTool(desk.tools.open.last()); val count = desk.tools.open.size; press(KeyEvent.VK_CONTROL, KeyEvent.VK_W); until("one tool less") { desk.tools.open.size < count } }
        }
    }
}
