package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.util.Log

/** Pictures added to a page. Photos often lie on their side in the file, with a note of how to turn them. */
internal object Pictures {
    private const val TAG = "Pictures"

    /** Null if it cannot be read. */
    fun load(context: Context, uri: Uri, maxPx: Float): Bitmap? = try {
        val bounds = bounds(context, uri)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > maxPx) inSampleSize *= 2
        }
        val stored = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val upright = uprightMatrix(orientation(context, uri))
        if (stored == null || upright.isIdentity) stored
        else Bitmap.createBitmap(stored, 0, 0, stored.width, stored.height, upright, true).also { if (it !== stored) stored.recycle() }
    } catch (e: Exception) {
        Log.w(TAG, "Could not read an inserted picture: ${e.javaClass.simpleName}")
        null
    }

    /** Width divided by height, the right way up. */
    fun shape(context: Context, uri: Uri): Float = try {
        val bounds = bounds(context, uri)
        val shape = if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else 1f
        if (orientation(context, uri) >= ExifInterface.ORIENTATION_TRANSPOSE) 1f / shape else shape
    } catch (e: Exception) {
        1f
    }

    private fun bounds(context: Context, uri: Uri) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, this) }
    }

    private fun orientation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    internal fun uprightMatrix(orientation: Int) = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
        }
    }
}
