package com.koda.dev.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SshKeyGeneratorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun generateKeyPair_producesValidOpenSshOrRsaFormatAndSha256Fingerprint() {
        val pair = SshKeyGenerator.generateKeyPair(comment = "test@koda.dev")

        assertTrue(
            "Expected ssh-ed25519 or ssh-rsa prefix, got: ${pair.info.publicKey}",
            pair.info.publicKey.startsWith("ssh-ed25519 ") || pair.info.publicKey.startsWith("ssh-rsa ")
        )
        assertTrue(pair.info.publicKey.endsWith(" test@koda.dev"))
        assertTrue(pair.info.fingerprint.startsWith("SHA256:"))
        assertEquals("test@koda.dev", pair.info.comment)
        assertTrue(pair.info.algorithm in listOf("Ed25519", "RSA-4096"))
        assertTrue(pair.privateKeyPem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertTrue(pair.privateKeyPem.trimEnd().endsWith("-----END OPENSSH PRIVATE KEY-----"))
    }

    @Test
    fun generateRsa4096_producesOpenSshKeyAcceptedBySshKeygenWhenAvailable() {
        val rsa = SshKeyGenerator.generateRsa4096(comment = "rsa@koda.dev")
        assertEquals("RSA-4096", rsa.info.algorithm)
        assertTrue(rsa.info.publicKey.startsWith("ssh-rsa "))
        assertTrue(rsa.info.fingerprint.startsWith("SHA256:"))
        assertTrue(rsa.privateKeyPem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertTrue(rsa.privateKeyPem.trimEnd().endsWith("-----END OPENSSH PRIVATE KEY-----"))
        assertSshKeygenValidIfInstalled(rsa)
    }

    @Test
    fun generateKeyPair_publicAndPrivateKeysMatchSshKeygenWhenInstalled() {
        val pair = SshKeyGenerator.generateKeyPair(comment = "verify@koda.dev")
        assertSshKeygenValidIfInstalled(pair)
    }

    private fun assertSshKeygenValidIfInstalled(pair: GeneratedSshKeyPair) {
        val sshKeygen = File("/usr/bin/ssh-keygen")
        if (!sshKeygen.exists()) return

        val priv = tempFolder.newFile("id_test")
        val pub = tempFolder.newFile("id_test.pub")
        priv.writeText(pair.privateKeyPem)
        pub.writeText(pair.info.publicKey + "\n")
        priv.setExecutable(false, false)
        priv.setWritable(false, false)
        priv.setWritable(true, true)
        priv.setReadable(false, false)
        priv.setReadable(true, true)

        val pubProcess = ProcessBuilder(sshKeygen.absolutePath, "-l", "-f", pub.absolutePath)
            .redirectErrorStream(true)
            .start()
        val pubOut = pubProcess.inputStream.bufferedReader().readText().trim()
        assertEquals("ssh-keygen -l failed on public key: $pubOut", 0, pubProcess.waitFor())
        assertTrue("Expected fingerprint ${pair.info.fingerprint} in $pubOut", pubOut.contains(pair.info.fingerprint))

        val deriveProcess = ProcessBuilder(sshKeygen.absolutePath, "-y", "-f", priv.absolutePath)
            .redirectErrorStream(true)
            .start()
        val derived = deriveProcess.inputStream.bufferedReader().readText().trim()
        assertEquals("ssh-keygen -y failed on private key: $derived", 0, deriveProcess.waitFor())
        val expectedKeyBody = pair.info.publicKey.split(" ").take(2).joinToString(" ")
        val derivedKeyBody = derived.split(" ").take(2).joinToString(" ")
        assertEquals(expectedKeyBody, derivedKeyBody)
    }
}
