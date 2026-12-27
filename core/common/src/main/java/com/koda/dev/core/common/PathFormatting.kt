package com.koda.dev.core.common

/**
 * Middle-ellipsizes long paths so both the root prefix and the trailing directory/file name remain visible.
 */
fun middleEllipsizedPath(path: String, maxChars: Int = 44): String {
    if (maxChars <= 3 || path.length <= maxChars) return path
    val tailChars = maxChars / 2
    val headChars = (maxChars - tailChars - 3).coerceAtLeast(1)
    return path.take(headChars) + "..." + path.takeLast(tailChars)
}

/**
 * Abbreviates primary Android external storage (`/storage/emulated/0`) to `~` and strips `file://`.
 */
fun compactStoragePath(pathOrUri: String): String {
    val rawPath = pathOrUri.removePrefix("file://").trimEnd('/').ifEmpty { "/" }
    return when {
        rawPath == "/storage/emulated/0" -> "~"
        rawPath.startsWith("/storage/emulated/0/") -> "~/${rawPath.removePrefix("/storage/emulated/0/")}"
        else -> rawPath
    }
}
