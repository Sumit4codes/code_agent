package com.koda.dev.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SkillScope {
    PROJECT,
    GLOBAL
}

@Serializable
data class InstalledSkill(
    val slug: String,
    val name: String,
    val description: String,
    val scope: SkillScope,
    val relativePath: String,
    val companionFiles: List<String> = emptyList(),
    val hasScripts: Boolean = false,
    val source: String? = null,
    val skillPath: String? = null,
    val computedHash: String? = null,
    val isEnabled: Boolean = true
)

data class RemoteSkillCandidate(
    val slug: String,
    val name: String,
    val description: String,
    val skillMdPath: String,
    val directoryPath: String,
    val files: List<String>,
    val hasScripts: Boolean,
    val rawSkillMdPreview: String
)

data class GitHubRepoSearchResult(
    val fullName: String,
    val owner: String,
    val repo: String,
    val description: String,
    val stars: Int,
    val defaultBranch: String,
    val htmlUrl: String
)

data class CuratedSkillEntry(
    val slug: String,
    val title: String,
    val description: String,
    val source: String,
    val skillPathHint: String? = null,
    val category: String
)

data class GitHubSkillSource(
    val owner: String,
    val repo: String,
    val ref: String? = null,
    val subPath: String? = null,
    val rawInput: String
)

@Serializable
data class SkillsLockFile(
    val version: Int = 1,
    val skills: Map<String, SkillsLockEntry> = emptyMap()
)

@Serializable
data class SkillsLockEntry(
    val source: String,
    val sourceType: String = "github",
    val skillPath: String,
    val computedHash: String
)

data class SkillManagerUiState(
    val scope: SkillScope = SkillScope.PROJECT,
    val installedSkills: List<InstalledSkill> = emptyList(),
    val curatedSkills: List<CuratedSkillEntry> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<GitHubRepoSearchResult> = emptyList(),
    val isSearchingRepos: Boolean = false,
    val activeSourceInput: String = "",
    val resolvedSource: GitHubSkillSource? = null,
    val discoveredCandidates: List<RemoteSkillCandidate> = emptyList(),
    val selectedCandidateSlugs: Set<String> = emptySet(),
    val isDiscoveringSkills: Boolean = false,
    val isInstalling: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false
)
