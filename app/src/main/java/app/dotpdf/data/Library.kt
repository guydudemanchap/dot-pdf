package app.dotpdf.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.dotpdf.pdf.PdfView
import app.dotpdf.util.copyUriTo
import app.dotpdf.util.displayName
import app.dotpdf.util.ensurePdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Mark(val page: Int, val note: String = "")

data class DocEntry(
    val id: String,
    val name: String,
    val size: Long,
    val pages: Int,
    val addedAt: Long,
    val openedAt: Long,
    val lastPage: Int = 0,
    val marks: List<Mark> = emptyList(),
    val hasOriginal: Boolean = false,
    val locked: Boolean = false,
    val thumbVersion: Long = 0,
    /** The file on the phone this copy came from, when Dot PDF may write back to it. */
    val sourceUri: String? = null,
)

/**
 * Files the user opens are copied into app storage so they can be edited safely.
 * The list lives in a small JSON file next to them.
 */
class Library(private val context: Context) {
    private val docsDir = File(context.filesDir, "docs").apply { mkdirs() }
    private val thumbDir = File(context.filesDir, "thumbs").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "library.json")
    val signatureDir = File(context.filesDir, "signatures").apply { mkdirs() }
    val workDir: File get() = File(context.cacheDir, "work").apply { mkdirs() }

    private val _docs = MutableStateFlow(load())
    val docs: StateFlow<List<DocEntry>> = _docs

    fun file(id: String) = File(docsDir, "$id.pdf")
    fun originalFile(id: String) = File(docsDir, "$id.original.pdf")
    fun thumbFile(id: String) = File(thumbDir, "$id.png")
    fun get(id: String): DocEntry? = _docs.value.firstOrNull { it.id == id }
    fun tempFile(prefix: String = "tmp"): File = File(workDir, "$prefix-${System.nanoTime()}.pdf")

    /**
     * Copies a PDF from another app. Reopens the existing copy if the same file was opened before.
     * With [link], Dot PDF asks to keep write access so Save also updates the file on the phone.
     */
    suspend fun importUri(uri: Uri, link: Boolean = false): DocEntry = withContext(Dispatchers.IO) {
        val name = ensurePdf(displayName(context, uri) ?: "Document.pdf")
        val temp = tempFile("import")
        val size = copyUriTo(context, uri, temp)
        val linked = if (link) keepWriteAccess(uri) else null
        val existing = _docs.value.firstOrNull { it.name == name && it.size == size && file(it.id).exists() }
        if (existing != null) {
            temp.delete()
            touch(existing.id)
            if (linked != null) update(existing.id) { it.copy(sourceUri = linked) }
            return@withContext get(existing.id) ?: existing
        }
        val entry = addFileBlocking(temp, name, move = true)
        if (linked != null) update(entry.id) { it.copy(sourceUri = linked) }
        get(entry.id) ?: entry
    }

    private fun keepWriteAccess(uri: Uri): String? = try {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        uri.toString()
    } catch (_: Exception) {
        null
    }

    /** Writes the edited copy over the file it came from. Returns true if that worked. */
    private fun writeBack(id: String): Boolean {
        val src = get(id)?.sourceUri ?: return false
        return try {
            val out = context.contentResolver.openOutputStream(Uri.parse(src), "wt") ?: throw java.io.IOException("No stream")
            out.use { o -> file(id).inputStream().use { it.copyTo(o) } }
            true
        } catch (_: Exception) {
            // The file moved, was deleted, or the app holding it no longer lets us write. Stop trying.
            update(id) { it.copy(sourceUri = null) }
            false
        }
    }

    fun unlink(id: String) = update(id) { it.copy(sourceUri = null) }

    /** Adds a file produced by a tool (scan, merge, extract). */
    suspend fun addFile(src: File, name: String, move: Boolean = true): DocEntry = withContext(Dispatchers.IO) {
        addFileBlocking(src, ensurePdf(name), move)
    }

    private fun addFileBlocking(src: File, name: String, move: Boolean): DocEntry {
        val id = UUID.randomUUID().toString().substring(0, 13)
        val dest = file(id)
        if (move) {
            if (!src.renameTo(dest)) { src.copyTo(dest, overwrite = true); src.delete() }
        } else {
            src.copyTo(dest, overwrite = true)
        }
        val pages = PdfView.thumbnail(dest, thumbFile(id))
        val now = System.currentTimeMillis()
        val entry = DocEntry(
            id = id, name = name, size = dest.length(), pages = pages.coerceAtLeast(0),
            addedAt = now, openedAt = now, locked = pages < 0, thumbVersion = now,
        )
        synchronized(this) {
            _docs.value = listOf(entry) + _docs.value
            save()
        }
        return entry
    }

    /**
     * Replaces a document's file with an edited version, keeping the first original for Restore.
     * Returns true when the file on the phone was updated too.
     */
    suspend fun replaceContent(id: String, newFile: File): Boolean = withContext(Dispatchers.IO) {
        val target = file(id)
        val original = originalFile(id)
        if (!original.exists() && target.exists()) target.copyTo(original, overwrite = false)
        if (!newFile.renameTo(target)) { newFile.copyTo(target, overwrite = true); newFile.delete() }
        refresh(id, hasOriginal = original.exists())
        writeBack(id)
    }

    /** Puts the first saved original back. */
    suspend fun restoreOriginal(id: String): Boolean = withContext(Dispatchers.IO) {
        val original = originalFile(id)
        if (!original.exists()) return@withContext false
        original.copyTo(file(id), overwrite = true)
        original.delete()
        refresh(id, hasOriginal = false)
        writeBack(id)
    }

    /** Swaps in an unlocked copy after the user enters the password. Not an edit, so no Restore point. */
    suspend fun replaceUnlocked(id: String, unlocked: File) = withContext(Dispatchers.IO) {
        if (!unlocked.renameTo(file(id))) { unlocked.copyTo(file(id), overwrite = true); unlocked.delete() }
        refresh(id, hasOriginal = get(id)?.hasOriginal ?: false)
    }

    private fun refresh(id: String, hasOriginal: Boolean) {
        val f = file(id)
        val pages = PdfView.thumbnail(f, thumbFile(id))
        update(id) {
            it.copy(
                size = f.length(), pages = if (pages >= 0) pages else it.pages, locked = pages < 0,
                hasOriginal = hasOriginal, thumbVersion = System.currentTimeMillis(),
                lastPage = it.lastPage.coerceAtMost((if (pages > 0) pages else it.pages).coerceAtLeast(1) - 1),
            )
        }
    }

    fun touch(id: String) = update(id) { it.copy(openedAt = System.currentTimeMillis()) }
    fun setLastPage(id: String, page: Int) = update(id) { it.copy(lastPage = page) }
    fun rename(id: String, name: String) = update(id) { it.copy(name = ensurePdf(name.trim().ifEmpty { "Document" })) }

    fun toggleMark(id: String, page: Int): Boolean {
        var added = false
        update(id) { e ->
            if (e.marks.any { it.page == page }) e.copy(marks = e.marks.filterNot { it.page == page })
            else { added = true; e.copy(marks = (e.marks + Mark(page)).sortedBy { it.page }) }
        }
        return added
    }

    fun setMarkNote(id: String, page: Int, note: String) =
        update(id) { e -> e.copy(marks = e.marks.map { if (it.page == page) it.copy(note = note) else it }) }

    fun remove(id: String) {
        get(id)?.sourceUri?.let { u ->
            try {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(u),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) { }
        }
        file(id).delete(); originalFile(id).delete(); thumbFile(id).delete()
        synchronized(this) {
            _docs.value = _docs.value.filterNot { it.id == id }
            save()
        }
    }

    @Synchronized
    fun update(id: String, transform: (DocEntry) -> DocEntry) {
        _docs.value = _docs.value.map { if (it.id == id) transform(it) else it }
        save()
    }

    @Synchronized
    private fun save() {
        val arr = JSONArray()
        for (e in _docs.value) {
            val marks = JSONArray()
            e.marks.forEach { m -> marks.put(JSONObject().put("page", m.page).put("note", m.note)) }
            arr.put(
                JSONObject()
                    .put("id", e.id).put("name", e.name).put("size", e.size).put("pages", e.pages)
                    .put("addedAt", e.addedAt).put("openedAt", e.openedAt).put("lastPage", e.lastPage)
                    .put("hasOriginal", e.hasOriginal).put("locked", e.locked).put("thumbVersion", e.thumbVersion)
                    .put("sourceUri", e.sourceUri ?: "")
                    .put("marks", marks),
            )
        }
        val tmp = File(indexFile.parentFile, "library.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(indexFile)) { indexFile.writeText(arr.toString()); tmp.delete() }
    }

    private fun load(): List<DocEntry> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(indexFile.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (!file(id).exists()) return@mapNotNull null
                val marksArr = o.optJSONArray("marks") ?: JSONArray()
                val marks = (0 until marksArr.length()).map { j ->
                    val m = marksArr.getJSONObject(j)
                    Mark(m.getInt("page"), m.optString("note", ""))
                }
                DocEntry(
                    id = id, name = o.getString("name"), size = o.optLong("size"), pages = o.optInt("pages"),
                    addedAt = o.optLong("addedAt"), openedAt = o.optLong("openedAt"), lastPage = o.optInt("lastPage"),
                    marks = marks, hasOriginal = o.optBoolean("hasOriginal"), locked = o.optBoolean("locked"),
                    thumbVersion = o.optLong("thumbVersion"),
                    sourceUri = o.optString("sourceUri", "").ifEmpty { null },
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
