/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.data.Share
import com.yourname.pdftoolkit.data.SharedKind
import com.yourname.pdftoolkit.ui.navigation.DocumentRoute
import com.yourname.pdftoolkit.ui.navigation.SharedRoute
import com.yourname.pdftoolkit.ui.navigation.pdfToolScreens
import com.yourname.pdftoolkit.ui.navigation.pdfViewer
import com.yourname.pdftoolkit.ui.screens.ViewerMessage
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme

/**
 * Shows a document that another app opened with, or shared to, Folix. For pictures, or several
 * files at once, it asks what to do with them.
 *
 * It lives in its own task, apart from [MainActivity]: each document gets one, and finishing
 * it uncovers the app the person came from. Folix's home is never underneath, whether
 * or not it was already open. See the manifest for the launch settings this depends on.
 */
class ViewerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val share = Share.of(intent, referrer)
        val source = share.sources.firstOrNull()
        val several = share.sources.size > 1 || source != null && share.kindOf(this, source) == SharedKind.PICTURE
        val name = source?.let { nameFor(it, intent) }
        val reopened = savedInstanceState != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        setContent {
            PDFToolkitTheme {
                if (source == null) {
                    ViewerMessage(
                        stringResource(R.string.viewer_open_failed_title),
                        stringResource(R.string.viewer_open_failed_nothing),
                        stringResource(R.string.action_go_back),
                        ::finish
                    )
                } else if (several) {
                    SharedRoute(share, ::finish)
                } else {
                    val navController = rememberNavController()
                    NavHost(
                        navController, startDestination = START,
                        modifier = Modifier.fillMaxSize().background(Lightbox.colors.ground)
                    ) {
                        // With nothing above it, the back gesture finishes the activity, like the arrow.
                        composable(START) { DocumentRoute(source, name, navController, onLeave = ::finish, reopened = reopened, share = share) }
                        pdfToolScreens(navController)
                        pdfViewer(navController)
                    }
                }
            }
        }
    }

    /** Word files keep their extension even when the sending app hides it. */
    private fun nameFor(source: Uri, intent: Intent): String? {
        val name = OpenDocumentStore.queryName(this, source) ?: return null
        if (name.substringAfterLast('.', "").lowercase() in setOf("pdf", "doc", "docx")) return name
        val type = try {
            contentResolver.getType(source)
        } catch (e: SecurityException) {
            null
        } ?: intent.type
        return when (type) {
            WORD_NEW -> "$name.docx"
            WORD_OLD -> "$name.doc"
            else -> "$name.pdf"
        }
    }

    companion object {
        private const val START = "external_document"
        private const val WORD_NEW = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private const val WORD_OLD = "application/msword"
    }
}
