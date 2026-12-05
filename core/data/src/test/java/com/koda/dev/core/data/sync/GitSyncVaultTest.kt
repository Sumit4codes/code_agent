package com.koda.dev.core.data.sync

import com.koda.dev.core.data.DefaultGitConfigPreferencesRepository
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitSshKeyInfo
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GitSyncVaultTest {

    @Test
    fun encryptAndDecrypt_preservesGitConfigCredentialsAndSshKey() {
        val vault = SyncVault(
            version = 2,
            items = emptyList(),
            gitConfig = GitGlobalConfig(
                userName = "Koda Dev",
                userEmail = "koda@example.com",
                defaultBranch = "main",
                pullRebase = true
            ),
            gitCredentials = listOf(
                SyncGitCredentialItem(
                    host = "github.com",
                    username = "koda-user",
                    token = "ghp_test123"
                )
            ),
            gitSshKeyInfo = GitSshKeyInfo(
                algorithm = "Ed25519",
                publicKey = "ssh-ed25519 AAAA... koda@example.com",
                comment = "koda@example.com",
                fingerprint = "SHA256:abcdef",
                createdAtMs = 1700000000000L
            ),
            gitSshPrivateKey = "-----BEGIN OPENSSH PRIVATE KEY-----\ntest\n-----END OPENSSH PRIVATE KEY-----\n"
        )

        val passphrase = "strong-vault-passphrase"
        val encrypted = VaultCrypto.encryptVault(vault, passphrase)
        val restored = VaultCrypto.decryptVault(encrypted, passphrase)

        assertEquals(vault.gitConfig, restored.gitConfig)
        assertEquals(1, restored.gitCredentials.size)
        assertEquals("github.com", restored.gitCredentials.first().host)
        assertEquals("ghp_test123", restored.gitCredentials.first().token)
        assertNotNull(restored.gitSshKeyInfo)
        assertEquals("Ed25519", restored.gitSshKeyInfo?.algorithm)
        assertEquals(vault.gitSshPrivateKey, restored.gitSshPrivateKey)
    }

    @Test
    fun decryptOldVaultWithoutGitFields_defaultsCleanly() {
        val legacyJson = """{"version":1,"items":[]}"""
        val decodedLegacy = Json { ignoreUnknownKeys = true }.decodeFromString(SyncVault.serializer(), legacyJson)
        assertNull(decodedLegacy.gitConfig)
        assertEquals(0, decodedLegacy.gitCredentials.size)
        assertNull(decodedLegacy.gitSshKeyInfo)
        assertNull(decodedLegacy.gitSshPrivateKey)

        val restored = VaultCrypto.decryptVault(
            VaultCrypto.encryptVault(
                SyncVault(version = 1, items = emptyList()),
                "legacy-pass"
            ),
            "legacy-pass"
        )
        assertNull(restored.gitConfig)
        assertEquals(0, restored.gitCredentials.size)
        assertNull(restored.gitSshKeyInfo)
        assertNull(restored.gitSshPrivateKey)
    }

    @Test
    fun normalizeHost_stripsUppercaseSchemesAndUserInfo() {
        assertEquals(
            "github.com",
            DefaultGitConfigPreferencesRepository.normalizeHost("HTTPS://User@GitHub.COM/org/repo")
        )
        assertEquals(
            "git.corp.local",
            DefaultGitConfigPreferencesRepository.normalizeHost("SSH://alice@git.corp.local/team")
        )
    }
}
