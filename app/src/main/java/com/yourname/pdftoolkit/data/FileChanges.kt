package com.yourname.pdftoolkit.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.yourname.pdftoolkit.util.OutputFolderManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Renaming and deleting files on the phone, from the lists in Files.
 *
 * What Folix opens it copies first, so a line under Recent stands for a file somewhere else. That
 * one is looked for, and it has to be the very same file, byte for byte, before anything is done to it.
 */
object FileChanges {
    private const val TAG = "FileChanges"

    sealed interface Found {
        data class Here(val file: File) : Found
        /** Android does not let Folix look yet. */
        object NeedsAccess : Found
        object Nowhere : Found
    }

    enum class Renamed { DONE, TAKEN, FAILED }

    /** Whether Folix may change files that other apps put on the phone. */
    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) DevicePdfs.hasAccess(context)
        else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    suspend fun find(context: Context, uri: Uri, name: String): Found = withContext(Dispatchers.IO) {
        val own = OpenDocumentStore.find(context, uri)
        val here = if (own == null) fileOf(context, uri) else null
        if (here != null) return@withContext when {
            !here.isFile -> Found.Nowhere
            isOurs(context, here) || hasAccess(context) -> Found.Here(here)
            else -> Found.NeedsAccess
        }
        // What the tools made is ours, with or without access to the rest.
        try {
            val wanted = own?.let { it.file.length() to it.key } ?: fingerprint(context.contentResolver.openInputStream(uri)) ?: return@withContext Found.Nowhere
            fun same(file: File) = file.isFile && file.length() == wanted.first && runCatching { fingerprint(file.inputStream())?.second }.getOrNull() == wanted.second
            fun pick(files: List<File>) = files.filter { it.length() == wanted.first }.sortedByDescending { it.name == name }.firstOrNull(::same)
            pick(OutputFolderManager.getOutputFolder(context)?.listFiles().orEmpty().toList())?.let { return@withContext Found.Here(it) }
            if (!hasAccess(context)) return@withContext Found.NeedsAccess
            val lists = DevicePdfs.list(context, setOf(name.substringAfterLast('.', "pdf").lowercase()))
            (pick(lists.first().map { File(it.path) }) ?: pick(lists.toList().last().map { File(it.path) }))?.let { Found.Here(it) } ?: Found.Nowhere
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The file cannot be looked for: ${e.javaClass.simpleName}")
            Found.Nowhere
        }
    }

    /** Size and contents of [file], to know it again. */
    internal fun printOf(file: File): Pair<Long, String> = checkNotNull(fingerprint(file.inputStream()))

    /** A PDF on the phone that is the same byte for byte, best with the same [name]. */
    internal suspend fun findSame(context: Context, size: Long, key: String, name: String): File? = withContext(Dispatchers.IO) {
        fun pick(files: List<File>) = files.filter { it.length() == size }.sortedByDescending { it.name == name }.firstOrNull { runCatching { printOf(it).second }.getOrNull() == key }
        pick(OutputFolderManager.getOutputFolder(context)?.listFiles().orEmpty().toList())
            ?: if (hasAccess(context)) pick(DevicePdfs.list(context, setOf("pdf")).toList().last().map { File(it.path) }) else null
    }

    /** Gives [file] the name [wanted], without its ending. Never takes the place of another file. */
    suspend fun rename(context: Context, file: File, wanted: String): Renamed = withContext(Dispatchers.IO) {
        val ending = file.extension.let { if (it.isEmpty()) "" else ".$it" }
        val base = clean(wanted.trim().let { if (ending.isNotEmpty() && it.endsWith(ending, ignoreCase = true)) it.dropLast(ending.length) else it })
            ?: return@withContext Renamed.FAILED
        val target = File(file.parentFile, base + ending)
        if (target.name == file.name) return@withContext Renamed.DONE
        if (target.exists() && !target.name.equals(file.name, ignoreCase = true)) return@withContext Renamed.TAKEN
        val size = file.length()
        val before = addresses(context, file)
        if (!runCatching { file.renameTo(target) }.getOrDefault(false) || !target.isFile) return@withContext Renamed.FAILED
        notice(context, file, target)
        val after = OpenDocumentStore.uriFor(context, target).toString()
        before.forEach { HistoryManager.outputRenamed(context, it, after, target.name) }
        SafUriManager.fileRenamed(context, before, file.name, size, target)
        HomeShortcuts.renamed(context, file, target)
        Renamed.DONE
    }

    /** Deletes [file] for good. */
    suspend fun delete(context: Context, file: File): Boolean = withContext(Dispatchers.IO) {
        val size = file.length()
        val addresses = addresses(context, file)
        if (!runCatching { file.delete() }.getOrDefault(false) || file.exists()) return@withContext false
        notice(context, file)
        HistoryManager.getHistory(context).filter { entry ->
            val made = entry.outputFileUris.ifEmpty { listOfNotNull(entry.outputFileUri) }
            made.isNotEmpty() && made.all { it in addresses }
        }.forEach { HistoryManager.deleteEntry(context, it.id) }
        SafUriManager.fileDeleted(context, addresses, file.name, size)
        HomeShortcuts.deleted(context, file)
        true
    }

    /** What the file system takes, or null if nothing is left of it. */
    internal fun clean(name: String): String? {
        val plain = name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim(' ', '.')
        var end = plain.length
        while (plain.substring(0, end).toByteArray().size > 200) end--
        if (end in 1 until plain.length && plain[end - 1].isHighSurrogate()) end--
        return plain.substring(0, end).trim().ifEmpty { null }
    }

    private fun isOurs(context: Context, file: File): Boolean {
        val folders = listOfNotNull(context.filesDir, context.getExternalFilesDir(null), OutputFolderManager.getOutputFolder(context))
        return folders.any { file.path.startsWith(it.path + File.separator) }
    }

    private fun addresses(context: Context, file: File) =
        setOf(Uri.fromFile(file).toString()) + setOfNotNull(runCatching { OpenDocumentStore.uriFor(context, file).toString() }.getOrNull())

    /** So that other apps see it as well. */
    private fun notice(context: Context, vararg files: File) = runCatching { MediaScannerConnection.scanFile(context, files.map { it.path }.toTypedArray(), null, null) }

    /** The file behind [uri], if its address says where it is. */
    internal fun fileOf(context: Context, uri: Uri): File? = try {
        val parts = uri.pathSegments
        when {
            uri.scheme == "file" -> uri.path?.let(::File)
            uri.scheme != "content" -> null
            uri.authority == "${context.packageName}.provider" -> {
                @Suppress("DEPRECATION")
                val root = when (parts.firstOrNull()) {
                    "external_files" -> Environment.getExternalStorageDirectory()
                    "files" -> context.filesDir
                    "output_folder" -> context.getExternalFilesDir(null)?.let { File(it, "Documents/PDF Toolkit") }
                    "output_folder_folix" -> context.getExternalFilesDir(null)?.let { File(it, "Documents/Folix") }
                    "storage" -> File("/storage")
                    else -> null
                }
                root?.let { File(it, parts.drop(1).joinToString("/")) }
            }
            uri.authority == MediaStore.AUTHORITY -> {
                @Suppress("DEPRECATION")
                val column = MediaStore.MediaColumns.DATA
                context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }?.let(::File)
            }
            uri.authority == "com.android.externalstorage.documents" -> {
                val (volume, path) = DocumentsContract.getDocumentId(uri).split(':', limit = 2)
                @Suppress("DEPRECATION")
                File(if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage", volume), path)
            }
            uri.authority == "com.android.providers.downloads.documents" ->
                DocumentsContract.getDocumentId(uri).takeIf { it.startsWith("raw:") }?.let { File(it.removePrefix("raw:")) }
            else -> null
        }
    } catch (e: Exception) {
        null
    }?.takeIf { ".." !in it.path.split('/') }

    /** Size and contents. The same way [OpenDocumentStore] names its copies. */
    private fun fingerprint(input: InputStream?): Pair<Long, String>? = input?.use {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val read = it.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
            size += read
        }
        size to digest.digest().take(16).joinToString("") { byte -> "%02x".format(byte) }
    }
}
