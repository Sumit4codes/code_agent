package com.koda.dev.core.model

import kotlinx.serialization.Serializable

/**
 * Speech-to-text backend selectable in Settings -> Voice Input.
 */
@Serializable
enum class SttEngine(
    val displayName: String,
    val description: String
) {
    SYSTEM(
        displayName = "Google / Device Built-in",
        description = "Zero download, uses Android on-device speech recognition when available."
    ),
    MOONSHINE_TINY(
        displayName = "Moonshine Tiny Streaming",
        description = "Lightweight offline English model (~35 MB download on demand)."
    )
}
