package com.yourname.pdftoolkit.ui.forms

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDListBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDVariableText
import com.yourname.pdftoolkit.domain.operations.FieldValue
import com.yourname.pdftoolkit.ui.crop.CropPages
import com.yourname.pdftoolkit.ui.viewer.PageBox
import com.yourname.pdftoolkit.ui.viewer.PageGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.IdentityHashMap

/** One field of a form on its page. A field with several places, such as a set of round buttons, has one of these for each. */
class FormPlace(
    /** What the PDF calls the field. The same for all its places. */
    val field: String,
    /** What it is called for people, if the PDF says that. */
    val label: String?,
    val kind: Kind, val page: Int, val box: PageBox,
    /** What choosing this round button means, and what can be chosen from a list. */
    val option: String = "", val options: List<String> = emptyList(),
    val isMultiline: Boolean = false, val isPassword: Boolean = false, val canType: Boolean = true, val longest: Int? = null,
    /** In points. */
    val letterSize: Float = 10f
) {
    enum class Kind { TEXT, CHECK, RADIO, LIST }
}

/**
 * A form that is open to be filled in.
 *
 * @param pages how the pages look without what is filled in, which is drawn on top of them while it can still change
 */
class PdfForm private constructor(val pages: CropPages, val places: List<FormPlace>, val values: Map<String, String>, private val kinds: Map<String, FormPlace.Kind>, private val lists: Set<String>) {

    /** What has to be written into the PDF for these [changed] fields. */
    fun written(changed: Map<String, String>): Map<String, FieldValue> = changed.mapNotNull { (name, value) ->
        when (kinds[name]) {
            FormPlace.Kind.TEXT -> FieldValue.Text(value)
            FormPlace.Kind.CHECK -> FieldValue.CheckBox(value == ON)
            FormPlace.Kind.RADIO -> FieldValue.Radio(value)
            FormPlace.Kind.LIST -> if (name in lists) FieldValue.ListValue(listOf(value).filter { it.isNotEmpty() }) else FieldValue.Combo(value)
            null -> null
        }?.let { name to it }
    }.toMap()

    companion object {
        const val ON = "on"
        private val SIZE = Regex("([0-9.]+)\\s+Tf")

        /** Fails with InvalidPasswordException if the PDF is locked. */
        suspend fun open(context: Context, uri: Uri): PdfForm = withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "form").apply { mkdirs() }
            folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60_000 }?.forEach { it.delete() }
            val blank = File.createTempFile("blank_", ".pdf", folder)
            try {
                val places = mutableListOf<FormPlace>()
                val values = LinkedHashMap<String, String>()
                val lists = mutableSetOf<String>()
                (context.contentResolver.openInputStream(uri) ?: throw IOException("Nothing to read")).use { input ->
                    PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                        read(document, places, values, lists)
                        document.save(blank)
                    }
                }
                PdfForm(CropPages.open(context, Uri.fromFile(blank)), places, values, places.associate { it.field to it.kind }, lists)
            } finally {
                blank.delete()
            }
        }

        /** Finds the fields that can be filled in, and takes them off the pages of [document]. */
        internal fun read(document: PDDocument, places: MutableList<FormPlace>, values: MutableMap<String, String>, lists: MutableSet<String>) {
            val form = document.documentCatalog.acroForm ?: return
            // Which page a field is on: it does not have to say so itself.
            val pageOf = IdentityHashMap<COSDictionary, Int>()
            val pages = document.pages.toList()
            pages.forEachIndexed { index, page ->
                try { page.annotations.forEach { pageOf[it.cosObject] = index } } catch (e: Exception) { /* Nothing to fill in there. */ }
            }
            val taken = IdentityHashMap<COSDictionary, Boolean>()
            val found = mutableListOf<FormPlace>()
            for (field in form.fieldTree) try {
                if (field.isReadOnly) continue
                val name = field.fullyQualifiedName ?: continue
                val kind = when (field) {
                    is PDTextField -> FormPlace.Kind.TEXT
                    is PDCheckBox -> FormPlace.Kind.CHECK
                    is PDRadioButton -> FormPlace.Kind.RADIO
                    is PDChoice -> FormPlace.Kind.LIST
                    else -> continue
                }
                val own = field.widgets.mapIndexedNotNull { number, widget ->
                    val page = pageOf[widget.cosObject] ?: return@mapIndexedNotNull null
                    if (widget.isHidden || widget.isNoView) return@mapIndexedNotNull null
                    val rect = widget.rectangle ?: return@mapIndexedNotNull null
                    if (rect.width < 1f || rect.height < 1f) return@mapIndexedNotNull null
                    val box = PageGeometry.of(pages[page]).boxFromPage(rect.lowerLeftX, rect.lowerLeftY, rect.upperRightX, rect.upperRightY)
                    val size = if (field is PDVariableText) SIZE.find(field.defaultAppearance.orEmpty())?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it > 1f } else null
                    val many = field is PDTextField && field.isMultiline
                    taken[widget.cosObject] = true
                    FormPlace(
                        name, field.alternateFieldName?.takeIf { it.isNotBlank() }, kind, page, box,
                        option = if (field is PDRadioButton) optionOf(field, widget, number) else "",
                        options = if (field is PDChoice) field.optionsDisplayValues.ifEmpty { field.options }.orEmpty() else emptyList(),
                        isMultiline = many, isPassword = field is PDTextField && field.isPassword,
                        canType = field !is PDListBox && (field !is PDComboBox || field.isEdit),
                        longest = (field as? PDTextField)?.maxLen?.takeIf { it > 0 },
                        // Without a size, letters fill the height, as PDF viewers do it.
                        letterSize = size ?: if (many) 10f else (rect.height * 0.62f).coerceIn(4f, 14f)
                    )
                }
                if (own.isEmpty()) continue
                found += own
                if (field is PDListBox) lists += name
                values[name] = valueOf(field)
            } catch (e: Exception) {
                // A broken field does not keep the others from being filled in.
                android.util.Log.w("PdfForm", "A field cannot be read: ${e.javaClass.simpleName}")
            }
            // In the order one reads: page by page, line by line.
            places += found.sortedWith(compareBy({ it.page }, { (((it.box.top + it.box.bottom) / 2f) * 60).toInt() }, { it.box.left }))
            pages.forEach { page -> try { page.annotations = page.annotations.filterNot { it.cosObject in taken } } catch (e: Exception) { /* As above. */ } }
        }

        private fun optionOf(field: PDRadioButton, widget: PDAnnotationWidget, number: Int): String {
            field.exportValues.getOrNull(number)?.let { return it }
            val looks = widget.cosObject.getDictionaryObject(COSName.AP).let { it as? COSDictionary }?.getDictionaryObject(COSName.N) as? COSDictionary
            return looks?.keySet()?.map { it.name }?.firstOrNull { it != "Off" }.orEmpty()
        }

        private fun valueOf(field: PDField): String = when (field) {
            is PDTextField -> field.value.orEmpty()
            is PDCheckBox -> if (field.isChecked) ON else ""
            is PDButton -> field.value.takeIf { it != "Off" }.orEmpty()
            is PDChoice -> field.value.firstOrNull().orEmpty()
            else -> ""
        }
    }
}
