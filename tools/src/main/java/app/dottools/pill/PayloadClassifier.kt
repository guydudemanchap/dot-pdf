package app.dottools.pill

import java.util.Locale

/** Classifies dropped/captured payloads into TEXT, URL, IMAGE, or FILE and inspects MIME types. */
object PayloadClassifier {
    private val URL_REGEX = Regex(
        pattern = "^(?:https?://(?:localhost|[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+)|www\\.[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+)(?::\\d{1,5})?(?:/[^\\s]*)?$",
        option = RegexOption.IGNORE_CASE,
    )

    private val IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "bmp", "avif",
    )

    fun classifyText(raw: String): StashKind {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return StashKind.TEXT
        return if (URL_REGEX.matches(trimmed)) StashKind.URL else StashKind.TEXT
    }

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("www.", ignoreCase = true)) "https://$trimmed" else trimmed
    }

    fun classifyUri(mimeType: String?, fileName: String? = null): StashKind {
        val mime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (mime.startsWith("image/")) return StashKind.IMAGE
        val ext = fileName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.trim()
            ?.lowercase(Locale.US)
            .orEmpty()
        if (ext in IMAGE_EXTENSIONS && (mime.isEmpty() || mime == "application/octet-stream" || mime == "*/*")) {
            return StashKind.IMAGE
        }
        return StashKind.FILE
    }

    // Accepts text/*, image/*, application/pdf, and wildcard/generic file MIME types for cross-app drag-in.
    fun isAcceptedDragMimeType(mimeType: String?): Boolean {
        if (mimeType.isNullOrBlank()) return false
        val m = mimeType.trim().lowercase(Locale.US)
        return m == "*/*" ||
            m.startsWith("text/") ||
            m.startsWith("image/") ||
            m == "application/pdf" ||
            m.startsWith("application/") ||
            m.startsWith("audio/") ||
            m.startsWith("video/")
    }

    fun extractDomain(url: String): String {
        val normalized = normalizeUrl(url)
        val withoutScheme = normalized.substringAfter("://", normalized)
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host.removePrefix("www.").lowercase(Locale.US)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
