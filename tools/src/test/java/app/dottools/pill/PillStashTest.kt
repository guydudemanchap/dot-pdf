package app.dottools.pill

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

class PillStashRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun addsAvasdaAndDeduplicatesNewestFirst() {
        val dir = tempFolder.newFolder("pill_stash")
        var now = 1_000L
        val store = PillStashStore(stashDir = dir, clock = { now += 100L; now })

        val first = store.addText("AVASDA")
        assertNotNull(first)
        assertEquals(StashKind.TEXT, first!!.kind)
        assertEquals("AVASDA", first.content)
        assertEquals(1, store.count)

        val second = store.addText("SECOND_ITEM")
        assertNotNull(second)
        assertEquals(2, store.count)
        assertEquals(listOf("SECOND_ITEM", "AVASDA"), store.items.value.map { it.content })

        // Re-adding AVASDA deduplicates and promotes it to newest (index 0).
        store.addText("  AVASDA  ")
        assertEquals(2, store.count)
        assertEquals(listOf("AVASDA", "SECOND_ITEM"), store.items.value.map { it.content })

        // Blank text is ignored.
        assertNull(store.addText("   "))
        assertEquals(2, store.count)
    }

    @Test
    fun enforcesEightItemFifoCapAndCleansEvictedCacheFiles() {
        val dir = tempFolder.newFolder("pill_stash_cap")
        val store = PillStashStore(stashDir = dir, maxItems = 8)

        // Add two cached files first so they will be the oldest items evicted once > 8 items exist.
        val imgItem = store.copyStreamToStash(
            input = ByteArrayInputStream("fake-png-bytes-1".toByteArray()),
            displayName = "photo_oldest.png",
            mimeType = "image/png",
        )
        val pdfItem = store.copyStreamToStash(
            input = ByteArrayInputStream("%PDF-1.4 oldest".toByteArray()),
            displayName = "doc_second_oldest.pdf",
            mimeType = "application/pdf",
        )
        assertNotNull(imgItem?.cachedFilePath)
        assertNotNull(pdfItem?.cachedFilePath)
        val imgFile = File(imgItem!!.cachedFilePath!!)
        val pdfFile = File(pdfItem!!.cachedFilePath!!)
        assertTrue(imgFile.exists())
        assertTrue(pdfFile.exists())

        // Add 8 more unique text items (total 10 inserted -> oldest 2 must be evicted).
        for (i in 1..8) {
            store.addText("item-$i")
        }

        assertEquals(8, store.count)
        assertEquals("item-8", store.items.value.first().content)
        assertEquals("item-1", store.items.value.last().content)

        // Evicted cache files must be deleted from disk.
        assertFalse("Evicted image cache file should be deleted", imgFile.exists())
        assertFalse("Evicted PDF cache file should be deleted", pdfFile.exists())
    }

    @Test
    fun removesItemAndDeletesCachedFile() {
        val dir = tempFolder.newFolder("pill_stash_remove")
        val store = PillStashStore(stashDir = dir)

        val fileItem = store.copyStreamToStash(
            input = ByteArrayInputStream("pdf-content-bytes".toByteArray()),
            displayName = "invoice.pdf",
            mimeType = "application/pdf",
        )!!
        val cached = File(fileItem.cachedFilePath!!)
        assertTrue(cached.exists())
        assertEquals(1, store.count)

        assertTrue(store.remove(fileItem.id))
        assertEquals(0, store.count)
        assertFalse("Removed item cache file should be deleted", cached.exists())
        assertFalse(store.remove(fileItem.id))
    }

    @Test
    fun deduplicatesIdenticalCachedFilesAndCleansRedundantCopy() {
        val dir = tempFolder.newFolder("pill_stash_dedup_file")
        val store = PillStashStore(stashDir = dir)
        val bytes = "identical-image-payload".toByteArray()

        val first = store.copyStreamToStash(ByteArrayInputStream(bytes), "shot.png", "image/png")!!
        val second = store.copyStreamToStash(ByteArrayInputStream(bytes), "shot_copy.png", "image/png")!!

        assertEquals(1, store.count)
        assertEquals(first.cachedFilePath, second.cachedFilePath)
        val remainingFiles = dir.listFiles()?.filter { it.isFile }.orEmpty()
        assertEquals(1, remainingFiles.size)
        assertTrue(File(first.cachedFilePath!!).exists())
    }

    @Test
    fun clearAndPruneOrphansCleanAllCacheFiles() {
        val dir = tempFolder.newFolder("pill_stash_clear")
        val store = PillStashStore(stashDir = dir)
        val orphan = File(dir, "stale_orphan.bin").apply { writeText("stale") }
        val kept = store.copyStreamToStash(ByteArrayInputStream("live".toByteArray()), "live.png", "image/png")!!

        store.pruneOrphanCacheFiles()
        assertFalse(orphan.exists())
        assertTrue(File(kept.cachedFilePath!!).exists())

        store.clear()
        assertEquals(0, store.count)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cleanUrlUpdatesInPlaceAndDeduplicates() {
        val dir = tempFolder.newFolder("pill_stash_url")
        val store = PillStashStore(stashDir = dir)

        val dirty = store.addText("https://youtu.be/dQw4w9WgXcQ?si=abc123&t=42&utm_source=share")!!
        assertEquals(StashKind.URL, dirty.kind)
        val cleaned = store.cleanUrl(dirty.id)!!
        assertEquals("https://youtu.be/dQw4w9WgXcQ?t=42", cleaned.content)
        assertEquals(1, store.count)
    }
}

class UrlCleanerTest {
    @Test
    fun stripsUtmSiFbclidGclidAndIgshTrackers() {
        assertEquals(
            "https://example.com/article?id=99&page=2#top",
            UrlCleaner.clean("https://example.com/article?utm_source=x&id=99&fbclid=IwAR123&page=2&UTM_CAMPAIGN=spring&gclid=xyz#top"),
        )
        assertEquals(
            "https://youtu.be/abc123",
            UrlCleaner.clean("https://youtu.be/abc123?si=987654321"),
        )
        assertEquals(
            "https://www.instagram.com/p/XYZ/",
            UrlCleaner.clean("https://www.instagram.com/p/XYZ/?igsh=MzRlODBiNWFlZA=="),
        )
        assertEquals(
            "https://example.com/clean",
            UrlCleaner.clean("https://example.com/clean?utm_medium=social&utm_term=dot"),
        )
        assertEquals(
            "https://example.com/noquery#frag",
            UrlCleaner.clean("https://example.com/noquery#frag"),
        )
    }

    @Test
    fun detectsWhetherTrackingParamsArePresent() {
        assertTrue(UrlCleaner.hasTrackingParams("https://example.com/?utm_source=app"))
        assertTrue(UrlCleaner.hasTrackingParams("https://youtu.be/xyz?si=token&t=10"))
        assertTrue(UrlCleaner.hasTrackingParams("https://example.com/?fbclid=123"))
        assertFalse(UrlCleaner.hasTrackingParams("https://example.com/?q=nothing+phone"))
    }
}

class PayloadClassifierTest {
    @Test
    fun classifiesTextUrlImageAndFile() {
        assertEquals(StashKind.TEXT, PayloadClassifier.classifyText("AVASDA"))
        assertEquals(StashKind.TEXT, PayloadClassifier.classifyText("check out https://example.com later"))
        assertEquals(StashKind.URL, PayloadClassifier.classifyText("https://nothing.tech/phone-4a?utm_source=x"))
        assertEquals(StashKind.URL, PayloadClassifier.classifyText("http://localhost:8080/test"))
        assertEquals(StashKind.URL, PayloadClassifier.classifyText("www.example.org/docs"))

        assertEquals(StashKind.IMAGE, PayloadClassifier.classifyUri("image/png", "capture.png"))
        assertEquals(StashKind.IMAGE, PayloadClassifier.classifyUri("image/jpeg", "photo"))
        assertEquals(StashKind.IMAGE, PayloadClassifier.classifyUri("application/octet-stream", "wallpaper.webp"))

        assertEquals(StashKind.FILE, PayloadClassifier.classifyUri("application/pdf", "receipt.pdf"))
        assertEquals(StashKind.FILE, PayloadClassifier.classifyUri("application/zip", "archive.zip"))
        assertEquals(StashKind.FILE, PayloadClassifier.classifyUri("text/plain", "notes.txt"))
    }

    @Test
    fun validatesAcceptedDragMimeTypesAndDomainExtraction() {
        assertTrue(PayloadClassifier.isAcceptedDragMimeType("text/plain"))
        assertTrue(PayloadClassifier.isAcceptedDragMimeType("text/html"))
        assertTrue(PayloadClassifier.isAcceptedDragMimeType("image/png"))
        assertTrue(PayloadClassifier.isAcceptedDragMimeType("application/pdf"))
        assertTrue(PayloadClassifier.isAcceptedDragMimeType("*/*"))
        assertFalse(PayloadClassifier.isAcceptedDragMimeType(""))
        assertFalse(PayloadClassifier.isAcceptedDragMimeType(null))

        assertEquals("youtube.com", PayloadClassifier.extractDomain("https://www.youtube.com/watch?v=1"))
        assertEquals("nothing.tech", PayloadClassifier.extractDomain("www.nothing.tech/products"))
    }
}

class PillDragStateMachineTest {
    @Test
    fun happyPathIdleActiveHoverDroppedIdle() {
        val sm = PillDragStateMachine()
        assertEquals(PillDragState.IDLE, sm.state)

        assertEquals(PillDragState.DRAG_ACTIVE, sm.onDragStarted(accepted = true))
        assertEquals(PillDragState.DRAG_HOVER, sm.onDragEntered())
        assertEquals(PillDragState.DROPPED, sm.onDrop(handled = true))
        assertEquals(PillDragState.IDLE, sm.onDragEnded())
    }

    @Test
    fun exitPathDragExitedToIdleAndReEnter() {
        val sm = PillDragStateMachine()
        assertEquals(PillDragState.DRAG_ACTIVE, sm.onDragStarted(accepted = true))
        assertEquals(PillDragState.DRAG_HOVER, sm.onDragEntered())
        assertEquals(PillDragState.DRAG_EXITED, sm.onDragExited())
        assertEquals(PillDragState.IDLE, sm.onDragEnded())

        // Re-entering before drag ends returns to DRAG_HOVER.
        assertEquals(PillDragState.DRAG_ACTIVE, sm.onDragStarted(accepted = true))
        assertEquals(PillDragState.DRAG_HOVER, sm.onDragEntered())
        assertEquals(PillDragState.DRAG_EXITED, sm.onDragExited())
        assertEquals(PillDragState.DRAG_HOVER, sm.onDragEntered())
        assertEquals(PillDragState.DROPPED, sm.onDrop(handled = true))
        assertEquals(PillDragState.IDLE, sm.onDragEnded())
    }

    @Test
    fun rejectedDragRemainsIdle() {
        val sm = PillDragStateMachine()
        assertEquals(PillDragState.IDLE, sm.onDragStarted(accepted = false))
        assertEquals(PillDragState.IDLE, sm.onDragEntered())
        assertEquals(PillDragState.IDLE, sm.onDragEnded())
    }
}
