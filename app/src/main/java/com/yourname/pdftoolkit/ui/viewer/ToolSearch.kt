package com.yourname.pdftoolkit.ui.viewer

/** Finds tools by what somebody wants to do, whatever the tool is called. */
internal object ToolSearch {
    /** Words that say nothing about which tool is meant. */
    private val EMPTY = setOf(
        "a", "an", "the", "my", "this", "that", "it", "its", "is", "are", "to", "of", "in", "on", "from", "for", "with", "and", "or", "into", "by", "at", "as", "be",
        "pdf", "pdfs", "file", "files", "document", "make", "do", "how", "i", "want", "need", "can", "please", "get", "some", "all"
    )

    /** What each tool is good for, in the words people use. By its id. */
    private val WORDS = mapOf(
        "compress" to "smaller small shrink reduce size mb kb email big large heavy light optimise optimize whatsapp upload limit",
        "merge" to "join combine together add append unite one several put",
        "split" to "separate divide cut parts apart break chapters",
        "extract" to "take copy pages out pull save single page separate",
        "delete_pages" to "remove erase drop blank page pages",
        "reorder" to "move sort arrange order sequence swap drag",
        "rotate" to "turn sideways upside down landscape portrait orientation",
        "crop_pdf" to "trim margins borders white space cut edges",
        "halve" to "book two pages one spread middle double cut half",
        "straighten" to "crooked tilted skew deskew level scan edges border slanted",
        "print_studio" to "booklet n-up several per sheet cards poster print imposition two four",
        "compare" to "difference differences changes versions changed",
        "pdf_to_image" to "jpg jpeg png picture photo pictures export screenshot convert pdf to jpg pdf to jpeg pdf to png pdf to photo",
        "image_to_pdf" to "jpg jpeg png photo picture pictures photos convert gallery jpg to pdf jpeg to pdf png to pdf photo to pdf photos to pdf picture to pdf pictures to pdf",
        "extract_text" to "txt words copy text export plain",
        "ocr" to "searchable search recognise recognize scan scanned read selectable copy text",
        "grey" to "gray greyscale grayscale monochrome colour color colours colors ink remove black white b&w bw",
        "invert_pdf" to "dark night negative black background colours colors",
        "sign" to "signature autograph initials name",
        "fill_forms" to "form fields boxes tick checkbox application write type",
        "flatten" to "lock form fixed uneditable annotations permanent",
        "lock" to "add set password protect encrypt secure secret private restrict",
        "unlock" to "password remove decrypt open without protection restrictions",
        "metadata" to "details author title properties info information keywords",
        "repair" to "fix broken damaged corrupt corrupted recover open",
        "watermark" to "confidential draft stamp logo background add across",
        "unwatermark" to "remove watermark logo scanned with camscanner stamp delete erase clean",
        "page_numbers" to "number numbers numbering header footer date logo bates add page",
        "edit_text" to "change words correct typo spelling modify write replace rewrite fix",
        "redact" to "black out blackout hide cover censor private remove secret text xxxx",
        "annotate" to "highlight underline note comment draw pen mark stamp write strike arrow",
        "view_pdf" to "read open view",
        "scan_to_pdf" to "camera photo paper receipt scanner",
        "doc_to_pdf" to "word docx doc convert",
        "html_to_pdf" to "web website page link url internet html",
        "image_compress" to "smaller photo picture jpg size shrink reduce kb mb",
        "image_resize" to "bigger smaller dimensions pixels photo picture width height",
        "image_convert" to "jpg jpeg png webp heic photo picture format change",
        "image_metadata" to "location gps exif private photo picture details remove"
    )

    private fun split(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}&-]+")).filter { it.isNotEmpty() }

    /** At most one letter wrong, missing, too many, or two the wrong way round. */
    internal fun isClose(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val start = a.zip(b).takeWhile { (x, y) -> x == y }.size
        val restA = a.substring(start)
        val restB = b.substring(start)
        return restA.drop(1) == restB.drop(1) || restA.drop(1) == restB || restA == restB.drop(1) ||
            restA.length > 1 && restB.length > 1 && restA[0] == restB[1] && restA[1] == restB[0] && restA.drop(2) == restB.drop(2)
    }

    /** 3 for the same word, 2 for the beginning of one, 1 for a slip of the finger, 0 for neither. */
    private fun match(typed: String, words: List<String>): Int = words.maxOfOrNull { word ->
        when {
            word == typed -> 3
            word.startsWith(typed) || typed.length >= 5 && word.length >= 4 && typed.startsWith(word) -> 2
            typed.length >= 5 && isClose(typed, word) -> 1
            else -> 0
        }
    } ?: 0

    /** The best first. [title] and [about] are what the tool shows of itself. */
    fun <T> find(typed: String, tools: List<T>, id: (T) -> String, title: (T) -> String, about: (T) -> String): List<T> {
        val all = split(typed)
        if (all.isEmpty()) return emptyList()
        val asked = all.filter { it !in EMPTY }.ifEmpty { all }
        val scored = tools.map { tool ->
            val name = split(title(tool))
            val uses = split(WORDS[id(tool)].orEmpty())
            val more = split(about(tool))
            var hits = 0
            var points = 0
            asked.forEach { word ->
                val best = maxOf(match(word, name) * 4, match(word, uses) * 3, match(word, more) * 2)
                if (best > 0) hits++
                points += best
            }
            // Nothing else in its name: that is the one.
            if (name.all { word -> word in EMPTY || match(word, asked) == 3 }) points += 3
            // The same words one after the other, such as black out, or jpg to pdf, where the order says which way.
            if (all.size > 1 && " ${all.joinToString(" ")} " in " ${uses.joinToString(" ")} ") points += 15
            Triple(tool, hits, points)
        }
        // All that was typed has to fit, if that is possible at all. Otherwise most of it.
        val most = scored.maxOfOrNull { it.second } ?: 0
        if (most == 0 || most * 2 < asked.size) return emptyList()
        return scored.filter { it.second == most }.sortedByDescending { it.third }.map { it.first }
    }
}
