package com.yourname.pdftoolkit.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

/** A PDF somewhere on the phone. [folder] is the name of the folder it is in. */
data class DevicePdf(val path: String, val name: String, val folder: String, val size: Long, val changed: Long, val uri: Uri)

/**
 * All PDFs on the phone, for the search in Files.
 *
 * Android only shows an app its own files unless the person allows more. That is asked for when
 * they open this list, and nothing else in the app needs it. The list is not stored or sent.
 */
object DevicePdfs {
    private const val TAG = "DevicePdfs"
    private const val MAX_DEPTH = 14
    private val PDF = setOf("pdf")

    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) try {
            Environment.isExternalStorageManager()
        } catch (e: RuntimeException) {
            // Without any shared storage mounted, Android trips over its own question.
            false
        } else ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The system pages where access is allowed, best first. Only from Android 11; before that it is a normal question. */
    fun accessSettings(context: Context): List<Intent> =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) emptyList() else listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        )

    /** Newest first. Android's own index comes at once; files it has not noticed yet follow. */
    fun list(context: Context, extensions: Set<String> = PDF): Flow<List<DevicePdf>> = flow {
        val found = LinkedHashMap<String, DevicePdf>()
        indexed(context, extensions).forEach { found[it.path] = it }
        emit(sorted(found.values))
        val before = found.size
        roots(context).forEach { root ->
            walk(root, extensions) {
                currentCoroutineContextActive()
                found.getOrPut(it.path) { describe(it) }
            }
        }
        if (found.size != before) emit(sorted(found.values))
    }.flowOn(Dispatchers.IO)

    private suspend fun currentCoroutineContextActive() = kotlinx.coroutines.currentCoroutineContext().ensureActive()

    private fun sorted(files: Collection<DevicePdf>) = files.sortedByDescending { it.changed }

    /** Every word has to be in the name. Dashes and underscores count as spaces. */
    fun matches(name: String, query: String): Boolean {
        val plain = plain(name)
        return plain(query).split(' ').filter { it.isNotEmpty() }.all { it in plain }
    }

    private fun plain(text: String) = text.lowercase().replace('_', ' ').replace('-', ' ')

    private fun indexed(context: Context, extensions: Set<String>): List<DevicePdf> {
        val files = MediaStore.Files.getContentUri("external")
        @Suppress("DEPRECATION")
        val columns = arrayOf(
            MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.DATE_MODIFIED
        )
        val result = mutableListOf<DevicePdf>()
        try {
            context.contentResolver.query(
                files, columns,
                extensions.joinToString(" OR ") { "${columns[1]} LIKE ?" } + (if ("pdf" in extensions) " OR ${MediaStore.Files.FileColumns.MIME_TYPE} = ?" else ""),
                extensions.map { "%.$it" }.plus(listOfNotNull("application/pdf".takeIf { "pdf" in extensions })).toTypedArray(), null
            )?.use { rows ->
                while (rows.moveToNext()) {
                    val path = rows.getString(1) ?: continue
                    val file = File(path)
                    val size = rows.getLong(2)
                    // The index can lag behind: skip what was deleted since.
                    if (size <= 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !file.exists()) continue
                    result += DevicePdf(
                        path, file.name, file.parentFile?.name.orEmpty(), size, rows.getLong(3) * 1000,
                        ContentUris.withAppendedId(files, rows.getLong(0))
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "The index could not be read: ${e.javaClass.simpleName}")
        }
        return result
    }

    /**
     * The file a file manager means by [address], like "509!/Rent/May.pdf": the first part is its own
     * word for a storage, the rest is the place in it. Tried in the phone's storage and any card, and
     * then in the folders below, for when that word stands for a folder. Two matches are none.
     */
    suspend fun findBySender(context: Context, address: List<String>, access: Boolean = hasAccess(context)): File? {
        val place = address.drop(1)
        if (place.isEmpty() || ".." in place || place.size < 2 && !address.first().endsWith("!")) return null
        val roots = roots(context)
        val end = place.joinToString("/")
        roots.map { File(it, end) }.firstOrNull { it.isFile && it.canRead() }?.let { return it }
        if (place.size < 2 || !access) return null
        val found = mutableListOf<File>()
        roots.forEach { root -> walk(root) { currentCoroutineContextActive(); if (it.path.endsWith("/$end")) found += it } }
        return found.distinctBy { it.canonicalPath }.singleOrNull()
    }

    /** The PDF with one of these [names], if there is just one. The same file kept twice counts as one. */
    suspend fun findByName(context: Context, names: List<String>, access: Boolean = hasAccess(context)): File? {
        val wanted = names.map { it.lowercase().removeSuffix(".pdf") }.filter { it.isNotBlank() }.toSet()
        if (wanted.isEmpty() || !access) return null
        val found = mutableListOf<File>()
        roots(context).forEach { root ->
            walk(root) { currentCoroutineContextActive(); if (it.nameWithoutExtension.lowercase() in wanted) found += it }
        }
        return found.takeIf { files -> files.map { it.length() }.distinct().size == 1 }?.first()
    }

    private fun roots(context: Context): List<File> {
        @Suppress("DEPRECATION")
        val main = Environment.getExternalStorageDirectory()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return listOf(main)
        return (context.getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty().mapNotNull { it.directory } + main).distinct()
    }

    /** Visits the PDFs under [root]. Leaves out what belongs to other apps, which Android keeps closed anyway. */
    internal suspend fun walk(root: File, extensions: Set<String> = PDF, onPdf: suspend (File) -> Unit) {
        suspend fun visit(folder: File, depth: Int) {
            val children = folder.listFiles() ?: return
            for (file in children) when {
                file.isDirectory -> if (
                    depth < MAX_DEPTH && !(folder.name == "Android" && file.name in setOf("data", "obb")) &&
                    !file.name.startsWith(".")
                ) visit(file, depth + 1)
                file.extension.lowercase() in extensions && file.length() > 0 -> onPdf(file)
            }
        }
        visit(root, 0)
    }

    /**
     * The address a tool gets for a chosen file. By folder and name, so its real name and kind are
     * known everywhere. It only works inside the app.
     */
    fun shareable(context: Context, file: DevicePdf): Uri =
        runCatching { OpenDocumentStore.uriFor(context, File(file.path)) }.getOrDefault(file.uri)

    private fun describe(file: File) = DevicePdf(
        file.path, file.name, file.parentFile?.name.orEmpty(), file.length(), file.lastModified(), Uri.fromFile(file)
    )
}
