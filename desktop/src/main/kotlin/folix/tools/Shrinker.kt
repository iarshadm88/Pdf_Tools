package folix.tools

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine
import org.apache.pdfbox.contentstream.operator.Operator
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSObject
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.graphics.image.PDImage
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.awt.RenderingHints
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.IdentityHashMap
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class Smallness(val title: String, val note: String, val dots: Float, val quality: Float) {
    LITTLE("A little", "Hard to tell apart", 200f, 0.85f), BALANCED("Balanced", "Good on screen and on paper", 150f, 0.72f),
    MUCH("Much smaller", "Fine on a screen", 110f, 0.55f), SMALLEST("As small as possible", "For email. Photos lose detail", 80f, 0.40f)
}

data class Shrink(
    /** Dots to an inch that pictures keep, where the page shows them. */ val dots: Float, /** Of JPEG, from 0 to 1. */ val quality: Float,
    val grey: Boolean = false, /** Otherwise every page becomes a picture. */ val keepText: Boolean = true
) {
    constructor(how: Smallness, grey: Boolean = false, keepText: Boolean = true) : this(how.dots, how.quality, grey, keepText)
}

/** Makes PDFs smaller. Pictures are what is large in most of them. */
object Shrinker {
    /**
     * Returns false if it does not get smaller: then [target] is the same as the original.
     * @param onPicture gets the page with the largest picture, where the difference shows best
     */
    fun shrink(input: Input, target: File, how: Shrink, going: Going = Going(), onPicture: (Int) -> Unit = {}): Boolean {
        if (how.keepText) input.changed(target, going) { document -> pictures(document, how, going, onPicture) }
        else input.changed(target, going) { document ->
            folix.Pdfium.open(input.file, input.password).use { source ->
                val count = document.numberOfPages
                for (i in 0 until count) { going.at(0.9f * i / count); PageRebuild.toPicture(document, i, source, dots = how.dots.coerceAtLeast(96f), quality = how.quality, grey = how.grey) }
            }
            document.documentCatalog.acroForm = null
            tidy(document)
        }
        if (target.length() < input.file.length() || how.grey) return true
        input.file.copyTo(target, overwrite = true)
        return false
    }

    /** As good as it can be while under [bytes]. False if nothing gets that small: then it is the smallest there is. */
    fun shrinkTo(input: Input, target: File, bytes: Long, grey: Boolean, keepText: Boolean, going: Going = Going(), onPicture: (Int) -> Unit = {}): Boolean {
        if (input.file.length() <= bytes && !grey) { input.file.copyTo(target, overwrite = true); return true }
        fun how(share: Float) = Shrink(220f - 170f * share, 0.88f - 0.66f * share, grey, keepText)
        val temp = File(target.path + ".try")
        try {
            shrink(input, target, how(1f), going.part(0f, 0.2f), onPicture)
            if (target.length() > bytes) return false
            var good = 1f
            var bad = 0f
            repeat(4) { i ->
                val middle = (good + bad) / 2
                shrink(input, temp, how(middle), going.part(0.2f + 0.2f * i, 0.4f + 0.2f * i))
                if (temp.length() <= bytes) { good = middle; temp.copyTo(target, overwrite = true) } else bad = middle
            }
            return true
        } finally { temp.delete() }
    }

    private fun pictures(document: PDDocument, how: Shrink, going: Going, onPicture: (Int) -> Unit) {
        val count = document.numberOfPages
        val largest = IdentityHashMap<COSStream, FloatArray>()
        var most = 0f
        var best = -1
        same(document)
        document.pages.forEachIndexed { i, page ->
            going.at(0.15f * i / count)
            val sizes = Sizes(page, largest)
            try { sizes.processPage(page) } catch (e: Exception) { /* What cannot be measured stays as it is. */ }
            if (sizes.area > most) { most = sizes.area; best = i }
        }
        if (best >= 0) onPicture(best)
        largest.entries.forEachIndexed { i, (stream, size) ->
            going.at(0.15f + 0.75f * i / largest.size)
            try { picture(document, stream, size[0], size[1], how) } catch (e: Exception) { /* A rare kind. It stays as it is. */ }
        }
        tidy(document)
    }

    private fun picture(document: PDDocument, stream: COSStream, width: Float, height: Float, how: Shrink) {
        val old = stream.length
        val bits = stream.getInt(COSName.BITS_PER_COMPONENT, COSName.BPC, 8)
        val mask = stream.getDictionaryObject(COSName.MASK)
        // Drawings in black and white are small already, and letters in them would blur.
        if (stream.getBoolean(COSName.IMAGE_MASK, false) || bits == 1 || mask is COSArray || old < 3000) return
        val image = PDImageXObject(org.apache.pdfbox.pdmodel.common.PDStream(stream), null)
        val softMask = stream.getDictionaryObject(COSName.SMASK) as? COSStream
        if (softMask?.containsKey(COSName.getPDFName("Matte")) == true) return
        val full = image.width to image.height
        if (full.first < 64 || full.second < 64) return
        val colour = image.opaqueImage ?: return
        // A little finer than asked for is not worth another loss.
        val scale = minOf(1f, maxOf(how.dots * width / 72f / full.first, how.dots * height / 72f / full.second)).let { if (it > 0.85f) 1f else it }
        val wide = (full.first * scale).roundToInt().coerceAtLeast(16)
        val high = (full.second * scale).roundToInt().coerceAtLeast(16)
        val isGrey = how.grey || colour.colorModel.numColorComponents == 1
        val bytes = jpeg(scaled(colour, wide, high, isGrey), how.quality)
        val turnsGrey = how.grey && colour.colorModel.numColorComponents != 1
        if (bytes.size > old * 0.92 && !turnsGrey) return
        listOf("DecodeParms", "DP", "Decode", "Filter", "F", "Metadata", "Intent", "Alternates", "OPI", "PieceInfo").forEach { stream.removeItem(COSName.getPDFName(it)) }
        stream.createRawOutputStream().use { it.write(bytes) }
        stream.setItem(COSName.FILTER, COSName.DCT_DECODE)
        stream.setInt(COSName.WIDTH, wide)
        stream.setInt(COSName.HEIGHT, high)
        stream.setInt(COSName.BITS_PER_COMPONENT, 8)
        stream.setItem(COSName.COLORSPACE, if (isGrey) COSName.DEVICEGRAY else COSName.DEVICERGB)
    }

    internal fun scaled(image: BufferedImage, width: Int, height: Int, grey: Boolean): BufferedImage {
        if (grey && image.type == BufferedImage.TYPE_BYTE_GRAY && image.width == width && image.height == height) return image
        var now = coloured(image)
        // Step by step, or thin lines get lost.
        while (now.width > width * 2 && now.height > height * 2) now = drawn(now, now.width / 2, now.height / 2, BufferedImage.TYPE_INT_RGB)
        if (!grey) return drawn(now, width, height, BufferedImage.TYPE_INT_RGB)
        return greyed(drawn(now, width, height, BufferedImage.TYPE_INT_RGB))
    }

    /** The same greys in a picture with colours. Java takes greys for another scale and would make them lighter. */
    private fun coloured(image: BufferedImage): BufferedImage {
        if (image.type != BufferedImage.TYPE_BYTE_GRAY) return image
        val row = IntArray(image.width)
        return BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).also { to ->
            val dots = IntArray(image.width)
            for (y in 0 until image.height) { image.raster.getSamples(0, y, image.width, 1, 0, row); for (x in row.indices) dots[x] = row[x] * 0x10101; to.setRGB(0, y, image.width, 1, dots, 0, image.width) }
        }
    }

    /** A grey picture for a PDF, dot for dot. */
    internal fun lossless(document: PDDocument, image: BufferedImage): PDImageXObject {
        if (image.type != BufferedImage.TYPE_BYTE_GRAY) return org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, image)
        val dots = image.raster.getSamples(0, 0, image.width, image.height, 0, null as IntArray?)
        val packed = ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(packed).use { out -> out.write(ByteArray(dots.size) { dots[it].toByte() }) }
        return PDImageXObject(document, packed.toByteArray().inputStream(), COSName.FLATE_DECODE, image.width, image.height, 8, org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray.INSTANCE)
    }

    /** Java's own way makes colours too light. */
    private fun greyed(image: BufferedImage): BufferedImage {
        val made = BufferedImage(image.width, image.height, BufferedImage.TYPE_BYTE_GRAY)
        val row = IntArray(image.width)
        val bytes = (made.raster.dataBuffer as java.awt.image.DataBufferByte).data
        for (y in 0 until image.height) {
            image.getRGB(0, y, image.width, 1, row, 0, image.width)
            for (x in row.indices) { val d = row[x]; bytes[y * image.width + x] = (((d shr 16 and 255) * 299 + (d shr 8 and 255) * 587 + (d and 255) * 114 + 500) / 1000).toByte() }
        }
        return made
    }

    private fun drawn(image: BufferedImage, width: Int, height: Int, type: Int) = if (image.width == width && image.height == height && image.type == type) image else BufferedImage(width, height, type).also { to ->
        to.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            color = java.awt.Color.WHITE
            fillRect(0, 0, width, height)
            drawImage(image, 0, 0, width, height, null)
            dispose()
        }
    }

    internal fun jpeg(image: BufferedImage, quality: Float): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        try {
            val out = ByteArrayOutputStream(image.width * image.height / 8 + 1000)
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                writer.write(null, IIOImage(image, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality; progressiveMode = ImageWriteParam.MODE_DEFAULT })
            }
            return out.toByteArray()
        } finally { writer.dispose() }
    }

    /** The same picture on many pages, such as a logo, is kept once. */
    private fun same(document: PDDocument) {
        val lengths = HashMap<Long, MutableList<COSObject>>()
        val streams = document.document.objects.filter { val item = it.`object`; item is COSStream && item.getCOSName(COSName.SUBTYPE) == COSName.IMAGE && !item.containsKey(COSName.SMASK) }
        streams.forEach { lengths.getOrPut((it.`object` as COSStream).length) { mutableListOf() } += it }
        val instead = IdentityHashMap<COSBase, COSObject>()
        lengths.values.filter { it.size > 1 }.forEach { group ->
            val first = HashMap<String, COSObject>()
            group.forEach { item ->
                val stream = item.`object` as COSStream
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                stream.createRawInputStream().use { input -> val part = ByteArray(65536); while (true) { val read = input.read(part); if (read < 0) break; digest.update(part, 0, read) } }
                listOf(COSName.WIDTH, COSName.HEIGHT, COSName.COLORSPACE, COSName.DECODE, COSName.MASK, COSName.DECODE_PARMS).forEach { digest.update("${stream.getDictionaryObject(it)}".toByteArray()) }
                val kept = first.putIfAbsent(java.util.HexFormat.of().formatHex(digest.digest()), item)
                if (kept != null) { instead[item] = kept }
            }
        }
        if (instead.isEmpty()) return
        document.document.objects.forEach { item ->
            val pictures = (item.`object` as? COSDictionary)?.let { all -> if (all.containsKey(COSName.XOBJECT)) all.getDictionaryObject(COSName.XOBJECT) else (all.getDictionaryObject(COSName.RESOURCES) as? COSDictionary)?.getDictionaryObject(COSName.XOBJECT) ?: all.takeIf { it !is COSStream } } as? COSDictionary ?: return@forEach
            pictures.keySet().toList().forEach { name -> pictures.getItem(name)?.let(instead::get)?.let { pictures.setItem(name, it) } }
        }
    }

    /** What no reader looks at: small pictures of pages, notes of the app that made it, and parts that were never compressed. */
    private fun tidy(document: PDDocument) {
        document.documentCatalog.cosObject.removeItem(PIECES)
        document.pages.forEach { page -> listOf("PieceInfo", "Thumb", "Metadata").forEach { page.cosObject.removeItem(COSName.getPDFName(it)) } }
        document.document.objects.forEach { item ->
            val stream = item.`object` as? COSStream ?: return@forEach
            if (stream.getItem(COSName.FILTER) != null || stream.length < 200 || stream.getNameAsString(COSName.TYPE) == "Metadata") return@forEach
            val plain = stream.createRawInputStream().use { it.readBytes() }
            stream.createOutputStream(COSName.FLATE_DECODE).use { it.write(plain) }
        }
    }

    private val PIECES = COSName.getPDFName("PieceInfo")

    /** Finds out how large each picture is on its pages. */
    private class Sizes(page: PDPage, private val largest: IdentityHashMap<COSStream, FloatArray>) : PDFGraphicsStreamEngine(page) {
        var area = 0f

        override fun drawImage(image: PDImage) {
            val stream = image.cosObject as? COSStream ?: return
            if (image !is PDImageXObject) return
            val m = graphicsState.currentTransformationMatrix
            val size = largest.getOrPut(stream) { floatArrayOf(0f, 0f) }
            size[0] = maxOf(size[0], hypot(m.getValue(0, 0), m.getValue(0, 1)))
            size[1] = maxOf(size[1], hypot(m.getValue(1, 0), m.getValue(1, 1)))
            area = maxOf(area, size[0] * size[1])
        }

        // Nothing else matters.
        override fun showText(string: ByteArray?) = Unit
        override fun operatorException(operator: Operator?, operands: MutableList<COSBase>?, e: java.io.IOException?) = Unit
        override fun appendRectangle(p0: Point2D?, p1: Point2D?, p2: Point2D?, p3: Point2D?) = Unit
        override fun clip(windingRule: Int) = Unit
        override fun moveTo(x: Float, y: Float) = Unit
        override fun lineTo(x: Float, y: Float) = Unit
        override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Unit
        override fun getCurrentPoint() = Point2D.Float(0f, 0f)
        override fun closePath() = Unit
        override fun endPath() = Unit
        override fun strokePath() = Unit
        override fun fillPath(windingRule: Int) = Unit
        override fun fillAndStrokePath(windingRule: Int) = Unit
        override fun shadingFill(name: COSName?) = Unit
    }
}
