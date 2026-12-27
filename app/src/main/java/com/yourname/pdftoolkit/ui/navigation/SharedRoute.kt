package com.yourname.pdftoolkit.ui.navigation

import android.net.Uri
import com.yourname.pdftoolkit.ui.picker.PickFiles
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.yourname.pdftoolkit.data.Received
import com.yourname.pdftoolkit.data.Share
import com.yourname.pdftoolkit.data.SharedFile
import com.yourname.pdftoolkit.data.SharedFiles
import com.yourname.pdftoolkit.data.SharedKind
import com.yourname.pdftoolkit.ui.screens.ConvertScreen
import com.yourname.pdftoolkit.ui.screens.ImageToolsScreen
import com.yourname.pdftoolkit.ui.screens.MergeScreen
import com.yourname.pdftoolkit.ui.screens.OcrScreen
import com.yourname.pdftoolkit.ui.screens.OpenFailedScreen
import com.yourname.pdftoolkit.ui.screens.SharedScreen
import com.yourname.pdftoolkit.ui.screens.SharedUse
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.util.safeLaunch

/** The files that arrived. The reasons for the others are not worth keeping. */
private val ReceivedSaver = listSaver<Received?, String>(
    save = { received -> received?.files.orEmpty().flatMap { listOf(it.uri.toString(), it.name, it.kind.name) } },
    restore = { saved ->
        if (saved.isEmpty()) null
        else Received(saved.chunked(3).map { SharedFile(Uri.parse(it[0]), it[1], SharedKind.valueOf(it[2])) }, emptyList())
    }
)

private const val HUB = "shared"

/** Pictures or several files from another app, the choice of what to do, and the tool that does it. */
@Composable
fun SharedRoute(sent: Share, onLeave: () -> Unit) {
    val context = LocalContext.current
    val navController = rememberNavController()
    var received by rememberSaveable(stateSaver = ReceivedSaver) { mutableStateOf<Received?>(null) }
    var share by remember { mutableStateOf(sent) }
    var arrived by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) { if (received == null) received = SharedFiles.receive(context, share) { arrived = it } }

    // When the sender keeps them out of reach, the person can still point at them.
    val picker = rememberLauncherForActivityResult(PickFiles()) { uris ->
        if (uris.isNotEmpty()) {
            share = Share(uris, null, emptyList(), null, emptySet())
            arrived = 0
            received = null
            attempt++
        }
    }
    val back: () -> Unit = { navController.popBackStack() }
    val files = received?.files.orEmpty()
    val mergeable = remember(files) { files.filter { it.kind != SharedKind.WORD }.map { it.uri } }
    NavHost(navController, startDestination = HUB, modifier = Modifier.fillMaxSize().background(Lightbox.colors.ground)) {
        composable(HUB) {
            val failure = received?.failures?.firstOrNull()
            if (failure != null && files.isEmpty()) OpenFailedScreen(
                failure, onRetry = { arrived = 0; received = null; attempt++ },
                onChoose = { picker.safeLaunch(OPENABLE + "image/*", context) }, onLeave = onLeave
            ) else SharedScreen(
                received, arrived, share.sources.size,
                onUse = { use, _ -> safeNavigate(navController, use.name) },
                onOpen = { navigateToPdfViewer(navController, it.uri, it.name) },
                onLeave = onLeave
            )
        }
        composable(SharedUse.MAKE_PDF.name) { ConvertScreen(back, initialImages = files.map { it.uri }) }
        composable(SharedUse.JOIN.name) { MergeScreen(back, initialUris = mergeable) }
        composable(SharedUse.READ_TEXT.name) { OcrScreen(back, initialPicture = files.firstOrNull()?.let { it.uri to it.name }) }
        mapOf(
            SharedUse.COMPRESS to "compress", SharedUse.RESIZE to "resize",
            SharedUse.CONVERT to "convert", SharedUse.CLEAN to "strip_metadata"
        ).forEach { (use, operation) ->
            composable(use.name) { ImageToolsScreen(operation, back, initialImages = files.map { it.uri }) }
        }
        pdfToolScreens(navController)
        pdfViewer(navController)
    }
}
