package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

/** Choosing what to change, and typing that cannot touch anything else. The page is 1000 by 1000. */
class TextPickingTest {
    private val page = Size(1000f, 1000f)

    /** Letters are 10 wide and 10 high. */
    private fun line(number: Int, text: String, y: Float, x: Float = 100f, stretches: List<IntRange> = listOf(text.indices)) =
        LineOnPage(0, number, text, List(text.length + 1) { Offset((x + it * 10f) / 1000f, y / 1000f) }, Offset(0f, -0.01f), stretches)

    private val row = "Basic Pay    | 250.00| Tax"
    private val lines = listOf(
        line(0, "One two three", 100f), line(1, "Four five six", 120f), line(2, "Seven eight", 140f),
        line(3, row, 200f, stretches = listOf(0..8, 13..13, 15..20, 21..21, 23..25)),
        line(4, "Other column", 120f, 600f)
    )
    private val picking = TextPicking(lines, page)
    private fun said(pick: TextPick?) = pick?.let(picking::rows)?.map { it.line.text.substring(it.from, it.to) }

    @Test
    fun `a tap picks one line, or one cell of a table`() {
        assertEquals(listOf("Four five six"), said(picking.stretchAt(Offset(145f, 117f), 20f)))
        assertEquals(listOf("Basic Pay"), said(picking.stretchAt(Offset(120f, 196f), 20f)))
        assertEquals(listOf("250.00"), said(picking.stretchAt(Offset(265f, 196f), 20f)))
        assertNull(picking.stretchAt(Offset(500f, 500f), 20f))
        // Typing begins at the end of the word that was touched.
        assertEquals(9, picking.stretchAt(Offset(165f, 117f), 20f)?.caret)
        assertEquals(listOf("five"), said(picking.wordAt(Offset(165f, 117f), 20f)))
        assertEquals(listOf("250.00"), said(picking.wordAt(Offset(265f, 196f), 20f)))
    }

    @Test
    fun `the dots choose from where to where, on one line or over several`() {
        val pick = picking.stretchAt(Offset(120f, 97f), 20f)!!
        val fromTwo = picking.moved(pick, start = true, Offset(141f, 100f))
        assertEquals(listOf("two three"), said(fromTwo))
        assertEquals(listOf("two"), said(picking.moved(fromTwo, start = false, Offset(171f, 100f))))
        assertEquals(listOf("two three", "Four five six", "Seven"), said(picking.moved(fromTwo, start = false, Offset(151f, 141f))))
        // Never less than one character, and never upside down.
        assertEquals(fromTwo, picking.moved(fromTwo, start = false, Offset(105f, 100f)))
        // The column beside it is another text.
        assertEquals(listOf("Other column"), said(picking.moved(picking.stretchAt(Offset(650f, 118f), 9f)!!, start = false, Offset(720f, 119f))))
    }

    @Test
    fun `a second tap in the chosen text says where typing begins`() {
        val pick = picking.stretchAt(Offset(120f, 97f), 20f)!!
        assertEquals(4, picking.caretIn(pick, Offset(141f, 97f), 5f))
        assertNull(picking.caretIn(pick, Offset(141f, 137f), 5f))
    }

    private val look = TypingLook("FolixSans-Regular", 0.01f, Hold.LEFT, 0f, 0.5f, 0.02f)
    private fun typing(pick: TextPick) = Typing(0, picking.rows(pick), look, pick.caret, 0)

    @Test
    fun `only the chosen part can be typed over`() {
        val pick = TextPick(0, TextSpot(0, 4), TextSpot(0, 7))
        val typing = typing(pick)
        assertEquals("One two three", typing.value.text)
        assertEquals(TextRange(4, 7), typing.value.selection)
        typing.offer(TextFieldValue("One 22 three", TextRange(6)))
        assertEquals("One 22 three", typing.value.text)
        typing.offer(TextFieldValue("On 22 three", TextRange(2)))
        assertEquals("One 22 three", typing.value.text)
        typing.offer(TextFieldValue("One 22 three", TextRange(0)))
        assertEquals(TextRange(4), typing.value.selection)
        assertEquals("One 22 three", typing.changes().first.single().typed)
        assertTrue(typing.changed)
    }

    @Test
    fun `a cell is typed over without the rest of its row`() {
        val typing = typing(picking.stretchAt(Offset(265f, 196f), 20f)!!)
        assertEquals("250.00", typing.value.text)
        typing.offer(TextFieldValue("9.5", TextRange(3)))
        assertEquals("Basic Pay    | 9.5| Tax", typing.changes().first.single().typed)
    }

    @Test
    fun `several lines keep their breaks, and new ones are lines below`() {
        val typing = typing(TextPick(0, TextSpot(0, 4), TextSpot(2, 5)))
        assertEquals("One two three\nFour five six\nSeven eight", typing.value.text)
        typing.offer(TextFieldValue("One\nFour\nmore\nstill eight", TextRange(3)))
        // "One " with its space was not chosen.
        assertEquals("One two three\nFour five six\nSeven eight", typing.value.text)
        typing.offer(TextFieldValue("One 2\nFour\nmore\nstill eight", TextRange(3)))
        assertEquals(listOf("One 2", "Four", "more") to listOf("still eight"), typing.changes().let { (lines, more) -> lines.map { it.typed } to more })
        assertEquals(listOf("One ", "", " eight"), Typing.without(typing.rows).map { it.typed })
    }
}
