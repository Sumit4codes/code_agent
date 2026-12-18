package com.koda.dev.core.terminal

import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal object TarExtractionSafety {

    /**
     * Hard cap on the number of tar entries extracted from a single rootfs archive.
     * ubuntu-base 24.04 ships ~3,400 entries and alpine-minirootfs ~1,200, so this is
     * generous; anything above it is a decompression bomb, not a distribution.
     */
    const val MAX_ENTRY_COUNT = 100_000

    /**
     * Hard cap on cumulative decompressed bytes written during a single extraction.
     * ubuntu-base is ~100 MB uncompressed; 2 GB leaves ample headroom while ensuring a
     * bomb cannot fill the device disk before [MAX_ENTRY_COUNT] alone would trip.
     */
    const val MAX_TOTAL_DECOMPRESSED_BYTES = 2L * 1024 * 1024 * 1024

    /**
     * First path segments of absolute symlink targets that point into HOST-visible
     * filesystems. A rootfs tarball entry such as `bin/evil -> /data/user/0/<pkg>/files`
     * would, if honored, create a symlink inside the extracted rootfs that later tooling
     * (or a guest process) could use to reach app-private data or shared storage.
     *
     * Matching is SEGMENT-BOUNDARY based: "/data" and "/data/..." are blocked, but
     * "/database" is not (its first segment is "database", not "data").
     *
     * Note: writes THROUGH such symlinks are already blocked by the per-entry canonical
     * containment check in extractTarGz; this list is defense-in-depth and keeps the
     * guard contract honest about what absolute targets may exist inside a rootfs.
     */
    private val HOST_MOUNT_PREFIXES = setOf(
        "data", "sdcard", "storage", "mnt", "proc", "sys", "dev",
        "system", "vendor", "product", "apex", "odm", "acct"
    )

    fun isWithinExtractionRoot(rootCanonical: String, destFile: File): Boolean {
        val destCanonical = try {
            destFile.canonicalPath
        } catch (_: Exception) {
            return false
        }
        return destCanonical == rootCanonical || destCanonical.startsWith(rootCanonical + File.separator)
    }

    /**
     * Validates a tar symlink target before it is created inside the extracted rootfs.
     *
     * Relative targets must stay contained within [rootCanonical]. Absolute targets are
     * allowed only when they cannot address host-visible paths: rootfs-internal paths
     * (/bin, /usr, /etc, /var, /sbin, /lib, /opt, /root, /home, /tmp, /run, ...) resolve
     * inside PRoot, while targets whose first segment matches a host mount prefix
     * (data, sdcard, storage, mnt, proc, sys, dev, system, vendor, product, apex, odm,
     * acct) are rejected.
     */
    fun isSafeSymlinkTarget(rootCanonical: String, linkFile: File, linkTarget: String): Boolean {
        if (linkTarget.isBlank()) return false
        if (linkTarget.startsWith("/")) {
            // Absolute symlink: reject when the first path segment is a host mount prefix
            // (segment-boundary match, so "/database" is not blocked by "/data").
            val firstSegment = linkTarget.trimStart('/').substringBefore('/')
            return firstSegment !in HOST_MOUNT_PREFIXES
        }
        val parentDir = linkFile.parentFile ?: return false
        return isWithinExtractionRoot(rootCanonical, File(parentDir, linkTarget))
    }

    /**
     * Copies at most [limitBytes] bytes from [input] into [output], returning the number
     * of bytes actually copied. Callers pass their remaining budget (+1) so a copied size
     * exceeding the budget proves the cumulative decompression cap was breached mid-entry.
     */
    fun copyBounded(input: InputStream, output: OutputStream, limitBytes: Long): Long {
        val buffer = ByteArray(16 * 1024)
        var remaining = limitBytes
        var total = 0L
        while (remaining > 0) {
            val chunk = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, chunk)
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
            remaining -= read
        }
        return total
    }
}
