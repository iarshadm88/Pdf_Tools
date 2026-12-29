package folix

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.KeyEvent
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    fun after(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    after("--self-test")?.let { folder ->
        exitProcess(if (SelfTest(File(folder), after("--pages")?.toInt() ?: 1200, after("--picture-kb")?.toInt() ?: 1200).run()) 0 else 1)
    }
    window(args.lastOrNull()?.takeIf { it.endsWith(".pdf", true) }?.let(::File), after("--pictures")?.let(::File), after("--stress")?.let(::File))
}

/**
 * With [pictures], the window goes through its views, keeps a picture of the screen for each, and closes.
 * With [stress], it opens, changes and leaves files as fast as it can. Both write down how it went.
 */
private fun window(first: File?, pictures: File?, stress: File?) = application {
    val reader = androidx.compose.runtime.remember { Reader() }
    val state = rememberWindowState(size = DpSize(1180.dp, 740.dp), position = WindowPosition(40.dp, 20.dp))
    val icon = androidx.compose.runtime.remember { BitmapPainter(ImageIO.read(Reader::class.java.getResource("/folix.png")).toComposeImageBitmap()) }
    Window(onCloseRequest = { reader.close(); exitApplication() }, state = state, title = reader.name?.let { "$it - Folix" } ?: "Folix", icon = icon, onPreviewKeyEvent = reader::key) {
        ReaderWindow(reader, window)
        LaunchedEffect(Unit) {
            first?.let { reader.open(it) }
            if (stress != null) stress(reader, first, stress)
            if (pictures == null) return@LaunchedEffect
            pictures.mkdirs()
            val report = StringBuilder()
            fun say(good: Boolean, text: String) { report.appendLine((if (good) "OK    " else "WRONG ") + text); println(report.lines().dropLast(1).last()) }
            window.toFront()
            val robot = Robot()
            suspend fun keep(name: String) {
                delay(2500)
                val at = window.locationOnScreen
                ImageIO.write(robot.createScreenCapture(Rectangle(at.x, at.y, window.width, window.height)), "png", File(pictures, "$name.png"))
            }
            fun press(key: Int) { robot.keyPress(key); robot.delay(60); robot.keyRelease(key) }
            keep("window-scrolling")
            reader.fit = true
            keep("window-fit-page")
            val before = reader.page
            listOf(KeyEvent.VK_RIGHT, KeyEvent.VK_DOWN, KeyEvent.VK_RIGHT, KeyEvent.VK_LEFT).forEach { press(it); delay(250) }
            keep("window-fit-page-after-keys")
            say(reader.page == before + 2, "Arrow keys turn pages: from ${before + 1} to ${reader.page + 1}, keyboard: ${window.isFocused}")
            reader.dark = true
            keep("window-fit-page-dark")
            reader.fit = false
            keep("window-scrolling-dark")
            reader.dark = false
            val letter = File(pictures, "letter.pdf").also(Samples::letter)
            reader.open(letter)
            keep("window-letter")
            reader.editing = true
            reader.pick(0, 0.3f, 1 - 693f / 842)
            keep("window-edit")
            val line = reader.changing
            say(line != null, "The line was found: ${line?.old}")
            if (line != null) reader.change(line.old.replace("14 March", "2 October"))
            keep("window-edited")
            reader.readPage()
            delay(3000)
            keep("window-read")
            say("2 October" in reader.readText.orEmpty(), "The page was read after the change")
            File(pictures, "report.txt").writeText(report.toString())
            reader.close()
            exitApplication()
        }
    }
}

private suspend fun stress(reader: Reader, large: File?, folder: File): Nothing {
    folder.mkdirs()
    val random = java.util.Random(5)
    suspend fun settle() { while (reader.busy != null) delay(1) }
    val outcome = try {
        val letter = File(folder, "letter.pdf").also(Samples::letter)
        settle()
        repeat(150) { round ->
            reader.fit = random.nextBoolean()
            reader.editing = true
            reader.open(letter)
            settle()
            delay(random.nextInt(60).toLong())
            reader.pick(0, 0.3f, 1 - 693f / 842)
            settle()
            delay(random.nextInt(60).toLong())
            val line = reader.changing ?: error("Round $round: ${reader.message}")
            reader.change(line.old.replace("14 March", "$round October"))
            settle()
            if (!reader.changed) error("Round $round: ${reader.message}")
            if (large != null && random.nextInt(4) == 0) {
                reader.open(large)
                settle()
                reader.turn(random.nextInt(1000))
                delay(random.nextInt(40).toLong())
            }
        }
        "OK    150 changes in a hurry"
    } catch (e: Exception) { "WRONG $e" }
    File(folder, "report.txt").writeText(outcome + "\n")
    println(outcome)
    exitProcess(if (outcome.startsWith("OK")) 0 else 1)
}
