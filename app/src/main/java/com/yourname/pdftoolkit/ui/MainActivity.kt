/*
 * Modified from the original PDF Toolkit (Apache License 2.0): documents from other apps now
 * open in ViewerActivity, so this activity is only the app's own home side.
 */
package com.yourname.pdftoolkit.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import com.yourname.pdftoolkit.ui.navigation.AppNavigation
import com.yourname.pdftoolkit.ui.navigation.Shortcuts
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme

/**
 * The home side of the app: tools, files and settings.
 *
 * Temporary files are not cleared when this closes. Another app may still be reading a page
 * that was just shared, and a viewer may be open in its own task. Old files go at a later
 * launch, in PdfToolkitApplication.
 */
class MainActivity : AppCompatActivity() {
    /** Chosen by holding the app's icon, until it is opened. */
    private var shortcut by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // After a rotation the tool is already open.
        if (savedInstanceState == null) shortcut = Shortcuts.toolFrom(intent)
        Shortcuts.publish(this)
        setContent {
            PDFToolkitTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppNavigation(
                        rememberNavController(), Modifier.fillMaxSize(),
                        openTool = shortcut, onToolOpened = { shortcut = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Shortcuts.toolFrom(intent)?.let { shortcut = it }
    }
}
