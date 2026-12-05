package com.koda.dev.core.terminal

import java.io.File

internal object TarExtractionSafety {
    fun isWithinExtractionRoot(rootCanonical: String, destFile: File): Boolean {
        val destCanonical = try {
            destFile.canonicalPath
        } catch (_: Exception) {
            return false
        }
        return destCanonical == rootCanonical || destCanonical.startsWith(rootCanonical + File.separator)
    }

    fun isSafeSymlinkTarget(rootCanonical: String, linkFile: File, linkTarget: String): Boolean {
        if (linkTarget.isBlank()) return false
        // Absolute symlink targets inside a Linux rootfs (e.g. /bin/busybox) resolve inside PRoot,
        // while subsequent regular-file writes still enforce canonical host containment.
        if (linkTarget.startsWith("/")) return true
        val parentDir = linkFile.parentFile ?: return false
        return isWithinExtractionRoot(rootCanonical, File(parentDir, linkTarget))
    }
}
