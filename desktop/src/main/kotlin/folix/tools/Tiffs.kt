package folix.tools

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import javax.imageio.ImageReader

/** TIFF pictures, as many scanners make them. One file can have many pages. */
object Tiffs {
    val KINDS = listOf("tif", "tiff")
    fun isOne(file: File) = file.extension.lowercase() in KINDS

    /** Goes through the pages of [file]: the picture the right way up, and its dots to an inch if it says so. */
    private fun <T> pages(file: File, use: (Int, () -> Pair<BufferedImage, Float?>) -> T): List<T> {
        fun wrong(): Nothing = throw IOException("${file.name} is not a picture that Folix can read")
        val stream = ImageIO.createImageInputStream(file) ?: wrong()
        stream.use {
            val reader = ImageIO.getImageReadersByFormatName("tiff").asSequence().firstOrNull() ?: wrong()
            try {
                reader.input = stream
                val count = try { reader.getNumImages(true) } catch (e: Exception) { wrong() }
                return (0 until count).map { i -> use(i) { try { page(reader, i) } catch (e: Exception) { if (e is IOException || e is RuntimeException) wrong() else throw e } } }.ifEmpty { wrong() }
            } finally { reader.dispose() }
        }
    }

    private fun page(reader: ImageReader, index: Int): Pair<BufferedImage, Float?> {
        val image = reader.read(index)
        var turn = 1
        var dots: Float? = null
        try {
            val root = reader.getImageMetadata(index).getAsTree("javax_imageio_tiff_image_1.0") as org.w3c.dom.Element
            val fields = root.getElementsByTagName("TIFFField")
            fun value(number: Int): String? = (0 until fields.length).map { fields.item(it) as org.w3c.dom.Element }.firstOrNull { it.getAttribute("number") == "$number" }?.let { field ->
                val inner = field.getElementsByTagName("*"); (0 until inner.length).map { inner.item(it) as org.w3c.dom.Element }.firstOrNull { it.hasAttribute("value") }?.getAttribute("value")
            }
            turn = value(274)?.toIntOrNull() ?: 1
            // As a fraction, in inches or centimetres.
            dots = value(282)?.split('/')?.let { (it[0].toFloatOrNull() ?: 0f) / (it.getOrNull(1)?.toFloatOrNull() ?: 1f) }?.let { if (value(296) == "3") it * 2.54f else it }?.takeIf { it in 50f..2500f && value(296) != "1" }
        } catch (e: Exception) { /* Only the picture matters. */ }
        return upright(image, turn) to dots
    }

    private fun upright(image: BufferedImage, turn: Int): BufferedImage {
        if (turn !in 2..8) return image
        val w = image.width.toDouble(); val h = image.height.toDouble()
        val how = when (turn) {
            2 -> AffineTransform(-1.0, 0.0, 0.0, 1.0, w, 0.0); 3 -> AffineTransform(-1.0, 0.0, 0.0, -1.0, w, h); 4 -> AffineTransform(1.0, 0.0, 0.0, -1.0, 0.0, h)
            5 -> AffineTransform(0.0, 1.0, 1.0, 0.0, 0.0, 0.0); 6 -> AffineTransform(0.0, 1.0, -1.0, 0.0, h, 0.0); 7 -> AffineTransform(0.0, -1.0, -1.0, 0.0, h, w); else -> AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, w)
        }
        val type = if (image.type == BufferedImage.TYPE_BYTE_BINARY && image.colorModel.pixelSize == 1) BufferedImage.TYPE_BYTE_BINARY else if (image.type == BufferedImage.TYPE_BYTE_GRAY) image.type else BufferedImage.TYPE_INT_RGB
        return BufferedImage(if (turn > 4) image.height else image.width, if (turn > 4) image.width else image.height, type).also { it.createGraphics().apply { drawImage(image, how, null); dispose() } }
    }

    /** A PDF with a page for each picture, as large as it was scanned. */
    fun toPdf(file: File, target: File, going: Going = Going()): Int = PDDocument().use { document ->
        pages(file) { _, read ->
            going.at(0f)
            val (image, dots) = read()
            val photo = image.colorModel.pixelSize > 8 || image.type == BufferedImage.TYPE_BYTE_GRAY && image.width.toLong() * image.height > 1_000_000
            val picture = if (photo) PDImageXObject.createFromByteArray(document, Shrinker.jpeg(Shrinker.scaled(image, image.width, image.height, image.colorModel.numColorComponents == 1), 0.92f), "page") else Shrinker.lossless(document, image)
            val a4 = PDRectangle.A4
            val size = if (dots != null) PDRectangle(image.width / dots * 72, image.height / dots * 72) else {
                val wide = image.width > image.height
                val scale = minOf((if (wide) a4.height else a4.width) / image.width, (if (wide) a4.width else a4.height) / image.height)
                PDRectangle(image.width * scale, image.height * scale)
            }
            val page = PDPage(size).also(document::addPage)
            PDPageContentStream(document, page).use { it.drawImage(picture, 0f, 0f, size.width, size.height) }
        }
        document.save(target)
        document.numberOfPages
    }

    /** Each page as a PNG in [folder], for tools that work on pictures. */
    fun toPictures(file: File, folder: File): List<File> = pages(file) { i, read ->
        File(folder, "tiff-${System.nanoTime()}-$i.png").also { made ->
            val image = read().first
            // Kinds that PNG does not have, such as four inks, become ordinary colours.
            if (!ImageIO.write(image, "png", made)) ImageIO.write(Shrinker.scaled(image, image.width, image.height, false), "png", made)
        }
    }
}
