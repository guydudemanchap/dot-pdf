package app.dottools.core

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

/**
 * A sealed file: AES-256-GCM in 64 KB pieces, so any part of a large file (a video being
 * scrubbed) can be opened without decrypting the rest, and nothing is ever written in the clear.
 *
 * Layout: "DSL1", a 7-byte random prefix, one zero byte, then the pieces. Each piece is its
 * ciphertext followed by a 16-byte tag. A piece's nonce is the prefix, its number, and a last
 * byte that is 1 only on the final piece, so a file cut short or reordered fails to open.
 */
object Seal {
    const val CHUNK = 64 * 1024
    private const val TAG = 16
    private const val HEAD = 12
    private val MAGIC = byteArrayOf('D'.code.toByte(), 'S'.code.toByte(), 'L'.code.toByte(), '1'.code.toByte())
    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }
    fun newKey(): ByteArray = randomBytes(32)

    private fun cipher(mode: Int, key: ByteArray, prefix: ByteArray, index: Int, last: Boolean): Cipher {
        val nonce = ByteArray(12)
        System.arraycopy(prefix, 0, nonce, 0, 7)
        nonce[7] = (index ushr 24).toByte()
        nonce[8] = (index ushr 16).toByte()
        nonce[9] = (index ushr 8).toByte()
        nonce[10] = index.toByte()
        nonce[11] = if (last) 1 else 0
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        }
    }

    /** Seals everything written to it. Close it, or the file has no final piece and will not open. */
    class Writer(private val out: OutputStream, private val key: ByteArray) : OutputStream() {
        private val prefix = randomBytes(7)
        private val buf = ByteArray(CHUNK)
        private val one = ByteArray(1)
        private var fill = 0
        private var index = 0
        private var closed = false

        init {
            out.write(MAGIC)
            out.write(prefix)
            out.write(0)
        }

        override fun write(b: Int) {
            one[0] = b.toByte()
            write(one, 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var n = len
            while (n > 0) {
                if (fill == CHUNK) piece(last = false)
                val take = min(n, CHUNK - fill)
                System.arraycopy(b, o, buf, fill, take)
                fill += take
                o += take
                n -= take
            }
        }

        private fun piece(last: Boolean) {
            out.write(cipher(Cipher.ENCRYPT_MODE, key, prefix, index, last).doFinal(buf, 0, fill))
            index++
            fill = 0
        }

        override fun flush() = out.flush()

        override fun close() {
            if (closed) return
            closed = true
            try {
                piece(last = true)
            } finally {
                buf.fill(0)
                out.close()
            }
        }
    }

    /** Opens a sealed file for reading from any position. A wrong key or a damaged file throws. */
    class Reader(file: File, private val key: ByteArray) : Closeable {
        private val raf = RandomAccessFile(file, "r")
        private val fileLength: Long = raf.length()
        private val prefix = ByteArray(7)
        private val pieces: Int = (((fileLength - HEAD).coerceAtLeast(0) + CHUNK + TAG - 1) / (CHUNK + TAG)).toInt()

        /** How many bytes are inside. */
        val length: Long = fileLength - HEAD - pieces.toLong() * TAG

        // The few most recently opened pieces, so reading in order or scrubbing nearby is cheap.
        private val cache = object : LinkedHashMap<Int, ByteArray>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>): Boolean {
                val drop = size > 6
                if (drop) eldest.value.fill(0)
                return drop
            }
        }

        init {
            try {
                if (fileLength < HEAD + TAG || length < 0) throw IOException("Not a sealed file")
                val head = ByteArray(HEAD)
                raf.readFully(head)
                for (i in MAGIC.indices) if (head[i] != MAGIC[i]) throw IOException("Not a sealed file")
                System.arraycopy(head, 4, prefix, 0, 7)
                // Proves the key before anything is shown.
                piece(pieces - 1)
            } catch (e: Exception) {
                raf.close()
                throw e
            }
        }

        private fun piece(i: Int): ByteArray {
            cache[i]?.let { return it }
            val start = HEAD + i.toLong() * (CHUNK + TAG)
            val size = min((CHUNK + TAG).toLong(), fileLength - start).toInt()
            val sealed = ByteArray(size)
            raf.seek(start)
            raf.readFully(sealed)
            val plain = cipher(Cipher.DECRYPT_MODE, key, prefix, i, i == pieces - 1).doFinal(sealed)
            cache[i] = plain
            return plain
        }

        /** Like a file read: fills [dst] from [pos]; returns how many bytes, or -1 at the end. */
        @Synchronized
        fun read(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos < 0 || pos >= length) return -1
            var p = pos
            var o = off
            var n = min(len.toLong(), length - pos).toInt()
            val total = n
            while (n > 0) {
                val c = piece((p / CHUNK).toInt())
                val at = (p % CHUNK).toInt()
                val take = min(n, c.size - at)
                if (take <= 0) throw IOException("Sealed file is damaged")
                System.arraycopy(c, at, dst, o, take)
                p += take
                o += take
                n -= take
            }
            return total
        }

        /** The contents from the start, as a stream. Closing the stream does not close the reader. */
        fun stream(): InputStream = object : InputStream() {
            private var pos = 0L
            private val one = ByteArray(1)

            override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = this@Reader.read(pos, b, off, len)
                if (n > 0) pos += n
                return n
            }

            override fun skip(n: Long): Long {
                val step = n.coerceIn(0, length - pos)
                pos += step
                return step
            }

            override fun available(): Int = min(length - pos, Int.MAX_VALUE.toLong()).toInt()
        }

        fun readAll(): ByteArray {
            if (length > Int.MAX_VALUE - 16) throw IOException("Too large to hold in memory")
            val out = ByteArray(length.toInt())
            var done = 0
            while (done < out.size) {
                val n = read(done.toLong(), out, done, out.size - done)
                if (n < 0) break
                done += n
            }
            return out
        }

        @Synchronized
        override fun close() {
            cache.values.forEach { it.fill(0) }
            cache.clear()
            raf.close()
        }
    }

    fun write(file: File, key: ByteArray, data: ByteArray) {
        Writer(file.outputStream(), key).use { it.write(data) }
    }

    fun read(file: File, key: ByteArray): ByteArray = Reader(file, key).use { it.readAll() }
}
