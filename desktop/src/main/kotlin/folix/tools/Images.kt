package folix.tools

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.math.roundToInt

enum class PictureKind(val title: String, val extension: String, val format: EncodedImageFormat) {
    JPEG("JPG", "jpg", EncodedImageFormat.JPEG), PNG("PNG", "png", EncodedImageFormat.PNG), WEBP("WebP", "webp", EncodedImageFormat.WEBP)
}

/** What to do with a picture. [kind] null keeps the kind it has, if Folix can write it. */
data class PictureJob(
    val kind: PictureKind? = null, val quality: Int = 80,
    /** The largest it may become. It is never made larger than it is. */ val width: Int? = null, val height: Int? = null,
    /** Otherwise it becomes exactly [width] by [height]. */ val keepShape: Boolean = true,
    /** Only takes the hidden details out, and leaves the picture as it is where that is possible. */ val onlyDetails: Boolean = false
)

/** Pictures: reading them the right way up, and writing them again. */
object Images {
    /** Kinds that are read as they are. */
    val PLAIN = listOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    val KINDS = PLAIN + Tiffs.KINDS
    fun isPicture(file: File) = file.extension.lowercase() in PLAIN

    fun read(bytes: ByteArray, name: String): Image = try { Image.makeFromEncoded(bytes) } catch (e: Exception) { throw IOException("$name is not a picture that Folix can read") }

    fun kindOf(bytes: ByteArray): PictureKind? = when {
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> PictureKind.JPEG
        bytes.size > 8 && String(bytes, 1, 3, Charsets.ISO_8859_1) == "PNG" -> PictureKind.PNG
        bytes.size > 16 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> PictureKind.WEBP
        else -> null
    }

    /** The new file, as bytes. */
    fun changed(bytes: ByteArray, name: String, job: PictureJob): ByteArray {
        val own = kindOf(bytes)
        val kind = job.kind ?: own ?: PictureKind.PNG
        if (job.onlyDetails && kind == own) PictureDetails.without(bytes)?.let { return it }
        read(bytes, name).use { image ->
            val (width, height) = if (job.width == null || job.height == null) image.width to image.height else if (!job.keepShape) job.width to job.height else {
                val scale = minOf(job.width.toFloat() / image.width, job.height.toFloat() / image.height, 1f)
                (image.width * scale).roundToInt().coerceAtLeast(1) to (image.height * scale).roundToInt().coerceAtLeast(1)
            }
            return encoded(image, width, height, kind, if (job.onlyDetails) 95 else job.quality)
        }
    }

    private fun encoded(image: Image, width: Int, height: Int, kind: PictureKind, quality: Int): ByteArray = drawn(image, width, height, kind == PictureKind.JPEG).use { bitmap ->
        Image.makeFromBitmap(bitmap).use { (it.encodeToData(kind.format, quality) ?: throw IOException("Not enough memory for a picture this large")).bytes }
    }

    /** In the colours every screen knows. JPG has no see-through parts: they become white. */
    private fun drawn(image: Image, width: Int, height: Int, onWhite: Boolean): Bitmap {
        // Halving it first keeps thin lines when it gets a lot smaller.
        if (image.width > width * 2.2f && image.height > height * 2.2f) return drawn(image, image.width / 2, image.height / 2, onWhite).use { half -> half.setImmutable(); Image.makeFromBitmap(half).use { drawn(it, width, height, onWhite) } }
        val bitmap = Bitmap()
        if (!bitmap.allocPixels(ImageInfo(width, height, ColorType.N32, if (onWhite) ColorAlphaType.OPAQUE else ColorAlphaType.PREMUL, ColorSpace.sRGB))) throw IOException("Not enough memory for a picture this large")
        bitmap.erase(if (onWhite) -1 else 0)
        Canvas(bitmap).use { it.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()), SamplingMode.LINEAR, null, true) }
        return bitmap
    }

    fun write(target: File, bytes: ByteArray) {
        val folder = target.absoluteFile.parentFile
        val temp = try { File.createTempFile(".folix-", ".tmp", folder) } catch (e: IOException) { throw IOException("Windows does not let Folix write in the folder ${folder.name}") }
        try {
            temp.writeBytes(bytes)
            read(temp.readBytes(), target.name).close()
            Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    // region Into PDFs

    /** The picture for a PDF, at most [most] dots on its longer side. A JPG goes in as it is where it can. */
    fun toPdf(document: PDDocument, file: File, most: Int = 6000): PDImageXObject {
        val bytes = file.readBytes()
        read(bytes, file.name).use { image ->
            if (kindOf(bytes) == PictureKind.JPEG && maxOf(image.width, image.height) <= most && PictureDetails.of(bytes).turn <= 1) try {
                val plain = PictureDetails.without(bytes) ?: bytes
                return JPEGFactory.createFromByteArray(document, plain).takeIf { it.colorSpace.numberOfComponents != 4 } ?: throw IOException("Colours for printing")
            } catch (e: Exception) { /* A rare kind. It is written anew. */ }
            val scale = minOf(1f, most.toFloat() / maxOf(image.width, image.height))
            val photo = kindOf(bytes) == PictureKind.JPEG || image.isOpaque && image.width.toLong() * image.height > 1024 * 1024
            val made = encoded(image, (image.width * scale).roundToInt().coerceAtLeast(1), (image.height * scale).roundToInt().coerceAtLeast(1), if (photo) PictureKind.JPEG else PictureKind.PNG, 92)
            return PDImageXObject.createFromByteArray(document, made, file.name)
        }
    }

    /** A page with this picture, as large as fits. A wide one gets a wide page. */
    fun addPage(document: PDDocument, file: File) {
        val image = toPdf(document, file)
        val a4 = PDRectangle.A4
        val page = PDPage(if (image.width > image.height) PDRectangle(a4.height, a4.width) else a4)
        document.addPage(page)
        val scale = minOf(page.mediaBox.width / image.width, page.mediaBox.height / image.height)
        val width = image.width * scale
        val height = image.height * scale
        PDPageContentStream(document, page).use { it.drawImage(image, (page.mediaBox.width - width) / 2, (page.mediaBox.height - height) / 2, width, height) }
    }

    // endregion
}

/** What a picture tells apart from what is seen in it. */
class PictureDetails private constructor(val place: Boolean, val camera: String?, val date: String?, val other: Boolean, /** How a camera says it was held, from 1 to 8. */ val turn: Int) {
    val isNothing get() = !place && camera == null && date == null && !other
    val text: String get() = if (isNothing) "No hidden details" else listOfNotNull("the place".takeIf { place }, camera, date, "other details".takeIf { other && !place && camera == null && date == null }).joinToString(", ").replaceFirstChar(Char::uppercase)

    companion object {
        private val EXIF = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)

        fun of(bytes: ByteArray): PictureDetails = try {
            var exif: ByteArray? = null
            var other = false
            when (Images.kindOf(bytes)) {
                PictureKind.JPEG -> jpeg(bytes) { mark, from, to -> if (mark == 0xE1 && starts(bytes, from + 4, EXIF)) exif = bytes.copyOfRange(from + 10, to) else if (isDetail(bytes, mark, from)) other = true; true }
                PictureKind.PNG -> png(bytes) { name, from, to -> if (name == "eXIf") exif = bytes.copyOfRange(from + 8, to - 4) else if (name in PNG_DETAILS) other = true; true }
                PictureKind.WEBP -> webp(bytes) { name, from, to -> if (name == "EXIF") exif = bytes.copyOfRange(from + 8, to).let { if (starts(it, 0, EXIF)) it.copyOfRange(6, it.size) else it } else if (name == "XMP ") other = true; true }
                null -> Unit
            }
            exif?.let { read(it, other) } ?: PictureDetails(false, null, null, other, 1)
        } catch (e: RuntimeException) { PictureDetails(false, null, null, false, 1) }

        private fun starts(bytes: ByteArray, at: Int, with: ByteArray) = at + with.size <= bytes.size && with.indices.all { bytes[at + it] == with[it] }

        private fun read(exif: ByteArray, other: Boolean): PictureDetails {
            val data = ByteBuffer.wrap(exif).order(if (exif[0] == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            val found = HashMap<Int, Any>()
            fun list(at: Int) {
                if (at <= 0 || at + 2 > exif.size) return
                repeat(data.getShort(at).toInt() and 0xFFFF) { i ->
                    val entry = at + 2 + i * 12
                    if (entry + 12 > exif.size) return
                    val tag = data.getShort(entry).toInt() and 0xFFFF
                    when (tag) {
                        0x10F, 0x110, 0x132, 0x9003 -> {
                            val size = data.getInt(entry + 4)
                            val from = if (size <= 4) entry + 8 else data.getInt(entry + 8)
                            if (from >= 0 && size in 1..500 && from + size <= exif.size) found.putIfAbsent(tag, String(exif, from, size, Charsets.UTF_8).trim('\u0000', ' '))
                        }
                        0x112 -> found[tag] = data.getShort(entry + 8).toInt()
                        0x8825 -> found[tag] = data.getInt(entry + 8).let { gps -> gps > 0 && gps + 2 <= exif.size && data.getShort(gps) > 0 }
                        0x8769 -> list(data.getInt(entry + 8))
                    }
                }
            }
            list(data.getInt(4))
            val make = (found[0x10F] as? String).orEmpty()
            val model = (found[0x110] as? String).orEmpty()
            val camera = (if (model.startsWith(make, true)) model else "$make $model").trim().ifEmpty { null }
            val date = ((found[0x9003] ?: found[0x132]) as? String)?.take(10)?.replace(':', '-')?.ifBlank { null }
            return PictureDetails(found[0x8825] == true, camera, date, other, (found[0x112] as? Int)?.takeIf { it in 1..8 } ?: 1).let { if (it.isNothing) PictureDetails(false, null, null, true, it.turn) else it }
        }

        /** The same picture without its details, dot for dot. Null if it has to be drawn anew. */
        fun without(bytes: ByteArray): ByteArray? = try {
            if (of(bytes).turn > 1) null else {
                val out = ByteArrayOutputStream(bytes.size)
                when (Images.kindOf(bytes)) {
                    PictureKind.JPEG -> { out.write(bytes, 0, 2); jpeg(bytes) { mark, from, to -> if (!isDetail(bytes, mark, from)) out.write(bytes, from, to - from); true }; out.toByteArray() }
                    PictureKind.PNG -> { out.write(bytes, 0, 8); png(bytes) { name, from, to -> if (name != "eXIf" && name !in PNG_DETAILS) out.write(bytes, from, to - from); true }; out.toByteArray() }
                    PictureKind.WEBP -> {
                        out.write(bytes, 0, 12)
                        webp(bytes) { name, from, to -> if (name != "EXIF" && name != "XMP ") out.write(bytes, from, to - from); true }
                        out.toByteArray().also { made ->
                            ByteBuffer.wrap(made).order(ByteOrder.LITTLE_ENDIAN).putInt(4, made.size - 8)
                            // The first part says which others there are.
                            if (String(made, 12, 4, Charsets.ISO_8859_1) == "VP8X") made[20] = (made[20].toInt() and 0xF3).toByte()
                        }
                    }
                    null -> null
                }
            }
        } catch (e: RuntimeException) { null }

        private val OF_DOTS = setOf(0, 0xFF) + (0xD0..0xD7)
        private val PNG_DETAILS = setOf("tEXt", "zTXt", "iTXt", "tIME")

        /** Everything apps leave behind, but not what the colours mean. */
        private fun isDetail(bytes: ByteArray, mark: Int, from: Int) = mark == 0xFE || mark in 0xE1..0xEF && mark != 0xEE && !(mark == 0xE2 && starts(bytes, from + 4, "ICC_PROFILE".toByteArray()))

        private inline fun jpeg(bytes: ByteArray, part: (Int, Int, Int) -> Boolean) {
            var at = 2
            while (at + 2 <= bytes.size) {
                require(bytes[at] == 0xFF.toByte())
                val mark = bytes[at + 1].toInt() and 0xFF
                if (mark == 0xFF) { at++; continue }
                // The end. Phones like to hang a film or a second picture on behind it.
                if (mark == 0xD9) { part(mark, at, at + 2); return }
                var to = at + 2 + ((bytes[at + 2].toInt() and 0xFF shl 8) or (bytes[at + 3].toInt() and 0xFF))
                require(to <= bytes.size)
                // The dots themselves follow, up to the next mark that is not one of theirs.
                if (mark == 0xDA) {
                    while (to + 1 < bytes.size && !(bytes[to] == 0xFF.toByte() && bytes[to + 1].toInt() and 0xFF !in OF_DOTS)) to++
                    // Cut short, but most apps still show it.
                    if (to + 1 >= bytes.size) { part(mark, at, bytes.size); return }
                }
                part(mark, at, to)
                at = to
            }
            throw IllegalArgumentException()
        }

        private inline fun png(bytes: ByteArray, part: (String, Int, Int) -> Boolean) {
            var at = 8
            while (at + 12 <= bytes.size) {
                val to = at + 12 + ByteBuffer.wrap(bytes).getInt(at)
                require(to in at + 12..bytes.size)
                part(String(bytes, at + 4, 4, Charsets.ISO_8859_1), at, to)
                at = to
            }
        }

        private inline fun webp(bytes: ByteArray, part: (String, Int, Int) -> Boolean) {
            var at = 12
            while (at + 8 <= bytes.size) {
                val size = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(at + 4)
                val to = minOf(at + 8 + size + size % 2, bytes.size)
                require(size >= 0 && to > at)
                part(String(bytes, at, 4, Charsets.ISO_8859_1), at, to)
                at = to
            }
        }
    }
}
