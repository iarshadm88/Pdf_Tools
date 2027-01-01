package folix.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSearchTest {
    private val tools = Tool.entries.filter { it != Tool.PICTURE }.map { it.name to it.title } + listOf("ORGANISE" to "Organise pages", "PRINT" to "Print", "EXTRACT" to "Extract pages", "WORD" to "Word to PDF", "TO_PDF" to "Images to PDF", "ANNOTATE" to "Annotate")
    private fun find(typed: String) = ToolSearch.find(typed, tools, { it.first }, { it.second }, { "" }).map { it.first }

    @Test
    fun `what somebody wants leads to the tool that does it`() {
        val wrong = mapOf(
            "make smaller" to "COMPRESS", "remove password" to "UNLOCK", "add password" to "LOCK", "black and white" to "GREY", "combine" to "MERGE", "rotate page" to "ORGANISE", "delete pages" to "ORGANISE",
            "remove watermark" to "UNMARK", "page numbers" to "EDGES", "black out" to "REDACT", "searchable" to "OCR", "jpg to pdf" to "TO_PDF", "pdf to jpg" to "IMAGES", "fix typo" to "EDIT", "word to pdf" to "WORD",
            "signature" to "SIGN", "booklet" to "STUDIO", "crooked" to "STRAIGHT", "fill form" to "FORM", "difference" to "COMPARE", "highlight" to "ANNOTATE", "comprss" to "COMPRESS", "print" to "PRINT"
        ).filter { (typed, tool) -> find(typed).firstOrNull() != tool }
        assertTrue(wrong.keys.joinToString("\n") { "$it gave ${find(it)}" }, wrong.isEmpty())
        assertEquals(emptyList<String>(), find("qqqq"))
    }
}
