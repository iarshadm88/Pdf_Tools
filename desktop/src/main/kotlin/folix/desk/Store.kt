package folix.desk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import folix.AppFiles
import folix.doc.Mark
import folix.doc.PageTint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

enum class Theme(val title: String) { SYSTEM("Like Windows"), LIGHT("Light"), DARK("Dark"), BLACK("Black") }
enum class Layout { SCROLL, FIT }

/** A PDF that was open before. Passwords are never here. */
@Serializable
data class Recent(
    val path: String, val opened: Long = 0, val page: Int = 0, val pages: Int = 0, val size: Long = 0, val pinned: Boolean = false,
    /** Not in the list any more, but its bookmarks stay. */ val left: Boolean = false,
    val made: Boolean = false, val locked: Boolean = false, val bookmarks: List<Int> = emptyList(),
    /** A suggestion for it was used or sent away. */ val settled: Boolean = false
) {
    val file get() = File(path)
    val name: String get() = file.name
}

@Serializable
data class Settings(
    val theme: Theme = Theme.SYSTEM, /** How large the letters of the app are, 1 for normal. */ val letters: Float = 1f, val layout: Layout = Layout.SCROLL, val twoPages: Boolean = false, val tint: PageTint = PageTint.WHITE, val zoom: Float = 1f,
    val sidebar: Boolean = true, val sidebarWidth: Float = 236f, val folders: List<String> = emptyList(),
    /** Whether saving may take the place of the opened file without asking each time. */ val replaceQuietly: Boolean = false,
    /** Where tools put what they make. Empty is Documents, Folix. */ val outFolder: String = "", /** Beside the file it was made from. Null until somebody chose: then it is so, unless there is a folder from before. */ val outBeside: Boolean? = null,
    val edges: EdgeSettings = EdgeSettings(), val water: WaterSettings = WaterSettings(), val signer: String = "",
    /** Chosen in the colour picker, the last one first. */ val colours: List<Int> = emptyList(), /** Font files that were chosen. */ val fonts: List<String> = emptyList(),
    val window: List<Int> = emptyList(), val maximised: Boolean = false, val recents: List<Recent> = emptyList(),
    /** The PDFs in the tabs, from left to right, and the one in front. */ val session: List<String> = emptyList(), val sessionFront: String? = null,
    /** Whether they are opened again without asking. */ val sessionReturns: Boolean = false,
    /** Tools by their names, as somebody chose them. */ val favourites: List<String> = emptyList(), /** The last one first. */ val usedTools: List<String> = emptyList(),
    val suggests: Boolean = true, /** How often in a row each kind of suggestion was sent away. */ val refused: Map<String, Int> = emptyMap()
) {
    val isBeside: Boolean get() = outBeside ?: outFolder.isEmpty()
}

/** The last header and footer, for the next PDF. */
@Serializable
data class EdgeSettings(
    val texts: Map<String, String> = mapOf("BOTTOM_CENTER" to "[page]"), val logo: String? = null, val logoSpot: String = "TOP_LEFT", val logoHeight: Float = 28f, val size: Float = 10f, val color: Int = 0,
    val bold: Boolean = false, val line: Boolean = false, val mirror: Boolean = false, val room: Boolean = false, val edge: Float = 28f, val style: String = "DIGITS", val font: String = ""
)

@Serializable
data class WaterSettings(val text: String = "CONFIDENTIAL", val picture: String? = null, val size: Float = 48f, val width: Float = 200f, val turn: Float = 45f, val strength: Float = 0.3f, val color: Int = 0x808080, val spot: String = "CENTER", val font: String = "", val bold: Boolean = true)

/** What Folix remembers between two starts, in the person's own folder. */
class Store(val folder: File) {
    private val file = File(folder, "settings.json")
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    var settings by mutableStateOf(read()); private set
    private val covers = File(folder, "covers")

    private fun read(): Settings = try { if (file.exists()) json.decodeFromString(Settings.serializer(), file.readText()) else Settings() } catch (e: Exception) { Settings() }

    @Synchronized
    fun change(how: (Settings) -> Settings) {
        val next = how(settings)
        if (next == settings) return
        settings = next
        try {
            folder.mkdirs()
            val temp = File(folder, "settings.json.new")
            temp.writeText(json.encodeToString(Settings.serializer(), next))
            Files.move(temp.toPath(), file.toPath(), REPLACE_EXISTING)
        } catch (e: java.io.IOException) {
            // It works without. The next change tries again.
        }
    }

    fun recent(file: File): Recent? = settings.recents.firstOrNull { it.path == file.absolutePath }

    fun remember(file: File, how: (Recent) -> Recent) = change { old ->
        val path = file.absolutePath
        val next = how(old.recents.firstOrNull { it.path == path } ?: Recent(path))
        val all = (listOf(next) + old.recents.filter { it.path != path }).sortedByDescending { it.opened }
        old.copy(recents = all.filterIndexed { i, it -> i < 200 || it.pinned })
    }

    /** [from] is called [to] now. All that is known about it stays. */
    fun moved(from: File, to: File) {
        val old = recent(from)
        if (old != null) {
            val cover = cover(old)
            change { all -> all.copy(recents = all.recents.filter { it.path != to.absolutePath }.map { if (it.path == from.absolutePath) it.copy(path = to.absolutePath) else it }) }
            runCatching { cover.renameTo(cover(old.copy(path = to.absolutePath))) }
        }
        change { all -> all.copy(session = all.session.map { if (it == from.absolutePath) to.absolutePath else it }) }
    }

    fun gone(file: File) {
        recent(file)?.let { cover(it).delete() }
        change { all -> all.copy(recents = all.recents.filter { it.path != file.absolutePath }) }
    }

    /** The first page of a file, as a small picture. Never of a locked one. */
    fun cover(recent: Recent) = File(covers, Integer.toHexString(recent.path.hashCode()) + "-" + recent.size + ".png")
    fun coverFolder(): File = covers.apply { mkdirs() }

    val recovery = File(folder, "recovery")

    companion object {
        fun standard() = Store(File(System.getProperty("folix.data") ?: if (AppFiles.isWindows) System.getenv("APPDATA") + "\\Folix" else System.getProperty("user.home") + "/.folix"))
    }
}

/** Unsaved work in a tool: only what was done, not the file. */
@Serializable
data class ToolRescue(
    val tool: Tool, val from: Rescue.From, val name: String, val origin: String?, val page: Int,
    val edits: List<Edit> = emptyList(), val boxes: Map<Int, List<List<Float>>> = emptyMap(), val values: Map<String, String> = emptyMap(), val about: folix.tools.About? = null
) {
    @Serializable data class Edit(val page: Int, val lines: List<Line>, val more: List<String>, val hold: String?)
    @Serializable data class Line(val number: Int, val before: String, val after: String)
}

/** Unsaved work of one tab, kept on the disk in case the app or the computer stops. */
@Serializable
data class Rescue(
    val name: String, val base: Int?, val sources: List<From>, val pages: List<Page>, val pictures: List<String> = emptyList(), val time: Long = 0,
    val lines: List<Line>? = null, /** The file it is saved to, a number in [sources] like [base]. */ val file: Int? = null, /** What tools had done. */ val done: List<String> = emptyList()
) {
    /** [changed] and [size] tell whether the file is still the same. [locked] ones ask for their password again. */
    @Serializable data class From(val path: String, val changed: Long, val size: Long, val locked: Boolean)
    /** A line of the contents. [page] is a number in [pages]. */
    @Serializable data class Line(val title: String, val page: Int?, val depth: Int, val was: Int?)
    @Serializable data class Page(val source: Int?, val index: Int, val turn: Int, val width: Float = 0f, val height: Float = 0f, val marks: List<Mark>? = null, val removed: List<Int> = emptyList())
}
