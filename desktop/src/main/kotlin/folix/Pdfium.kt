package folix

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.DoubleByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import folix.doc.Box
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.Closeable
import java.io.File
import java.io.IOException

@Suppress("FunctionName")
private interface PdfiumLibrary : Library {
    fun FPDF_InitLibrary()
    fun FPDF_GetLastError(): NativeLong
    fun FPDF_LoadDocument(path: String, password: String?): Pointer?
    fun FPDF_LoadMemDocument64(data: Pointer, size: Long, password: String?): Pointer?
    fun FPDF_CloseDocument(document: Pointer)
    fun FPDF_GetPageCount(document: Pointer): Int
    fun FPDF_GetPageSizeByIndexF(document: Pointer, index: Int, size: Pointer): Int
    fun FPDF_GetSecurityHandlerRevision(document: Pointer): Int
    fun FPDF_GetSignatureCount(document: Pointer): Int
    fun FPDF_LoadPage(document: Pointer, index: Int): Pointer?
    fun FPDF_ClosePage(page: Pointer)
    fun FPDFPage_GetRotation(page: Pointer): Int
    fun FPDFPage_CountObjects(page: Pointer): Int
    fun FPDFPage_GetObject(page: Pointer, index: Int): Pointer?
    fun FPDFPageObj_GetType(part: Pointer): Int
    fun FPDFFormObj_CountObjects(form: Pointer): Int
    fun FPDFFormObj_GetObject(form: Pointer, index: NativeLong): Pointer?
    fun FPDF_GetPageWidthF(page: Pointer): Float
    fun FPDF_GetPageHeightF(page: Pointer): Float
    fun FPDFBitmap_CreateEx(width: Int, height: Int, format: Int, pixels: Pointer, stride: Int): Pointer?
    fun FPDFBitmap_Destroy(bitmap: Pointer)
    fun FPDF_RenderPageBitmap(bitmap: Pointer, page: Pointer, x: Int, y: Int, width: Int, height: Int, turn: Int, flags: Int)
    fun FPDF_SaveAsCopy(document: Pointer, target: SaveTarget, flags: Int): Int
    fun FPDF_GetFormType(document: Pointer): Int
    fun FPDFDOC_InitFormFillEnvironment(document: Pointer, info: Pointer): Pointer?
    fun FPDFDOC_ExitFormFillEnvironment(form: Pointer)
    fun FORM_OnAfterLoadPage(page: Pointer, form: Pointer)
    fun FORM_OnBeforeClosePage(page: Pointer, form: Pointer)
    fun FPDF_FFLDraw(form: Pointer, bitmap: Pointer, page: Pointer, x: Int, y: Int, width: Int, height: Int, turn: Int, flags: Int)
    fun FPDF_PageToDevice(page: Pointer, x: Int, y: Int, width: Int, height: Int, turn: Int, pageX: Double, pageY: Double, outX: IntByReference, outY: IntByReference): Int
    fun FPDFText_LoadPage(page: Pointer): Pointer?
    fun FPDFText_ClosePage(text: Pointer)
    fun FPDFText_CountChars(text: Pointer): Int
    fun FPDFText_GetText(text: Pointer, start: Int, count: Int, result: Pointer): Int
    fun FPDFText_GetUnicode(text: Pointer, index: Int): Int
    fun FPDFText_GetCharBox(text: Pointer, index: Int, left: DoubleByReference, right: DoubleByReference, bottom: DoubleByReference, top: DoubleByReference): Int
    fun FPDFPage_GetAnnotCount(page: Pointer): Int
    fun FPDFPage_GetAnnot(page: Pointer, index: Int): Pointer?
    fun FPDFPage_CloseAnnot(annotation: Pointer)
    fun FPDFAnnot_GetSubtype(annotation: Pointer): Int
    fun FPDFAnnot_GetRect(annotation: Pointer, rectangle: Pointer): Int
    fun FPDFAnnot_GetFlags(annotation: Pointer): Int
    fun FPDFAnnot_SetFlags(annotation: Pointer, flags: Int): Int
    fun FPDFAnnot_GetStringValue(annotation: Pointer, key: String, buffer: Pointer?, size: NativeLong): NativeLong
    fun FPDFLink_Enumerate(page: Pointer, position: IntByReference, link: PointerByReference): Int
    fun FPDFLink_GetAnnotRect(link: Pointer, rectangle: Pointer): Int
    fun FPDFLink_GetDest(document: Pointer, link: Pointer): Pointer?
    fun FPDFLink_GetAction(link: Pointer): Pointer?
    fun FPDFAction_GetType(action: Pointer): NativeLong
    fun FPDFAction_GetDest(document: Pointer, action: Pointer): Pointer?
    fun FPDFAction_GetURIPath(document: Pointer, action: Pointer, buffer: Pointer?, size: NativeLong): NativeLong
    fun FPDFDest_GetDestPageIndex(document: Pointer, destination: Pointer): Int
    fun FPDFDoc_GetAttachmentCount(document: Pointer): Int
    fun FPDFDoc_GetAttachment(document: Pointer, index: Int): Pointer?
    fun FPDFAnnot_GetFileAttachment(annotation: Pointer): Pointer?
    fun FPDFAttachment_GetName(attachment: Pointer, buffer: Pointer?, size: NativeLong): NativeLong
    fun FPDFAttachment_GetFile(attachment: Pointer, buffer: Pointer?, size: NativeLong, needed: com.sun.jna.ptr.NativeLongByReference): Int
    fun FPDFBookmark_GetFirstChild(document: Pointer, bookmark: Pointer?): Pointer?
    fun FPDFBookmark_GetNextSibling(document: Pointer, bookmark: Pointer): Pointer?
    fun FPDFBookmark_GetTitle(bookmark: Pointer, buffer: Pointer?, size: NativeLong): NativeLong
    fun FPDFBookmark_GetDest(document: Pointer, bookmark: Pointer): Pointer?
    fun FPDFBookmark_GetAction(bookmark: Pointer): Pointer?
}

/** Where PDFium writes a copy to. */
@com.sun.jna.Structure.FieldOrder("version", "write")
internal class SaveTarget(@JvmField var write: Block) : com.sun.jna.Structure() {
    @JvmField var version = 1
    fun interface Block : com.sun.jna.Callback { fun invoke(self: Pointer?, data: Pointer, size: NativeLong): Int }
}

class WrongPasswordException : IOException("The PDF needs a password")

/** Points, as shown: cropped and turned. */
data class PageSize(val width: Float, val height: Float)

/** The letters of a page in reading order, and where each is: left, top, right, bottom in points from the top left. */
class PageText(val text: String, private val boxes: FloatArray) {
    fun box(index: Int) = Box(boxes[index * 4], boxes[index * 4 + 1], boxes[index * 4 + 2], boxes[index * 4 + 3])
    fun isDrawn(index: Int) = boxes[index * 4 + 2] > boxes[index * 4]
}

/** Leads to a page of the same file, counted from 0, or to an address. */
class PageLink(val box: Box, val page: Int?, val address: String?)

/** A file inside the PDF: number [at] of its list, or, on [page], of the annotations there. */
class Attached(val name: String, val size: Long, val page: Int?, val at: Int) {
    companion object {
        /** The kind of annotation that holds a file. */
        const val PINNED = 17

        /** Only a name, whatever the PDF says: no folders, nothing that Windows would stumble over. */
        fun plain(name: String): String = name.replace('\\', '/').substringAfterLast('/')
            .map { if (it in ":*?\"<>|" || it.isISOControl() || it.category == CharCategory.FORMAT) ' ' else it }.joinToString("")
            .replace(Regex("\\s+"), " ").trim().trim('.', ' ').let { clean ->
                val end = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 && clean.length > it.length + 1 }
                val base = (if (end == null) clean else clean.dropLast(end.length + 1)).trim().take(120)
                (if (base.isEmpty() || base.uppercase() in RESERVED) "file $base".trim() else base) + (end?.let { ".$it" } ?: "")
            }
        private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
    }
}

class Chapter(val title: String, val page: Int?, val depth: Int)

/** An annotation in the file. [own] is what Folix wrote about it, if it did. */
class FileAnnotation(val index: Int, val subtype: Int, val box: Box, val contents: String, val own: String?)

/** Draws and reads PDFs. PDFium allows one call at a time, so all of them hold the same lock. */
object Pdfium {
    private val lock = Any()
    private val library: PdfiumLibrary by lazy {
        Native.load(AppFiles.native("pdfium.dll", "libpdfium.so"), PdfiumLibrary::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
            .also { it.FPDF_InitLibrary() }
    }

    fun pageCount(file: File, password: String? = null) = open(file, password).use { it.pageCount }

    fun open(file: File, password: String? = null): Document = synchronized(lock) {
        val opened = library.FPDF_LoadDocument(plainPath(file), password)
        // On Windows, PDFium leaves its error where Windows leaves its own, and the next call may write over it. JNA keeps it.
        val pointer = opened ?: when (val error = if (AppFiles.isWindows) Native.getLastError() else library.FPDF_GetLastError().toInt()) {
            4 -> throw WrongPasswordException()
            else -> if (isLocked(file, password)) throw WrongPasswordException() else when (error) {
            2 -> throw IOException("${file.name} cannot be found or read")
            3 -> throw IOException("${file.name} is damaged or is not a PDF")
            else -> throw IOException("${file.name} cannot be opened (error $error)")
            }
        }
        Document(pointer)
    }

    /** Windows needs to be told that a path may be longer than 260 letters. */
    private fun plainPath(file: File): String {
        val path = file.absolutePath
        if (!AppFiles.isWindows || path.length < 240 || path.startsWith("\\\\?\\")) return path
        return if (path.startsWith("\\\\")) "\\\\?\\UNC\\" + path.drop(2) else "\\\\?\\" + path
    }

    /** One that is only in memory. */
    fun open(bytes: ByteArray): Document = synchronized(lock) {
        val memory = Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }
        Document(library.FPDF_LoadMemDocument64(memory, bytes.size.toLong(), null) ?: throw IOException("This page cannot be drawn"), memory)
    }

    private fun isLocked(file: File, password: String?) = try {
        org.apache.pdfbox.pdmodel.PDDocument.load(file, password.orEmpty(), org.apache.pdfbox.io.MemoryUsageSetting.setupTempFileOnly()).close()
        false
    } catch (e: org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException) { true } catch (e: Exception) { false }

    class Document internal constructor(private val pointer: Pointer, /** PDFium reads from it for as long as this is open. */ @Suppress("unused") private val memory: Memory? = null) : Closeable {
        private var closed = false
        val pageCount = library.FPDF_GetPageCount(pointer)
        val isEncrypted = library.FPDF_GetSecurityHandlerRevision(pointer) >= 0
        val isSigned = library.FPDF_GetSignatureCount(pointer) > 0

        /** Whether there are fields to fill in. */
        val hasForm = library.FPDF_GetFormType(pointer) in 1..3
        // PDFium reads this for as long as the form is there: nothing but its version, because nothing is typed through it.
        private val formInfo = Memory(1024).apply { clear() }
        /** Fields are not drawn with the page, but by the part of PDFium that would also let people type in them. */
        private val form: Pointer? = if (!hasForm) null else listOf(1, 2).firstNotNullOfOrNull { version -> formInfo.setInt(0, version); library.FPDFDOC_InitFormFillEnvironment(pointer, formInfo) }

        /** Annotations that are not drawn: the window draws them itself, or they were removed. */
        private val hidden = HashMap<Int, Set<Int>>()

        fun hide(page: Int, annotations: Set<Int>) = synchronized(lock) { hidden[page] = annotations }

        fun size(index: Int): PageSize = synchronized(lock) {
            check(!closed)
            val size = Memory(8)
            if (library.FPDF_GetPageSizeByIndexF(pointer, index, size) == 0) return PageSize(595f, 842f)
            PageSize(size.getFloat(0), size.getFloat(4))
        }

        private fun <T> onPage(index: Int, use: (Pointer) -> T): T? = synchronized(lock) {
            if (closed) return null
            val page = library.FPDF_LoadPage(pointer, index) ?: throw IOException("Page ${index + 1} cannot be read")
            try { use(page) } finally { library.FPDF_ClosePage(page) }
        }

        /**
         * Draws the page [width] by [height] dots large after [turn] quarter turns clockwise, and returns the rows
         * from [top] on, [rows] of them, as blue, green, red and one byte that means nothing. Null once closed.
         */
        fun <T> draw(index: Int, width: Int, height: Int, top: Int = 0, rows: Int = height, printing: Boolean = false, turn: Int = 0, use: (Memory) -> T): T? {
            val pixels = Memory(width.toLong() * rows * 4)
            pixels.setMemory(0, pixels.size(), 0xFF.toByte())
            onPage(index) { page ->
                val off = hidden[index].orEmpty()
                if (off.isNotEmpty() || index in shownAgain) {
                    for (i in 0 until library.FPDFPage_GetAnnotCount(page)) onAnnotation(page, i) {
                        val flags = library.FPDFAnnot_GetFlags(it)
                        val wanted = if (i in off) flags or HIDDEN else if (flags and HIDDEN != 0 && i in shownAgain[index].orEmpty()) flags and HIDDEN.inv() else flags
                        if (wanted != flags) library.FPDFAnnot_SetFlags(it, wanted)
                    }
                    // What Folix hid may be shown again later, by undoing. What the file itself hides stays so.
                    shownAgain[index] = shownAgain[index].orEmpty() + off
                }
                val bitmap = library.FPDFBitmap_CreateEx(width, rows, BGRX, pixels, width * 4)
                try {
                    val flags = ANNOTATIONS or (if (printing) PRINTING else 0)
                    library.FPDF_RenderPageBitmap(bitmap ?: throw IOException("Not enough memory"), page, 0, -top, width, height, turn, flags)
                    if (form != null) {
                        library.FORM_OnAfterLoadPage(page, form)
                        library.FPDF_FFLDraw(form, bitmap, page, 0, -top, width, height, turn, flags)
                        library.FORM_OnBeforeClosePage(page, form)
                    }
                } finally {
                    bitmap?.let(library::FPDFBitmap_Destroy)
                }
            } ?: return null
            return use(pixels)
        }

        private val shownAgain = HashMap<Int, Set<Int>>()

        fun image(index: Int, width: Int, height: Int, top: Int = 0, rows: Int = height, printing: Boolean = false, turn: Int = 0): BufferedImage =
            draw(index, width, height, top, rows, printing, turn) { pixels ->
                BufferedImage(width, rows, BufferedImage.TYPE_INT_RGB).also { image ->
                    // The same order of bytes on every computer that Windows runs on.
                    pixels.read(0, (image.raster.dataBuffer as DataBufferInt).data, 0, width * rows)
                }
            } ?: throw IOException("The PDF is closed")

        /** From the page's own coordinates to points from the top left of the shown page. */
        private inner class Place(page: Pointer) {
            private val width = library.FPDF_GetPageWidthF(page)
            private val height = library.FPDF_GetPageHeightF(page)
            private fun at(page: Pointer, x: Double, y: Double): Pair<Float, Float> {
                val outX = IntByReference()
                val outY = IntByReference()
                library.FPDF_PageToDevice(page, 0, 0, (width * FINE).toInt(), (height * FINE).toInt(), 0, x, y, outX, outY)
                return outX.value / FINE to outY.value / FINE
            }
            private val zero = at(page, 0.0, 0.0)
            private val right = at(page, 1000.0, 0.0).let { (it.first - zero.first) / 1000 to (it.second - zero.second) / 1000 }
            private val up = at(page, 0.0, 1000.0).let { (it.first - zero.first) / 1000 to (it.second - zero.second) / 1000 }

            fun box(x1: Float, y1: Float, x2: Float, y2: Float): Box {
                val ax = zero.first + right.first * x1 + up.first * y1
                val ay = zero.second + right.second * x1 + up.second * y1
                val bx = zero.first + right.first * x2 + up.first * y2
                val by = zero.second + right.second * x2 + up.second * y2
                return Box(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by))
            }

            /** Left, top, right, bottom, four bytes each. */
            fun box(rectangle: Memory) = box(rectangle.getFloat(0), rectangle.getFloat(12), rectangle.getFloat(8), rectangle.getFloat(4))
        }

        /** All words of a page, without where they are. Quick, for searching. */
        fun words(index: Int): String = onPage(index) { page ->
            onText(page) { text ->
                val count = library.FPDFText_CountChars(text)
                if (count <= 0) return@onText ""
                val buffer = Memory((count + 1) * 2L)
                val written = library.FPDFText_GetText(text, 0, count, buffer)
                String(buffer.getByteArray(0, (written - 1).coerceIn(0, count) * 2), Charsets.UTF_16LE)
            }
        }.orEmpty()

        fun text(index: Int): PageText = onPage(index) { page ->
            onText(page) { text ->
                val place = Place(page)
                val count = library.FPDFText_CountChars(text).coerceAtLeast(0)
                val letters = StringBuilder(count)
                val boxes = FloatArray(count * 4)
                val (left, right, bottom, top) = List(4) { DoubleByReference() }
                for (i in 0 until count) {
                    val code = library.FPDFText_GetUnicode(text, i)
                    // One place in the text for each letter, whatever it is.
                    letters.append(if (code in 1..0xFFFF) code.toChar() else '\uFFFD')
                    if (library.FPDFText_GetCharBox(text, i, left, right, bottom, top) != 0 && right.value > left.value) {
                        val box = place.box(left.value.toFloat(), bottom.value.toFloat(), right.value.toFloat(), top.value.toFloat())
                        boxes[i * 4] = box.left; boxes[i * 4 + 1] = box.top; boxes[i * 4 + 2] = box.right; boxes[i * 4 + 3] = box.bottom
                    }
                }
                PageText(letters.toString(), boxes)
            }
        } ?: PageText("", FloatArray(0))

        private fun <T> onText(page: Pointer, use: (Pointer) -> T): T? {
            val text = library.FPDFText_LoadPage(page) ?: return null
            return try { use(text) } finally { library.FPDFText_ClosePage(text) }
        }

        private fun onAnnotation(page: Pointer, index: Int, use: (Pointer) -> Unit) {
            val annotation = library.FPDFPage_GetAnnot(page, index) ?: return
            try { use(annotation) } finally { library.FPDFPage_CloseAnnot(annotation) }
        }

        private fun string(size: NativeLong, read: (Pointer, NativeLong) -> Unit): String {
            if (size.toLong() <= 2) return ""
            val buffer = Memory(size.toLong())
            read(buffer, size)
            return String(buffer.getByteArray(0, size.toInt() - 2), Charsets.UTF_16LE)
        }

        /** Quarter turns clockwise that the file itself asks for. */
        /** Whether there is a picture on a page, also one inside another part. */
        fun hasPicture(index: Int): Boolean = onPage(index) { page ->
            (0 until minOf(library.FPDFPage_CountObjects(page), 400)).any { at ->
                val part = library.FPDFPage_GetObject(page, at) ?: return@any false
                when (library.FPDFPageObj_GetType(part)) {
                    3 -> true
                    5 -> (0 until minOf(library.FPDFFormObj_CountObjects(part), 400)).any { inner -> library.FPDFFormObj_GetObject(part, NativeLong(inner.toLong()))?.let { library.FPDFPageObj_GetType(it) == 3 } == true }
                    else -> false
                }
            }
        } ?: false

        fun rotation(index: Int): Int = onPage(index) { library.FPDFPage_GetRotation(it) } ?: 0

        /** The annotations with a file, by page, of the pages looked at so far. */
        private val pinned = java.util.concurrent.ConcurrentSkipListMap<Int, java.util.SortedSet<Int>>()

        fun annotations(index: Int): List<FileAnnotation> = onPage(index) { page ->
            val place = Place(page)
            val found = mutableListOf<FileAnnotation>()
            for (i in 0 until library.FPDFPage_GetAnnotCount(page)) onAnnotation(page, i) { annotation ->
                val subtype = library.FPDFAnnot_GetSubtype(annotation)
                if (subtype == Attached.PINNED) pinned.merge(index, sortedSetOf(i)) { old, new -> java.util.TreeSet(old + new) }
                val rectangle = Memory(16)
                if (subtype !in MARKS || library.FPDFAnnot_GetRect(annotation, rectangle) == 0) return@onAnnotation
                fun value(key: String) = string(library.FPDFAnnot_GetStringValue(annotation, key, null, NativeLong(0))) { buffer, size -> library.FPDFAnnot_GetStringValue(annotation, key, buffer, size) }
                found += FileAnnotation(i, subtype, place.box(rectangle), value("Contents"), value(OWN_KEY).ifEmpty { null })
            }
            found
        }.orEmpty()

        fun links(index: Int): List<PageLink> = onPage(index) { page ->
            val place = Place(page)
            val position = IntByReference(0)
            val link = PointerByReference()
            val found = mutableListOf<PageLink>()
            while (found.size < 2000 && library.FPDFLink_Enumerate(page, position, link) != 0) {
                val rectangle = Memory(16)
                if (library.FPDFLink_GetAnnotRect(link.value, rectangle) == 0) continue
                val action = library.FPDFLink_GetAction(link.value)
                val target = (library.FPDFLink_GetDest(pointer, link.value) ?: action?.let { library.FPDFAction_GetDest(pointer, it) })
                    ?.let { library.FPDFDest_GetDestPageIndex(pointer, it) }?.takeIf { it >= 0 }
                val address = if (target == null && action != null && library.FPDFAction_GetType(action).toInt() == ADDRESS) {
                    val size = library.FPDFAction_GetURIPath(pointer, action, null, NativeLong(0))
                    if (size.toLong() > 1) Memory(size.toLong()).also { library.FPDFAction_GetURIPath(pointer, action, it, size) }.getString(0, "UTF-8") else null
                } else null
                if (target != null || address != null) found += PageLink(place.box(rectangle), target, address)
            }
            found
        }.orEmpty()

        fun chapters(): List<Chapter> = synchronized(lock) {
            if (closed) return emptyList()
            val found = mutableListOf<Chapter>()
            val seen = HashSet<Pointer>()
            fun walk(first: Pointer?, depth: Int) {
                var bookmark = first
                while (bookmark != null && found.size < 20_000 && seen.add(bookmark)) {
                    val current = bookmark
                    val title = string(library.FPDFBookmark_GetTitle(current, null, NativeLong(0))) { buffer, size -> library.FPDFBookmark_GetTitle(current, buffer, size) }
                    val target = library.FPDFBookmark_GetDest(pointer, current) ?: library.FPDFBookmark_GetAction(current)?.let { library.FPDFAction_GetDest(pointer, it) }
                    found += Chapter(title.trim().ifEmpty { "Untitled" }, target?.let { library.FPDFDest_GetDestPageIndex(pointer, it) }?.takeIf { it >= 0 }, depth)
                    if (depth < 12) walk(library.FPDFBookmark_GetFirstChild(pointer, current), depth + 1)
                    bookmark = library.FPDFBookmark_GetNextSibling(pointer, current)
                }
            }
            walk(library.FPDFBookmark_GetFirstChild(pointer, null), 0)
            found
        }

        /** Those in the list of the PDF, and those pinned to the pages looked at so far. A file that is both in the list and on a page is given once. */
        fun attachments(): List<Attached> = synchronized(lock) {
            if (closed) return emptyList()
            val found = (0 until library.FPDFDoc_GetAttachmentCount(pointer).coerceIn(0, 1000)).mapNotNull { at ->
                library.FPDFDoc_GetAttachment(pointer, at)?.let { Attached(attachmentName(it), attachmentSize(it), null, at) }
            }.toMutableList()
            pinned.forEach { (page, all) ->
                onPage(page) { opened ->
                    all.forEach { at -> onAttachment(opened, at) { file -> Attached(attachmentName(file), attachmentSize(file), page, at) }?.takeIf { one -> found.none { it.name == one.name && it.size == one.size } }?.let(found::add) }
                }
            }
            found.filter { it.size > 0 }
        }

        fun attachment(which: Attached): ByteArray? = synchronized(lock) {
            if (closed) return null
            fun read(file: Pointer): ByteArray? {
                val size = attachmentSize(file)
                if (size !in 1..Int.MAX_VALUE.toLong()) return null
                val buffer = Memory(size)
                val written = com.sun.jna.ptr.NativeLongByReference()
                return if (library.FPDFAttachment_GetFile(file, buffer, NativeLong(size), written) != 0 && written.value.toLong() == size) buffer.getByteArray(0, size.toInt()) else null
            }
            if (which.page == null) library.FPDFDoc_GetAttachment(pointer, which.at)?.let(::read)
            else onPage(which.page) { page -> onAttachment(page, which.at, ::read) }
        }

        private fun <T> onAttachment(page: Pointer, at: Int, use: (Pointer) -> T?): T? {
            val annotation = library.FPDFPage_GetAnnot(page, at) ?: return null
            return try { library.FPDFAnnot_GetFileAttachment(annotation)?.let(use) } finally { library.FPDFPage_CloseAnnot(annotation) }
        }

        private fun attachmentName(file: Pointer) = Attached.plain(string(library.FPDFAttachment_GetName(file, null, NativeLong(0))) { buffer, size -> library.FPDFAttachment_GetName(file, buffer, size) })

        private fun attachmentSize(file: Pointer): Long {
            val needed = com.sun.jna.ptr.NativeLongByReference()
            return if (library.FPDFAttachment_GetFile(file, null, NativeLong(0), needed) != 0) needed.value.toLong() else 0
        }

        /** What PDFium has understood of the file, written anew. */
        fun copyTo(target: File) = synchronized(lock) {
            target.outputStream().buffered().use { out ->
                val done = library.FPDF_SaveAsCopy(pointer, SaveTarget { _, data, size -> try { out.write(data.getByteArray(0, size.toInt())); 1 } catch (e: IOException) { 0 } }, 2)
                if (done == 0) throw IOException("The copy could not be written")
            }
        }

        override fun close() = synchronized(lock) {
            if (!closed) { form?.let(library::FPDFDOC_ExitFormFillEnvironment); library.FPDF_CloseDocument(pointer) }
            closed = true
        }
    }

    const val OWN_KEY = "FolixMark"
    private const val BGRX = 3
    private const val ANNOTATIONS = 1
    private const val PRINTING = 0x800
    private const val HIDDEN = 2
    private const val ADDRESS = 3
    private const val FINE = 1000f
    /** Notes, typed text, lines, boxes, circles, marked text, stamps and handwriting. Not links, forms or files. */
    private val MARKS = setOf(1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
}
