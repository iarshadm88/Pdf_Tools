package folix

import org.apache.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Turns a .docx into a PDF the way the Android app does: the same page (docx_viewer/viewer.html) lays it out,
 * and the browser engine that every Windows has prints it. The engine starts with an empty profile and
 * without any way to reach the internet.
 */
object WordToPdf {
    private val browsers: List<File> by lazy {
        if (AppFiles.isWindows) listOf("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA").mapNotNull(System::getenv)
            .flatMap { listOf(File(it, "Microsoft/Edge/Application/msedge.exe"), File(it, "Google/Chrome/Application/chrome.exe")) }
        else listOf(File("/usr/bin/google-chrome"), File("/usr/bin/chromium"))
    }
    val browser: File? get() = browsers.firstOrNull { it.exists() }

    fun convert(word: File, target: File): Int {
        val program = browser ?: throw IOException("Microsoft Edge is needed for this and was not found")
        return AppFiles.inTempFolder("word") { folder ->
            val viewer = File(AppFiles.installed, "docx_viewer")
            val page = File(folder, "page.html")
            val base64 = Base64.getEncoder().encodeToString(word.readBytes())
            page.writeText(
                File(viewer, "viewer.html").readText()
                    .replaceFirst("<head>", "<head><base href=\"${viewer.toURI().toASCIIString().replace("file:/", "file:///").replace("file://///", "file:///")}/\">")
                    .replaceFirst("@page { margin: 0; }", "@page { size: A4; margin: 0; }")
                    .replace(
                        "</body>", """<script>
                        window.AndroidBridge = {
                            onRenderComplete: function(pages) { revealAllPages(); document.title = '$READY' + pages; },
                            onRenderError: function(message) { document.title = '$FAILED' + message; }
                        };
                        renderDocxBase64('$base64', true);
                        </script></body>"""
                    )
            )
            val made = File(folder, "made.pdf")
            val log = File(folder, "log.txt")
            val command = listOfNotNull(
                program.path, "--headless=new", "--disable-gpu", "--no-first-run", "--no-default-browser-check", "--disable-extensions",
                "--disable-sync", "--disable-background-networking", "--disable-component-update", "--disable-default-apps",
                "--host-resolver-rules=MAP * ~NOTFOUND", "--proxy-server=127.0.0.1:9", "--allow-file-access-from-files",
                "--user-data-dir=${File(folder, "profile").path}", "--virtual-time-budget=60000", "--no-pdf-header-footer",
                if (System.getProperty("user.name") == "root") "--no-sandbox" else null, "--print-to-pdf=${made.path}", page.toURI().toASCIIString()
            )
            val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start()
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.descendants().forEach { it.destroyForcibly() }
                process.destroyForcibly()
                throw IOException("Converting took too long")
            }
            if (!made.exists()) throw IOException("The Word file was not converted: " + log.readText().takeLast(500))
            PDDocument.load(made).use { document ->
                val title = document.documentInformation.title.orEmpty()
                if (!title.startsWith(READY)) throw IOException("The Word file could not be laid out: " + title.removePrefix(FAILED))
                document.documentInformation.title = word.nameWithoutExtension
                document.documentInformation.creator = "Folix"
                SafeSave.save(target) { document.save(it) }
                document.numberOfPages
            }
        }
    }

    private const val READY = "folix-ready-"
    private const val FAILED = "folix-failed-"
}
