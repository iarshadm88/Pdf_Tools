package folix.desk

import folix.doc.Content
import folix.doc.Mark
import folix.doc.MarkKind
import folix.doc.PageRef
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What is marked in a PDF, by Folix or by another app: for the list beside the pages, and as text. */
internal object Notes {
    /** [page] counts from 0. [kind] and [id] are only known for marks of Folix. */
    class Entry(val page: Int, val ref: PageRef, val kind: MarkKind?, val isNote: Boolean, val name: String, val text: String, val id: String?)

    private val KINDS_ELSEWHERE = mapOf(1 to "Note", 3 to "Text", 4 to "Line", 5 to "Rectangle", 6 to "Circle", 9 to "Highlight", 10 to "Underline", 12 to "Strikethrough", 13 to "Stamp", 15 to "Drawing")

    /** [known] keeps the words that were looked up. */
    fun of(number: Int, page: PageRef, content: Content, known: MutableMap<String, String>): List<Entry> = content.marks(page).map { mark ->
        val text = when {
            mark.text.isNotBlank() -> mark.text.replace('\n', ' ')
            mark.kind.isOnText -> known.getOrPut("${page.id} ${mark.id} ${mark.boxes.hashCode()}") { words(page, mark) }.ifEmpty { mark.kind.title }
            else -> mark.kind.title
        }
        Entry(number, page, mark.kind, mark.kind == MarkKind.NOTE, mark.kind.title, text, mark.id)
    } + content.others(page).filter { it.subtype != 14 }.map {
        val name = KINDS_ELSEWHERE[it.subtype] ?: "Mark"
        Entry(number, page, null, it.subtype == 1, name, it.contents.ifBlank { name }.replace('\r', ' ').replace('\n', ' '), null)
    }

    /** Page by page. Drawings and pictures are left out: there is nothing to read in them. */
    fun text(tab: Tab): String {
        val end = System.lineSeparator()
        val known = HashMap<String, String>()
        val out = StringBuilder("Marks in ${tab.name}$end${LocalDate.now().format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))}$end")
        tab.content.pages.forEachIndexed { i, page ->
            val entries = of(i, page, tab.content, known).filter { it.text != it.name || it.kind?.isOnText == true }
            if (entries.isNotEmpty()) out.append("${end}Page ${i + 1}$end")
            entries.forEach { out.append("- ${it.name}: ${if (it.text == it.name) "no words under it" else it.text.replace(Regex("\\s+"), " ").trim()}$end") }
        }
        return out.toString()
    }

    internal fun words(page: PageRef, mark: Mark): String = runCatching {
        val text = page.source!!.text(page.index)
        val out = StringBuilder()
        mark.boxes.forEach { box ->
            val letters = text.text.indices.filter { i -> text.isDrawn(i) && text.box(i).middle in box }
            if (letters.isNotEmpty()) out.append(text.text.substring(letters.first(), letters.last() + 1)).append(' ')
        }
        out.toString().replace(Regex("\\s+"), " ").trim()
    }.getOrDefault("")
}
