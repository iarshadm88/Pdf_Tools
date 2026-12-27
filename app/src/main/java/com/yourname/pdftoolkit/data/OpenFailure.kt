package com.yourname.pdftoolkit.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.system.ErrnoException
import android.system.OsConstants
import java.io.File
import java.io.FileNotFoundException

/**
 * Why a document from another app could not be copied in.
 *
 * @property detail who sent it and what went wrong, without the name or the place of the file.
 * @property allowHelps the file is on the phone, and access to files would let Folix read it.
 */
data class OpenFailure(val reason: Reason, val detail: String, val allowHelps: Boolean = false) {
    enum class Reason { ACCESS, GONE, EMPTY, FULL, INTERRUPTED }

    companion object {
        fun of(context: Context, source: Uri, error: Exception?): OpenFailure {
            val causes = generateSequence<Throwable>(error) { it.cause }.take(5).toList()
            val number = causes.filterIsInstance<ErrnoException>().firstOrNull()?.errno
            val reason = when {
                error == null -> Reason.EMPTY
                number == OsConstants.ENOSPC || number == OsConstants.EDQUOT -> Reason.FULL
                causes.any { it is SecurityException } || number == OsConstants.EACCES || number == OsConstants.EPERM ||
                    causes.any { it.message.orEmpty().contains("Permission denied", ignoreCase = true) } -> Reason.ACCESS
                error is FileNotFoundException -> Reason.GONE
                else -> Reason.INTERRUPTED
            }
            val sender = source.authority?.takeIf { it.isNotEmpty() } ?: source.scheme.orEmpty()
            return OpenFailure(
                reason, listOfNotNull(sender, error?.javaClass?.simpleName).joinToString(", "),
                allowHelps = reason in setOf(Reason.ACCESS, Reason.GONE) && placeOnPhone(source) != null && !DevicePdfs.hasAccess(context)
            )
        }
    }
}

/** What came of copying a document in: one of the two is there. */
class Imported(val document: StoredDocument?, val failure: OpenFailure?)

/**
 * The file in the phone's shared storage that [uri] names, where the address gives it away.
 * Never a file inside an app's own storage, ours included.
 */
internal fun placeOnPhone(uri: Uri): File? {
    val path = uri.path ?: return null
    val document = uri.lastPathSegment.orEmpty()
    val file = when {
        uri.authority == "com.android.externalstorage.documents" && document.startsWith("primary:") ->
            @Suppress("DEPRECATION") File(Environment.getExternalStorageDirectory(), document.removePrefix("primary:"))
        "/storage/" in path -> File(path.substring(path.indexOf("/storage/")))
        else -> return null
    }
    return file.takeIf { runCatching { it.canonicalPath }.getOrNull()?.startsWith("/storage/") == true }
}
