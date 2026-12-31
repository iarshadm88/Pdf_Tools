package com.yourname.pdftoolkit.domain.operations

import java.io.BufferedOutputStream
import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Writes JPEGs with one colour, black. Android itself only makes them with three, which printers take for coloured. */
internal object GreyJpeg {
    private val ORDER = intArrayOf(
        0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28,
        35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63
    )
    /** How coarse each part may become, as the standard proposes. */
    private val COARSE = intArrayOf(
        16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55, 14, 13, 16, 24, 40, 57, 69, 56, 14, 17, 22, 29, 51, 87, 80, 62,
        18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92, 49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99
    )
    private val DC_COUNTS = intArrayOf(0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0)
    private val DC_VALUES = IntArray(12) { it }
    private val AC_COUNTS = intArrayOf(0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d)
    private val AC_VALUES = (
        "01020300041105122131410613516107227114328191a1082342b1c11552d1f02433627282090a161718191a25262728292a3435363738393a434445464748494a" +
        "535455565758595a636465666768696a737475767778797a838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9bac2c3c4c5c6c7" +
        "c8c9cad2d3d4d5d6d7d8d9dae1e2e3e4e5e6e7e8e9eaf1f2f3f4f5f6f7f8f9fa"
    ).chunked(2).map { it.toInt(16) }.toIntArray()

    /** For each value its bits and how many they are. */
    private fun codes(counts: IntArray, values: IntArray): Array<IntArray> {
        val out = Array(256) { IntArray(2) }
        var code = 0
        var at = 0
        for (length in 1..16) { repeat(counts[length - 1]) { out[values[at++]] = intArrayOf(code++, length) }; code = code shl 1 }
        return out
    }

    private val DC = codes(DC_COUNTS, DC_VALUES)
    private val AC = codes(AC_COUNTS, AC_VALUES)
    private val WAVES = Array(8) { u -> FloatArray(8) { x -> ((if (u == 0) sqrt(0.125) else 0.5) * cos((2 * x + 1) * u * PI / 16)).toFloat() } }

    private class Bits(val out: OutputStream) {
        private var held = 0
        private var count = 0
        fun put(value: Int, length: Int) {
            for (i in length - 1 downTo 0) {
                held = held shl 1 or (value shr i and 1)
                if (++count == 8) { out.write(held); if (held == 0xFF) out.write(0); held = 0; count = 0 }
            }
        }
        fun end() { while (count != 0) put(1, 1) }
    }

    /** [grey] has one byte for each dot, row by row. [quality] is from 1 to 100. */
    fun write(grey: ByteArray, width: Int, height: Int, quality: Int, target: OutputStream) {
        val out = BufferedOutputStream(target, 1 shl 16)
        val scale = if (quality < 50) 5000 / quality.coerceAtLeast(1) else 200 - quality * 2
        val coarse = IntArray(64) { ((COARSE[it] * scale + 50) / 100).coerceIn(1, 255) }
        fun part(mark: Int, vararg bytes: Int) { out.write(0xFF); out.write(mark); val size = bytes.size + 2; out.write(size shr 8); out.write(size and 255); bytes.forEach(out::write) }
        out.write(0xFF); out.write(0xD8)
        part(0xE0, 0x4A, 0x46, 0x49, 0x46, 0, 1, 1, 0, 0, 1, 0, 1, 0, 0)
        part(0xDB, 0, *IntArray(64) { coarse[ORDER[it]] })
        part(0xC0, 8, height shr 8, height and 255, width shr 8, width and 255, 1, 1, 0x11, 0)
        part(0xC4, 0, *DC_COUNTS, *DC_VALUES)
        part(0xC4, 0x10, *AC_COUNTS, *AC_VALUES)
        part(0xDA, 1, 1, 0, 0, 63, 0)
        val bits = Bits(out)
        var before = 0
        val block = FloatArray(64)
        val half = FloatArray(64)
        val parts = IntArray(64)
        for (top in 0 until height step 8) for (left in 0 until width step 8) {
            for (y in 0..7) { val row = minOf(top + y, height - 1) * width; for (x in 0..7) block[y * 8 + x] = (grey[row + minOf(left + x, width - 1)].toInt() and 255) - 128f }
            for (y in 0..7) for (u in 0..7) { var sum = 0f; val wave = WAVES[u]; for (x in 0..7) sum += block[y * 8 + x] * wave[x]; half[y * 8 + u] = sum }
            for (v in 0..7) { val wave = WAVES[v]; for (u in 0..7) { var sum = 0f; for (y in 0..7) sum += half[y * 8 + u] * wave[y]; parts[v * 8 + u] = (sum / coarse[v * 8 + u]).roundToInt() } }
            fun value(number: Int, code: IntArray, size: Int) { bits.put(code[0], code[1]); if (size > 0) bits.put(if (number < 0) number + (1 shl size) - 1 else number, size) }
            fun size(number: Int) = 32 - Integer.numberOfLeadingZeros(if (number < 0) -number else number)
            val step = parts[0] - before
            before = parts[0]
            value(step, DC[size(step)], size(step))
            var zeros = 0
            for (i in 1..63) {
                val number = parts[ORDER[i]]
                if (number == 0) { zeros++; continue }
                while (zeros > 15) { bits.put(AC[0xF0][0], AC[0xF0][1]); zeros -= 16 }
                val size = size(number)
                value(number, AC[zeros shl 4 or size], size)
                zeros = 0
            }
            if (zeros > 0) bits.put(AC[0][0], AC[0][1])
        }
        bits.end()
        out.write(0xFF); out.write(0xD9)
        out.flush()
    }
}
