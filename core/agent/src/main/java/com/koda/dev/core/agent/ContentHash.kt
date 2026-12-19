package com.koda.dev.core.agent

import java.security.MessageDigest

/**
 * SHA-256 content hashes for pending changes (F-06).
 *
 * Hashes are computed over the UTF-8 bytes of the content string and rendered as
 * lowercase hex (64 characters). Null content maps to null so CREATE changes have no
 * original hash and DELETE changes have no proposed hash.
 */
object ContentHash {

    fun sha256Hex(content: String?): String? {
        if (content == null) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(content.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }
}
