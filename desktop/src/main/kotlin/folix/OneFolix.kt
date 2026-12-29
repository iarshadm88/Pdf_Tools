package folix

import java.io.File
import java.io.RandomAccessFile
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileLock
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import kotlin.concurrent.thread

/** Opening a file while Folix runs adds a tab to the window that is there. The two talk through a file socket, which only this person can reach. */
class OneFolix(private val folder: File) {
    private var lock: FileLock? = null
    // Paths of these have to be short.
    private val address = UnixDomainSocketAddress.of(File(folder, "folix.sock").path.let { if (it.length < 100) it else File(System.getProperty("java.io.tmpdir"), "folix-${folder.path.hashCode()}.sock").path })

    /** True if this is the only one. Otherwise the running one has been told about [files]. */
    fun isFirst(files: List<String>): Boolean {
        try {
            folder.mkdirs()
            lock = RandomAccessFile(File(folder, "running"), "rw").channel.tryLock()
        } catch (e: Exception) {
            return true
        }
        if (lock != null) return true
        // The other one may still be starting.
        repeat(20) {
            try {
                SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
                    channel.connect(address)
                    channel.write(ByteBuffer.wrap(files.joinToString("\n").ifEmpty { "\n" }.toByteArray()))
                }
                return false
            } catch (e: java.io.IOException) { Thread.sleep(250) }
        }
        return true
    }

    fun listen(onFiles: (List<File>) -> Unit) {
        if (lock == null) return
        thread(isDaemon = true, name = "Other Folix") {
            try {
                address.path.toFile().delete()
                ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
                    server.bind(address)
                    while (true) server.accept().use { channel ->
                        val bytes = java.io.ByteArrayOutputStream()
                        val buffer = ByteBuffer.allocate(8192)
                        while (channel.read(buffer) >= 0 && bytes.size() < 1_000_000) { buffer.flip(); bytes.write(buffer.array(), 0, buffer.limit()); buffer.clear() }
                        onFiles(bytes.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.map(::File))
                    }
                }
            } catch (e: Exception) {
                // Then each file opens a window of its own.
            }
        }
    }
}
