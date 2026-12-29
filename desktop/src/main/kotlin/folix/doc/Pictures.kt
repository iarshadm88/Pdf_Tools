package folix.doc

import org.jetbrains.skia.Image
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The pictures of marks, as the files they came from. They stay here while the app runs, so that undoing finds them. */
object Pictures {
    class Picture(val bytes: ByteArray) {
        val image: Image by lazy { Image.makeFromEncoded(bytes) }
    }

    private val all = ConcurrentHashMap<String, Picture>()

    fun add(bytes: ByteArray, name: String = UUID.randomUUID().toString()): String {
        val picture = Picture(bytes)
        require(picture.image.width > 0)
        all[name] = picture
        return name
    }

    fun add(file: File) = add(file.readBytes())
    operator fun get(name: String?): Picture? = name?.let(all::get)
}
