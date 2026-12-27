package com.yourname.pdftoolkit.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A picture on the phone. [album] is the name of the folder it is in, as a gallery shows it. */
data class DevicePicture(val path: String, val name: String, val album: String, val changed: Long, val uri: Uri)

/** The pictures on the phone, from Android's own index. Needs the same access as [DevicePdfs]. */
object DevicePictures {
    private const val TAG = "DevicePictures"

    /** Newest first. */
    suspend fun list(context: Context): List<DevicePicture> = withContext(Dispatchers.IO) {
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        @Suppress("DEPRECATION")
        val columns = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DATA, MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.SIZE, MediaStore.Images.Media.MIME_TYPE
        )
        val found = mutableListOf<DevicePicture>()
        try {
            context.contentResolver.query(images, columns, null, null, "${MediaStore.Images.Media.DATE_MODIFIED} DESC")?.use { rows ->
                while (rows.moveToNext()) {
                    val file = File(rows.getString(1) ?: continue)
                    // Drawings made of lines are not pictures the tools can read.
                    if (rows.getLong(4) <= 0 || rows.getString(5).orEmpty().contains("svg")) continue
                    // The index can lag behind: skip what was deleted since.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !file.exists()) continue
                    found += DevicePicture(
                        file.path, file.name, rows.getString(2) ?: file.parentFile?.name.orEmpty(), rows.getLong(3) * 1000,
                        ContentUris.withAppendedId(images, rows.getLong(0))
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "The index could not be read: ${e.javaClass.simpleName}")
        }
        found
    }

    /** The albums, the one with the newest picture first. */
    fun albums(pictures: List<DevicePicture>): List<String> = pictures.map { it.album }.filter { it.isNotBlank() }.distinct()

    /** See [DevicePdfs.shareable]. A name without an ending says nothing of the kind of file, so Android's address stays. */
    fun shareable(context: Context, picture: DevicePicture): Uri =
        if ('.' !in picture.name) picture.uri
        else runCatching { OpenDocumentStore.uriFor(context, File(picture.path)) }.getOrDefault(picture.uri)
}
