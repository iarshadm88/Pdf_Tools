package com.yourname.pdftoolkit.ui.screens

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.DevicePdfs
import com.yourname.pdftoolkit.data.OpenFailure
import com.yourname.pdftoolkit.data.OpenFailure.Reason

/** Says why a document did not open, and offers what can help. */
@Composable
fun OpenFailedScreen(failure: OpenFailure, onRetry: () -> Unit, onChoose: () -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    // Asking again does not change these: the file has to come another way.
    val choose = failure.reason in setOf(Reason.HIDDEN, Reason.ACCESS, Reason.GONE)
    val visits = rememberVisits()
    // Back from the settings with access allowed: go on by itself.
    LaunchedEffect(visits) { if (failure.allowHelps && DevicePdfs.hasAccess(context)) onRetry() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) onRetry() }
    fun allow() {
        val pages = DevicePdfs.accessSettings(context)
        if (pages.isEmpty()) ask.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        else if (pages.none { runCatching { context.startActivity(it) }.isSuccess }) {
            Toast.makeText(context, R.string.files_phone_no_settings, Toast.LENGTH_LONG).show()
        }
    }
    ViewerMessage(
        title = stringResource(R.string.viewer_open_failed_title),
        text = stringResource(
            if (failure.allowHelps) R.string.viewer_open_failed_allow else when (failure.reason) {
                Reason.HIDDEN -> R.string.viewer_open_failed_hidden
                Reason.ACCESS -> R.string.viewer_open_failed_access
                Reason.GONE -> R.string.viewer_open_failed_gone
                Reason.EMPTY -> R.string.viewer_open_failed_empty
                Reason.FULL -> R.string.viewer_open_failed_full
                Reason.INTERRUPTED -> R.string.viewer_open_failed_interrupted
            }
        ),
        button = stringResource(if (failure.allowHelps) R.string.files_phone_allow else if (choose) R.string.viewer_open_choose else R.string.action_retry),
        onButton = { if (failure.allowHelps) allow() else if (choose) onChoose() else onRetry() },
        detail = stringResource(R.string.viewer_open_failed_detail, failure.detail),
        otherButton = stringResource(R.string.action_go_back),
        onOther = onLeave
    )
}
