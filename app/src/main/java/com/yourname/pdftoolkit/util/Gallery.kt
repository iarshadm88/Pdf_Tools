package com.yourname.pdftoolkit.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** Puts pictures among the others on the phone, in Pictures/Folix. */
object Gallery {
    /** @param title without the extension. Null if it could not be saved. */
    suspend fun save(context: Context, title: String, extension: String, mimeType: String, write: (OutputStream) -> Unit): Uri? = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "$title.$extension")
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Folix")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
                try {
                    resolver.openOutputStream(uri)!!.use(write)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                uri
            } else {
                @Suppress("DEPRECATION")
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Folix").apply { mkdirs() }
                val file = File(folder, "$title.$extension")
                file.outputStream().use(write)
                val values = ContentValues().apply {
                    @Suppress("DEPRECATION")
                    put(MediaStore.Images.Media.DATA, file.absolutePath)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                }
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                Uri.fromFile(file)
            }
        } catch (e: Exception) {
            android.util.Log.w("Gallery", "Not saved: ${e.javaClass.simpleName}")
            null
        }
    }
}
