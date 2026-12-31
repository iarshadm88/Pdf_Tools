package com.yourname.pdftoolkit.data

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.yourname.pdftoolkit.TestFiles
import com.yourname.pdftoolkit.domain.operations.Tiffs
import com.yourname.pdftoolkit.ui.ViewerActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeShortcutsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(ShortcutManager::class.java)
    private lateinit var folder: File

    @Before
    fun setUp() {
        PDFBoxResourceLoader.init(context)
        TestFiles.resetFileProvider()
        ShadowEnvironment.addExternalDir("phone")
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        val app = Shadows.shadowOf(context as Application)
        app.grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        Shadows.shadowOf(context.getSystemService(AppOpsManager::class.java)).setMode("android:manage_external_storage", context.applicationInfo.uid, context.packageName, AppOpsManager.MODE_ALLOWED)
        @Suppress("DEPRECATION")
        folder = File(Environment.getExternalStorageDirectory(), "Letters").apply { deleteRecursively(); mkdirs() }
        Shadows.shadowOf(manager).setIsRequestPinShortcutSupported(true)
    }

    private fun pdf(name: String, colour: Int = Color.RED, password: String? = null) = File(folder, name).also { file ->
        PDDocument().use { document ->
            val page = PDPage(); document.addPage(page)
            PDPageContentStream(document, page).use { it.setNonStrokingColor(Color.red(colour), Color.green(colour), Color.blue(colour)); it.addRect(60f, 60f, 480f, 660f); it.fill() }
            if (password != null) document.protect(StandardProtectionPolicy(password, password, AccessPermission()))
            document.save(file)
        }
    }

    private fun pinned(): List<ShortcutInfo> = manager.pinnedShortcuts
    private fun address() = pinned().single().intent!!.data!!

    @Test
    fun `a shortcut opens its file, under the name that was typed`() = runBlocking {
        val file = pdf("Rent agreement 2026.pdf")
        assertTrue(HomeShortcuts.add(context, file, "Rent"))
        val one = pinned().single()
        assertEquals("Rent", one.shortLabel)
        assertEquals(ViewerActivity::class.java.name, one.intent!!.component!!.className)
        assertTrue(HomeShortcuts.isOne(address()))
        assertFalse("the path is not told to the home screen", file.name in one.intent!!.toUri(0))
        assertEquals(file, HomeShortcuts.resolve(context, address()))
    }

    @Test
    fun `it follows a file that Folix renames, and one that another app moves`() = runBlocking {
        val file = pdf("Rent.pdf")
        HomeShortcuts.add(context, file, "Rent")
        assertEquals(FileChanges.Renamed.DONE, FileChanges.rename(context, file, "Lease"))
        assertEquals(File(folder, "Lease.pdf"), HomeShortcuts.resolve(context, address()))
        assertEquals("a name nobody chose goes along", "Lease", pinned().single().shortLabel)
        // Now a file manager puts it elsewhere, under another name. One of the same size is not taken for it.
        val moved = File(File(folder, "Old").apply { mkdirs() }, "House.pdf")
        assertTrue(File(folder, "Lease.pdf").renameTo(moved))
        File(folder, "Other.pdf").writeBytes(ByteArray(moved.length().toInt()))
        assertEquals(moved, HomeShortcuts.resolve(context, address()))
        moved.delete()
        assertNull(HomeShortcuts.resolve(context, address()))
        assertEquals("Lease", HomeShortcuts.nameOf(context, address()))
    }

    @Test
    fun `a typed name stays when the file is renamed, and a deleted file is forgotten`() = runBlocking {
        val file = pdf("Rent.pdf")
        HomeShortcuts.add(context, file, "Home")
        FileChanges.rename(context, file, "Lease")
        assertEquals("Home", pinned().single().shortLabel)
        val now = File(folder, "Lease.pdf")
        val uri = address()
        FileChanges.delete(context, now)
        assertFalse(now.exists())
        assertNull(HomeShortcuts.resolve(context, uri)); assertNull(HomeShortcuts.nameOf(context, uri))
    }

    @Test
    fun `a file changed since is still found after it moves`() = runBlocking {
        val file = pdf("Rent.pdf")
        HomeShortcuts.add(context, file, "Rent")
        file.appendBytes("% a note".toByteArray())
        assertEquals(file, HomeShortcuts.resolve(context, address()))
        val moved = File(folder, "Rent 2.pdf"); file.renameTo(moved)
        assertEquals(moved, HomeShortcuts.resolve(context, address()))
    }

    @Test
    fun `the icon shows the first page, and nothing of a locked one`() {
        fun look(file: File): Bitmap = androidx.core.graphics.drawable.IconCompat::class.java.getDeclaredField("mObj1").apply { isAccessible = true }.get(runBlocking { HomeShortcuts.icon(context, file) }) as Bitmap
        val shown = look(pdf("Red.pdf")); val locked = look(pdf("Secret.pdf", password = "x"))
        System.getenv("SCREENSHOTS")?.let { place -> File(place).mkdirs(); listOf("shortcut" to shown, "shortcut-locked" to locked).forEach { (n, b) -> File(place, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
        assertEquals(432, shown.width)
        // What is on the page nearly fills the icon, from the top on.
        assertEquals(Color.RED, shown.getPixel(45, 216)); assertEquals(Color.RED, shown.getPixel(388, 60)); assertEquals(Color.RED, shown.getPixel(100, 425))
        assertEquals(Color.WHITE, shown.getPixel(12, 216))
        val letter = look(File(folder, "Letter.pdf").also { file ->
            PDDocument().use { document ->
                val sheet = PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4); document.addPage(sheet)
                PDPageContentStream(document, sheet).use { cs ->
                    fun line(text: String, y: Float, size: Float) { cs.beginText(); cs.setFont(com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA_BOLD, size); cs.newLineAtOffset(72f, y); cs.showText(text); cs.endText() }
                    line("RENT AGREEMENT", 750f, 34f)
                    for (i in 0..40) if (i % 9 != 8) line("The tenant pays the rent on the first day of each month and", 700f - i * 15, 14f)
                }
                document.save(file)
            }
        })
        System.getenv("SCREENSHOTS")?.let { place -> File(place, "shortcut-letter.png").outputStream().use { letter.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        assertEquals(Color.WHITE, locked.getPixel(20, 216))
    }

    @Test
    fun `icons from before are drawn anew, once`() = runBlocking {
        val file = pdf("Rent.pdf")
        HomeShortcuts.add(context, file, "Home")
        val looks = context.getSharedPreferences("home_shortcuts_look", Context.MODE_PRIVATE)
        looks.edit().clear().commit()
        HomeShortcuts.refresh(context)
        assertEquals(2, looks.getInt("look", 0))
        assertEquals("Home", pinned().single().shortLabel)
        assertEquals(file, HomeShortcuts.resolve(context, address()))
    }

    @Test
    fun `a file that is only on loan is kept first`() = runBlocking {
        val loan = OpenDocumentStore.newPictureFile(context, "Offer.pdf").also { pdf("Offer.pdf").copyTo(it, true); File(folder, "Offer.pdf").delete() }
        val uri = OpenDocumentStore.uriFor(context, loan)
        assertEquals(FileChanges.Found.Nowhere, FileChanges.find(context, uri, "Offer.pdf"))
        val kept = HomeShortcuts.keep(context, uri, "Offer.pdf")!!
        assertEquals("Offer.pdf", kept.name); assertArrayEquals(loan.readBytes(), kept.readBytes())
        assertTrue(HomeShortcuts.add(context, kept, "Offer"))
        loan.delete()
        assertEquals(kept, HomeShortcuts.resolve(context, address()))
    }

    @Test
    fun `a shortcut to a file that is gone says so`() {
        val uri = runBlocking { val file = pdf("Rent.pdf"); HomeShortcuts.add(context, file, "Rent"); address().also { file.delete() } }
        ActivityScenario.launch<ViewerActivity>(Intent(Intent.ACTION_VIEW, uri).setClass(context, ViewerActivity::class.java)).use { it.onActivity { activity -> assertFalse(activity.isFinishing) } }
    }

    @Test
    fun `each page of a shared TIFF arrives as a picture`() = runBlocking {
        val names = File("src/test/resources/tiff").listFiles()!!.filter { it.extension == "tif" }
        val many = names.map { file -> file to Tiffs.read(file) { _, page -> page.recycle() } }.maxByOrNull { it.second }!!
        assertTrue(many.second > 1)
        val copy = File(folder, "Fax.tif").also { many.first.copyTo(it, true) }
        val received = SharedFiles.receive(context, Share(listOf(Uri.fromFile(copy)), "image/tiff", emptyList(), null, emptySet()))
        assertEquals(received.failures.toString(), many.second, received.files.size)
        assertEquals("Fax.png", received.files[0].name); assertEquals("Fax 2.png", received.files[1].name)
        received.files.forEach { file -> assertNotNull(context.contentResolver.openInputStream(file.uri)!!.use(android.graphics.BitmapFactory::decodeStream)) }
        // One that is damaged is a failure, and the others still arrive.
        copy.writeBytes(copy.readBytes().copyOf(60))
        val some = SharedFiles.receive(context, Share(listOf(Uri.fromFile(copy), Uri.fromFile(many.first)), "image/tiff", emptyList(), null, emptySet()))
        assertEquals(1, some.failures.size); assertEquals(many.second, some.files.size)
    }

    @Test
    fun `chosen TIFFs become pictures in their place, and everything else stays as it is`() = runBlocking {
        val tiff = File("src/test/resources/tiff").listFiles()!!.first { it.extension == "tif" }
        val copy = File(folder, "Plan.TIFF").also { tiff.copyTo(it, true) }
        val photo = Uri.fromFile(TestFiles.picture(File(folder, "Photo.jpg"), Color.BLUE))
        val broken = File(folder, "Broken.tif").apply { writeText("not one") }
        val chosen = com.yourname.pdftoolkit.ui.picker.OddPictures.readable(context, listOf(photo, Uri.fromFile(copy), Uri.fromFile(broken), photo), 1)
        assertEquals(3, chosen.size); assertEquals(photo, chosen[0]); assertEquals(photo, chosen[2])
        assertEquals("Plan.png", OpenDocumentStore.queryName(context, chosen[1]))
        assertEquals(context.getString(com.yourname.pdftoolkit.R.string.picture_tiff_failed), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }
}
