package folix.doc

import folix.Samples
import folix.Pdfium
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class WordsTest {
    @Test
    fun `reading all words at once gives the same as letter by letter`() {
        val file = File.createTempFile("words", ".pdf")
        Samples.letter(file)
        Pdfium.open(file).use { assertEquals(it.text(0).text, it.words(0)) }
        file.delete()
    }
}
