package com.koda.dev.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class GitHostPreset(val displayName: String, val host: String) {
    GITHUB("GitHub", "github.com"),
    GITLAB("GitLab", "gitlab.com"),
    BITBUCKET("Bitbucket", "bitbucket.org"),
    CUSTOM("Custom", "")
}

@Serializable
data class GitGlobalConfig(
    val userName: String = "",
    val userEmail: String = "",
    val defaultBranch: String = "main",
    val pullRebase: Boolean = true
)

@Serializable
data class GitHostCredentialMeta(
    val host: String,
    val username: String
)

data class GitCredentialEntry(
    val host: String,
    val username: String,
    val token: String
)

@Serializable
data class GitSshKeyInfo(
    val algorithm: String = "",
    val publicKey: String = "",
    val comment: String = "",
    val fingerprint: String = "",
    val createdAtMs: Long = 0L
)

data class GitRepoStatus(
    val projectId: String,
    val projectName: String,
    val projectPath: String,
    val isGitRepo: Boolean,
    val currentBranch: String = "",
    val originUrl: String = "",
    val localUserName: String = "",
    val localUserEmail: String = ""
)
