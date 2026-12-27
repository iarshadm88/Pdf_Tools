package com.yourname.pdftoolkit.data

import android.content.Context
import com.yourname.pdftoolkit.R

/** How the lists in Files are ordered. */
enum class FileSort(val titleRes: Int) {
    DATE(R.string.files_sort_date), NAME(R.string.files_sort_name), SIZE(R.string.files_sort_size);

    /** The newest and the largest come first. Files that are equal stay in the order they had. */
    fun <T> of(files: List<T>, name: (T) -> String, size: (T) -> Long, date: (T) -> Long): List<T> = when (this) {
        DATE -> files.sortedByDescending(date)
        NAME -> files.sortedWith { a, b -> compareNames(name(a), name(b)) }
        SIZE -> files.sortedByDescending(size)
    }

    companion object {
        private const val PREFS = "files_ui"
        private const val KEY = "sort"

        fun load(context: Context): FileSort = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null).let { saved -> entries.firstOrNull { it.name == saved } ?: DATE }

        fun save(context: Context, sort: FileSort) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, sort.name).apply()

        /** The way people count: "Page 2" comes before "Page 10". */
        internal fun compareNames(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                    val x = a.substring(i).takeWhile { it in '0'..'9' }
                    val y = b.substring(j).takeWhile { it in '0'..'9' }
                    val m = x.trimStart('0')
                    val n = y.trimStart('0')
                    val order = if (m.length != n.length) m.length - n.length else m.compareTo(n)
                    if (order != 0) return order
                    i += x.length
                    j += y.length
                } else {
                    val order = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                    if (order != 0) return order
                    i++
                    j++
                }
            }
            return (a.length - i) - (b.length - j)
        }
    }
}
