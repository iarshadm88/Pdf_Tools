package folix.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    private fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    /** 4.5 is what the rules for accessible apps ask of small letters. */
    @Test fun lettersCanBeReadOnEverythingTheyStandOn() {
        for ((name, look) in listOf("light" to Light, "dark" to Dark, "black" to Black)) {
            for ((ink, color) in listOf("ink" to look.ink, "muted" to look.muted, "accent" to look.accentLine, "danger" to look.danger))
                for ((back, under) in listOf("ground" to look.ground, "surface" to look.surface, "bar" to look.bar, "hover" to look.hover))
                    if (!(back == "bar" && ink in listOf("accent", "danger"))) assertTrue("$name: $ink on $back is ${contrast(color, under)}", contrast(color, under) >= 4.5f)
            assertTrue(name, contrast(Color.White, look.accent) >= 4.5f)
        }
    }

    @Test fun readsColourCodes() {
        assertEquals(0x1B3FE0, colourOf(" #1b3fe0 "))
        assertEquals(0x1133EE, colourOf("13e"))
        assertNull(colourOf("#12345"))
        assertNull(colourOf("#GGGGGG"))
        assertEquals("#00FF0A", codeOf(-0xFF00F6))
    }
}
