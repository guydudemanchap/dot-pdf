package app.dottools.pill

import app.dottools.core.BeatClock
import app.dottools.core.Morse
import app.dottools.core.PitchDetector
import app.dottools.core.Signal
import app.dottools.core.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

class PillStressTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun payloadEdgeCasesUnicodeRtlGiantTextAndMalformedUrls() {
        val dir = tempFolder.newFolder("pill_edge_cases")
        val store = PillStashStore(stashDir = dir)

        // Short text
        val avasda = store.addText("AVASDA")!!
        assertEquals(StashKind.TEXT, avasda.kind)

        // Empty & whitespace-only
        assertNull(store.addText(""))
        assertNull(store.addText("   \n\t\r  "))

        // 50KB giant text block preserved in full, displayName bounded
        val fiftyKb = "A".repeat(50_000)
        val giant = store.addText(fiftyKb)!!
        assertEquals(StashKind.TEXT, giant.kind)
        assertEquals(50_000, giant.content.length)
        assertTrue(giant.displayName.length <= 60)

        // 200KB oversized block capped safely at MAX_TEXT_CHARS (64_000) to avoid Binder TransactionTooLargeException
        val huge = store.addText("B".repeat(200_000))!!
        assertEquals(PillStashStore.MAX_TEXT_CHARS, huge.content.length)

        // Emojis, RTL Arabic/Hebrew, Indic, multi-line
        val unicode = store.addText("\n\n  🔥 مرحبا שלום नमस्ते\nSecond line with\tspaces  ")!!
        assertEquals(StashKind.TEXT, unicode.kind)
        assertTrue(unicode.displayName.contains("🔥"))

        // Malformed URLs must classify safely as TEXT without throwing
        for (bad in listOf("http://", "https://", "://broken", "http://not a url", "www.", "ftp://files.local")) {
            val item = store.addText(bad)!!
            assertEquals("Expected TEXT for malformed '$bad'", StashKind.TEXT, item.kind)
            assertEquals(bad, UrlCleaner.clean(bad))
        }

        // Tracker-heavy URL cleaning
        val dirtyUrl = "https://shop.nothing.tech/phone?utm_source=ig&fbclid=123&gclid=456&si=xyz&igsh=abc&sku=4a#specs"
        val urlItem = store.addText(dirtyUrl)!!
        assertEquals(StashKind.URL, urlItem.kind)
        val cleaned = store.cleanUrl(urlItem.id)!!
        assertEquals("https://shop.nothing.tech/phone?sku=4a#specs", cleaned.content)
    }

    @Test
    fun streamCopyHandlesImagesPdfsOversizedEmptyAndBrokenStreams() {
        val dir = tempFolder.newFolder("pill_streams")
        val store = PillStashStore(stashDir = dir)

        // PNG, JPG, WEBP, PDF
        val png = store.copyStreamToStash(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)), "a.png", "image/png")!!
        val jpg = store.copyStreamToStash(ByteArrayInputStream(byteArrayOf(5, 6, 7, 8)), "b.jpg", "image/jpeg")!!
        val webp = store.copyStreamToStash(ByteArrayInputStream(byteArrayOf(9, 10, 11, 12)), "c.webp", "image/webp")!!
        val pdf = store.copyStreamToStash(ByteArrayInputStream("%PDF-1.7 test".toByteArray()), "d.pdf", "application/pdf")!!
        assertEquals(StashKind.IMAGE, png.kind)
        assertEquals(StashKind.IMAGE, jpg.kind)
        assertEquals(StashKind.IMAGE, webp.kind)
        assertEquals(StashKind.FILE, pdf.kind)
        assertNotNull(png.contentHash)

        // Empty 0-byte stream rejected and leaves no stray file
        assertNull(store.copyStreamToStash(ByteArrayInputStream(ByteArray(0)), "empty.png", "image/png"))

        // Verify strict 10MB cap & 64KB fast buffer constants for anti-ANR ACTION_DROP discipline
        assertEquals(10L * 1024L * 1024L, PillStashStore.MAX_FILE_BYTES)
        assertEquals(64 * 1024, PillStashStore.COPY_BUFFER_BYTES)

        // Oversized stream rejected with StashCopyResult.TooLarge and cleans up partial file
        val tooBig = store.copyStreamToStashResult(
            input = ByteArrayInputStream(ByteArray(4096)),
            displayName = "too_big.bin",
            mimeType = "application/octet-stream",
            maxBytes = 1024L,
        )
        assertEquals(StashCopyResult.TooLarge, tooBig)

        // Stream throwing IOException mid-read (simulating revoked/broken content:// URI)
        val failingStream = object : InputStream() {
            private var count = 0
            override fun read(): Int {
                count++
                if (count > 10) throw IOException("Revoked URI permission")
                return 42
            }
        }
        assertNull(store.copyStreamToStash(failingStream, "revoked.png", "image/png"))

        // Exactly 4 valid cached files remain on disk — zero leaked partial files.
        val filesOnDisk = dir.listFiles()?.filter { it.isFile }.orEmpty()
        assertEquals(4, filesOnDisk.size)
        assertEquals(4, store.count)
    }

    @Test
    fun rapidFireFiftyConsecutiveStashesBoundedCacheAndLatency() {
        val dir = tempFolder.newFolder("pill_rapid_50")
        val store = PillStashStore(stashDir = dir, maxItems = 8)

        val t0 = System.nanoTime()
        for (i in 1..50) {
            if (i % 3 == 0) {
                store.copyStreamToStash(
                    input = ByteArrayInputStream("payload-bytes-$i".toByteArray()),
                    displayName = "file_$i.png",
                    mimeType = "image/png",
                )
            } else if (i % 5 == 0) {
                store.addText("AVASDA")
            } else {
                store.addText("rapid-item-$i https://example.com/?utm_source=$i")
            }
        }
        val elapsedMs = (System.nanoTime() - t0) / 1e6

        assertEquals(8, store.count)
        val activeFiles = store.items.value.mapNotNull { it.cachedFilePath }.map { File(it).canonicalPath }.toSet()
        val diskFiles = dir.listFiles()?.filter { it.isFile }?.map { it.canonicalPath }?.toSet().orEmpty()
        assertEquals("Disk cache must contain ONLY active stashed files with zero orphans", activeFiles, diskFiles)
        assertTrue("50 rapid stashes should complete quickly (< 2000ms), took ${elapsedMs}ms", elapsedMs < 2000.0)
    }

    @Test
    fun concurrentMultiThreadStashAndCrossFeatureStress() {
        val dir = tempFolder.newFolder("pill_concurrent")
        val store = PillStashStore(stashDir = dir, maxItems = 8)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = ArrayList<Callable<Unit>>()

            // 4 threads hammering PillStashStore with text, URLs, files, cleanUrl, and remove
            for (worker in 0 until 4) {
                tasks.add(Callable {
                    for (i in 0 until 40) {
                        when (i % 4) {
                            0 -> store.addText("AVASDA-$worker-$i")
                            1 -> {
                                val u = store.addText("https://youtu.be/v$worker$i?si=track&t=$i")
                                if (u != null) store.cleanUrl(u.id)
                            }
                            2 -> store.copyStreamToStash(
                                ByteArrayInputStream("bin-$worker-$i".toByteArray()),
                                "shot_${worker}_$i.png",
                                "image/png",
                            )
                            3 -> store.items.value.lastOrNull()?.let { store.remove(it.id) }
                        }
                    }
                })
            }

            // 4 threads running Dot Tools engines concurrently (Morse, BeatClock, Units, PitchDetector)
            tasks.add(Callable {
                repeat(100) {
                    val steps = Morse.encode("SOS 4A TEST $it")
                    assertTrue(steps.isNotEmpty())
                    assertTrue(Signal.SOS.steps().isNotEmpty())
                }
            })
            tasks.add(Callable {
                val clock = BeatClock(44_100).apply { start(0, 128.0, 4, 2) }
                var pos = 0L
                var ticks = 0
                repeat(400) {
                    clock.ticksIn(pos, 256) { _, _, _ -> ticks++ }
                    pos += 256
                }
                assertTrue(ticks > 0)
            })
            tasks.add(Callable {
                val m = Units.byId("m")!!
                val ft = Units.byId("ft")!!
                repeat(500) { i ->
                    val back = Units.convert(Units.convert(i + 1.0, m, ft), ft, m)
                    assertEquals(i + 1.0, back, 1e-6)
                }
            })
            tasks.add(Callable {
                val detector = PitchDetector(44_100)
                val frame = FloatArray(detector.frameSize) { i ->
                    (0.5 * sin(2 * PI * 440.0 * i / 44_100.0)).toFloat()
                }
                repeat(40) {
                    val detected = detector.detect(frame)
                    assertNotNull(detected)
                }
            })

            val futures = pool.invokeAll(tasks)
            futures.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        assertTrue(store.count <= 8)
        store.pruneOrphanCacheFiles()
        val activeFiles = store.items.value.mapNotNull { it.cachedFilePath }.map { File(it).canonicalPath }.toSet()
        val diskFiles = dir.listFiles()?.filter { it.isFile }?.map { it.canonicalPath }?.toSet().orEmpty()
        assertEquals(activeFiles, diskFiles)
        store.clear()
        assertEquals(0, store.count)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun dragStateMachineAllInterruptionAndResetPermutations() {
        val sm = PillDragStateMachine()

        // Lock screen mid-hover resets cleanly to IDLE
        sm.onDragStarted(true)
        sm.onDragEntered()
        assertEquals(PillDragState.DRAG_HOVER, sm.state)
        assertEquals(PillDragState.IDLE, sm.reset())

        // Unhandled drop falls back to DRAG_ACTIVE then ends IDLE
        sm.onDragStarted(true)
        sm.onDragEntered()
        assertEquals(PillDragState.DRAG_ACTIVE, sm.onDrop(handled = false))
        assertEquals(PillDragState.IDLE, sm.onDragEnded())

        // 50 rapid drag start/hover/exit/end cycles never get stuck
        repeat(50) { i ->
            assertEquals(PillDragState.DRAG_ACTIVE, sm.onDragStarted(true))
            assertEquals(PillDragState.DRAG_HOVER, sm.onDragEntered())
            if (i % 2 == 0) {
                assertEquals(PillDragState.DROPPED, sm.onDrop(true))
            } else {
                assertEquals(PillDragState.DRAG_EXITED, sm.onDragExited())
            }
            assertEquals(PillDragState.IDLE, sm.onDragEnded())
        }
        assertFalse(sm.state != PillDragState.IDLE)
    }
}
