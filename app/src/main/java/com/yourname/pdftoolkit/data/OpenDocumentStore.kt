package com.yourname.pdftoolkit.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.yourname.pdftoolkit.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * A document the app is working on: our own copy, under its real name.
 *
 * @property key identifies the content, so the same PDF opened twice from WhatsApp is recognised.
 */
data class StoredDocument(val key: String, val file: File, val uri: Uri) {
    /** Name without the extension, as people know it. */
    val title: String get() = file.nameWithoutExtension
}

/**
 * Keeps copies of opened documents in `cache/open_docs/<key>/<real name>`.
 *
 * While the viewer, or a tool it opened, is using a document it holds a lease, and nothing
 * may delete it. Without a lease, a document is removed once it is old and no longer listed
 * under recent files.
 */
object OpenDocumentStore {
    private const val TAG = "OpenDocumentStore"
    const val DIR = "open_docs"
    private const val SHARED_DIR = "shared_pages"
    val OWN_DIRS = setOf(DIR, SHARED_DIR)
    /** The note a viewer leaves about changes that are not saved yet. */
    const val CHANGES = "changes.json"
    private const val MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000
    private const val SHARED_MAX_AGE_MS = 24L * 60 * 60 * 1000

    private val leases = mutableMapOf<String, Int>()

    fun root(context: Context): File = File(context.cacheDir, DIR)

    /** Copies [source] in, or returns the existing copy when it is already here. */
    suspend fun import(context: Context, source: Uri, displayName: String?): StoredDocument? =
        importOrExplain(context, source, displayName).document

    /**
     * The same, with the reason when it does not work.
     *
     * @param reopened Android brought the document back, from the list of recent apps for example.
     * The other app's permission has often ended by then, so the copy from last time is used.
     */
    suspend fun importOrExplain(context: Context, source: Uri, displayName: String?, reopened: Boolean = false): Imported =
        withContext(Dispatchers.IO) {
            find(context, source)?.let { return@withContext Imported(it, null) }
            val root = root(context).apply { mkdirs() }
            var incoming: File? = null
            fun failed(error: Exception?): Imported {
                val kept = if (reopened) lastCopy(context, source) else null
                return if (kept != null) Imported(kept, null) else Imported(null, OpenFailure.of(context, source, error))
            }
            try {
                incoming = File.createTempFile("incoming_", ".tmp", root)
                val digest = MessageDigest.getInstance("SHA-256")
                val input = open(context, source) ?: throw java.io.FileNotFoundException("Nothing was sent")
                input.use { stream ->
                    incoming.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val read = stream.read(buffer)
                            if (read < 0) break
                            digest.update(buffer, 0, read)
                            out.write(buffer, 0, read)
                        }
                    }
                }
                if (incoming.length() == 0L) return@withContext failed(null)
                val key = digest.digest().take(16).joinToString("") { "%02x".format(it) }
                val name = safeFileName(displayName ?: queryName(context, source) ?: "document.pdf")
                val dir = File(root, key).apply { mkdirs() }
                val target = File(dir, name)
                if (!target.exists() || target.length() != incoming.length()) {
                    target.delete()
                    if (!incoming.renameTo(target)) incoming.copyTo(target, overwrite = true)
                }
                target.setLastModified(System.currentTimeMillis())
                val document = describe(context, key, target)
                rememberCopy(context, source, document)
                Imported(document, null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not copy the document", e)
                failed(e)
            } finally {
                incoming?.delete()
            }
        }

    private fun copies(context: Context) = context.getSharedPreferences("opened_copies", Context.MODE_PRIVATE)

    /** The address is only kept as a fingerprint. */
    private fun fingerprint(source: Uri) = MessageDigest.getInstance("SHA-256")
        .digest(source.toString().toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    private fun rememberCopy(context: Context, source: Uri, document: StoredDocument) {
        val copies = copies(context)
        val gone = copies.all.filterValues { it !is String || find(context, Uri.parse(it)) == null }.keys
        copies.edit().apply { gone.forEach(::remove) }.putString(fingerprint(source), document.uri.toString()).apply()
    }

    private fun lastCopy(context: Context, source: Uri): StoredDocument? =
        copies(context).getString(fingerprint(source), null)?.let { find(context, Uri.parse(it)) }

    /** The stored document behind one of our own URIs, or null if it is not ours or is gone. */
    fun find(context: Context, uri: Uri): StoredDocument? {
        if (uri.authority != authority(context)) return null
        val segments = uri.pathSegments
        val at = segments.indexOf(DIR)
        if (at < 0 || segments.size != at + 3) return null
        val key = segments[at + 1]
        val file = File(File(root(context), key), segments[at + 2])
        return if (file.isFile && file.length() > 0) describe(context, key, file) else null
    }

    /** Deletes our copy, unless it is being used right now. */
    fun forget(context: Context, document: StoredDocument) {
        if (synchronized(leases) { (leases[document.key] ?: 0) > 0 }) return
        File(root(context), document.key).deleteRecursively()
    }

    /** Our copy under another name. Null if it is being used right now. */
    fun rename(context: Context, document: StoredDocument, name: String): StoredDocument? {
        if (synchronized(leases) { (leases[document.key] ?: 0) > 0 }) return null
        val target = File(document.file.parentFile, safeFileName(name))
        if (!document.file.renameTo(target)) return null
        val renamed = describe(context, document.key, target)
        val copies = copies(context)
        copies.edit().apply { copies.all.filterValues { it == document.uri.toString() }.keys.forEach { putString(it, renamed.uri.toString()) } }.apply()
        return renamed
    }

    private fun describe(context: Context, key: String, file: File) =
        StoredDocument(key, file, uriFor(context, file))

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, authority(context), file)

    private fun authority(context: Context) = "${context.packageName}.provider"

    /** A file for a changed or unlocked version, kept under the same visible name. */
    fun versionFile(context: Context, document: StoredDocument, kind: String): File =
        File(File(root(context), document.key), kind).apply { mkdirs() }.let { File(it, document.file.name) }

    /** A new temporary file to hand to another app. It is cleared on a later launch. */
    fun newSharedFile(context: Context, fileName: String): File =
        File(File(context.cacheDir, SHARED_DIR), System.nanoTime().toString()).apply { mkdirs() }
            .let { File(it, safeFileName(fileName)) }

    /** The same for a file of any kind, whose [name] is already safe. */
    fun newAnyFile(context: Context, name: String): File =
        File(File(context.cacheDir, SHARED_DIR), System.nanoTime().toString()).apply { mkdirs() }.let { File(it, name) }

    /** The same for a picture that came in. */
    fun newPictureFile(context: Context, fileName: String): File =
        File(File(context.cacheDir, SHARED_DIR), System.nanoTime().toString()).apply { mkdirs() }.let {
            val extension = fileName.substringAfterLast('.').filter(Char::isLetterOrDigit).lowercase().ifEmpty { "jpg" }
            File(it, safeFileName(fileName.substringBeforeLast('.')).removeSuffix(".pdf") + "." + extension)
        }

    fun acquire(key: String) = synchronized(leases) {
        leases[key] = (leases[key] ?: 0) + 1
    }

    fun release(key: String) = synchronized(leases) {
        val left = (leases[key] ?: 0) - 1
        if (left > 0) leases[key] = left else leases.remove(key)
        Unit
    }

    fun isInUse(key: String): Boolean = synchronized(leases) { key in leases }

    /** Runs at launch. Removes old documents nobody uses, and old shared files. */
    suspend fun cleanUp(context: Context, now: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            val recent = try {
                AppDatabase.getDatabase(context).recentFilesDao().getAll().map { it.uriString }
            } catch (e: Exception) {
                // Without the list we cannot tell what is still needed, so keep everything.
                return@withContext
            }
            cleanUp(context, recent, now)
        }

    internal fun cleanUp(context: Context, recentUris: List<String>, now: Long) {
        root(context).listFiles()?.forEach { entry ->
            val newest = entry.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() }
                ?: entry.lastModified()
            val old = now - newest > MAX_AGE_MS
            val listed = recentUris.any { it.contains("/${entry.name}/") }
            if (old && !listed && !isInUse(entry.name)) entry.deleteRecursively()
            else if (!isInUse(entry.name)) {
                // Left by an app that was stopped. Changes can be brought back for a while, an unlocked copy must go.
                File(entry, "unlocked").deleteRecursively()
                File(entry, "lines").listFiles()?.forEach { made ->
                    // Without the note nobody can find them again. A PDF with a password never has one.
                    val note = File(made, CHANGES)
                    if (!note.isFile || now - note.lastModified() > MAX_AGE_MS) made.deleteRecursively()
                }
            }
        }
        File(context.cacheDir, SHARED_DIR).listFiles()?.forEach { entry ->
            if (now - entry.lastModified() > SHARED_MAX_AGE_MS) entry.deleteRecursively()
        }
    }

    internal suspend fun open(context: Context, uri: Uri): InputStream? = when (uri.scheme) {
        "file" -> uri.path?.let { File(it).inputStream() }
        else -> try {
            context.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            // Some file managers name the file but forget the permission. With access to files that is enough.
            val file = placeOnPhone(uri)?.takeIf { it.isFile && it.canRead() }
                ?: uri.pathSegments.takeIf { uri.scheme == "content" && it.size > 1 }?.let { DevicePdfs.findBySender(context, it) }
            file?.inputStream() ?: throw e
        }
    }

    fun queryName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment
    } catch (e: Exception) {
        uri.lastPathSegment
    }

    /** Makes [name] safe for the file system without making it unrecognisable. */
    internal fun safeFileName(name: String): String {
        val cleaned = name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) ' ' else it }
            .joinToString("").replace(Regex("\\s+"), " ").trim()
        val extension = cleaned.substringAfterLast('.', "").lowercase()
            .takeIf { it in setOf("pdf", "docx", "doc") }
        val base = (if (extension != null) cleaned.substringBeforeLast('.') else cleaned)
            .trim(' ', '.').ifEmpty { "document" }
        // 255 bytes is the limit on Android; leave room for non-Latin letters.
        var end = base.length
        while (base.substring(0, end).toByteArray().size > 200) end--
        if (end in 1 until base.length && base[end - 1].isHighSurrogate()) end--
        return "${base.substring(0, end).trim()}.${extension ?: "pdf"}"
    }
}
