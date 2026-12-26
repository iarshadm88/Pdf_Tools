package com.yourname.pdftoolkit.data

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A changed PDF is called what the person knows it as. */
@RunWith(RobolectricTestRunner::class)
class FileNamesTest {
    @Test
    fun `a changed file keeps its name`() {
        assertEquals("Invoice.pdf", FileManager.keepName("Invoice.pdf"))
        assertEquals("Invoice.pdf", FileManager.keepName("Invoice.PDF"))
        assertEquals("v1.2 final.pdf", FileManager.keepName("v1.2 final"))
        assertEquals("Invoice (part).pdf", FileManager.keepName("Invoice.pdf", "part"))
    }

    @Test
    fun `a file without a name still gets one`() {
        assertTrue(FileManager.keepName(null).matches(Regex("PDF .+\\.pdf")))
    }
}
