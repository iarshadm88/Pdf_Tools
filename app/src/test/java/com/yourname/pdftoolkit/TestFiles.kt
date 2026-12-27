package com.yourname.pdftoolkit

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import org.robolectric.Robolectric
import java.io.File

object TestFiles {
    /**
     * FileProvider remembers its folders for the life of the process. Robolectric gives every
     * test new folders in the same process, so the memory has to go between tests.
     */
    fun resetFileProvider() {
        FileProvider::class.java.getDeclaredField("sCache").run {
            isAccessible = true
            (get(null) as MutableMap<*, *>).clear()
        }
    }

    /** Makes a picture file, and the phone's index of pictures holding [files], the first the newest. */
    fun picture(file: File, color: Int): File = file.apply {
        parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    fun gallery(files: List<File>) {
        Gallery.files = files
        Robolectric.buildContentProvider(Gallery::class.java).create(ProviderInfo().apply { authority = "media"; grantUriPermissions = true })
    }

    class Gallery : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?): Cursor {
            val rows = MatrixCursor(columns)
            if ("images" in uri.pathSegments) files.forEachIndexed { index, file ->
                rows.addRow(columns!!.map {
                    when (it) {
                        "_id" -> index
                        "_data" -> file.path
                        "bucket_display_name" -> file.parentFile!!.name
                        "date_modified" -> System.currentTimeMillis() / 1000 - index * 86_400
                        "_size" -> file.length()
                        else -> "image/jpeg"
                    }
                })
            }
            return rows
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(files[uri.lastPathSegment!!.toInt()], ParcelFileDescriptor.MODE_READ_ONLY)

        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, changes: ContentValues?, where: String?, values: Array<String>?) = 0

        companion object { var files: List<File> = emptyList() }
    }
}
