package com.koda.dev.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class TarExtractionSafetyTest {

    private val rootCanonical = "/data/user/0/dev.koda.app/files/terminal_root/ubuntu"

    @Test
    fun absoluteSymlinksIntoHostMountsAreRejected() {
        val hostTargets = listOf(
            "/data",
            "/data/user/0/dev.koda.app/files",
            "/sdcard",
            "/sdcard/DCIM",
            "/storage/emulated/0",
            "/mnt/sdcard",
            "/proc/self/root",
            "/sys/kernel",
            "/dev/null",
            "/system/bin/sh",
            "/vendor/lib",
            "/product/app",
            "/apex/com.android.runtime/bin",
            "/odm/firmware",
            "/acct"
        )
        for (target in hostTargets) {
            assertFalse(
                "Expected absolute target $target to be blocked",
                TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/link"), target)
            )
        }
    }

    @Test
    fun absoluteSymlinksWithinRootfsAreAllowed() {
        val rootfsTargets = listOf(
            "/bin/busybox",
            "/usr/bin/env",
            "/etc/ssl/certs/ca-certificates.crt",
            "/var/tmp",
            "/sbin/init",
            "/lib/x86_64-linux-gnu/libc.so.6",
            "/opt/tool/bin",
            "/root/.bashrc",
            "/home/user",
            "/tmp/koda",
            "/run/koda"
        )
        for (target in rootfsTargets) {
            assertTrue(
                "Expected rootfs-internal target $target to be allowed",
                TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/link"), target)
            )
        }
    }

    @Test
    fun hostPrefixMatchingIsSegmentBounded() {
        // "/database" must NOT be blocked by the "/data" host prefix (segment boundary)
        assertTrue(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "l"), "/database"))
        assertTrue(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "l"), "/databases/x"))
        assertTrue(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "l"), "/tmpfoo"))
        assertTrue(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "l"), "/sda"))
        // …but the real prefixes at a segment boundary are blocked
        assertFalse(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "l"), "/data/x"))
        assertFalse(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "l"), "/data"))
    }

    @Test
    fun relativeSymlinksMustStayWithinExtractionRoot() {
        assertTrue(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/sh"), "dash"))
        assertTrue(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/sh"), "../usr/bin/dash"))
        assertFalse(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/sh"), "../../etc/passwd"))
        assertFalse(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/sh"), ""))
        assertFalse(TarExtractionSafety.isSafeSymlinkTarget(rootCanonical, File(rootCanonical, "bin/sh"), "   "))
    }

    @Test
    fun copyBoundedNeverWritesMoreThanTheLimit() {
        val payload = ByteArray(100) { 'a'.code.toByte() }

        // Limit below payload size: exactly `limit` bytes copied (caller detects overflow
        // by passing limit = budget + 1).
        val truncated = ByteArrayOutputStream()
        val copiedTruncated = TarExtractionSafety.copyBounded(
            ByteArrayInputStream(payload), truncated, 40L
        )
        assertEquals(40L, copiedTruncated)
        assertEquals(40, truncated.size())

        // Limit above payload size: the whole stream is copied.
        val full = ByteArrayOutputStream()
        val copiedFull = TarExtractionSafety.copyBounded(
            ByteArrayInputStream(payload), full, 250L
        )
        assertEquals(100L, copiedFull)
        assertEquals(100, full.size())

        // Zero limit: nothing read, nothing written.
        val empty = ByteArrayOutputStream()
        assertEquals(0L, TarExtractionSafety.copyBounded(ByteArrayInputStream(payload), empty, 0L))
        assertEquals(0, empty.size())
    }
}