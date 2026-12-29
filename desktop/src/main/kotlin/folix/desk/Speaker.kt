package folix.desk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import folix.AppFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64

/** Reads aloud with the voices of Windows. Nothing leaves the computer. */
class Speaker {
    var isOn by mutableStateOf(false); private set
    private var job: Job? = null
    private var process: Process? = null

    fun start(desk: Desk, tab: Tab, from: Int = 0) {
        stop()
        if (!AppFiles.isWindows) { desk.message = "Reading aloud needs Windows"; return }
        isOn = true
        job = desk.scope.launch {
            try {
                val voice = withContext(Dispatchers.IO) { Voice() }
                process = voice.process
                var number = tab.page
                var skip = from
                while (isActive && number < tab.content.pages.size) {
                    val page = tab.content.pages[number]
                    val text = withContext(Dispatchers.IO) { page.source?.text(page.index)?.text.orEmpty() }
                    for (range in sentences(text, skip)) {
                        if (!isActive) break
                        if (tab.page != number) tab.go(number, jump = false)
                        tab.spoken = Chosen(page.id, range.first, range.last + 1)
                        withContext(Dispatchers.IO) { voice.say(text.substring(range.first, range.last + 1).replace(Regex("[\\s\\uFFFE\\u0002]+"), " ")) }
                    }
                    skip = 0
                    number++
                }
            } catch (e: java.io.IOException) {
                if (isOn) desk.message = "Windows could not read aloud: ${e.message}"
            } finally {
                tab.spoken = null
                isOn = false
                process?.destroy()
            }
        }
    }

    fun stop() {
        isOn = false
        process?.destroy()
        process = null
        job?.cancel()
    }

    /** One helper that stays open, or each sentence would begin with a pause. It gets the words as letters and numbers only. */
    internal class Voice {
        val process: Process = ProcessBuilder(System.getenv("SystemRoot") + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", "-NoProfile", "-NonInteractive", "-Command", SCRIPT).redirectErrorStream(true).start()
        private val out = process.outputStream.bufferedWriter()
        private val back = process.inputStream.bufferedReader()

        init { if (back.readLine() != "ready") throw java.io.IOException("no voice is installed") }

        fun say(words: String) {
            if (words.isBlank()) return
            out.write(Base64.getEncoder().encodeToString(words.toByteArray(Charsets.UTF_8)) + "\n")
            out.flush()
            if (back.readLine() == null) throw java.io.IOException("the voice stopped")
        }
    }

    companion object {
        private const val SCRIPT = "\$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Speech; \$v = New-Object System.Speech.Synthesis.SpeechSynthesizer; " +
            "[Console]::Out.WriteLine('ready'); while ((\$l = [Console]::In.ReadLine()) -ne \$null) { \$v.Speak([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(\$l))); [Console]::Out.WriteLine('done') }"

        /** Where each sentence begins and ends, from the letter [from] on. */
        fun sentences(text: String, from: Int = 0): List<IntRange> {
            val found = mutableListOf<IntRange>()
            var start = from
            var i = from
            while (i < text.length) {
                val ends = text[i] in ".!?।؟。" && (i + 1 >= text.length || text[i + 1].isWhitespace()) && !(text[i] == '.' && i >= 2 && text[i - 1].isLetter() && !text[i - 2].isLetter()) || i - start > 600 && text[i].isWhitespace() ||
                    text[i] == '\n' && i + 1 < text.length && text.getOrNull(i + 1) in setOf('\n', '\r')
                if (ends) { if (text.substring(start, i + 1).any(Char::isLetterOrDigit)) found += start..i; start = i + 1 }
                i++
            }
            if (start < text.length && text.substring(start).any(Char::isLetterOrDigit)) found += start until text.length
            return found
        }
    }
}
