package app.dotpdf.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import kotlin.math.roundToInt

fun displayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    } catch (_: Exception) {
        uri.lastPathSegment?.substringAfterLast('/')
    }
}

fun copyUriTo(context: Context, uri: Uri, dest: File): Long {
    dest.parentFile?.mkdirs()
    val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not read the file.")
    return input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
}

fun stripPdf(name: String): String = name.removeSuffix(".pdf").removeSuffix(".PDF")

fun ensurePdf(name: String): String = if (name.lowercase().endsWith(".pdf")) name else "$name.pdf"

fun sizeText(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "${(bytes / 1024.0).roundToInt().coerceAtLeast(1)} KB"
    else -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
}

fun agoText(ts: Long): String {
    if (ts <= 0) return ""
    val minutes = ((System.currentTimeMillis() - ts) / 60000).toInt()
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 60 * 24 -> "${minutes / 60} h ago"
        minutes < 60 * 48 -> "Yesterday"
        else -> "${minutes / (60 * 24)} days ago"
    }
}

fun pad2(n: Int): String = n.toString().padStart(2, '0')

fun safeShareName(name: String): String {
    val clean = name
        .replace('/', '-')
        .replace('\\', '-')
        .replace("..", "_")
        .trim('.', ' ', '-')
        .ifEmpty { "Document" }
    return ensurePdf(clean.take(100))
}

fun shareFile(context: Context, file: File, name: String) {
    val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
    shareDir.listFiles()?.forEach { old ->
        if (old.isFile && old.lastModified() < cutoff) old.delete()
    }
    val named = File(shareDir, safeShareName(name))
    file.copyTo(named, overwrite = true)
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", named)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(named.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
