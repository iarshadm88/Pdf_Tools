package com.yourname.pdftoolkit.ui.viewer

import android.content.Context

/**
 * The pages someone marked, from 0. They belong to the content of a PDF and not to its place, so
 * they are there again when the same file comes from another app. The PDF itself is not changed.
 */
object Bookmarks {
    private fun prefs(context: Context) = context.getSharedPreferences("bookmarks", Context.MODE_PRIVATE)

    fun load(context: Context, document: String): List<Int> = parse(prefs(context).getString(document, null))

    fun save(context: Context, document: String, pages: List<Int>) =
        prefs(context).edit().apply { if (pages.isEmpty()) remove(document) else putString(document, pages.joinToString(",")) }.apply()

    internal fun parse(saved: String?): List<Int> =
        saved.orEmpty().split(',').mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.distinct().sorted()

    fun toggled(pages: List<Int>, page: Int): List<Int> = if (page in pages) pages - page else (pages + page).sorted()
}
