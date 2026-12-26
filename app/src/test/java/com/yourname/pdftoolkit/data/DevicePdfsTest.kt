package com.yourname.pdftoolkit.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DevicePdfsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `finds a file by any of its words, in any order`() {
        assertTrue(DevicePdfs.matches("Electricity_Bill-March 2026.pdf", "march bill"))
        assertTrue(DevicePdfs.matches("Electricity_Bill.pdf", ""))
        assertTrue(DevicePdfs.matches("INVOICE.PDF", "inv"))
        assertFalse(DevicePdfs.matches("Electricity_Bill.pdf", "water bill"))
    }

    @Test
    fun `looks in WhatsApp's folder but not in closed or hidden ones`() = runBlocking {
        fun put(path: String) = File(folder.root, path).run { parentFile!!.mkdirs(); writeText("x") }
        put("Download/a.pdf")
        put("Download/photo.jpg")
        put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/b.PDF")
        put("Android/data/com.other/c.pdf")
        put(".trash/d.pdf")
        val found = mutableListOf<String>()
        DevicePdfs.walk(folder.root) { found += it.name }
        assertEquals(setOf("a.pdf", "b.PDF"), found.toSet())
    }
}
