package com.yourname.pdftoolkit.ui.viewer

/** Turns text such as "1-3, 7, 10-12" into page numbers, and back. Pages count from 1. */
object PageRanges {
    sealed interface Result {
        data class Pages(val pages: List<Int>) : Result
        object Empty : Result
        /** [text] could not be read as a page or a range. */
        data class NotANumber(val text: String) : Result
        /** [page] is not in the document. */
        data class OutOfRange(val page: Long, val pageCount: Int) : Result
    }

    fun parse(input: String, pageCount: Int): Result {
        // Digits from any script, so Arabic and Devanagari keyboards work too.
        val text = input.map { c -> if (c.isDigit()) Character.digit(c, 10).digitToChar() else c }.joinToString("")
        val parts = text.split(',', ';', '،', '、', '，').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return Result.Empty
        val pages = sortedSetOf<Int>()
        for (part in parts) {
            val match = Regex("""(\d+)(?:\s*[-–—]\s*(\d+))?""").matchEntire(part)
                ?: return Result.NotANumber(part)
            val first = match.groupValues[1].toLongOrNull() ?: Long.MAX_VALUE
            val last = match.groupValues[2].ifEmpty { match.groupValues[1] }.toLongOrNull() ?: Long.MAX_VALUE
            listOf(first, last).firstOrNull { it < 1 || it > pageCount }
                ?.let { return Result.OutOfRange(it, pageCount) }
            pages += minOf(first, last).toInt()..maxOf(first, last).toInt()
        }
        return Result.Pages(pages.toList())
    }

    fun format(pages: Collection<Int>): String {
        val sorted = pages.toSortedSet().toList()
        val out = mutableListOf<String>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j + 1 < sorted.size && sorted[j + 1] == sorted[j] + 1) j++
            out += if (i == j) "${sorted[i]}" else "${sorted[i]}-${sorted[j]}"
            i = j + 1
        }
        return out.joinToString(", ")
    }
}
