package com.yourname.pdftoolkit.scan

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * Google's document scanner: finds the edges, takes the picture, straightens the page and cleans it.
 * It runs on the phone, in Google Play services, with their camera permission. Folix gets finished pages.
 */
object SmartDocScanner {
    val isAvailable: Boolean = true

    fun startScan(
        activity: Activity,
        pageLimit: Int,
        onLaunch: (IntentSender) -> Unit,
        onError: (Exception) -> Unit
    ) {
        try {
            val options = GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(pageLimit)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
            val client = GmsDocumentScanning.getClient(options)
            client.getStartScanIntent(activity)
                .addOnSuccessListener { intentSender: IntentSender -> onLaunch(intentSender) }
                .addOnFailureListener { e -> onError(e as? Exception ?: Exception(e)) }
        } catch (e: Exception) {
            onError(e)
        }
    }

    /** The scanned pages, as pictures. They can only be read for a moment. */
    fun pages(data: Intent?): List<Uri> = try {
        GmsDocumentScanningResult.fromActivityResultIntent(data)?.pages.orEmpty().map { it.imageUri }
    } catch (e: Exception) {
        emptyList()
    }
}
