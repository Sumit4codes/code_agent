package com.koda.dev.core.data.sync

import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitSshKeyInfo
import com.koda.dev.core.model.ProviderConfig
import kotlinx.serialization.Serializable

@Serializable
data class SyncVault(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val appVersion: String = "1.1.1",
    val items: List<SyncProviderItem> = emptyList(),
    val gitConfig: GitGlobalConfig? = null,
    val gitCredentials: List<SyncGitCredentialItem> = emptyList(),
    val gitSshKeyInfo: GitSshKeyInfo? = null,
    val gitSshPrivateKey: String? = null
)

@Serializable
data class SyncGitCredentialItem(
    val host: String,
    val username: String,
    val token: String
)

@Serializable
data class SyncProviderItem(
    val config: ProviderConfig,
    val apiKey: String? = null
)

@Serializable
data class EncryptedSyncPayload(
    val version: Int = 1,
    val algorithm: String = "AES-256-GCM",
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = 100_000,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
enum class SyncAccountProvider {
    GITHUB,
    GOOGLE_DRIVE,
    LOCAL_BACKUP,
    NONE
}

@Serializable
data class SyncAccountInfo(
    val provider: SyncAccountProvider = SyncAccountProvider.NONE,
    val username: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val lastSyncedAt: Long? = null,
    val syncTargetId: String? = null
) {
    val isConnected: Boolean get() = provider != SyncAccountProvider.NONE && !username.isNullOrBlank()
}

@Serializable
data class GitHubDeviceCodeResponse(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int = 900,
    val intervalSeconds: Int = 5
)

sealed interface GitHubDevicePollResult {
    data class Success(val accessToken: String) : GitHubDevicePollResult
    data object Pending : GitHubDevicePollResult
    data class SlowDown(val newIntervalSeconds: Int) : GitHubDevicePollResult
    data class Error(val message: String) : GitHubDevicePollResult
}
