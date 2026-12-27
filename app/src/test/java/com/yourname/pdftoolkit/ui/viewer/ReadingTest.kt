package com.yourname.pdftoolkit.ui.viewer

import com.yourname.pdftoolkit.data.FileSort
import com.yourname.pdftoolkit.domain.operations.PdfCropper
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.components.CropMargins.Side
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReadingTest {

    @Test
    fun `warm pages are yellowish and dark pages dark, with words that stay readable`() {
        val (r, g, b) = PageTint.WARM.shown(1f, 1f, 1f)
        assertTrue(r > g && g > b && b > 0.6f)
        assertEquals(listOf(0f, 0f, 0f), PageTint.WARM.shown(0f, 0f, 0f))
        assertEquals(0.11f, PageTint.DARK.shown(1f, 1f, 1f)[1], 0.01f)
        assertEquals(0.90f, PageTint.DARK.shown(0f, 0f, 0f)[1], 0.01f)
        // Red words stay red
        val (red, green, blue) = PageTint.DARK.shown(0.8f, 0f, 0f)
        assertTrue(red > green + 0.3f && red > blue + 0.3f)
        assertEquals(PageTint.WHITE, PageTint.named("something old"))
    }

    @Test
    fun `bookmarks are kept in the order of the pages`() {
        assertEquals(listOf(2, 7), Bookmarks.parse("7,2,7,x,-1"))
        assertEquals(emptyList<Int>(), Bookmarks.parse(null))
        assertEquals(listOf(2, 5, 7), Bookmarks.toggled(listOf(2, 7), 5))
        assertEquals(listOf(7), Bookmarks.toggled(listOf(2, 7), 2))
    }

    @Test
    fun `a page is read in sentences`() {
        assertEquals(
            listOf("The examination starts at ten.", "Bring a pen!"),
            Speech.sentences("The exami- nation  starts\nat ten. Bring a pen!")
        )
        assertEquals(emptyList<String>(), Speech.sentences(" . - \n "))
        val endless = Speech.sentences("word ".repeat(2000))
        assertTrue(endless.size > 1 && endless.all { it.length <= 1500 })
        assertEquals(2000, endless.sumOf { it.split(' ').size })
        assertTrue(Speech.isLatin("Hello") && !Speech.isLatin("നമസ്കാരം"))
    }

    @Test
    fun `files are sorted the way people count`() {
        val names = listOf("Page 10", "page 2", "Notes", "Page 02b", "Page 1")
        assertEquals(listOf("Notes", "Page 1", "page 2", "Page 02b", "Page 10"), names.sortedWith(FileSort::compareNames))
        val files = listOf("b" to 3L, "a" to 9L, "c" to 5L)
        assertEquals("acb", FileSort.SIZE.of(files, { it.first }, { it.second }, { 0 }).joinToString("") { it.first })
        assertEquals("abc", FileSort.NAME.of(files, { it.first }, { it.second }, { 0 }).joinToString("") { it.first })
        assertEquals("bac", FileSort.DATE.of(files, { it.first }, { it.second }, { 0 }).joinToString("") { it.first })
    }

    @Test
    fun `the crop frame moves whole and stops at the edge`() {
        val start = CropMargins(0.1f, 0.1f, 0.2f, 0.1f)
        val moved = start.dragged(Side.entries.toSet(), 0.5f, 0f)
        assertEquals(0.3f, moved.left, 0.001f)
        assertEquals(0f, moved.right, 0.001f)
        assertEquals(0.4f, start.dragged(setOf(Side.LEFT), 0.9f, 0f).left, 0.001f)
        assertEquals(0.2f, start.dragged(setOf(Side.LEFT), 0.9f, 0f).right, 0.001f)
        assertEquals(0.15f, start.dragged(setOf(Side.BOTTOM), 0f, -0.05f).bottom, 0.001f)
    }

    @Test
    fun `a turned page is cropped on the side that is seen`() {
        val shown = listOf(1f, 2f, 3f, 4f)
        assertEquals(shown, PdfCropper.sidesOnPage(shown, 0))
        // Turned clockwise, the left of the page is on top
        assertEquals(listOf(2f, 3f, 4f, 1f), PdfCropper.sidesOnPage(shown, 90))
        assertEquals(listOf(3f, 4f, 1f, 2f), PdfCropper.sidesOnPage(shown, 180))
        assertEquals(listOf(4f, 1f, 2f, 3f), PdfCropper.sidesOnPage(shown, -90))
    }
}
