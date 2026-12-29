package folix.tools

import folix.edit.PageBox
import folix.edit.PageGeometry
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm
import org.apache.pdfbox.pdmodel.interactive.form.PDButton
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox
import org.apache.pdfbox.pdmodel.interactive.form.PDChoice
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox
import org.apache.pdfbox.pdmodel.interactive.form.PDField
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText
import java.io.File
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

/** A form to fill in: its [places] in the order one reads, and what is in them now. A box that is ticked has the value [Forms.ON]. */
class Form(val places: List<FormPlace>, val values: Map<String, String>)

object Forms {
    const val ON = "on"
    private val SIZE = Regex("([0-9.]+)\\s+Tf")

    /** Reads the form, and writes a copy without its fields to [blank], to draw them on top of. */
    fun open(input: Input, blank: File): Form = input.opened { document ->
        val places = mutableListOf<FormPlace>()
        val values = LinkedHashMap<String, String>()
        read(document, places, values, mutableSetOf())
        folix.doc.Writer.protect(document, input.password)
        document.save(blank)
        Form(places, values)
    }

    /**
     * Writes a copy with [values] filled in, by the names of the fields. Returns the fields whose font does not have the letters: they are as they were.
     * @param fix makes them a part of the page, so that they cannot be changed any more
     */
    fun fill(input: Input, target: File, values: Map<String, String>, fix: Boolean, going: Going = Going()): List<String> {
        val left = mutableListOf<String>()
        input.changed(target, going) { document ->
            val form = document.documentCatalog.acroForm ?: throw java.io.IOException("There is no form in ${input.name}")
            // What is filled in is drawn here. Left to the next app, it would be lost when the form becomes a part of the page.
            val wasUndrawn = form.needAppearances
            form.needAppearances = false
            // A second form of another kind, with the old contents, would win in Acrobat.
            form.xfa = null
            if (wasUndrawn) form.fieldTree.filterIsInstance<PDVariableText>().forEach { field -> try { form.refreshAppearances(listOf(field)) } catch (e: Exception) { /* It stays as it was. */ } }
            values.entries.forEachIndexed { i, (name, value) ->
                going.at(0.8f * i / values.size)
                form.getField(name)?.let { field -> if (!fill(form, field, value)) left += name }
            }
            if (fix) form.flatten()
        }
        return left
    }

    /** Fills in a field and draws it. False if the font of the form does not have the letters. */
    private fun fill(form: PDAcroForm, field: PDField, value: String): Boolean {
        val before = field.cosObject.getItem(COSName.V)
        if (put(field, value)) return true
        // Not for want of letters, but because the form is built badly: then the next app has to draw it after all.
        if (value.all { it == '\n' || it == '\r' || it.code in 32..126 }) {
            form.needAppearances = true
            if (put(field, value)) return true
        }
        if (before == null) field.cosObject.removeItem(COSName.V) else field.cosObject.setItem(COSName.V, before)
        return false
    }

    private fun put(field: PDField, value: String): Boolean = try {
        when (field) {
            is PDTextField -> field.value = value
            is PDCheckBox -> if (value == ON) field.check() else field.unCheck()
            is PDRadioButton -> field.value = value
            is PDListBox -> field.setValue(listOf(value).filter { it.isNotEmpty() })
            is PDComboBox -> field.setValue(value)
            else -> throw IllegalArgumentException()
        }
        true
    } catch (e: Exception) { false }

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
