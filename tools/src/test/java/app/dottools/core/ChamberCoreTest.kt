package app.dottools.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class ChamberCoreTest {
    private fun temp(name: String): File = File.createTempFile(name, ".bin").apply { deleteOnExit() }

    private fun bytes(n: Int, seed: Long = 7): ByteArray = ByteArray(n).also { Random(seed).nextBytes(it) }

    /** Stands in for the phone's secure hardware. */
    private class FakePhone(seed: Int = 1) : Binder {
        private val key = ByteArray(32) { (it * 31 + seed).toByte() }
        override fun mac(data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    }

    // ------------------------------------------------------------ sealed files

    @Test fun sealsAndOpensEverySize() {
        val key = Seal.newKey()
        for (n in listOf(0, 1, 15, Seal.CHUNK - 1, Seal.CHUNK, Seal.CHUNK + 1, 3 * Seal.CHUNK, 3 * Seal.CHUNK + 77)) {
            val f = temp("seal")
            val data = bytes(n, n.toLong())
            Seal.write(f, key, data)
            assertArrayEquals("size $n", data, Seal.read(f, key))
            Seal.Reader(f, key).use { assertEquals(n.toLong(), it.length) }
        }
    }

    @Test fun nothingReadableIsLeftInTheFile() {
        val key = Seal.newKey()
        val f = temp("seal")
        val text = "HE IS ALIVE ".repeat(4000).toByteArray()
        Seal.write(f, key, text)
        val raw = String(f.readBytes(), Charsets.ISO_8859_1)
        assertFalse(raw.contains("HE IS ALIVE"))
    }

    @Test fun readsFromAnyPosition() {
        val key = Seal.newKey()
        val f = temp("seal")
        val data = bytes(5 * Seal.CHUNK + 1234)
        Seal.write(f, key, data)
        Seal.Reader(f, key).use { r ->
            val rnd = Random(3)
            repeat(200) {
                val pos = rnd.nextInt(data.size)
                val len = 1 + rnd.nextInt(200_000)
                val buf = ByteArray(len)
                val n = r.read(pos.toLong(), buf, 0, len)
                assertEquals(minOf(len, data.size - pos), n)
                assertArrayEquals(data.copyOfRange(pos, pos + n), buf.copyOf(n))
            }
            assertEquals(-1, r.read(data.size.toLong(), ByteArray(4), 0, 4))
            assertArrayEquals(data, r.stream().readBytes())
        }
    }

    @Test fun aWrongKeyOpensNothing() {
        val f = temp("seal")
        Seal.write(f, Seal.newKey(), bytes(1000))
        try {
            Seal.Reader(f, Seal.newKey()).close()
            fail("A wrong key opened the file")
        } catch (_: Exception) {
        }
    }

    @Test fun aChangedOrShortenedFileIsRefused() {
        val key = Seal.newKey()
        val f = temp("seal")
        val data = bytes(2 * Seal.CHUNK + 500)
        Seal.write(f, key, data)
        val raw = f.readBytes()

        // One flipped bit in the middle.
        val flipped = raw.clone().also { it[raw.size / 2] = (it[raw.size / 2].toInt() xor 1).toByte() }
        f.writeBytes(flipped)
        try {
            Seal.read(f, key)
            fail("A changed file opened")
        } catch (_: Exception) {
        }

        // The last piece cut off: what remains must not pass as a whole file.
        f.writeBytes(raw.copyOf(12 + 2 * (Seal.CHUNK + 16)))
        try {
            Seal.read(f, key)
            fail("A shortened file opened")
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ keys

    private fun ring(f: File, phone: Binder = FakePhone()) = Keyring(f, phone, iterations = 1000)

    @Test fun thePhraseAndTheBrightnessBothMatter() {
        val f = File(temp("ring").path + ".slots")
        val made = ring(f).create(Keyring.secret("he is alive", 1))
        val again = ring(f).open(Keyring.secret("HE IS  ALIVE", 1))
        assertNotNull(again)
        assertArrayEquals(made.master, again!!.master)
        assertEquals(made.indexId, again.indexId)
        assertNull(ring(f).open(Keyring.secret("HE IS ALIVE", 2)))
        assertNull(ring(f).open(Keyring.secret("HE IS DEAD", 1)))
        assertNull(ring(f).open(Keyring.secret("", 1)))
        f.delete()
    }

    @Test fun ordinaryMessagesAreTurnedAwayQuickly() {
        val f = File(temp("ring").path + ".slots")
        val r = ring(f)
        assertFalse(r.hint(Keyring.secret("SOS", 1)))
        r.create(Keyring.secret("HE IS ALIVE", 1))
        assertTrue(r.hint(Keyring.secret("HE IS ALIVE", 1)))
        // Two bytes of hint: a stray match is possible but must be rare.
        val strays = (0 until 2000).count { r.hint(Keyring.secret("MESSAGE $it", 1)) }
        assertTrue("too many stray matches: $strays", strays < 12)
        f.delete()
    }

    @Test fun chambersDoNotKnowAboutEachOther() {
        val f = File(temp("ring").path + ".slots")
        val r = ring(f)
        val size0 = run { r.create(Keyring.secret("FIRST PHRASE", 1)); f.length() }
        val a = r.open(Keyring.secret("FIRST PHRASE", 1))!!
        val b = r.create(Keyring.secret("SECOND PHRASE", 3))
        assertEquals("the key file must not grow", size0, f.length())
        assertEquals(2, r.count())
        assertFalse(a.master.contentEquals(b.master))
        assertTrue(a.slot != b.slot)
        // Making the second did not disturb the first.
        assertArrayEquals(a.master, r.open(Keyring.secret("FIRST PHRASE", 1))!!.master)
        f.delete()
    }

    @Test fun eightChambersThenNoRoom() {
        val f = File(temp("ring").path + ".slots")
        val r = ring(f)
        repeat(Keyring.SLOTS) { r.create(Keyring.secret("PHRASE NUMBER $it", 1)) }
        repeat(Keyring.SLOTS) { assertNotNull(r.open(Keyring.secret("PHRASE NUMBER $it", 1))) }
        try {
            r.create(Keyring.secret("ONE TOO MANY", 1))
            fail("A ninth chamber was made")
        } catch (_: Keyring.Full) {
        }
        f.delete()
    }

    @Test fun aNewPhraseReplacesTheOld() {
        val f = File(temp("ring").path + ".slots")
        val r = ring(f)
        val made = r.create(Keyring.secret("OLD PHRASE", 1))
        r.rewrap(made, Keyring.secret("NEW PHRASE", 4))
        assertNull(r.open(Keyring.secret("OLD PHRASE", 1)))
        assertArrayEquals(made.master, r.open(Keyring.secret("NEW PHRASE", 4))!!.master)
        f.delete()
    }

    @Test fun anErasedChamberIsGone() {
        val f = File(temp("ring").path + ".slots")
        val r = ring(f)
        val keep = r.create(Keyring.secret("KEEP THIS", 1))
        val drop = r.create(Keyring.secret("DROP THIS", 1))
        r.erase(drop.slot)
        assertNull(r.open(Keyring.secret("DROP THIS", 1)))
        assertArrayEquals(keep.master, r.open(Keyring.secret("KEEP THIS", 1))!!.master)
        assertEquals(1, r.count())
        f.delete()
    }

    @Test fun copiedToAnotherPhoneItOpensNothing() {
        val f = File(temp("ring").path + ".slots")
        ring(f, FakePhone(1)).create(Keyring.secret("HE IS ALIVE", 1))
        assertNull(ring(f, FakePhone(2)).open(Keyring.secret("HE IS ALIVE", 1)))
        f.delete()
    }

    // ------------------------------------------------------------ backup

    @Test fun aSealedBackupComesBackWhole() {
        val a = bytes(150_000, 1)
        val b = ByteArray(0)
        val c = bytes(70_000, 2)
        val entries = listOf(
            Backup.Entry("""{"name":"a.jpg"}""", a.size.toLong(), bytes(900, 5)) { a.inputStream() },
            Backup.Entry("""{"name":"empty.txt"}""", 0, null) { b.inputStream() },
            Backup.Entry("""{"name":"c.mp4"}""", c.size.toLong(), null) { c.inputStream() },
        )
        val f = temp("backup")
        Backup.write(f.outputStream(), Keyring.secret("HE IS ALIVE", 1), entries, iterations = 1000)
        assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("a.jpg"))

        val metas = ArrayList<String>()
        val datas = ArrayList<ByteArray>()
        val thumbs = ArrayList<ByteArray?>()
        Backup.read(
            f, Keyring.secret("HE IS ALIVE", 1),
            onEntry = { _, count, meta, size, data ->
                assertEquals(3, count)
                metas.add(meta)
                val out = ByteArrayOutputStream()
                data.copyTo(out)
                assertEquals(size, out.size().toLong())
                datas.add(out.toByteArray())
            },
            onThumb = { thumbs.add(it) },
        )
        assertEquals(listOf("""{"name":"a.jpg"}""", """{"name":"empty.txt"}""", """{"name":"c.mp4"}"""), metas)
        assertArrayEquals(a, datas[0])
        assertEquals(0, datas[1].size)
        assertArrayEquals(c, datas[2])
        assertArrayEquals(bytes(900, 5), thumbs[0])
        assertNull(thumbs[1])

        try {
            Backup.read(f, Keyring.secret("HE IS ALIVE", 2), { _, _, _, _, _ -> }, { })
            fail("A backup opened with the wrong brightness")
        } catch (_: Backup.WrongSecret) {
        }
    }

    @Test fun anEntryThatIsNotReadIsSkippedCleanly() {
        val a = bytes(100_000, 1)
        val c = bytes(10, 2)
        val f = temp("backup")
        Backup.write(
            f.outputStream(), "S",
            listOf(
                Backup.Entry("one", a.size.toLong(), null) { a.inputStream() },
                Backup.Entry("two", c.size.toLong(), null) { c.inputStream() },
            ),
            iterations = 1000,
        )
        val seen = ArrayList<String>()
        var last = ByteArray(0)
        Backup.read(f, "S", { _, _, meta, _, data -> seen.add(meta); if (meta == "two") last = data.readBytes() }, { })
        assertEquals(listOf("one", "two"), seen)
        assertArrayEquals(c, last)
    }
}
