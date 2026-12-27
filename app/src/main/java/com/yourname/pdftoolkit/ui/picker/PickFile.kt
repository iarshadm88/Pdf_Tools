package com.yourname.pdftoolkit.ui.picker

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import com.yourname.pdftoolkit.data.DevicePdfs

/**
 * Asks for a PDF, a Word file or a picture, in place of Android's OpenDocument.
 *
 * With access to files, Folix shows its own list. Without it, Android's picker opens, which needs
 * no permission at all: nothing in the app depends on that access.
 */
class PickFile : ActivityResultContract<Array<String>, Uri?>() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        if (DevicePdfs.hasAccess(context)) PickerActivity.intent(context, input, several = false)
        else ActivityResultContracts.OpenDocument().createIntent(context, input)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        ActivityResultContracts.OpenDocument().parseResult(resultCode, intent)
}

/** The same for several files at once. They come back in the order they were tapped. */
class PickFiles : ActivityResultContract<Array<String>, List<@JvmSuppressWildcards Uri>>() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        if (DevicePdfs.hasAccess(context)) PickerActivity.intent(context, input, several = true)
        else ActivityResultContracts.OpenMultipleDocuments().createIntent(context, input)

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> =
        ActivityResultContracts.OpenMultipleDocuments().parseResult(resultCode, intent)
}
