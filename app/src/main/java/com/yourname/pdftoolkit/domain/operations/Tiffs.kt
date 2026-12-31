package com.yourname.pdftoolkit.domain.operations

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.filter.FilterFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

/**
 * Reads TIFF pictures, as many scanners make them. Android does not know this kind. One file can have many pages.
 * Reads what scanners and offices use: plain, PackBits, LZW, ZIP, JPEG and fax pages, in black, grey, colours from a list, RGB and CMYK.
 */
internal object Tiffs {
    private class Field(val type: Int, val count: Int, val data: ByteBuffer) {
        fun numbers(): LongArray = LongArray(count) { i -> when (type) { 1, 7, 2 -> data.get(i).toLong() and 0xFF; 3 -> data.getShort(i * 2).toLong() and 0xFFFF; 4, 13 -> data.getInt(i * 4).toLong() and 0xFFFFFFFFL; else -> throw IOException("A number of an unknown kind") } }
        fun bytes(): ByteArray = ByteArray(count).also { data.duplicate().get(it) }
    }

    private const val MOST = 40_000_000L

    fun isOne(bytes: ByteArray) = bytes.size >= 4 && (bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2].toInt() == 42 || bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() && bytes[3].toInt() == 42)

    fun isOne(file: File): Boolean = try { file.inputStream().use { input -> ByteArray(4).let { input.read(it) == 4 && isOne(it) } } } catch (e: IOException) { false }

    /** Gives each page of [file] to [use], the right way up. Returns how many there are. */
    fun read(file: File, most: Int = Int.MAX_VALUE, use: (Int, Bitmap) -> Unit): Int = RandomAccessFile(file, "r").use { input ->
        try {
            val head = part(input, 0, 8, null)
            val order = if (head.get(0) == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            head.order(order)
            if (head.getShort(2).toInt() != 42) throw IOException("Not a TIFF")
            var at = head.getInt(4).toLong() and 0xFFFFFFFFL
            var count = 0
            val seen = HashSet<Long>()
            while (at != 0L && seen.add(at) && count < most) {
                val entries = part(input, at, 2, order).getShort(0).toInt() and 0xFFFF
                val list = part(input, at + 2, entries * 12 + 4, order)
                val fields = HashMap<Int, Field>()
                for (i in 0 until entries) {
                    val type = list.getShort(i * 12 + 2).toInt()
                    val many = list.getInt(i * 12 + 4)
                    val size = when (type) { 1, 2, 6, 7 -> 1L; 3, 8 -> 2L; 4, 9, 11, 13 -> 4L; 5, 10, 12 -> 8L; else -> continue } * many
                    if (many <= 0 || size > input.length()) continue
                    val data = part(input, if (size <= 4) at + 2 + i * 12 + 8 else list.getInt(i * 12 + 8).toLong() and 0xFFFFFFFFL, size.toInt(), order)
                    fields[list.getShort(i * 12).toInt() and 0xFFFF] = Field(type, many, data)
                }
                // Small copies of the page before are not pages.
                if ((fields[254]?.numbers()?.get(0) ?: 0L) and 1L == 0L) { val page = page(input, fields); use(count, page); count++ }
                at = list.getInt(entries * 12).toLong() and 0xFFFFFFFFL
            }
            if (count == 0) throw IOException("Nothing in it")
            count
        } catch (e: RuntimeException) {
            throw IOException("This TIFF is damaged", e)
        }
    }

    private fun part(input: RandomAccessFile, at: Long, size: Int, order: ByteOrder?): ByteBuffer {
        val bytes = ByteArray(size)
        input.seek(at)
        input.readFully(bytes)
        return ByteBuffer.wrap(bytes).also { if (order != null) it.order(order) }
    }

    private fun page(input: RandomAccessFile, fields: Map<Int, Field>): Bitmap {
        fun number(tag: Int, or: Int) = fields[tag]?.numbers()?.get(0)?.toInt() ?: or
        val width = number(256, 0); val height = number(257, 0)
        if (width <= 0 || height <= 0) throw IOException("It has no size")
        if (width.toLong() * height > MOST * 2) throw IOException("It is too large for a phone")
        val samples = number(277, 1); val bits = number(258, 1)
        val kind = number(262, 0); val packing = number(259, 1)
        val predictor = number(317, 1); val planes = number(284, 1)
        val turnBits = number(266, 1) == 2
        val isTiled = fields[322] != null
        val wide = if (isTiled) number(322, 0) else width
        val high = if (isTiled) number(323, 0) else number(278, height).let { if (it <= 0) height else minOf(it, height) }
        val places = (fields[324] ?: fields[273] ?: throw IOException("There are no dots in it")).numbers()
        val sizes = (fields[325] ?: fields[279])?.numbers() ?: LongArray(places.size) { (if (it < places.lastIndex) places[it + 1] else input.length()) - places[it] }
        val colours = fields[320]?.numbers()
        val across = (width + wide - 1) / wide
        // One dot of each second is enough where all of them would not fit.
        val skip = if (width.toLong() * height > MOST / 2) 2 else 1
        val image = Bitmap.createBitmap(width / skip, height / skip, Bitmap.Config.ARGB_8888)
        val order = fields[256]!!.data.order()
        val each = if (planes == 2) samples else 1
        val perPlane = places.size / each
        val row = IntArray(wide)
        for (piece in 0 until perPlane) {
            val left = piece % across * wide; val top = piece / across * high
            if (top >= height) break
            val rows = if (isTiled) high else minOf(high, height - top)
            fun raw(of: Int): ByteArray { val size = sizes[of]; if (size <= 0 || size > input.length()) throw IOException("Damaged"); return part(input, places[of], size.toInt(), order).array().also { if (turnBits) for (i in it.indices) it[i] = (Integer.reverse(it[i].toInt()) ushr 24).toByte() } }
            if (packing == 7) {
                val picture = jpeg(raw(piece), fields[347]?.bytes(), kind) ?: throw IOException("A page inside cannot be read")
                val dots = IntArray(picture.width)
                for (y in 0 until minOf(rows, picture.height)) if ((top + y) % skip == 0 && (top + y) / skip < image.height) { picture.getPixels(dots, 0, picture.width, 0, y, picture.width, 1); put(image, dots, left, (top + y) / skip, minOf(picture.width, width - left), skip) }
                picture.recycle()
                continue
            }
            val perRow = ((if (planes == 2) 1 else samples) * bits * wide + 7) / 8
            val data = List(each) { plane -> unpacked(raw(piece + plane * perPlane), packing, perRow * rows, wide, rows, fields, kind).also { if (predictor == 2) undo(it, perRow, rows, if (planes == 2) 1 else samples, bits, order) } }
            for (y in 0 until rows) {
                if ((top + y) % skip != 0 || (top + y) / skip >= image.height) continue
                fun value(x: Int, s: Int): Int {
                    val from = if (planes == 2) data[s] else data[0]
                    val index = if (planes == 2) x else x * samples + s
                    return when (bits) {
                        8 -> from[y * perRow + index].toInt() and 255
                        16 -> from[y * perRow + index * 2 + if (order == ByteOrder.LITTLE_ENDIAN) 1 else 0].toInt() and 255
                        1, 2, 4 -> { val bit = index * bits; from[y * perRow + bit / 8].toInt() shr (8 - bits - bit % 8) and (1 shl bits) - 1 }
                        else -> throw IOException("Colours of $bits bits")
                    }
                }
                val full = if (bits < 8) (1 shl bits) - 1 else 255
                val count = minOf(wide, width - left)
                for (x in 0 until count) row[x] = when (kind) {
                    0 -> (255 - value(x, 0) * 255 / full) * 0x10101
                    1 -> value(x, 0) * 255 / full * 0x10101
                    3 -> { val c = colours ?: throw IOException("Its list of colours is missing"); val n = c.size / 3; val i = value(x, 0); (c[i] shr 8 and 255).toInt() shl 16 or ((c[n + i] shr 8 and 255).toInt() shl 8) or (c[2 * n + i] shr 8 and 255).toInt() }
                    2 -> value(x, 0) * 255 / full shl 16 or (value(x, 1) * 255 / full shl 8) or value(x, 2) * 255 / full
                    5 -> { val k = 255 - value(x, 3); ((255 - value(x, 0)) * k / 255 shl 16) or ((255 - value(x, 1)) * k / 255 shl 8) or (255 - value(x, 2)) * k / 255 }
                    else -> throw IOException("Colours of a rare kind")
                } or -0x1000000
                put(image, row, left, (top + y) / skip, count, skip)
            }
        }
        val upright = com.yourname.pdftoolkit.ui.viewer.Pictures.uprightMatrix(number(274, 1))
        return if (upright.isIdentity) image else Bitmap.createBitmap(image, 0, 0, image.width, image.height, upright, true).also { if (it !== image) image.recycle() }
    }

    private fun put(image: Bitmap, dots: IntArray, left: Int, y: Int, count: Int, skip: Int) {
        if (skip == 1) return image.setPixels(dots, 0, count.coerceAtLeast(1), left, y, count, 1)
        val fewer = IntArray(count / skip) { dots[it * skip] }
        val room = minOf(fewer.size, image.width - left / skip)
        if (room > 0) image.setPixels(fewer, 0, fewer.size, left / skip, y, room, 1)
    }

    /** What all pieces share is kept once in the file, and has to come before each. */
    private fun jpeg(piece: ByteArray, tables: ByteArray?, kind: Int): Bitmap? {
        val whole = ByteArrayOutputStream(piece.size + (tables?.size ?: 0) + 16)
        whole.write(0xFF); whole.write(0xD8)
        // Without this mark, readers take three colours for the usual ones of JPEGs.
        if (kind == 2) whole.write(byteArrayOf(0xFF.toByte(), 0xEE.toByte(), 0, 14, 'A'.code.toByte(), 'd'.code.toByte(), 'o'.code.toByte(), 'b'.code.toByte(), 'e'.code.toByte(), 0, 100, 0, 0, 0, 0, 0))
        if (tables != null && tables.size > 4) whole.write(tables, 2, tables.size - 4)
        whole.write(piece, 2, piece.size - 2)
        return whole.toByteArray().let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    private fun unpacked(raw: ByteArray, packing: Int, size: Int, wide: Int, rows: Int, fields: Map<Int, Field>, kind: Int): ByteArray = when (packing) {
        1 -> raw
        5 -> lzw(raw, size)
        8, 32946 -> InflaterInputStream(ByteArrayInputStream(raw)).use { input -> val out = ByteArray(size); var at = 0; while (at < size) { val n = try { input.read(out, at, size - at) } catch (e: java.io.EOFException) { -1 }; if (n < 0) break; at += n }; out }
        32773 -> {
            val out = ByteArray(size); var at = 0; var i = 0
            while (i < raw.size && at < size) { val n = raw[i++].toInt(); if (n >= 0) { val count = minOf(n + 1, size - at, raw.size - i); System.arraycopy(raw, i, out, at, count); at += count; i += n + 1 } else if (n != -128) { val v = raw[i++]; repeat(minOf(1 - n, size - at)) { out[at++] = v } } }
            out
        }
        2, 3, 4 -> {
            // The same pages are in PDFs, so that part of the PDF library reads them.
            val options = fields[292]?.numbers()?.get(0)?.toInt() ?: 0
            val how = COSDictionary().apply {
                setInt(COSName.K, if (packing == 4) -1 else if (packing == 3 && options and 1 == 1) 1 else 0)
                setInt(COSName.COLUMNS, wide); setInt(COSName.ROWS, rows)
                if (packing == 2) setBoolean(COSName.ENCODED_BYTE_ALIGN, true)
            }
            val all = COSDictionary().apply { setItem(COSName.DECODE_PARMS, how); setInt(COSName.HEIGHT, rows); setInt(COSName.WIDTH, wide); setItem(COSName.FILTER, COSName.CCITTFAX_DECODE) }
            val out = ByteArrayOutputStream(size)
            FilterFactory.INSTANCE.getFilter(COSName.CCITTFAX_DECODE).decode(ByteArrayInputStream(raw), out, all, 0)
            // A 1 is black in what comes out. Most of these pictures say so as well, and the others are turned around.
            val made = out.toByteArray().let { if (it.size < size) it.copyOf(size) else it }
            if (kind == 1) for (i in made.indices) made[i] = made[i].toInt().inv().toByte()
            made
        }
        else -> throw IOException("Packed in a rare way ($packing)")
    }

    private fun lzw(raw: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val from = IntArray(4097); val lengths = IntArray(4097)
        var at = 0; var next = 258; var width = 9; var bit = 0
        while (at < size && bit + width <= raw.size * 8) {
            var code = 0
            for (i in 0 until width) { code = code shl 1 or (raw[bit shr 3].toInt() shr (7 - (bit and 7)) and 1); bit++ }
            if (code == 257) break
            if (code == 256) { next = 258; width = 9; continue }
            val start = at
            if (code < 256) out[at++] = code.toByte()
            else if (code < next) { for (i in 0 until lengths[code]) if (at < size) { out[at] = out[from[code] + i]; at++ } }
            else throw IOException("Damaged")
            // What came before, with the first letter of this, is the next word. It stands in the output already.
            if (next < 4096) { from[next] = start; lengths[next] = (if (code < 256) 1 else lengths[code]) + 1; next++ }
            width = when { next > 2047 -> 12; next > 1023 -> 11; next > 511 -> 10; else -> 9 }
        }
        return out
    }

    /** Each dot says only how it differs from the one before. */
    private fun undo(data: ByteArray, perRow: Int, rows: Int, samples: Int, bits: Int, order: ByteOrder) {
        for (y in 0 until rows) {
            val start = y * perRow
            if (start + perRow > data.size) return
            if (bits == 8) for (i in start + samples until start + perRow) data[i] = (data[i] + data[i - samples]).toByte()
            else if (bits == 16) {
                val row = ByteBuffer.wrap(data, start, perRow).slice().order(order).asShortBuffer()
                for (i in samples until row.limit()) row.put(i, (row.get(i) + row.get(i - samples)).toShort())
            } else throw IOException("Packed in a rare way")
        }
    }
}
