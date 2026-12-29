package folix

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * Seals what is kept for after a crash, so that only this person on this computer can read it. Windows holds the key.
 * It may have words of a PDF that has a password.
 */
internal object Vault {
    private interface Crypt : Library {
        fun CryptProtectData(input: Pointer, name: Pointer?, more: Pointer?, reserved: Pointer?, prompt: Pointer?, flags: Int, output: Pointer): Boolean
        fun CryptUnprotectData(input: Pointer, name: Pointer?, more: Pointer?, reserved: Pointer?, prompt: Pointer?, flags: Int, output: Pointer): Boolean
    }
    private interface Kernel : Library { fun LocalFree(memory: Pointer): Pointer? }

    private val crypt by lazy { Native.load("crypt32", Crypt::class.java) }
    private val kernel by lazy { Native.load("kernel32", Kernel::class.java) }
    private val HEAD = "Folix sealed\n".toByteArray()
    val canSeal get() = AppFiles.isWindows

    private fun turned(bytes: ByteArray, how: (Pointer, Pointer) -> Boolean): ByteArray {
        val data = Memory(maxOf(bytes.size, 1).toLong()).apply { write(0, bytes, 0, bytes.size) }
        val place = Native.POINTER_SIZE.toLong()
        val from = Memory(place * 2).apply { clear(); setInt(0, bytes.size); setPointer(place, data) }
        val to = Memory(place * 2).apply { clear() }
        if (!how(from, to)) throw java.io.IOException("Windows did not seal it")
        val result = to.getPointer(place)
        return try { result.getByteArray(0, to.getInt(0)) } finally { kernel.LocalFree(result) }
    }

    // 1 is: never ask the person.
    fun sealed(bytes: ByteArray): ByteArray = if (!canSeal) bytes else HEAD + turned(bytes) { from, to -> crypt.CryptProtectData(from, null, null, null, null, 1, to) }

    /** Also takes what was never sealed. */
    fun opened(bytes: ByteArray): ByteArray =
        if (bytes.size < HEAD.size || !bytes.copyOf(HEAD.size).contentEquals(HEAD)) bytes
        else turned(bytes.copyOfRange(HEAD.size, bytes.size)) { from, to -> crypt.CryptUnprotectData(from, null, null, null, null, 1, to) }
}
