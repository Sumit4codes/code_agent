package com.koda.dev.core.common

/**
 * Formats a unix epoch timestamp in milliseconds into a concise relative string
 * (e.g., "Just now", "2m ago", "1h ago"), or an empty string for non-positive timestamps.
 */
fun formatRelativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    if (timestamp <= 0L) return ""
    val diff = maxOf(0L, now - timestamp)
    val minutes = (diff / 1000L) / 60L
    val hours = minutes / 60L
    val days = hours / 24L

    return when {
        minutes < 1L -> "Just now"
        minutes < 60L -> "${minutes}m ago"
        hours < 24L -> "${hours}h ago"
        days < 7L -> "${days}d ago"
        else -> "${days / 7L}w ago"
    }
}
