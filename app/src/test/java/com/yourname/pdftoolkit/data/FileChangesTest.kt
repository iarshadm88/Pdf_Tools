package com.yourname.pdftoolkit.data

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.data.FileChanges.Found
import com.yourname.pdftoolkit.data.FileChanges.Renamed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class FileChangesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var folder: File

    @Before
    fun setUp() = runBlocking {
        TestFiles.resetFileProvider()
        SafUriManager.clearAllRecentFiles(context)
        HistoryManager.clearHistory(context)
        ShadowEnvironment.addExternalDir("phone")
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        allow(true)
        @Suppress("DEPRECATION")
        folder = File(Environment.getExternalStorageDirectory(), "Letters").apply { deleteRecursively(); mkdirs() }
    }

    private fun allow(yes: Boolean) {
        val app = Shadows.shadowOf(context as Application)
        val all = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (yes) app.grantPermissions(*all) else app.denyPermissions(*all)
        Shadows.shadowOf(context.getSystemService(AppOpsManager::class.java)).setMode(
            "android:manage_external_storage", context.applicationInfo.uid, context.packageName, if (yes) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED
        )
    }

    private fun file(name: String, text: String) = File(folder, name).apply { writeText(text) }

    /** Opens [file] as from another app: Folix keeps a copy and lists that. */
    private suspend fun opened(file: File): PersistedFile {
        val copy = OpenDocumentStore.import(context, Uri.fromFile(file), file.name)!!
        SafUriManager.addRecentFile(context, copy.uri, customName = file.name)
        return SafUriManager.loadRecentFiles(context).first { it.name == file.name }
    }

    @Test
    fun `the original of a recent file is found by what is in it, not by its name`() = runBlocking {
        val real = file("Rent.pdf", "the real one")
        val line = opened(real)
        // The same name and the same size elsewhere, but another file.
        val other = File(folder, "Old").apply { mkdirs() }.let { File(it, "Rent.pdf") }.apply { writeText("not that one") }
        assertEquals(real.length(), other.length())
        assertEquals(Found.Here(real), FileChanges.find(context, line.toUri()!!, line.name))
        real.delete()
        assertEquals(Found.Nowhere, FileChanges.find(context, line.toUri()!!, line.name))
        allow(false)
        assertEquals(Found.NeedsAccess, FileChanges.find(context, line.toUri()!!, line.name))
    }

    @Test
    fun `renaming keeps the ending, the pin, the place in the list and what was in the file`() = runBlocking {
        val real = file("Rent.pdf", "rent")
        val line = opened(real)
        KeepReading.pin(context, line)
        assertEquals(Renamed.DONE, FileChanges.rename(context, real, " Rent: May/June.pdf "))
        assertFalse(real.exists())
        val now = File(folder, "Rent May June.pdf")
        assertEquals("rent", now.readText())
        val after = SafUriManager.loadRecentFiles(context).single()
        assertEquals("Rent May June.pdf", after.name)
        assertEquals(line.lastAccessed, after.lastAccessed)
        assertEquals(listOf(after.uriString), KeepReading.pinned(context))
        assertEquals("rent", OpenDocumentStore.find(context, after.toUri()!!)!!.file.readText())
        assertEquals(Found.Here(now), FileChanges.find(context, after.toUri()!!, after.name))
    }

    @Test
    fun `renaming never takes the place of another file`() = runBlocking {
        val real = file("Rent.pdf", "rent")
        val other = file("Tax.pdf", "tax")
        assertEquals(Renamed.TAKEN, FileChanges.rename(context, real, "Tax"))
        assertEquals("rent", real.readText())
        assertEquals("tax", other.readText())
        assertEquals(Renamed.FAILED, FileChanges.rename(context, real, " / "))
        assertEquals("rent", real.readText())
    }

    @Test
    fun `what the tools made is renamed and deleted along with its line`() = runBlocking {
        val made = file("Merged.pdf", "both")
        val uri = OpenDocumentStore.uriFor(context, made)
        HistoryManager.recordSuccess(context, OperationType.MERGE, "A.pdf", uri, outputFileName = made.name)
        HistoryManager.recordSuccess(context, OperationType.MERGE, "B.pdf", OpenDocumentStore.uriFor(context, file("Other.pdf", "x")), outputFileName = "Other.pdf")
        assertEquals(Found.Here(made), FileChanges.find(context, uri, made.name))
        assertEquals(Renamed.DONE, FileChanges.rename(context, made, "Both of them"))
        val now = File(folder, "Both of them.pdf")
        val entry = HistoryManager.getHistory(context).first { it.outputFileName == now.name }
        assertEquals(Found.Here(now), FileChanges.find(context, Uri.parse(entry.outputFileUri), now.name))
        assertTrue(FileChanges.delete(context, now))
        assertFalse(now.exists())
        assertEquals(listOf("Other.pdf"), HistoryManager.getHistory(context).map { it.outputFileName })
        assertTrue(File(folder, "Other.pdf").exists())
    }

    @Test
    fun `deleting takes our own copy along, and nothing else`() = runBlocking {
        val real = file("Rent.pdf", "rent")
        val line = opened(real)
        opened(file("Tax.pdf", "tax"))
        val copy = OpenDocumentStore.find(context, line.toUri()!!)!!.file
        assertTrue(FileChanges.delete(context, real))
        assertFalse(real.exists() || copy.exists())
        assertEquals(listOf("Tax.pdf"), SafUriManager.loadRecentFiles(context).map { it.name })
        assertTrue(File(folder, "Tax.pdf").exists())
        assertFalse("It is not there twice", FileChanges.delete(context, real))
    }

    @Test
    fun `an address cannot lead out of its folder`() {
        assertNull(FileChanges.fileOf(context, Uri.parse("content://${context.packageName}.provider/files/../databases/x")))
        assertNull(FileChanges.fileOf(context, Uri.parse("content://com.whatsapp.provider/files/x.pdf")))
        assertNull(FileChanges.fileOf(context, Uri.parse("content://${context.packageName}.provider/cache/open_docs/k/x.pdf")))
    }
}
