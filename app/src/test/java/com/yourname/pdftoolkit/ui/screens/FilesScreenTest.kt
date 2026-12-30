package com.yourname.pdftoolkit.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.yourname.pdftoolkit.data.SafUriManager
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp")
class FilesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    /** Android closes apps in the background to free memory. Only what it saves for them is left then, not the lists. */
    @Test
    fun `the place in the list outlives the app being closed by Android`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        runBlocking {
            SafUriManager.clearAllRecentFiles(context)
            repeat(40) {
                val file = File(context.filesDir, "Bill ${it + 10}.pdf").apply { writeText("x".repeat(it + 1)) }
                SafUriManager.addRecentFile(context, Uri.fromFile(file))
                Thread.sleep(3)
            }
        }
        val tester = StateRestorationTester(compose)
        tester.setContent { PDFToolkitTheme { FilesScreen({ _, _ -> }, {}, 0.dp, remember { mutableStateOf(FilesLists()) }.value) } }
        fun waitFor(name: String) = compose.waitUntil(20_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        waitFor("Bill 49")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.onNodeWithText("Bill 28").assertIsDisplayed()
        val before = compose.onNodeWithText("Bill 28").getUnclippedBoundsInRoot()
        tester.emulateSavedInstanceStateRestore()
        waitFor("Bill 28")
        repeat(5) { Thread.sleep(50); compose.waitForIdle() }
        check(compose.onNodeWithText("Bill 28").assertIsDisplayed().getUnclippedBoundsInRoot() == before)
    }
}
