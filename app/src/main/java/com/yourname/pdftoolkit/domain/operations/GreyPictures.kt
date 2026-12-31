package com.yourname.pdftoolkit.domain.operations

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject

/**
 * The dots of a picture in a PDF. The PDF library takes most grey ones for see-through white: painted on a page they are
 * gone. Those are read here instead. Null if nobody can say for sure what it looks like.
 */
internal fun PDImageXObject.picture(): Bitmap? {
    val stream = cosObject
    val filters = when (val filter = stream.getDictionaryObject(COSName.FILTER)) { is COSName -> listOf(filter); is COSArray -> (0 until filter.size()).mapNotNull { filter.getObject(it) as? COSName }; else -> emptyList() }
    val isPhoto = filters.any { it == COSName.DCT_DECODE || it == COSName.JPX_DECODE }
    if (isPhoto || !isGrey(stream.getDictionaryObject(COSName.COLORSPACE) ?: stream.getDictionaryObject(COSName.CS))) return image
    if (stream.containsKey(COSName.SMASK) || stream.containsKey(COSName.MASK)) return null
    val bits = bitsPerComponent
    if (bits !in intArrayOf(1, 2, 4, 8, 16) || width <= 0 || height <= 0) return null
    val perRow = (width * bits + 7) / 8
    val data = stream.createInputStream().use { it.readBytes() }
    if (data.size < perRow.toLong() * height) return null
    val decode = (stream.getDictionaryObject(COSName.DECODE) as? COSArray)?.toFloatArray()
    val from = decode?.getOrNull(0) ?: 0f
    val to = decode?.getOrNull(1) ?: 1f
    val most = if (bits == 16) 255 else (1 shl bits) - 1
    val shades = IntArray(most + 1) { ((from + (to - from) * it / most) * 255).toInt().coerceIn(0, 255) * 0x10101 or -0x1000000 }
    val made = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val row = IntArray(width)
    for (y in 0 until height) {
        val start = y * perRow
        for (x in 0 until width) row[x] = shades[when (bits) {
            8 -> data[start + x].toInt() and 255
            16 -> data[start + x * 2].toInt() and 255
            else -> { val bit = x * bits; data[start + bit / 8].toInt() shr (8 - bits - bit % 8) and most }
        }]
        made.setPixels(row, 0, width, 0, y, width, 1)
    }
    return made
}

private fun isGrey(space: COSBase?): Boolean = when (space) {
    is COSName -> space == COSName.DEVICEGRAY || space == COSName.G || space.name == "CalGray"
    is COSArray -> when ((space.takeIf { it.size() > 1 }?.getObject(0) as? COSName)?.name) { "CalGray" -> true; "ICCBased" -> (space.getObject(1) as? COSStream)?.getInt(COSName.N) == 1; else -> false }
    else -> false
}
