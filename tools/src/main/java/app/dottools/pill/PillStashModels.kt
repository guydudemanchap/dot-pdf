package app.dottools.pill

enum class StashKind {
    TEXT,
    URL,
    IMAGE,
    FILE,
}

/** A single stashed text snippet, URL, image, or file held by the Dot Pill. */
data class StashItem(
    val id: String,
    val kind: StashKind,
    val content: String,
    val displayName: String,
    val mimeType: String,
    val cachedFilePath: String? = null,
    val sizeBytes: Long = 0L,
    val contentHash: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    /** Stable key used to deduplicate repeated drops or captures. */
    fun dedupKey(): String = when (kind) {
        StashKind.TEXT, StashKind.URL -> "${kind.name}:${content.trim()}"
        StashKind.IMAGE, StashKind.FILE -> when {
            !contentHash.isNullOrEmpty() -> "${kind.name}:sha256:$contentHash"
            cachedFilePath != null -> "${kind.name}:path:$cachedFilePath"
            else -> "${kind.name}:$displayName:$sizeBytes:$mimeType"
        }
    }
}
