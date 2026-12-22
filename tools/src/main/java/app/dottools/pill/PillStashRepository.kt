package app.dottools.pill

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

sealed class StashCopyResult {
    data class Success(val item: StashItem) : StashCopyResult()
    data object TooLarge : StashCopyResult()
    data object Empty : StashCopyResult()
    data class Failed(val reason: String) : StashCopyResult()
}

/**
 * Pure JVM-testable backing store for the Side Capsule Stash & Portal.
 * Enforces max 8 items (newest first, FIFO eviction), deduplication, bounded text size,
 * 10MB synchronous copy cap with 64KB buffer, single-pass SHA-256 hashing, and cache cleanup.
 */
class PillStashStore(
    private val stashDir: File? = null,
    private val maxItems: Int = MAX_ITEMS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val _items = MutableStateFlow<List<StashItem>>(emptyList())
    val items: StateFlow<List<StashItem>> = _items.asStateFlow()

    val count: Int get() = _items.value.size

    fun addText(raw: String): StashItem? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val bounded = if (trimmed.length > MAX_TEXT_CHARS) trimmed.substring(0, MAX_TEXT_CHARS) else trimmed
        val kind = PayloadClassifier.classifyText(bounded)
        val content = if (kind == StashKind.URL) PayloadClassifier.normalizeUrl(bounded) else bounded
        val display = if (kind == StashKind.URL) {
            PayloadClassifier.extractDomain(content).ifEmpty { content.take(48) }
        } else {
            content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(60) ?: content.take(60)
        }
        val item = StashItem(
            id = UUID.randomUUID().toString(),
            kind = kind,
            content = content,
            displayName = display,
            mimeType = "text/plain",
            cachedFilePath = null,
            sizeBytes = content.toByteArray(Charsets.UTF_8).size.toLong(),
            createdAtMs = clock(),
        )
        return insert(item)
    }

    fun addCachedFile(
        file: File,
        displayName: String,
        mimeType: String?,
        precomputedHash: String? = null,
    ): StashItem? {
        if (!file.exists() || !file.isFile) return null
        val resolvedMime = mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: "application/octet-stream"
        val resolvedName = displayName.trim().ifEmpty { file.name }
        val kind = PayloadClassifier.classifyUri(resolvedMime, resolvedName)
        val hash = precomputedHash ?: sha256(file)
        val item = StashItem(
            id = UUID.randomUUID().toString(),
            kind = kind,
            content = resolvedName,
            displayName = resolvedName,
            mimeType = resolvedMime,
            cachedFilePath = file.absolutePath,
            sizeBytes = file.length(),
            contentHash = hash,
            createdAtMs = clock(),
        )
        return insert(item)
    }

    /**
     * Copies [input] into [stashDir] synchronously during Android `ACTION_DROP` before temporary
     * drag URI permissions expire, using a fast 64KB buffer and a strict 10MB cap to prevent UI ANRs.
     */
    fun copyStreamToStashResult(
        input: InputStream,
        displayName: String,
        mimeType: String?,
        maxBytes: Long = MAX_FILE_BYTES,
    ): StashCopyResult {
        val dir = stashDir ?: return StashCopyResult.Failed("Cache directory unavailable")
        if (!dir.exists() && !dir.mkdirs()) return StashCopyResult.Failed("Unable to create stash directory")
        val safeName = sanitizeFileName(displayName.ifBlank { defaultFileName(mimeType) })
        val outFile = File(dir, "${UUID.randomUUID()}_$safeName")
        var total = 0L
        val digest = try {
            MessageDigest.getInstance("SHA-256")
        } catch (_: Exception) {
            null
        }
        try {
            FileOutputStream(outFile).use { out ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        outFile.delete()
                        return StashCopyResult.TooLarge
                    }
                    digest?.update(buf, 0, read)
                    out.write(buf, 0, read)
                }
                out.flush()
            }
            if (total == 0L) {
                outFile.delete()
                return StashCopyResult.Empty
            }
            val hash = digest?.digest()?.joinToString("") { "%02x".format(it) }
            val stashed = addCachedFile(outFile, safeName, mimeType, precomputedHash = hash)
                ?: return StashCopyResult.Failed("Unable to index cached file")
            return StashCopyResult.Success(stashed)
        } catch (e: Exception) {
            outFile.delete()
            return StashCopyResult.Failed(e.message ?: "Stream copy failed")
        }
    }

    fun copyStreamToStash(
        input: InputStream,
        displayName: String,
        mimeType: String?,
        maxBytes: Long = MAX_FILE_BYTES,
    ): StashItem? = (copyStreamToStashResult(input, displayName, mimeType, maxBytes) as? StashCopyResult.Success)?.item

    fun remove(id: String): Boolean {
        val removed: StashItem?
        synchronized(lock) {
            val current = _items.value
            removed = current.firstOrNull { it.id == id } ?: return false
            _items.value = current.filterNot { it.id == id }
        }
        deleteCachedFile(removed)
        return true
    }

    fun cleanUrl(id: String): StashItem? {
        synchronized(lock) {
            val current = _items.value
            val idx = current.indexOfFirst { it.id == id }
            if (idx == -1) return null
            val target = current[idx]
            if (target.kind != StashKind.URL) return target
            val cleaned = UrlCleaner.clean(target.content)
            if (cleaned == target.content) return target
            val updated = target.copy(
                content = cleaned,
                displayName = PayloadClassifier.extractDomain(cleaned).ifEmpty { target.displayName },
            )
            val withoutTarget = current.filterNot { it.id == id || (it.kind == StashKind.URL && it.content == cleaned) }
            val next = withoutTarget.toMutableList()
            next.add(idx.coerceIn(0, next.size), updated)
            _items.value = next
            return updated
        }
    }

    fun clear() {
        val previous: List<StashItem>
        synchronized(lock) {
            previous = _items.value
            _items.value = emptyList()
        }
        previous.forEach(::deleteCachedFile)
        stashDir?.listFiles()?.forEach { f ->
            if (f.isFile) f.delete()
        }
    }

    fun pruneOrphanCacheFiles() {
        val dir = stashDir ?: return
        if (!dir.exists()) return
        val activePaths = synchronized(lock) { _items.value.mapNotNull { it.cachedFilePath }.toSet() }
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.absolutePath !in activePaths) {
                f.delete()
            }
        }
    }

    private fun insert(item: StashItem): StashItem {
        val toDelete = ArrayList<StashItem>()
        val finalItem: StashItem
        synchronized(lock) {
            val current = _items.value
            val key = item.dedupKey()
            val duplicate = current.firstOrNull { it.dedupKey() == key }
            val remaining = if (duplicate != null) {
                if (duplicate.cachedFilePath != null && item.cachedFilePath != null && duplicate.cachedFilePath != item.cachedFilePath) {
                    toDelete.add(item)
                    finalItem = duplicate.copy(createdAtMs = item.createdAtMs)
                } else {
                    finalItem = item
                }
                current.filterNot { it.id == duplicate.id }
            } else {
                finalItem = item
                current
            }

            val combined = listOf(finalItem) + remaining
            if (combined.size > maxItems) {
                toDelete.addAll(combined.subList(maxItems, combined.size))
                _items.value = combined.take(maxItems)
            } else {
                _items.value = combined
            }
        }
        toDelete.forEach(::deleteCachedFile)
        return finalItem
    }

    private fun deleteCachedFile(item: StashItem?) {
        val path = item?.cachedFilePath ?: return
        try {
            val file = File(path)
            if (file.exists()) file.delete()
        } catch (_: Exception) {
        }
    }

    private fun sha256(file: File): String? {
        if (!file.exists() || !file.isFile) return null
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    md.update(buf, 0, r)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val MAX_ITEMS = 8
        /** Strict 10MB cap so synchronous ACTION_DROP copying never hitches UI thread or triggers ANR. */
        const val MAX_FILE_BYTES = 10L * 1024L * 1024L
        const val COPY_BUFFER_BYTES = 64 * 1024
        /** Safely holds 50KB–64KB text blocks while protecting Binder IPC / TransactionTooLargeException limits. */
        const val MAX_TEXT_CHARS = 64_000

        fun sanitizeFileName(raw: String): String {
            val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_', '.')
            return cleaned.ifEmpty { "stashed_item" }.take(80)
        }

        fun defaultFileName(mimeType: String?): String {
            val ext = when (mimeType?.lowercase(Locale.US)) {
                "image/png" -> "png"
                "image/jpeg", "image/jpg" -> "jpg"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "application/pdf" -> "pdf"
                "text/plain" -> "txt"
                else -> "bin"
            }
            return "stash.$ext"
        }
    }
}

/**
 * Process-wide singleton repository for the Side Capsule Stash & Portal.
 * Coordinates cached files under `context.cacheDir/pill_stash/` and structured `DotPillStash` logs.
 */
object PillStashRepository {
    const val TAG = "DotPillStash"
    const val CACHE_SUBDIR = "pill_stash"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var store: PillStashStore = PillStashStore()

    private val _items = MutableStateFlow<List<StashItem>>(emptyList())
    val items: StateFlow<List<StashItem>> = _items.asStateFlow()

    val count: Int get() = store.count

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext != null) return
        synchronized(this) {
            if (appContext != null) return
            appContext = ctx
            val dir = File(ctx.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
            val currentItems = store.items.value
            val newStore = PillStashStore(stashDir = dir)
            currentItems.asReversed().forEach { item ->
                if (item.cachedFilePath == null) newStore.addText(item.content)
            }
            newStore.pruneOrphanCacheFiles()
            store = newStore
            _items.value = newStore.items.value
            Log.i(TAG, "Repository initialized cacheDir=${dir.absolutePath} count=${newStore.count}")
        }
    }

    fun stashText(raw: String, source: String = "unknown"): StashItem? {
        val added = store.addText(raw)
        _items.value = store.items.value
        if (added != null) {
            Log.i(
                TAG,
                "Stashed kind=${added.kind} source=$source preview=\"${added.content.take(40).replace('\n', ' ')}\" count=${store.count}",
            )
        }
        return added
    }

    /**
     * Immediately copies a `content://` or `file://` URI stream into `cacheDir/pill_stash/`
     * with a 10MB cap and 64KB buffer. Returns [StashCopyResult] so callers can surface
     * graceful rejection messages (e.g., >10MB) without freezing the UI thread.
     */
    fun stashUriResult(context: Context, uri: Uri, mimeTypeHint: String? = null, source: String = "drag"): StashCopyResult {
        init(context)
        val resolver = context.contentResolver
        val resolvedMime = try {
            resolver.getType(uri)
        } catch (_: Exception) {
            null
        } ?: mimeTypeHint?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: guessMimeFromUri(uri)
            ?: "application/octet-stream"
        val displayName = queryDisplayName(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: PillStashStore.defaultFileName(resolvedMime)

        // Fast pre-flight size check via OpenableColumns.SIZE to reject >10MB files instantly before streaming.
        val declaredSize = queryDeclaredSize(context, uri)
        if (declaredSize != null && declaredSize > PillStashStore.MAX_FILE_BYTES) {
            Log.w(TAG, "Rejected oversized URI source=$source name=\"$displayName\" size=$declaredSize > ${PillStashStore.MAX_FILE_BYTES}")
            return StashCopyResult.TooLarge
        }

        return try {
            val stream = resolver.openInputStream(uri)
            if (stream == null) {
                Log.w(TAG, "Unable to open InputStream for uri=$uri source=$source")
                return StashCopyResult.Failed("Unreadable URI")
            }
            val result = stream.use { input ->
                store.copyStreamToStashResult(input, displayName, resolvedMime)
            }
            _items.value = store.items.value
            when (result) {
                is StashCopyResult.Success -> Log.i(
                    TAG,
                    "Stashed URI kind=${result.item.kind} source=$source name=\"${result.item.displayName}\" mime=${result.item.mimeType} bytes=${result.item.sizeBytes} count=${store.count}",
                )
                StashCopyResult.TooLarge -> Log.w(TAG, "Rejected oversized stream (>10MB) source=$source name=\"$displayName\"")
                StashCopyResult.Empty -> Log.w(TAG, "Ignored empty stream source=$source name=\"$displayName\"")
                is StashCopyResult.Failed -> Log.w(TAG, "Failed URI copy source=$source reason=${result.reason}")
            }
            result
        } catch (e: SecurityException) {
            Log.w(TAG, "Permission revoked/denied reading URI source=$source uri=$uri: ${e.message}")
            StashCopyResult.Failed("Permission denied")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy URI stream source=$source uri=$uri: ${e.message}", e)
            StashCopyResult.Failed(e.message ?: "Copy error")
        }
    }

    fun stashUri(context: Context, uri: Uri, mimeTypeHint: String? = null, source: String = "drag"): StashItem? =
        (stashUriResult(context, uri, mimeTypeHint, source) as? StashCopyResult.Success)?.item

    fun remove(id: String): Boolean {
        val ok = store.remove(id)
        _items.value = store.items.value
        if (ok) Log.i(TAG, "Removed item id=$id count=${store.count}")
        return ok
    }

    fun cleanUrl(id: String): StashItem? {
        val updated = store.cleanUrl(id)
        _items.value = store.items.value
        if (updated != null) {
            Log.i(TAG, "Cleaned URL id=$id url=\"${updated.content.take(60)}\"")
        }
        return updated
    }

    fun clear() {
        store.clear()
        _items.value = store.items.value
        Log.i(TAG, "Cleared stash count=0")
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDeclaredSize(context: Context, uri: Uri): Long? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun guessMimeFromUri(uri: Uri): String? {
        val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString())?.lowercase(Locale.US)
        return if (!ext.isNullOrBlank()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null
    }
}
