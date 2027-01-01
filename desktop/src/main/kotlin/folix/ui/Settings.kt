package folix.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import folix.AppFiles
import folix.desk.*

/** The parts of the settings, in the order of their list. */
enum class SettingsPart(val title: String, val icon: ImageVector) {
    LOOK("Appearance", LightboxIcons.Invert), SAVING("Saving", LightboxIcons.Save), START("Starting", LightboxIcons.Document), PRIVACY("Privacy", LightboxIcons.Lock), ABOUT("About", LightboxIcons.Info)
}

val VERSION: String get() = System.getProperty("jpackage.app-version") ?: System.getProperty("folix.version") ?: ""

@Composable
internal fun SettingsWindow(desk: Desk) = Card(Modifier.fillMaxSize(0.94f).widthIn(max = 780.dp).heightIn(max = 540.dp), 0.dp) {
    val colours = LocalColours.current
    val part = desk.settingsPart
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(196.dp).fillMaxHeight().clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)).background(colours.ground).padding(horizontal = 12.dp, vertical = 22.dp), Arrangement.spacedBy(3.dp)) {
            Words("Settings", Modifier.padding(start = 10.dp, bottom = 14.dp), size = 22, weight = FontWeight.Bold)
            SettingsPart.entries.forEach { one ->
                val on = one == part
                Row(
                    Modifier.fillMaxWidth().background(if (on) colours.surface else Color.Transparent, RoundedCornerShape(8.dp)).pressable(role = Role.Tab) { desk.settingsPart = one }.semantics { selected = on }.height(38.dp).padding(horizontal = 10.dp),
                    Arrangement.spacedBy(11.dp), Alignment.CenterVertically
                ) { Sign(one.icon, 17.dp, if (on) colours.accentLine else colours.ink); Words(one.title, weight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val scroll = key(part) { rememberScrollState() }
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 28.dp, end = 28.dp, top = 24.dp, bottom = 12.dp), Arrangement.spacedBy(20.dp)) {
                    if (part != SettingsPart.ABOUT) Words(part.title, size = 18, weight = FontWeight.Bold)
                    when (part) {
                        SettingsPart.LOOK -> Appearance(desk)
                        SettingsPart.SAVING -> Saving(desk)
                        SettingsPart.START -> Starting(desk)
                        SettingsPart.PRIVACY -> Privacy(desk)
                        SettingsPart.ABOUT -> About(desk)
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.End) { Press("Done", Kind.MAIN) { desk.settingsOpen = false } }
        }
    }
}

/** One thing to set: what it is, a word about it, and what can be chosen. */
@Composable
private fun Setting(title: String, note: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
    Words(title, weight = FontWeight.SemiBold)
    if (note != null) Words(note, color = LocalColours.current.muted, lines = 4)
    Spacer(Modifier.height(1.dp))
    content()
}

@Composable
private fun Appearance(desk: Desk) {
    val settings = desk.store.settings
    Setting("Colours of the app") { Choose(Theme.entries.map { it to it.title }, settings.theme) { theme -> desk.store.change { it.copy(theme = theme) } } }
    Setting("Size of letters", "In menus and buttons. The pages of a PDF have their own zoom.") { Choose(listOf(1f to "Normal", 1.15f to "Large", 1.3f to "Larger"), settings.letters) { size -> desk.store.change { it.copy(letters = size) } } }
}

@Composable
private fun Saving(desk: Desk) {
    val settings = desk.store.settings
    Setting("Changes to an open PDF", "Tools and marks change the PDF in its tab. Its file changes only when you press Save.") {
        Tick("Ask before the file is replaced", !settings.replaceQuietly) { on -> desk.store.change { it.copy(replaceQuietly = !on) } }
    }
    Setting("Where new files go", "For tools that make new files, such as Split and PDF to images.") {
        Option("Next to the original", null, settings.isBeside) { desk.store.change { it.copy(outBeside = true) } }
        Option("Documents, Folix", null, !settings.isBeside && settings.outFolder.isEmpty()) { desk.store.change { it.copy(outBeside = false, outFolder = "") } }
        Option(if (settings.outFolder.isEmpty()) "Another folder" else java.io.File(settings.outFolder).name.ifEmpty { settings.outFolder }, settings.outFolder.ifEmpty { "You choose it" }, !settings.isBeside && settings.outFolder.isNotEmpty()) { desk.pickOutFolder() }
    }
}

@Composable
private fun Starting(desk: Desk) {
    Setting("When Folix starts") { Tick("Open the tabs of last time again", desk.store.settings.sessionReturns) { on -> desk.store.change { it.copy(sessionReturns = on) } } }
    Setting("When a PDF is opened", "One line above the page for a form, a scan or a large file. What you close stays away for that PDF.") {
        Tick("Suggest a tool that fits", desk.store.settings.suggests) { on -> desk.store.change { it.copy(suggests = on, refused = emptyMap()) } }
    }
    if (AppFiles.isWindows) Setting("Open PDFs with Folix", "Only you can choose the app that opens PDFs. Windows shows you where.") {
        Press("Open the Windows settings") { runCatching { Runtime.getRuntime().exec(arrayOf("explorer.exe", "ms-settings:defaultapps")) } }
    }
}

@Composable
private fun Privacy(desk: Desk) {
    Setting("Your files stay on this computer", "Folix has no account, collects nothing and never goes online by itself. Only “Web to PDF” loads a page, when you type its address.") {}
    Setting("What Folix remembers", "The files you opened, the page you were on, pins and bookmarks. Never a password.") { Press("Forget the files", Kind.DANGER) { desk.forgetFiles() } }
}

@Composable
private fun About(desk: Desk) {
    val colours = LocalColours.current
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo(72.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Words("Folix", size = 26, weight = FontWeight.Bold)
            Words(if (VERSION.isEmpty()) "For Windows" else "Version $VERSION for Windows", color = colours.muted)
            Words("An App by Mohammed Arshadullah", weight = FontWeight.SemiBold)
        }
    }
    Words("Everything a PDF needs, on your own computer: read, mark up, edit the text itself, sign, convert and print.", lines = 3)
    Column(Modifier.fillMaxWidth().border(1.dp, colours.line, RoundedCornerShape(10.dp)).padding(5.dp)) {
        About("What is new", "In this version", LightboxIcons.Note) { desk.ask = Ask.Text("New in Folix $VERSION".trim(), NEWS) }
        About("Keyboard shortcuts", "Press F1 at any time", LightboxIcons.Hand) { desk.ask = Ask.Keys }
        About("Licences", "Of Folix and of what it is built on", LightboxIcons.Document) { desk.showLicences() }
        About("Source code", "On GitHub, in your browser", LightboxIcons.Web) { desk.browse("https://github.com/iarshadm88/Pdf_Tools") }
        About("Copy version details", "If something does not work and you want to describe it", LightboxIcons.Copy) { Sharing.copyText(desk, details()) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Words("© 2026 Mohammed Arshadullah", color = colours.muted)
        Words("Based on PDF Toolkit by Karna14314 and its contributors, used and changed under the Apache License 2.0. Pages are drawn by PDFium and written by Apache PDFBox.", color = colours.muted, lines = 4)
    }
}

@Composable
private fun About(title: String, note: String, icon: ImageVector, onOpen: () -> Unit) = Row(Modifier.fillMaxWidth().pressable(radius = 7.dp, onClick = onOpen).padding(horizontal = 12.dp, vertical = 9.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
    Sign(icon, 18.dp)
    Column(Modifier.weight(1f)) { Words(title, weight = FontWeight.SemiBold); Words(note, color = LocalColours.current.muted) }
    Sign(LightboxIcons.Next, 14.dp, LocalColours.current.muted)
}

/** Nothing here says who somebody is or what they opened. */
internal fun details() = listOf(
    "Folix $VERSION", System.getProperty("os.name") + " " + System.getProperty("os.version") + ", " + System.getProperty("os.arch"),
    "Java ${System.getProperty("java.version")}, ${System.getProperty("java.vendor")}", "Memory for Folix: ${Runtime.getRuntime().maxMemory() / 1_000_000} MB"
).joinToString("\n")

private val NEWS = """
Find a tool by what you want
Press Ctrl K, or type above the tools: “make smaller”, “remove password”, “black and white”.

Your tools first
Point at a tool and press its star to keep it at the top. The ones you used lately are there too.

Look back
Hold “Original” to see the pages as they are in the file, before your changes.

Chosen words
A small bar lets you copy, highlight, underline or redact them right there.

Suggestions that fit
One line for a form, a scan or a large file. Close it and it stays away. Settings can turn it off.

All shortcuts on F1
""".trim()
