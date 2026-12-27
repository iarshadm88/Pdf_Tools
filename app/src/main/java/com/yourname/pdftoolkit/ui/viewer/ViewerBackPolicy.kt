package com.yourname.pdftoolkit.ui.viewer

/** What is open on top of the page, from the user's point of view. */
data class ViewerLayers(
    val isSaving: Boolean = false,
    val isPanelOpen: Boolean = false,
    val isSelectingPages: Boolean = false,
    val isSearching: Boolean = false,
    val isReadingAloud: Boolean = false,
    val isAnnotating: Boolean = false,
    /** A stamp, text or picture shows its handles. */
    val isItemSelected: Boolean = false,
    val hasUnsavedChanges: Boolean = false
)

enum class ViewerBackStep { WAIT, STOP_SELECTING, CLOSE_PANEL, CLOSE_SEARCH, STOP_READING, LET_GO, STOP_ANNOTATING, ASK_TO_SAVE, LEAVE }

/**
 * One rule for the back gesture and the arrow in the top bar: close things in order, then leave.
 * Leaving means the app that opened the PDF, or the screen inside this app it was opened from.
 */
fun nextBackStep(layers: ViewerLayers): ViewerBackStep = when {
    layers.isSaving -> ViewerBackStep.WAIT
    layers.isPanelOpen && layers.isSelectingPages -> ViewerBackStep.STOP_SELECTING
    layers.isPanelOpen -> ViewerBackStep.CLOSE_PANEL
    layers.isSearching -> ViewerBackStep.CLOSE_SEARCH
    layers.isReadingAloud -> ViewerBackStep.STOP_READING
    layers.isAnnotating && layers.isItemSelected -> ViewerBackStep.LET_GO
    layers.isAnnotating -> ViewerBackStep.STOP_ANNOTATING
    layers.hasUnsavedChanges -> ViewerBackStep.ASK_TO_SAVE
    else -> ViewerBackStep.LEAVE
}
