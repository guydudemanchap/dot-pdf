package app.dotpdf.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import kotlin.math.roundToInt

/** Page size in PDF points, as the page is displayed (rotation applied). */
data class PageSize(val width: Float, val height: Float) {
    val ratio: Float get() = if (height > 0f) width / height else 0.707f
}

/** Thrown when a PDF needs a password before Android can draw it. */
class LockedPdfException : Exception("This PDF is locked with a password.")

/**
 * Draws pages with Android's built-in renderer. The renderer is single-threaded,
 * so every call goes through one lock.
 */
class PdfView private constructor(
    val file: File,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    val sizes: List<PageSize>,
) : Closeable {
    val pageCount: Int get() = sizes.size
    private val lock = Mutex()
    @Volatile private var closed = false

    suspend fun render(index: Int, widthPx: Int): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            if (closed || index !in sizes.indices) return@withContext null
            try {
                renderer.openPage(index).use { page ->
                    val w = widthPx.coerceIn(16, 4096)
                    val pw = page.width.coerceAtLeast(1).toFloat()
                    val ph = page.height.coerceAtLeast(1).toFloat()
                    val h = (w * ph / pw).roundToInt().coerceIn(16, 8192)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        closer.launch {
            lock.withLock {
                try { renderer.close() } catch (_: Exception) { }
                try { pfd.close() } catch (_: Exception) { }
            }
        }
    }

    companion object {
        private val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Opens on the calling thread; call from Dispatchers.IO. */
        fun open(file: File): PdfView {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(pfd)
            } catch (e: SecurityException) {
                pfd.close()
                throw LockedPdfException()
            } catch (e: Exception) {
                pfd.close()
                throw e
            }
            val sizes = try {
                (0 until renderer.pageCount).map { i ->
                    renderer.openPage(i).use { PageSize(it.width.toFloat(), it.height.toFloat()) }
                }
            } catch (e: Exception) {
                renderer.close(); pfd.close(); throw e
            }
            return PdfView(file, pfd, renderer, sizes)
        }

        /** Renders page 1 small for the library list. */
        fun thumbnail(file: File, out: File, widthPx: Int = 220): Int {
            return try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { r ->
                        if (r.pageCount > 0) {
                            r.openPage(0).use { p ->
                                val pw = p.width.coerceAtLeast(1).toFloat()
                                val ph = p.height.coerceAtLeast(1).toFloat()
                                val h = (widthPx * ph / pw).roundToInt().coerceIn(16, 1200)
                                val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                out.parentFile?.mkdirs()
                                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                bmp.recycle()
                            }
                        }
                        r.pageCount
                    }
                }
            } catch (_: SecurityException) {
                -1
            } catch (_: Exception) {
                0
            }
        }
    }
}

/** Recently drawn pages, sized to about a sixth of the app's memory. */
object PageCache {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 6).toInt().coerceAtLeast(16 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun key(file: File, version: Int, index: Int, width: Int) = "${file.path}#$version#$index#$width"
    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) { cache.put(key, bmp) }
    fun clear() = cache.evictAll()
}
