package com.yourname.pdftoolkit.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.util.CacheManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class OpenDocumentStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var incoming: File
    private val week = 7L * 24 * 60 * 60 * 1000

    @Before
    fun setUp() {
        TestFiles.resetFileProvider()
        OpenDocumentStore.root(context).deleteRecursively()
        incoming = File(context.filesDir, "random-cache-name.tmp").apply { writeText("%PDF-1.4 test") }
    }

    @After
    fun tearDown() {
        OpenDocumentStore.root(context).deleteRecursively()
    }

    private fun import(name: String?) = runBlocking { OpenDocumentStore.import(context, Uri.fromFile(incoming), name)!! }

    @Test
    fun `a document keeps its real name and is recognised next time`() {
        val first = import("Invoice 12.pdf")
        assertEquals("Invoice 12.pdf", first.file.name)
        assertEquals("Invoice 12", first.title)
        assertEquals(first.key, import("Invoice 12.pdf").key)
        assertEquals(first.file, OpenDocumentStore.find(context, first.uri)!!.file)
    }

    private fun explain(uri: Uri, reopened: Boolean = false) =
        runBlocking { OpenDocumentStore.importOrExplain(context, uri, "Lease.pdf", reopened) }

    /** Another app whose files come with [error], or with [content]. */
    private fun sender(uri: Uri, content: String = "", error: Exception? = null) =
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            error?.let { throw it }
            content.byteInputStream()
        }

    @Test
    fun `a file that does not open says why`() {
        val uri = Uri.parse("content://some.files/1")
        sender(uri, error = SecurityException("no grant"))
        val refused = explain(uri).failure!!
        assertEquals(OpenFailure.Reason.ACCESS, refused.reason)
        assertEquals("some.files, SecurityException, no grant", refused.detail)
        assertFalse(refused.allowHelps)
        sender(uri, content = "")
        assertEquals(OpenFailure.Reason.EMPTY, explain(uri).failure!!.reason)
        sender(uri, error = java.io.FileNotFoundException("x"))
        assertEquals(OpenFailure.Reason.GONE, explain(uri).failure!!.reason)
        sender(uri, error = java.io.FileNotFoundException("No content provider: $uri"))
        assertEquals(OpenFailure.Reason.HIDDEN, explain(uri).failure!!.reason)
        sender(uri, error = java.io.IOException("reset"))
        assertEquals(OpenFailure.Reason.INTERRUPTED, explain(uri).failure!!.reason)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `a shared PDF out of reach is found by the name the sender gives`() {
        val folder = File(android.os.Environment.getExternalStorageDirectory(), "Papers").apply { mkdirs() }
        File(folder, "Gas bill.pdf").writeText("%PDF-1.4 gas")
        assertEquals("Gas bill.pdf", runBlocking { DevicePdfs.findByName(context, listOf("gas bill"), access = true) }?.name)
        assertNull(runBlocking { DevicePdfs.findByName(context, listOf("Water bill.pdf"), access = true) })
        // Two different files with that name: better to ask than to guess.
        File(folder, "old").mkdirs()
        File(folder, "old/Gas bill.pdf").writeText("%PDF-1.4 another gas bill")
        assertNull(runBlocking { DevicePdfs.findByName(context, listOf("Gas bill.pdf"), access = true) })
        folder.deleteRecursively()
    }

    @Test
    fun `a share is read whichever way the sender fills it in`() {
        val uri = Uri.parse("content://some.files/t/abc")
        val list = arrayListOf(uri, Uri.parse("content://some.files/t/def"))
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/pdf")
        assertEquals(listOf(uri), Share.of(android.content.Intent(send).putExtra(android.content.Intent.EXTRA_STREAM, uri)).sources)
        assertEquals(list, Share.of(android.content.Intent(send).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, list)).sources)
        val clip = android.content.Intent(send).putExtra(android.content.Intent.EXTRA_SUBJECT, "Lease.pdf")
        clip.clipData = android.content.ClipData.newRawUri("files", uri)
        assertEquals(listOf(uri), Share.of(clip).sources)
        assertTrue("Lease.pdf" in Share.of(clip).names)
        assertTrue(Share.of(send).sources.isEmpty())
        assertEquals(SharedKind.PDF, Share.of(clip).kindOf(context, uri))
    }

    @Test
    fun `a document Android brings back uses the last copy, a new one does not`() {
        val uri = Uri.parse("content://some.files/2")
        sender(uri, content = "%PDF-1.4 lease")
        val first = explain(uri).document!!
        sender(uri, error = SecurityException("the grant ended"))
        assertEquals(first.file, explain(uri, reopened = true).document!!.file)
        assertNull(explain(uri).document)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `a file named by its folder opens even if the sender cannot be reached`() {
        val folder = File(android.os.Environment.getExternalStorageDirectory(), "Download").apply { mkdirs() }
        File(folder, "Rent.pdf").writeText("%PDF-1.4 rent")
        val uri = Uri.parse("content://some.files/509!/Download/Rent.pdf")
        sender(uri, error = java.io.FileNotFoundException("No content provider: $uri"))
        assertEquals("%PDF-1.4 rent", explain(uri).document!!.file.readText())
        val other = Uri.parse("content://some.files/509!/Download/Other.pdf")
        sender(other, error = java.io.FileNotFoundException("No content provider: $other"))
        val failure = explain(other).failure!!
        assertTrue(failure.allowHelps)
        assertTrue(failure.detail, failure.detail.endsWith("access to files off"))

        // The sender's word can also stand for a folder. That needs access to files.
        File(folder, "Flat/Bills").mkdirs()
        File(folder, "Flat/Bills/May.pdf").writeText("%PDF-1.4 may")
        fun find(vararg address: String) = runBlocking { DevicePdfs.findBySender(context, address.toList(), access = true) }
        assertEquals("%PDF-1.4 may", find("12!", "Bills", "May.pdf")!!.readText())
        assertNull(find("12!", "..", "May.pdf"))
        File(folder, "Old/Bills").mkdirs()
        File(folder, "Old/Bills/May.pdf").writeText("%PDF-1.4 other")
        assertNull(find("12!", "Bills", "May.pdf"))
    }

    @Test
    fun `only files in shared storage are read by their place`() {
        assertEquals("/storage/emulated/0/Download/a b.pdf", placeOnPhone(Uri.parse("content://some.files/x/storage/emulated/0/Download/a%20b.pdf"))!!.path)
        assertNull(placeOnPhone(Uri.parse("content://some.files/storage/../data/data/app/secret.pdf")))
        assertNull(placeOnPhone(Uri.parse("content://some.files/42")))
    }

    @Test
    fun `a document in use is never deleted, by any cleaner`() {
        val document = import("Lease.pdf")
        OpenDocumentStore.acquire(document.key)
        OpenDocumentStore.cleanUp(context, emptyList(), System.currentTimeMillis() + week)
        CacheManager.clearAllCache(context)
        CacheManager.clearOldCache(context)
        assertTrue(document.file.exists())

        OpenDocumentStore.release(document.key)
        OpenDocumentStore.cleanUp(context, emptyList(), System.currentTimeMillis() + week)
        assertFalse(document.file.exists())
    }

    @Test
    fun `old documents stay while they are listed under recent files`() {
        val document = import("Lease.pdf")
        OpenDocumentStore.cleanUp(context, listOf(document.uri.toString()), System.currentTimeMillis() + week)
        assertTrue(document.file.exists())
    }

    @Test
    fun `shared pages survive the day and are cleared on a later launch`() {
        val shared = OpenDocumentStore.newSharedFile(context, "Invoice (pages 1-3, 7).pdf").apply { writeText("x") }
        assertEquals("Invoice (pages 1-3, 7).pdf", shared.name)
        OpenDocumentStore.cleanUp(context, emptyList(), System.currentTimeMillis())
        assertTrue(shared.exists())
        OpenDocumentStore.cleanUp(context, emptyList(), System.currentTimeMillis() + week)
        assertFalse(shared.exists())
    }

    @Test
    fun `names are made safe but stay readable`() {
        assertEquals("a b.pdf", OpenDocumentStore.safeFileName("a/b.pdf"))
        assertEquals("v1.2 report.pdf", OpenDocumentStore.safeFileName("v1.2 report"))
        assertEquals("किराया.pdf", OpenDocumentStore.safeFileName("किराया.PDF"))
        assertEquals("letter.docx", OpenDocumentStore.safeFileName("letter.docx"))
        assertEquals("document.pdf", OpenDocumentStore.safeFileName("..pdf"))
        assertTrue(OpenDocumentStore.safeFileName("क".repeat(300)).toByteArray().size < 255)
    }
}
