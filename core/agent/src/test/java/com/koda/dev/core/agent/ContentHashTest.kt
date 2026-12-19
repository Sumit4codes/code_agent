package com.koda.dev.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentHashTest {

    @Test
    fun `sha256Hex returns known hash for empty string`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ContentHash.sha256Hex("")
        )
    }

    @Test
    fun `sha256Hex returns known hash for abc`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ContentHash.sha256Hex("abc")
        )
    }

    @Test
    fun `sha256Hex returns null for null input`() {
        assertNull(ContentHash.sha256Hex(null))
    }

    @Test
    fun `sha256Hex hashes are case sensitive`() {
        assertNotEquals(ContentHash.sha256Hex("abc"), ContentHash.sha256Hex("ABC"))
        assertNotEquals(ContentHash.sha256Hex("Abc"), ContentHash.sha256Hex("abc"))
    }

    @Test
    fun `sha256Hex returns 64-char lowercase hex`() {
        val samples = listOf("", "abc", "val a = 1", "héllo\nwörld", "x".repeat(10_000))
        for (sample in samples) {
            val hash = ContentHash.sha256Hex(sample)
            assertTrue("hash must be non-null for non-null input", hash != null)
            assertEquals(64, hash!!.length)
            assertTrue("hash must be lowercase hex: $hash", hash.matches(Regex("[0-9a-f]{64}")))
        }
    }
}
