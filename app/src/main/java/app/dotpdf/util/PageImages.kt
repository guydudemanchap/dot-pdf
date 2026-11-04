package app.dotpdf.util

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import app.dotpdf.pdf.PdfView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Pages as JPG pictures: to send one page on WhatsApp, or keep it in Photos. */
object PageImages {
    val canSaveToPhotos: Boolean get() = Build.VERSION.SDK_INT >= 29

    suspend fun render(context: Context, view: PdfView, pages: List<Int>, baseName: String): List<File> {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val safe = stripPdf(baseName).replace('/', '-').take(60).ifBlank { "Page" }
        val out = ArrayList<File>()
        for (p in pages) {
            val bmp = view.render(p, 2000) ?: continue
            val f = File(dir, "$safe p${p + 1}.jpg")
            withContext(Dispatchers.IO) {
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
            bmp.recycle()
            out.add(f)
        }
        return out
    }

    fun share(context: Context, files: List<File>) {
        if (files.isEmpty()) return
        val uris = files.map { FileProvider.getUriForFile(context, context.packageName + ".files", it) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
            }
        }
        val clip = ClipData.newRawUri(files[0].name, uris[0])
        for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(
            Intent.createChooser(intent, if (uris.size == 1) "Share page" else "Share pages").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Saves into Pictures/Dot PDF. Returns how many were saved. */
    @RequiresApi(29)
    suspend fun saveToPhotos(context: Context, files: List<File>): Int = withContext(Dispatchers.IO) {
        var saved = 0
        val resolver = context.contentResolver
        for (f in files) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Dot PDF")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: continue
                resolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                saved++
            } catch (_: Exception) {
                // skip this one, keep going
            }
        }
        saved
    }
}
