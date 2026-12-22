package app.dottools.pill

import java.util.Locale

/**
 * Strips common tracking query parameters (`utm_*`, `fbclid`, `gclid`, `si`, `igsh`, `igshid`)
 * while preserving the rest of the URL, non-tracking parameters, and hash fragments.
 */
object UrlCleaner {
    private val EXACT_TRACKERS = setOf(
        "fbclid",
        "gclid",
        "si",
        "igsh",
        "igshid",
    )

    fun isTrackingParam(name: String): Boolean {
        val key = name.trim().lowercase(Locale.US)
        return key.startsWith("utm_") || key in EXACT_TRACKERS
    }

    fun clean(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val qIndex = trimmed.indexOf('?')
        if (qIndex == -1) return trimmed

        val hashIndex = trimmed.indexOf('#', startIndex = qIndex)
        val base = trimmed.substring(0, qIndex)
        val query = if (hashIndex == -1) trimmed.substring(qIndex + 1) else trimmed.substring(qIndex + 1, hashIndex)
        val fragment = if (hashIndex == -1) "" else trimmed.substring(hashIndex)

        if (query.isEmpty()) return base + fragment

        val kept = query.split('&').filter { part ->
            if (part.isEmpty()) return@filter false
            val key = part.substringBefore('=')
            !isTrackingParam(key)
        }

        return if (kept.isEmpty()) {
            base + fragment
        } else {
            "$base?${kept.joinToString("&")}$fragment"
        }
    }

    fun hasTrackingParams(rawUrl: String): Boolean = clean(rawUrl) != rawUrl.trim()
}
