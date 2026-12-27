package com.yourname.pdftoolkit.ui.picker

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.theme.PDFToolkitTheme

/** Folix's own list to choose from. Answers the way Android's picker does. See [PickFile]. */
class PickerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val types = intent.getStringArrayExtra(TYPES) ?: arrayOf(PDF)
        val several = intent.getBooleanExtra(SEVERAL, false)
        setContent {
            PDFToolkitTheme {
                PickerScreen(
                    extensions = extensions(types), pictures = types.any { it.startsWith("image/") }, several = several,
                    onPicked = ::answer, onElsewhere = { elsewhere(types, several) }, onLeave = ::finish
                )
            }
        }
    }

    private fun answer(files: List<Uri>) {
        val first = files.firstOrNull() ?: return
        val clip = ClipData.newRawUri(null, first)
        files.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        setResult(Activity.RESULT_OK, Intent().setData(first).apply { clipData = clip })
        finish()
    }

    /** Android's picker takes over. Its answer goes to whoever asked, with the permission that comes with it. */
    private fun elsewhere(types: Array<String>, several: Boolean) {
        val system = if (several) ActivityResultContracts.OpenMultipleDocuments().createIntent(this, types)
        else ActivityResultContracts.OpenDocument().createIntent(this, types)
        try {
            startActivity(system.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT))
            finish()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.picker_no_other, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val TYPES = "types"
        private const val SEVERAL = "several"
        private const val PDF = "application/pdf"

        fun intent(context: Context, types: Array<String>, several: Boolean): Intent =
            Intent(context, PickerActivity::class.java).putExtra(TYPES, types).putExtra(SEVERAL, several)

        internal fun extensions(types: Array<String>): Set<String> = types.flatMap {
            when {
                it == PDF -> listOf("pdf")
                it == "application/msword" -> listOf("doc")
                it.endsWith("wordprocessingml.document") -> listOf("docx")
                else -> emptyList()
            }
        }.toSet()
    }
}
