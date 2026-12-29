package folix

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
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
    fun FPDF_CloseDocument(document: Pointer)
    fun FPDF_GetPageCount(document: Pointer): Int
    fun FPDF_GetPageSizeByIndexF(document: Pointer, index: Int, size: Pointer): Int
    fun FPDF_LoadPage(document: Pointer, index: Int): Pointer?
    fun FPDF_ClosePage(page: Pointer)
    fun FPDFBitmap_CreateEx(width: Int, height: Int, format: Int, pixels: Pointer, stride: Int): Pointer?
    fun FPDFBitmap_Destroy(bitmap: Pointer)
    fun FPDF_RenderPageBitmap(bitmap: Pointer, page: Pointer, x: Int, y: Int, width: Int, height: Int, turn: Int, flags: Int)
}

class WrongPasswordException : IOException("The PDF needs a password")

/** Points, as shown: cropped and turned. */
data class PageSize(val width: Float, val height: Float)

/** Draws PDFs. PDFium allows one call at a time, so all of them hold the same lock. */
object Pdfium {
    private val lock = Any()
    private val library: PdfiumLibrary by lazy {
        Native.load(AppFiles.native("pdfium.dll", "libpdfium.so"), PdfiumLibrary::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
            .also { it.FPDF_InitLibrary() }
    }

    fun pageCount(file: File) = open(file).use { it.pageCount }

    fun open(file: File, password: String? = null): Document = synchronized(lock) {
        val pointer = library.FPDF_LoadDocument(file.path, password) ?: when (val error = library.FPDF_GetLastError().toInt()) {
            4 -> throw WrongPasswordException()
            else -> throw IOException("Cannot open the PDF (error $error)")
        }
        Document(pointer)
    }

    class Document internal constructor(private val pointer: Pointer) : Closeable {
        private var closed = false
        val pageCount = library.FPDF_GetPageCount(pointer)

        fun size(index: Int): PageSize = synchronized(lock) {
            check(!closed)
            val size = Memory(8)
            if (library.FPDF_GetPageSizeByIndexF(pointer, index, size) == 0) return PageSize(595f, 842f)
            PageSize(size.getFloat(0), size.getFloat(4))
        }

        /**
         * Draws the page [width] by [height] dots large, and returns the rows from [top] on, [rows] of them,
         * as blue, green, red and one byte that means nothing. Null once the document is closed.
         */
        fun <T> draw(index: Int, width: Int, height: Int, top: Int = 0, rows: Int = height, printing: Boolean = false, use: (Memory) -> T): T? {
            val pixels = Memory(width.toLong() * rows * 4)
            pixels.setMemory(0, pixels.size(), 0xFF.toByte())
            synchronized(lock) {
                if (closed) return null
                val page = library.FPDF_LoadPage(pointer, index) ?: throw IOException("Page ${index + 1} cannot be read")
                val bitmap = library.FPDFBitmap_CreateEx(width, rows, BGRX, pixels, width * 4)
                try {
                    library.FPDF_RenderPageBitmap(bitmap ?: throw IOException("Not enough memory"), page, 0, -top, width, height, 0, ANNOTATIONS or (if (printing) PRINTING else 0))
                } finally {
                    bitmap?.let(library::FPDFBitmap_Destroy)
                    library.FPDF_ClosePage(page)
                }
            }
            return use(pixels)
        }

        fun image(index: Int, width: Int, height: Int, top: Int = 0, rows: Int = height, printing: Boolean = false): BufferedImage =
            draw(index, width, height, top, rows, printing) { pixels ->
                BufferedImage(width, rows, BufferedImage.TYPE_INT_RGB).also { image ->
                    // The same order of bytes on every computer that Windows runs on.
                    pixels.read(0, (image.raster.dataBuffer as DataBufferInt).data, 0, width * rows)
                }
            } ?: throw IOException("The PDF is closed")

        override fun close() = synchronized(lock) {
            if (!closed) library.FPDF_CloseDocument(pointer)
            closed = true
        }
    }

    private const val BGRX = 3
    private const val ANNOTATIONS = 1
    private const val PRINTING = 0x800
}
