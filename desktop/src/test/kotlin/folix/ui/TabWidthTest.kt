package folix.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class TabWidthTest {
    @Test fun tabsShareTheRoomUntilTheirNamesCannotBeRead() {
        for (room in listOf(300, 480, 900, 1500, 2300)) for (count in 1..60) {
            val now = widthsOf(room.dp, count)
            val needed = now.front + now.others * (count - 1) + 4.dp * count
            assertTrue("$count in $room: ${now.others}", now.others >= 124.dp && now.front >= 136.dp && now.front <= 216.dp)
            assertTrue("$count in $room need $needed", now.overflow == (needed > room.dp + 0.1.dp))
        }
    }
}
