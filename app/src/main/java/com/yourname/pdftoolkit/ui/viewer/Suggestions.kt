package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.yourname.pdftoolkit.BuildConfig
import com.yourname.pdftoolkit.R

/** One line that fits the open PDF, and can be sent away. */
enum class Suggestion(val tool: String, val text: Int, val action: Int) {
    FORM("fill_forms", R.string.suggest_form, R.string.suggest_form_action),
    SCAN("ocr", R.string.suggest_scan, R.string.suggest_scan_action),
    LARGE("compress", R.string.suggest_large, R.string.suggest_large_action)
}

internal object Suggestions {
    private const val LARGE_FILE = 15_000_000L
    private const val LARGE_PAGE = 250_000L
    /** Sent away this often, one kind is not wanted at all. */
    private const val ENOUGH = 3

    private fun prefs(context: Context) = context.getSharedPreferences("suggestions", Context.MODE_PRIVATE)
    fun areOn(context: Context) = prefs(context).getBoolean("on", true)
    fun turn(context: Context, on: Boolean) = prefs(context).edit().apply { if (on) Suggestion.entries.forEach { remove("no_${it.name}") } }.putBoolean("on", on).apply()

    /** Not again for this PDF. [refused] if it was sent away, not used. */
    fun settle(context: Context, key: String, suggestion: Suggestion, refused: Boolean) {
        val prefs = prefs(context)
        val seen = prefs.getString("seen", "").orEmpty().split(' ').filter { it.isNotEmpty() && it != key }.takeLast(199) + key
        prefs.edit().putString("seen", seen.joinToString(" "))
            .putInt("no_${suggestion.name}", if (refused) prefs.getInt("no_${suggestion.name}", 0) + 1 else 0).apply()
    }

    fun isWanted(context: Context, key: String, suggestion: Suggestion): Boolean = prefs(context).let {
        it.getBoolean("on", true) && it.getInt("no_${suggestion.name}", 0) < ENOUGH && key !in it.getString("seen", "").orEmpty().split(' ')
    }

    /** What is most useful for [doc]. [words] tells how many letters a page has. Call with the document to oneself. */
    suspend fun of(doc: PDDocument, size: Long, words: suspend (Int) -> Int): Suggestion? {
        val pages = doc.numberOfPages
        if (pages == 0) return null
        val isForm = try {
            doc.documentCatalog.acroForm?.fieldTree?.any { it !is PDSignatureField && !it.isReadOnly && it.fieldType != null } == true
        } catch (e: Exception) {
            false
        }
        if (isForm) return Suggestion.FORM
        if (BuildConfig.HAS_OCR) {
            val some = listOf(0, pages / 2, pages - 1).distinct()
            if (some.all { hasPicture(doc.getPage(it)) && words(it) < 5 }) return Suggestion.SCAN
        }
        return if (size > LARGE_FILE && size / pages > LARGE_PAGE) Suggestion.LARGE else null
    }

    private fun hasPicture(page: PDPage) = try {
        hasPicture(page.resources, 0)
    } catch (e: Exception) {
        false
    }

    private fun hasPicture(resources: PDResources?, depth: Int): Boolean = resources != null && resources.xObjectNames.any { name: COSName ->
        if (resources.isImageXObject(name)) true
        else depth < 2 && (resources.getXObject(name) as? PDFormXObject)?.let { hasPicture(it.resources, depth + 1) } == true
    }
}
