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
