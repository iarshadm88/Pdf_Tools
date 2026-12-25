/*
 * Modified from the original PDF Toolkit (Apache License 2.0): documents from other apps now
 * open in ViewerActivity, so this activity is only the app's own home side.
 */
package com.yourname.pdftoolkit.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import com.yourname.pdftoolkit.ui.navigation.AppNavigation
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme
import com.yourname.pdftoolkit.util.RatingManager
import com.yourname.pdftoolkit.util.ReviewHelper

/**
 * The home side of the app: tools, files and settings.
 *
 * Temporary files are not cleared when this closes. Another app may still be reading a page
 * that was just shared, and a viewer may be open in its own task. Old files go at a later
 * launch, in PdfToolkitApplication.
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PDFToolkitTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    LaunchedEffect(Unit) {
                        RatingManager.showRatingRequest.collect { shouldShow ->
                            if (shouldShow) ReviewHelper.showReview(this@MainActivity)
                        }
                    }
                    AppNavigation(rememberNavController(), Modifier.fillMaxSize())
                }
            }
        }
    }
}
