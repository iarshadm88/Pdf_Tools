package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourname.pdftoolkit.ui.screens.getAllTools
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ToolSearchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun find(typed: String) = ToolSearch.find(typed, getAllTools() + ViewerTools.searchOnly, { it.id }, { context.getString(it.titleResId) }, { context.getString(it.descResId) }).map { it.id }

    @Test
    fun `what somebody wants leads to the tool that does it`() {
        mapOf(
            "make smaller" to "compress", "make this pdf smaller" to "compress", "reduce size" to "compress", "compress" to "compress", "remove password" to "unlock",
            "add password" to "lock", "protect" to "lock", "black and white" to "grey", "join" to "merge", "combine files" to "merge", "turn pages" to "rotate",
            "remove watermark" to "unwatermark", "page number" to "page_numbers", "logo on every page" to "page_numbers", "black out" to "redact", "hide text" to "redact", "highlight" to "annotate",
            "make searchable" to "ocr", "jpg to pdf" to "image_to_pdf", "pdf to jpg" to "pdf_to_image", "fix typo" to "edit_text", "word to pdf" to "doc_to_pdf",
            "signature" to "sign", "booklet" to "print_studio", "crooked" to "straighten", "fill form" to "fill_forms", "take photo of paper" to "scan_to_pdf"
        ).filter { (typed, tool) -> find(typed).firstOrNull() != tool }.let { wrong -> assertTrue(wrong.keys.joinToString("\n") { "$it gave ${find(it)}" }, wrong.isEmpty()) }
    }

    @Test
    fun `slips of the finger and half words are forgiven, nonsense is not`() {
        assertEquals("compress", find("comprss").first())
        assertEquals("unlock", find("unlcok").first())
        assertTrue("watermark" in find("waterm"))
        assertTrue(find("qqqq").isEmpty())
        assertTrue(find("  ").isEmpty())
    }
}
