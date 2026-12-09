package app.dottools.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Something only this phone can compute: a keyed hash whose key never leaves the phone's secure
 * hardware. Mixing it into every chamber key means files copied off the phone cannot be opened
 * by guessing phrases on a faster computer.
 */
interface Binder {
    fun mac(data: ByteArray): ByteArray
}

/**
 * The keys to every chamber on this phone, in one small file of eight equal slots.
 *
 * A chamber is opened by a secret: a Morse phrase and a torch brightness. The secret goes through
 * a deliberately slow function and then the phone's [Binder]; the result unwraps one slot, which
 * holds that chamber's master key. Empty slots are filled with random bytes, so the file is the
 * same size and shape whether it holds one chamber or several, and no chamber's slot says
 * anything about the others.
 *
 * Each slot starts with two bytes of a keyed hash of its secret. They let the torch decide in a
 * few milliseconds that an ordinary Morse message is not a secret, without running the slow
 * function. They are computed with the phone-bound key, so they are no help away from the phone.
 */
class Keyring(private val file: File, private val binder: Binder, private val iterations: Int = 200_000) {

    class Opened(val slot: Int, val master: ByteArray, val indexId: String)

    class Full : IOException("No room for another chamber")

    private class Table(val salt: ByteArray, val iterations: Int, var used: Int, val slots: Array<ByteArray>)

    fun exists(): Boolean = file.exists() && file.length() == FILE_SIZE.toLong()

    private fun load(): Table? {
        if (!exists()) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { d ->
                val magic = ByteArray(4).also(d::readFully)
                if (!magic.contentEquals(MAGIC)) return null
                val salt = ByteArray(16).also(d::readFully)
                val iters = d.readInt()
                val alloc = ByteArray(ALLOC_SIZE).also(d::readFully)
                val slots = Array(SLOTS) { ByteArray(SLOT_SIZE).also(d::readFully) }
                val used = try {
                    open(binder.mac(ALLOC_LABEL), alloc)[0].toInt() and 0xFF
                } catch (_: Exception) {
                    // The phone-bound key is gone or changed: nothing here can be opened any more.
                    return null
                }
                Table(salt, iters, used, slots)
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun save(t: Table) {
        val bytes = ByteArrayOutputStream(FILE_SIZE)
        DataOutputStream(bytes).use { d ->
            d.write(MAGIC)
            d.write(t.salt)
            d.writeInt(t.iterations)
            d.write(seal(binder.mac(ALLOC_LABEL), byteArrayOf(t.used.toByte())))
            t.slots.forEach { d.write(it) }
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes.toByteArray())
        if (!tmp.renameTo(file)) {
            file.writeBytes(bytes.toByteArray())
            tmp.delete()
        }
    }

    private fun fresh() = Table(Seal.randomBytes(16), iterations, 0, Array(SLOTS) { Seal.randomBytes(SLOT_SIZE) })

    private fun hintOf(secret: String): ByteArray =
        binder.mac("hint\u0000$secret".toByteArray(Charsets.UTF_8)).copyOf(2)

    private fun keyOf(t: Table, secret: String): ByteArray {
        val slow = stretch(secret, t.salt, t.iterations)
        return binder.mac(slow).also { slow.fill(0) }
    }

    /** Writes an empty key file (eight random slots) if there is none, so every phone has one. */
    fun ensure() {
        if (!exists()) save(fresh())
    }

    /** How many chambers there are. */
    fun count(): Int = load()?.let { Integer.bitCount(it.used) } ?: 0

    /** Fast: could [secret] open something? False means certainly not. */
    fun hint(secret: String): Boolean {
        val t = load() ?: return false
        if (t.used == 0) return false
        val h = hintOf(secret)
        return t.slots.any { it[0] == h[0] && it[1] == h[1] }
    }

    /** Slow (a few hundred milliseconds on a phone). Null when the secret opens nothing. */
    fun open(secret: String): Opened? {
        val t = load() ?: return null
        val h = hintOf(secret)
        if (t.slots.none { it[0] == h[0] && it[1] == h[1] }) return null
        val key = keyOf(t, secret)
        try {
            for (i in 0 until SLOTS) {
                if (t.used and (1 shl i) == 0) continue
                val s = t.slots[i]
                if (s[0] != h[0] || s[1] != h[1]) continue
                val plain = try {
                    open(key, s.copyOfRange(2, SLOT_SIZE))
                } catch (_: Exception) {
                    continue
                }
                return Opened(i, plain.copyOfRange(0, 32), hex(plain.copyOfRange(32, 48)))
            }
            return null
        } finally {
            key.fill(0)
        }
    }

    /** Makes a new chamber for [secret]. Throws [Full] when all eight slots are taken. */
    fun create(secret: String): Opened {
        val t = load() ?: fresh()
        val free = (0 until SLOTS).filter { t.used and (1 shl it) == 0 }
        if (free.isEmpty()) throw Full()
        val slot = free.random()
        val master = Seal.newKey()
        val id = Seal.randomBytes(16)
        put(t, slot, secret, master, id)
        t.used = t.used or (1 shl slot)
        save(t)
        return Opened(slot, master, hex(id))
    }

    /** Gives an open chamber a new secret. The old one stops working at once. */
    fun rewrap(opened: Opened, newSecret: String) {
        val t = load() ?: throw IOException("Nothing to change")
        put(t, opened.slot, newSecret, opened.master, unhex(opened.indexId))
        save(t)
    }

    /** Forgets a chamber's key. Whatever it sealed can never be opened again. */
    fun erase(slot: Int) {
        val t = load() ?: return
        t.slots[slot] = Seal.randomBytes(SLOT_SIZE)
        t.used = t.used and (1 shl slot).inv()
        save(t)
    }

    private fun put(t: Table, slot: Int, secret: String, master: ByteArray, id: ByteArray) {
        val key = keyOf(t, secret)
        try {
            t.slots[slot] = hintOf(secret) + seal(key, master + id)
        } finally {
            key.fill(0)
        }
    }

    companion object {
        const val SLOTS = 8
        private val MAGIC = byteArrayOf('D'.code.toByte(), 'C'.code.toByte(), 'H'.code.toByte(), '1'.code.toByte())
        private val ALLOC_LABEL = "alloc".toByteArray(Charsets.UTF_8)
        private const val NONCE = 12
        private const val TAG = 16
        private const val ALLOC_SIZE = NONCE + 1 + TAG
        private const val SLOT_SIZE = 2 + NONCE + 48 + TAG
        private const val FILE_SIZE = 4 + 16 + 4 + ALLOC_SIZE + SLOTS * SLOT_SIZE

        /** A phrase and a brightness as one secret. The phrase is reduced to what Morse can send. */
        fun secret(phrase: String, level: Int): String = Morse.normalize(phrase) + "\u0000" + level

        /** The same, with the Morse speed (words per minute) as a third part of the key. */
        fun secret(phrase: String, level: Int, wpm: Int): String = secret(phrase, level) + "\u0000" + wpm

        /** PBKDF2-HMAC-SHA256: slow on purpose, so each guess costs real time. */
        fun stretch(secret: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, 256)
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }

        private fun seal(key: ByteArray, plain: ByteArray): ByteArray {
            val nonce = Seal.randomBytes(NONCE)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
            return nonce + c.doFinal(plain)
        }

        private fun open(key: ByteArray, sealed: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, sealed, 0, NONCE))
            return c.doFinal(sealed, NONCE, sealed.size - NONCE)
        }

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

        fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}

/**
 * A sealed backup: one file holding everything in a chamber, locked with the chamber's phrase and
 * brightness alone, so it can be opened on another phone. That also means it is only as strong as
 * the phrase; the slow function is run three times as long here to make up some of the difference.
 *
 * Layout: "DBK1", a 16-byte salt, the iteration count, then one sealed stream of entries.
 */
object Backup {
    private val MAGIC = byteArrayOf('D'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
    const val ITERATIONS = 600_000

    class Entry(val meta: String, val size: Long, val thumb: ByteArray?, val open: () -> InputStream)

    fun write(out: OutputStream, secret: String, entries: List<Entry>, iterations: Int = ITERATIONS, onEntry: (Int) -> Unit = {}) {
        val salt = Seal.randomBytes(16)
        val head = DataOutputStream(out)
        head.write(MAGIC)
        head.write(salt)
        head.writeInt(iterations)
        head.flush()
        val key = Keyring.stretch(secret, salt, iterations)
        try {
            DataOutputStream(Seal.Writer(out, key)).use { d ->
                d.writeInt(1)
                d.writeInt(entries.size)
                val buf = ByteArray(64 * 1024)
                entries.forEachIndexed { i, e ->
                    onEntry(i)
                    d.writeUTF(e.meta)
                    d.writeLong(e.size)
                    var left = e.size
                    e.open().use { src ->
                        while (left > 0) {
                            val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) throw IOException("An item ended early")
                            d.write(buf, 0, n)
                            left -= n
                        }
                    }
                    d.writeInt(e.thumb?.size ?: -1)
                    e.thumb?.let { d.write(it) }
                }
            }
        } finally {
            key.fill(0)
        }
    }

    class WrongSecret : IOException("That phrase and brightness don't open this backup")

    /**
     * Reads a backup file. For each entry [onEntry] gets its description, its size, and a stream
     * that must be read to the end before returning; then [onThumb] gets its small picture, if any.
     */
    fun read(
        file: File,
        secret: String,
        onEntry: (index: Int, count: Int, meta: String, size: Long, data: InputStream) -> Unit,
        onThumb: (ByteArray?) -> Unit,
    ) {
        val headSize = 4 + 16 + 4
        val salt = ByteArray(16)
        val iterations: Int
        DataInputStream(file.inputStream()).use { d ->
            val magic = ByteArray(4).also(d::readFully)
            if (!magic.contentEquals(MAGIC)) throw IOException("Not a Dot Tools backup")
            d.readFully(salt)
            iterations = d.readInt()
        }
        if (iterations < 1000 || iterations > 5_000_000) throw IOException("Not a Dot Tools backup")
        // The sealed stream starts after the header; give the reader a file that begins there.
        val body = File(file.parentFile, file.name + ".body")
        try {
            file.inputStream().use { src ->
                src.skip(headSize.toLong())
                body.outputStream().use { src.copyTo(it) }
            }
            val key = Keyring.stretch(secret, salt, iterations)
            try {
                val reader = try {
                    Seal.Reader(body, key)
                } catch (e: IOException) {
                    throw e
                } catch (_: Exception) {
                    throw WrongSecret()
                }
                reader.use { r ->
                    val d = DataInputStream(r.stream().buffered(64 * 1024))
                    if (d.readInt() != 1) throw IOException("This backup is from a newer Dot Tools")
                    val count = d.readInt()
                    for (i in 0 until count) {
                        val meta = d.readUTF()
                        val size = d.readLong()
                        val limited = Limited(d, size)
                        onEntry(i, count, meta, size, limited)
                        limited.drain()
                        val t = d.readInt()
                        onThumb(if (t >= 0) ByteArray(t).also(d::readFully) else null)
                    }
                }
            } finally {
                key.fill(0)
            }
        } finally {
            body.delete()
        }
    }

    /** At most [left] bytes of the stream underneath, which stays open. */
    private class Limited(private val src: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = src.read()
            if (b >= 0) left--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }

        fun drain() {
            val buf = ByteArray(8192)
            while (left > 0) if (read(buf, 0, buf.size) < 0) break
        }
    }
}
