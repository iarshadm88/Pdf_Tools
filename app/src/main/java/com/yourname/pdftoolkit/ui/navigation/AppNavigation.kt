/*
 * Modified from the original PDF Toolkit (Apache License 2.0): the viewer and the PDF tools
 * moved to PdfRoutes.kt, and documents from other apps to ViewerActivity.
 */
package com.yourname.pdftoolkit.ui.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.compose.currentBackStackEntryAsState
import com.yourname.pdftoolkit.ui.components.HistorySidebar
import com.yourname.pdftoolkit.ui.screens.*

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
    name: String?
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

    safeNavigate(navController, Screen.PdfViewer.createRoute(encodedUri, encodedName))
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

/**
 * Main navigation component with Bottom Navigation (2 tabs: Tools, Files)
 * and Settings accessible via top bar icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    startDestination: String = Screen.Tools.route
) {
    // Track current route
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    
    // Bottom bar is shown only on main tabs
    val showBottomBar = currentRoute in listOf(
        Screen.Tools.route,
        Screen.Files.route
    )
    
    // Top bar is shown only on main tabs
    val showTopBar = currentRoute in listOf(
        Screen.Tools.route,
        Screen.Files.route
    )
    
    // History sidebar state
    var isHistorySidebarOpen by remember { mutableStateOf(false) }

    // Snackbar for URI errors
    val snackbarHostState = remember { SnackbarHostState() }
    

    Box(modifier = modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // Each screen handles system bar insets itself (its own TopAppBar / Scaffold, or the
        // top and bottom bars below on the main tabs). Applying them here too doubled the gap
        // above every tool screen's title.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (showTopBar) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { isHistorySidebarOpen = true }) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = stringResource(R.string.nav_open_history)
                            )
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // App Icon
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PictureAsPdf,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(6.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = when (currentRoute) {
                                    Screen.Tools.route -> stringResource(R.string.app_name)
                                    Screen.Files.route -> stringResource(R.string.nav_tab_files)
                                    else -> stringResource(R.string.app_name)
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                safeNavigate(navController, Screen.Settings.route)
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.settings_title)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                BottomNavigationBar(
                    navController = navController,
                    currentRoute = currentRoute
                )
            }
        }
    ) { paddingValues ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Main Tabs
            composable(Screen.Tools.route) {
                ToolsScreen(
                    onNavigateToScreen = { screen ->
                        safeNavigate(navController, screen.route)
                    },
                    onNavigateToRoute = { route ->
                        safeNavigate(navController, route)
                    },
                    onOpenPdfViewer = { uri, name ->
                        navigateToPdfViewer(navController, uri, name)
                    }
                )
            }
            
            composable(Screen.Files.route) {
                FilesScreen(
                    onOpenPdfViewer = { uri, name ->
                        navigateToPdfViewer(navController, uri, name)
                    },
                    onOpenDocViewer = { uri, name ->
                        navigateToDocViewer(navController, uri, name)
                    }
                )
            }
            
            composable(Screen.Settings.route) {
                SettingsScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }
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
                DocToPdfScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onOpenPdfViewer = { uri, name ->
                        navigateToPdfViewer(navController, uri, name)
                    }
                )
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
    }
    
    // History Sidebar overlay
    HistorySidebar(
        isOpen = isHistorySidebarOpen,
        onClose = { isHistorySidebarOpen = false },
        onOpenFile = { uri ->
            isHistorySidebarOpen = false
            // Navigate to PDF viewer with the file
            navigateToPdfViewer(navController, uri, null)
        }
    )
    } // End Box
}

/**
 * Bottom Navigation Bar with 2 tabs (Tools, Files).
 */
@Composable
private fun BottomNavigationBar(
    navController: NavHostController,
    currentRoute: String?
) {
    NavigationBar {
        BottomNavTab.entries.forEach { tab ->
            val selected = when (tab) {
                BottomNavTab.TOOLS -> currentRoute == Screen.Tools.route
                BottomNavTab.FILES -> currentRoute == Screen.Files.route
            }
            
            val tabTitle = getTabTitle(tab)
            
            NavigationBarItem(
                icon = { 
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tabTitle
                    )
                },
                label = { Text(tabTitle) },
                selected = selected,
                onClick = {
                    val targetRoute = when (tab) {
                        BottomNavTab.TOOLS -> Screen.Tools.route
                        BottomNavTab.FILES -> Screen.Files.route
                    }
                    
                    safeNavigate(navController, targetRoute) {
                        // Pop up to start destination to avoid building up a stack
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        // Avoid multiple copies of the same destination
                        launchSingleTop = true
                        // Restore state when reselecting a previously selected item
                        restoreState = true
                    }
                }
            )
        }
    }
}

@Composable
private fun getTabTitle(tab: BottomNavTab): String {
    return when (tab) {
        BottomNavTab.TOOLS -> stringResource(R.string.nav_tab_tools)
        BottomNavTab.FILES -> stringResource(R.string.nav_tab_files)
    }
}
