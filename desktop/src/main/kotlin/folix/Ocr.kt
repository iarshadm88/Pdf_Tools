package folix

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.image.BufferedImage
import java.io.Closeable
import java.io.File
import java.io.IOException

@Suppress("FunctionName")
private interface TesseractLibrary : Library {
    fun TessBaseAPICreate(): Pointer
    fun TessBaseAPIInit5(
        api: Pointer, data: Pointer, size: Int, language: String, mode: Int, configs: Pointer?, configCount: Int,
        names: Pointer?, values: Pointer?, count: Long, onlyNormal: Int
    ): Int
    fun TessBaseAPISetImage(api: Pointer, pixels: Pointer, width: Int, height: Int, bytesPerDot: Int, bytesPerRow: Int)
    fun TessBaseAPISetSourceResolution(api: Pointer, dotsPerInch: Int)
    fun TessBaseAPIRecognize(api: Pointer, monitor: Pointer?): Int
    fun TessBaseAPIGetUTF8Text(api: Pointer): Pointer?
    fun TessBaseAPIGetTsvText(api: Pointer, page: Int): Pointer?
    fun TessBaseAPIMeanTextConf(api: Pointer): Int
    fun TessBaseAPIEnd(api: Pointer)
    fun TessBaseAPIDelete(api: Pointer)
    fun TessDeleteText(text: Pointer)
}

/** Reads text in pictures. */
class Ocr : Closeable {
    /** [sureness] from 0 to 100. */
    data class Result(val text: String, val sureness: Int)

    private val api: Pointer

    init {
        // Read here rather than by the library, which does not find files whose path has letters of other languages.
        val bytes = File(AppFiles.installed, "tessdata/eng.traineddata").readBytes()
        val data = Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }
        api = library.TessBaseAPICreate()
        if (library.TessBaseAPIInit5(api, data, bytes.size, "eng", NEURAL, null, 0, null, null, 0, 0) != 0) throw IOException("Text reading cannot start")
    }

    /** A word and where it is in the picture, in its dots. [line] is the same for words beside each other. */
    class Word(val text: String, val left: Int, val top: Int, val width: Int, val height: Int, val sureness: Int, val line: String)

    /** The words with their places. */
    fun words(image: BufferedImage, dotsPerInch: Int): List<Word> {
        recognize(image, dotsPerInch)
        val table = library.TessBaseAPIGetTsvText(api, 0) ?: return emptyList()
        return try {
            // Level, page, block, paragraph, line, word, left, top, width, height, sureness, text. Words are level 5.
            table.getString(0, "UTF-8").lines().mapNotNull { row ->
                val cells = row.split('\t')
                if (cells.size < 12 || cells[0] != "5" || cells[11].isBlank()) null
                else Word(cells[11].trim(), cells[6].toInt(), cells[7].toInt(), cells[8].toInt(), cells[9].toInt(), cells[10].toFloat().toInt(), "${cells[2]}.${cells[3]}.${cells[4]}")
            }
        } finally { library.TessDeleteText(table) }
    }

    fun read(image: BufferedImage, dotsPerInch: Int): Result {
        recognize(image, dotsPerInch)
        val text = library.TessBaseAPIGetUTF8Text(api) ?: return Result("", 0)
        return try { Result(text.getString(0, "UTF-8"), library.TessBaseAPIMeanTextConf(api)) } finally { library.TessDeleteText(text) }
    }

    private fun recognize(image: BufferedImage, dotsPerInch: Int) {
        val width = image.width
        val row = IntArray(width)
        val grey = ByteArray(width * image.height)
        for (y in 0 until image.height) {
            image.getRGB(0, y, width, 1, row, 0, width)
            for (x in 0 until width) row[x].let { grey[y * width + x] = (((it shr 16 and 255) * 299 + (it shr 8 and 255) * 587 + (it and 255) * 114) / 1000).toByte() }
        }
        val pixels = Memory(grey.size.toLong()).apply { write(0, grey, 0, grey.size) }
        library.TessBaseAPISetImage(api, pixels, width, image.height, 1, width)
        library.TessBaseAPISetSourceResolution(api, dotsPerInch)
        if (library.TessBaseAPIRecognize(api, null) != 0) throw IOException("The page could not be read")
    }

    override fun close() {
        library.TessBaseAPIEnd(api)
        library.TessBaseAPIDelete(api)
    }

    private companion object {
        const val NEURAL = 1
        val library: TesseractLibrary by lazy {
            // Its parts first, so that they are found wherever the app is.
            if (!AppFiles.isWindows) com.sun.jna.NativeLibrary.getInstance(AppFiles.native("libleptonica.so.6"), mapOf(Library.OPTION_OPEN_FLAGS to 0x102))
            Native.load(AppFiles.native("libtesseract55.dll", "libtesseract.so.5.5"), TesseractLibrary::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
        }
    }
}
