/*
 * Modified from the original PDF Toolkit (Apache License 2.0): the viewer and the PDF tools
 * moved to PdfRoutes.kt, and documents from other apps to ViewerActivity.
 */
package com.yourname.pdftoolkit.ui.navigation

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.data.OpenDocumentStore
import com.yourname.pdftoolkit.ui.design.FloatingSurface
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.LightboxMotion
import com.yourname.pdftoolkit.ui.design.LightboxSheet
import com.yourname.pdftoolkit.ui.screens.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.ViewerTools
import com.yourname.pdftoolkit.util.safeLaunch

internal fun safeNavigate(
    navController: NavHostController,
    route: String?,
    navOptions: (androidx.navigation.NavOptionsBuilder.() -> Unit)? = null
) {
    if (route.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "Navigation skipped: empty route")
        return
    }

    try {
        if (navOptions != null) {
            navController.navigate(route, navOptions)
        } else {
            navController.navigate(route)
        }
    } catch (e: IllegalArgumentException) {
        android.util.Log.e("AppNavigation", "Navigation failed for route: $route", e)
    } catch (e: IllegalStateException) {
        android.util.Log.e("AppNavigation", "Navigation state invalid for route: $route", e)
    }
}

internal fun navigateToPdfViewer(
    navController: NavHostController,
    uri: Uri?,
    name: String?,
    tool: String? = null
) {
    val uriString = uri?.toString().orEmpty()
    if (uriString.isBlank()) {
        android.util.Log.w("AppNavigation", "PDF viewer navigation skipped: empty URI")
        return
    }

    val encodedUri = Uri.encode(uriString)
    val encodedName = Uri.encode(name.orEmpty())
    if (encodedUri.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "PDF viewer navigation skipped: invalid encoded arguments")
        return
    }

    safeNavigate(navController, Screen.PdfViewer.createRoute(encodedUri, encodedName, tool))
}

internal fun navigateToDocViewer(
    navController: NavHostController,
    uri: Uri?,
    name: String?
) {
    val uriString = uri?.toString().orEmpty()
    if (uriString.isBlank()) {
        android.util.Log.w("AppNavigation", "Doc viewer navigation skipped: empty URI")
        return
    }

    val encodedUri = Uri.encode(uriString)
    val encodedName = Uri.encode(name?.takeIf { it.isNotBlank() } ?: "Document")
    if (encodedUri.isNullOrBlank() || encodedName.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "Doc viewer navigation skipped: invalid encoded arguments")
        return
    }

    safeNavigate(navController, Screen.DocViewer.createRoute(encodedUri, encodedName))
}

private val MAIN_ROUTES = listOf(Screen.Start.route, Screen.Files.route, Screen.Tools.route)
internal val OPENABLE = arrayOf(
    "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword"
)

/** Room at the end of a main screen, so nothing stays hidden behind the floating bar. */
private val BAR_SPACE = 112.dp

/** The app's own side: home, files, tools and settings, with the bar that floats over them. */
@Composable
fun AppNavigation(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    startDestination: String = Screen.Start.route,
    /** A tool to open at once, asked for from outside. */
    openTool: String? = null,
    onToolOpened: () -> Unit = {}
) {
    val context = LocalContext.current
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val open: (Uri, String?) -> Unit = { uri, name -> navigateToPdfViewer(navController, uri, name) }

    // The viewer copies the document in at once, so this access is only needed for a moment.
    val picker = rememberLauncherForActivityResult(PickFile()) { uri ->
        if (uri != null) open(uri, OpenDocumentStore.queryName(context, uri))
    }
    // Kept, because Android may start this screen anew while somebody is choosing.
    var waiting by rememberSaveable { mutableStateOf<String?>(null) }
    val toolPicker = rememberLauncherForActivityResult(PickFile()) { uri ->
        if (uri != null) navigateToPdfViewer(navController, uri, OpenDocumentStore.queryName(context, uri), waiting)
        waiting = null
    }
    val pick: () -> Unit = { picker.safeLaunch(OPENABLE, context) }
    val settings: () -> Unit = { safeNavigate(navController, Screen.Settings.route) }
    val useTool: (ToolItem) -> Unit = { tool ->
        if (tool.id == "view_pdf") pick()
        else if (tool.id in ViewerTools.startInViewer) {
            ViewerTools.remember(context, tool.id)
            waiting = tool.id
            toolPicker.safeLaunch(arrayOf("application/pdf"), context)
        } else {
            ViewerTools.remember(context, tool.id)
            safeNavigate(
                navController,
                if (tool.screen == Screen.ImageTools) Screen.getRouteForToolId(tool.id) else tool.screen.route
            )
        }
    }
    fun showTab(target: String) = safeNavigate(navController, target) {
        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    var adding by rememberSaveable { mutableStateOf(false) }
    // Only once there is a screen to open it on.
    LaunchedEffect(openTool, entry != null) {
        if (openTool != null && entry != null) {
            onToolOpened()
            getAllTools().firstOrNull { it.id == openTool }?.let(useTool)
        }
    }

    Box(modifier.fillMaxSize().background(Lightbox.colors.ground)) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize(),
            enterTransition = { fadeIn(tween(LightboxMotion.QUICK)) },
            exitTransition = { fadeOut(tween(LightboxMotion.QUICK)) }
        ) {
            composable(Screen.Start.route) {
                HomeScreen(open, pick, { showTab(Screen.Files.route) }, settings, useTool, BAR_SPACE)
            }
            composable(Screen.Files.route) { FilesScreen(open, settings, BAR_SPACE) }
            composable(Screen.Tools.route) { ToolsScreen(useTool, settings, BAR_SPACE) }
            composable(Screen.Settings.route) {
                SettingsScreen(onNavigateBack = { navController.popBackStack() }, onAbout = { safeNavigate(navController, Screen.About.route) })
            }
            composable(Screen.About.route) { AboutScreen(onBack = { navController.popBackStack() }) }
            // The viewer and every tool that works on an open PDF
            pdfViewer(navController)
            pdfToolScreens(navController)

            // Tools that start from something other than a PDF

            composable(Screen.Convert.route) {
                ConvertScreen(onNavigateBack = { navController.popBackStack() })
            }

            composable(Screen.HtmlToPdf.route) {
                HtmlToPdfScreen(onNavigateBack = { navController.popBackStack() })
            }

            composable(Screen.ScanToPdf.route) {
                ScanToPdfScreen(onNavigateBack = { navController.popBackStack() })
            }

            composable(Screen.DocToPdf.route) {
                DocToPdfScreen(onNavigateBack = { navController.popBackStack() })
            }

            composable(
                route = Screen.DocViewer.route,
                arguments = listOf(
                    navArgument("uri") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("name") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = "Document"
                    }
                )
            ) { backStackEntry ->
                val uriString = backStackEntry.arguments?.getString("uri") ?: ""
                val name = backStackEntry.arguments?.getString("name") ?: "Document"
                if (uriString.isEmpty()) {
                    LaunchedEffect(Unit) { navController.popBackStack() }
                } else {
                    DocxViewerScreen(
                        uriString = Uri.decode(uriString),
                        displayName = Uri.decode(name),
                        onNavigateBack = { navController.popBackStack() },
                        onOpenPdfViewer = { uri, pdfName ->
                            navigateToPdfViewer(navController, uri, pdfName)
                        }
                    )
                }
            }
            
            composable(
                route = Screen.ImageTools.route,
                arguments = listOf(
                    navArgument("operation") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = "resize"
                    }
                )
            ) { backStackEntry ->
                val operation = backStackEntry.arguments?.getString("operation") ?: "resize"
                ImageToolsScreen(
                    initialOperation = operation,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

        }

        AnimatedVisibility(
            route in MAIN_ROUTES, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(LightboxMotion.QUICK)), exit = fadeOut(tween(LightboxMotion.QUICK))
        ) { MainBar(route, ::showTab, { adding = true }, pick) }

        BackHandler(adding) { adding = false }
        AddSheet(adding, { adding = false }) { toolId ->
            adding = false
            useTool(getAllTools().first { it.id == toolId })
        }
    }
}

/** The ways to a PDF: one that exists, or a new one. By the tool that does it. */
private val WAYS_IN = listOf(
    Triple("view_pdf", LightboxIcons.Folder, R.string.home_open),
    Triple("scan_to_pdf", LightboxIcons.Scan, R.string.add_scan),
    Triple("image_to_pdf", LightboxIcons.Image, R.string.add_photos),
    Triple("doc_to_pdf", LightboxIcons.Word, R.string.add_word),
    Triple("merge", LightboxIcons.Merge, R.string.add_merge)
)

/** What the plus button offers. */
@Composable
private fun BoxScope.AddSheet(visible: Boolean, onDismiss: () -> Unit, onTool: (String) -> Unit) =
    LightboxSheet(visible, stringResource(R.string.add_title), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
            WAYS_IN.forEach { (tool, icon, name) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(role = Role.Button) { onTool(tool) }
                        .heightIn(min = 68.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(48.dp).background(Lightbox.colors.ground, CircleShape), Alignment.Center) {
                        Icon(icon, null, tint = Lightbox.colors.ink)
                    }
                    Text(
                        stringResource(name), style = MaterialTheme.typography.titleMedium, color = Lightbox.colors.ink,
                        modifier = Modifier.padding(start = 16.dp)
                    )
                }
            }
        }
    }

/** Home, Files, Tools, and the button that brings in a PDF. Holding it goes straight to opening one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainBar(route: String?, onTab: (String) -> Unit, onAdd: () -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp).widthIn(max = 520.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        FloatingSurface(Modifier.weight(1f)) {
            Row(Modifier.padding(6.dp)) {
                listOf(
                    Screen.Start.route to R.string.nav_tab_home,
                    Screen.Files.route to R.string.nav_tab_files,
                    Screen.Tools.route to R.string.nav_tab_tools
                ).forEach { (target, name) ->
                    val on = route == target
                    Box(
                        Modifier.weight(1f).clip(CircleShape)
                            .background(if (on) Lightbox.colors.ink else Color.Transparent)
                            .selectable(selected = on, role = Role.Tab) { if (!on) onTab(target) }
                            .heightIn(min = 52.dp).padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            stringResource(name), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                            color = if (on) Lightbox.colors.ground else Lightbox.colors.ink
                        )
                    }
                }
            }
        }
        val label = stringResource(R.string.add_title)
        Box(
            Modifier.size(64.dp).shadow(6.dp, CircleShape).background(Lightbox.colors.accent, CircleShape).clip(CircleShape)
                .combinedClickable(
                    role = Role.Button, onLongClickLabel = stringResource(R.string.home_open), onLongClick = onOpen, onClick = onAdd
                ).semantics { contentDescription = label },
            contentAlignment = Alignment.Center
        ) { Icon(LightboxIcons.Plus, null, tint = Color.White) }
    }
}
