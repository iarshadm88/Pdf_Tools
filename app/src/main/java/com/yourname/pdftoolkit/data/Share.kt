package com.yourname.pdftoolkit.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import com.yourname.pdftoolkit.domain.operations.Tiffs
import com.yourname.pdftoolkit.ui.picker.OddPictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class SharedKind { PICTURE, PDF, WORD }

/** A file another app shared, copied in under its own name. */
data class SharedFile(val uri: Uri, val name: String, val kind: SharedKind)

/** What came of a share: the files that arrived, and why the others did not. */
data class Received(val files: List<SharedFile>, val failures: List<OpenFailure>)

/**
 * What another app handed over, as far as its request tells.
 *
 * @property names what it says the file is called, for when the file itself cannot be reached.
 * @property from the app that sent it. Only shown when something goes wrong.
 */
class Share(val sources: List<Uri>, val type: String?, val names: List<String>, val from: String?, private val extras: Set<String>) {

    fun kindOf(context: Context, source: Uri): SharedKind? {
        val own = try {
            context.contentResolver.getType(source)
        } catch (e: Exception) {
            null
        }
        val extension = OpenDocumentStore.queryName(context, source).orEmpty().substringAfterLast('.', "").lowercase()
        return listOf(own, type).firstNotNullOfOrNull(::kindOfType) ?: when (extension) {
            "pdf" -> SharedKind.PDF
            "doc", "docx" -> SharedKind.WORD
            in PICTURES -> SharedKind.PICTURE
            else -> null
        }
    }

    /** For the details under a failure. Says what can be told about the sender, not what the file is called. */
    internal fun describe(context: Context, source: Uri): String {
        val provider = source.authority?.let {
            runCatching { context.packageManager.resolveContentProvider(it, 0)?.packageName }.getOrNull()
        }
        val granted = context.checkCallingOrSelfUriPermission(source, Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        return listOfNotNull(
            "sent by ${from ?: "unknown"}", "found ${provider ?: "nothing"}", "permission " + (if (granted) "given" else "not given"),
            "type ${type ?: "none"}", extras.takeIf { it.isNotEmpty() }?.joinToString(" ", "with ") { it.substringAfterLast('.') }
        ).joinToString(", ")
    }

    companion object {
        private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff", "heic", "heif", "avif")

        private fun kindOfType(type: String?): SharedKind? = when {
            type == null || type.endsWith("/*") && type != "image/*" -> null
            type.startsWith("image/") -> SharedKind.PICTURE
            type == "application/pdf" -> SharedKind.PDF
            type == "application/msword" || type.endsWith("wordprocessingml.document") -> SharedKind.WORD
            else -> null
        }

        fun of(intent: Intent?, referrer: Uri? = null): Share {
            val clip = intent?.clipData
            val sources = when (intent?.action) {
                Intent.ACTION_VIEW -> listOfNotNull(intent.data)
                Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                    // Which of the two an app fills in, and as one or as a list, does not always match the action.
                    val one = runCatching { IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull()
                    val list = runCatching { IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull()
                    list.orEmpty().filterNotNull().ifEmpty { listOfNotNull(one) }.ifEmpty {
                        (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri }
                    }
                }
                else -> emptyList()
            }.distinct()
            val said = if (sources.size != 1 || intent == null) emptyList() else runCatching {
                listOf(Intent.EXTRA_TITLE, Intent.EXTRA_SUBJECT, Intent.EXTRA_TEXT).map { intent.getCharSequenceExtra(it) } +
                    clip?.description?.label + clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
            }.getOrDefault(emptyList())
            return Share(
                sources, intent?.type,
                said.mapNotNull { it?.toString()?.trim()?.substringAfterLast('/')?.takeIf { name -> name.length in 1..255 } }.distinct(),
                referrer?.host, runCatching { intent?.extras?.keySet()?.toSet() }.getOrNull().orEmpty()
            )
        }
    }
}

/** Copies in what other apps hand over. */
object SharedFiles {
    private val OUT_OF_REACH = setOf(OpenFailure.Reason.HIDDEN, OpenFailure.Reason.ACCESS, OpenFailure.Reason.GONE)

    /**
     * Like [OpenDocumentStore.importOrExplain], but does not give up at once: a sender that is just
     * starting gets a second chance, and a PDF that is on the phone under the name the sender gave is
     * opened from there.
     */
    suspend fun document(context: Context, source: Uri, name: String?, reopened: Boolean, share: Share?): Imported {
        var result = OpenDocumentStore.importOrExplain(context, source, name, reopened)
        if (result.failure?.reason == OpenFailure.Reason.HIDDEN) {
            delay(600)
            result = OpenDocumentStore.importOrExplain(context, source, name, reopened)
        }
        val failure = result.failure
        if (failure == null || share == null || failure.reason !in OUT_OF_REACH) return result
        val file = DevicePdfs.findByName(context, share.names)
        val found = file?.let { OpenDocumentStore.importOrExplain(context, Uri.fromFile(it), it.name).document }
        return if (found != null) Imported(found, null)
        else Imported(null, failure.copy(detail = failure.detail + ", " + share.describe(context, source)))
    }

    suspend fun receive(context: Context, share: Share, onProgress: (Int) -> Unit = {}): Received = withContext(Dispatchers.IO) {
        val files = mutableListOf<SharedFile>()
        val failures = mutableListOf<OpenFailure>()
        share.sources.forEachIndexed { index, source ->
            val kind = share.kindOf(context, source)
            if (kind == SharedKind.PICTURE) try {
                val picture = picture(context, source, share.type)
                if (Tiffs.isOne(picture)) OddPictures.pages(context, OpenDocumentStore.uriFor(context, picture)).forEach { files += SharedFile(it, OpenDocumentStore.queryName(context, it) ?: picture.name, kind) }
                else files += SharedFile(OpenDocumentStore.uriFor(context, picture), pictureName(context, source, share.type), kind)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = OpenFailure.of(context, source, e.takeIf { it !is NothingInside })
                failures += failure.copy(detail = failure.detail + ", " + share.describe(context, source))
            } else {
                val name = OpenDocumentStore.queryName(context, source)
                val result = document(context, source, if (kind == SharedKind.WORD && name != null && !name.contains(".doc", true)) "$name.docx" else name, false, share)
                result.document?.let {
                    val word = it.file.extension.lowercase() in setOf("doc", "docx")
                    files += SharedFile(it.uri, it.file.name, if (word) SharedKind.WORD else SharedKind.PDF)
                }
                result.failure?.let { failures += it }
            }
            onProgress(index + 1)
        }
        Received(files, failures)
    }

    private class NothingInside : java.io.IOException()

    private fun pictureName(context: Context, source: Uri, type: String?): String {
        val name = OpenDocumentStore.queryName(context, source)?.takeIf { it.isNotBlank() } ?: "picture"
        if (name.substringAfterLast('.', "").length in 3..4) return name
        val own = runCatching { context.contentResolver.getType(source) }.getOrNull() ?: type
        return name + "." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(own) ?: "jpg")
    }

    private suspend fun picture(context: Context, source: Uri, type: String?): java.io.File {
        val target = OpenDocumentStore.newPictureFile(context, pictureName(context, source, type))
        try {
            val input = OpenDocumentStore.open(context, source) ?: throw java.io.FileNotFoundException("Nothing was sent")
            input.use { from -> target.outputStream().use { from.copyTo(it) } }
            if (target.length() == 0L) throw NothingInside()
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return target
    }
}
