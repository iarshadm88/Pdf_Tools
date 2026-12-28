package com.yourname.pdftoolkit

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import org.robolectric.Robolectric
import java.io.File

object TestFiles {
    /**
     * FileProvider remembers its folders for the life of the process. Robolectric gives every
     * test new folders in the same process, so the memory has to go between tests.
     */
    fun resetFileProvider() {
        FileProvider::class.java.getDeclaredField("sCache").run {
            isAccessible = true
            (get(null) as MutableMap<*, *>).clear()
        }
    }

    /** Makes a picture file, and the phone's index of pictures holding [files], the first the newest. */
    fun picture(file: File, color: Int): File = file.apply {
        parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    fun gallery(files: List<File>) {
        Gallery.files = files
        Robolectric.buildContentProvider(Gallery::class.java).create(ProviderInfo().apply { authority = "media"; grantUriPermissions = true })
    }

    class Gallery : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?): Cursor {
            val rows = MatrixCursor(columns)
            if ("images" in uri.pathSegments) files.forEachIndexed { index, file ->
                rows.addRow(columns!!.map {
                    when (it) {
                        "_id" -> index
                        "_data" -> file.path
                        "bucket_display_name" -> file.parentFile!!.name
                        "date_modified" -> System.currentTimeMillis() / 1000 - index * 86_400
                        "_size" -> file.length()
                        else -> "image/jpeg"
                    }
                })
            }
            return rows
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(files[uri.lastPathSegment!!.toInt()], ParcelFileDescriptor.MODE_READ_ONLY)

        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, changes: ContentValues?, where: String?, values: Array<String>?) = 0

        companion object { var files: List<File> = emptyList() }
    }

    /** One page with two lines of text, a box to tick, two round buttons, a list and a large field. */
    fun form(file: java.io.File, rotation: Int = 0) {
        val doc = com.tom_roush.pdfbox.pdmodel.PDDocument()
        val page = com.tom_roush.pdfbox.pdmodel.PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4).apply { this.rotation = rotation }
        doc.addPage(page)
        val font = com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA
        val form = com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm(doc)
        doc.documentCatalog.acroForm = form
        form.defaultResources = com.tom_roush.pdfbox.pdmodel.PDResources().apply { put(com.tom_roush.pdfbox.cos.COSName.getPDFName("Helv"), font) }
        form.defaultAppearance = "/Helv 0 Tf 0 g"
        fun place(field: com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField, x: Float, y: Float, w: Float, h: Float) {
            form.fields.add(field)
            field.widgets[0].let {
                it.rectangle = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(x, y, w, h)
                it.page = page
                it.isPrinted = true
                page.annotations.add(it)
            }
        }
        fun text(name: String, label: String?, x: Float, y: Float, w: Float, h: Float, many: Boolean = false) =
            com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField(form).also {
                it.partialName = name
                it.defaultAppearance = "/Helv ${if (many) 11 else 0} Tf 0 g"
                if (label != null) it.alternateFieldName = label
                if (many) it.isMultiline = true
                place(it, x, y, w, h)
            }
        text("Text_14b", "Full name", 170f, 700f, 330f, 20f)
        text("Text_15", null, 170f, 665f, 330f, 20f).setMaxLen(12)
        com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox(form).also {
            it.partialName = "Plan"
            it.defaultAppearance = "/Helv 0 Tf 0 g"
            it.setOptions(listOf("Monthly", "Yearly"))
            place(it, 170f, 630f, 160f, 20f)
        }
        fun looks(on: String) = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary().apply {
            val states = com.tom_roush.pdfbox.cos.COSDictionary()
            listOf(on, "Off").forEach {
                states.setItem(com.tom_roush.pdfbox.cos.COSName.getPDFName(it), com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream(doc).apply { bBox = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(14f, 14f) })
            }
            cosObject.setItem(com.tom_roush.pdfbox.cos.COSName.N, states)
        }
        com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox(form).also {
            it.partialName = "News"
            place(it, 170f, 600f, 14f, 14f)
            it.widgets[0].appearance = looks("Yes")
            it.unCheck()
        }
        com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton(form).also { radio ->
            radio.partialName = "Way"
            val widgets = listOf("Post", "Mail").mapIndexed { n, way ->
                com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget().apply {
                    rectangle = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(170f + n * 100, 570f, 14f, 14f)
                    this.page = page
                    appearance = looks(way)
                    setAppearanceState("Off")
                    page.annotations.add(this)
                }
            }
            radio.widgets = widgets
            form.fields.add(radio)
        }
        text("Remarks", "Remarks", 170f, 440f, 330f, 100f, many = true)
        com.tom_roush.pdfbox.pdmodel.PDPageContentStream(doc, page).use { cs ->
            fun line(text: String, x: Float, y: Float, size: Float = 12f) {
                cs.beginText()
                cs.setFont(font, size)
                cs.newLineAtOffset(x, y)
                cs.showText(text)
                cs.endText()
            }
            line("Membership form", 60f, 760f, 24f)
            line("Full name", 60f, 705f)
            line("Phone", 60f, 670f)
            line("Plan", 60f, 635f)
            line("Newsletter", 60f, 603f)
            line("Send by", 60f, 573f)
            line("Post", 190f, 573f)
            line("Mail", 290f, 573f)
            line("Remarks", 60f, 525f)
        }
        doc.save(file)
        doc.close()
    }
}
