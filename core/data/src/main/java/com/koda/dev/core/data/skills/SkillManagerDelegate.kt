package com.koda.dev.core.data.skills

import com.koda.dev.core.model.CuratedSkillEntry
import com.koda.dev.core.model.GitHubRepoSearchResult
import com.koda.dev.core.model.InstalledSkill
import com.koda.dev.core.model.SkillManagerUiState
import com.koda.dev.core.model.SkillScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class SkillManagerDelegate(
    private val scope: SkillScope,
    private val installer: GitHubSkillInstaller,
    private val discovery: WorkspaceSkillDiscovery,
    private val coroutineScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val projectDirProvider: () -> File?
) {
    private val _state = MutableStateFlow(
        SkillManagerUiState(
            scope = scope,
            curatedSkills = CuratedSkillsCatalog.entries
        )
    )
    val state: StateFlow<SkillManagerUiState> = _state.asStateFlow()

    fun refreshInstalled() {
        coroutineScope.launch(ioDispatcher) {
            val installed = runCatching {
                discovery.listInstalledSkills(scope, projectDirProvider())
            }.getOrDefault(emptyList())
            _state.update { it.copy(installedSkills = installed) }
        }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun updateSourceInput(input: String) {
        _state.update { it.copy(activeSourceInput = input) }
    }

    fun clearMessage() {
        _state.update { it.copy(statusMessage = null, isError = false) }
    }

    fun searchGitHubRepos(queryOverride: String? = null) {
        val query = (queryOverride ?: _state.value.searchQuery).trim()
        if (query.isEmpty()) {
            _state.update {
                it.copy(statusMessage = "Enter keywords to search GitHub repositories", isError = true)
            }
            return
        }
        if (_state.value.isSearchingRepos) return
        coroutineScope.launch(ioDispatcher) {
            _state.update {
                it.copy(
                    searchQuery = query,
                    isSearchingRepos = true,
                    statusMessage = null,
                    isError = false
                )
            }
            val res = installer.searchGitHubRepositories(query)
            res.fold(
                onSuccess = { repos ->
                    _state.update {
                        it.copy(
                            isSearchingRepos = false,
                            searchResults = repos,
                            statusMessage = if (repos.isEmpty()) "No matching GitHub repositories found" else null,
                            isError = false
                        )
                    }
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            isSearchingRepos = false,
                            statusMessage = err.message ?: "GitHub search failed",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    fun openSearchRepo(repo: GitHubRepoSearchResult) {
        discoverFromSource(repo.fullName)
    }

    fun selectCuratedSkill(entry: CuratedSkillEntry) {
        val sourceStr = if (!entry.skillPathHint.isNullOrBlank()) {
            "${entry.source}@${entry.skillPathHint}"
        } else {
            entry.source
        }
        discoverFromSource(sourceStr)
    }

    fun discoverFromSource(rawInputOverride: String? = null) {
        val raw = (rawInputOverride ?: _state.value.activeSourceInput).trim()
        val parsed = GitHubSkillSourceParser.parse(raw).getOrElse { err ->
            _state.update {
                it.copy(statusMessage = err.message ?: "Invalid GitHub source", isError = true)
            }
            return
        }
        if (_state.value.isDiscoveringSkills) return
        coroutineScope.launch(ioDispatcher) {
            _state.update {
                it.copy(
                    activeSourceInput = raw,
                    isDiscoveringSkills = true,
                    discoveredCandidates = emptyList(),
                    selectedCandidateSlugs = emptySet(),
                    resolvedSource = null,
                    statusMessage = null,
                    isError = false
                )
            }
            val result = installer.discoverSkills(parsed)
            result.fold(
                onSuccess = { pack ->
                    val autoSelected = if (pack.candidates.size == 1 || !pack.resolvedSource.subPath.isNullOrBlank()) {
                        pack.candidates.map { it.slug }.toSet()
                    } else {
                        emptySet()
                    }
                    _state.update {
                        it.copy(
                            isDiscoveringSkills = false,
                            resolvedSource = pack.resolvedSource,
                            discoveredCandidates = pack.candidates,
                            selectedCandidateSlugs = autoSelected
                        )
                    }
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            isDiscoveringSkills = false,
                            statusMessage = err.message ?: "Failed to inspect skills in repository",
                            isError = true
                        )
                    }
                }
            )
        }
    }

    fun toggleCandidateSelection(slug: String) {
        _state.update { current ->
            val next = current.selectedCandidateSlugs.toMutableSet()
            if (!next.add(slug)) {
                next.remove(slug)
            }
            current.copy(selectedCandidateSlugs = next)
        }
    }

    fun installSelectedCandidates(onInstalled: () -> Unit = {}) {
        val current = _state.value
        val source = current.resolvedSource ?: return
        val selected = current.discoveredCandidates.filter { it.slug in current.selectedCandidateSlugs }
        if (selected.isEmpty() || current.isInstalling) return

        coroutineScope.launch(ioDispatcher) {
            _state.update { it.copy(isInstalling = true, statusMessage = null, isError = false) }
            val projectDir = projectDirProvider()
            var installedCount = 0
            var firstError: String? = null
            for (candidate in selected) {
                val res = installer.installSkill(scope, projectDir, source, candidate)
                if (res.isSuccess) {
                    installedCount++
                } else if (firstError == null) {
                    firstError = res.exceptionOrNull()?.message
                }
            }
            val refreshed = runCatching {
                discovery.listInstalledSkills(scope, projectDir)
            }.getOrDefault(current.installedSkills)

            _state.update {
                it.copy(
                    isInstalling = false,
                    installedSkills = refreshed,
                    selectedCandidateSlugs = if (firstError == null) emptySet() else it.selectedCandidateSlugs,
                    statusMessage = when {
                        installedCount > 0 && firstError == null ->
                            "Installed $installedCount ${if (installedCount == 1) "skill" else "skills"}"
                        installedCount > 0 ->
                            "Installed $installedCount skill(s), error: $firstError"
                        else ->
                            firstError ?: "Failed to install selected skills"
                    },
                    isError = installedCount == 0
                )
            }
            if (installedCount > 0) {
                onInstalled()
            }
        }
    }

    fun toggleInstalledSkill(slug: String, enabled: Boolean, onChanged: () -> Unit = {}) {
        coroutineScope.launch(ioDispatcher) {
            val projectDir = projectDirProvider()
            discovery.setSkillEnabled(scope, projectDir, slug, enabled)
            val refreshed = runCatching {
                discovery.listInstalledSkills(scope, projectDir)
            }.getOrDefault(_state.value.installedSkills)
            _state.update { it.copy(installedSkills = refreshed) }
            onChanged()
        }
    }

    fun updateInstalledSkill(skill: InstalledSkill, onChanged: () -> Unit = {}) {
        if (_state.value.isInstalling) return
        coroutineScope.launch(ioDispatcher) {
            _state.update { it.copy(isInstalling = true, statusMessage = null, isError = false) }
            val projectDir = projectDirProvider()
            val res = installer.updateSkill(scope, projectDir, skill)
            val refreshed = runCatching {
                discovery.listInstalledSkills(scope, projectDir)
            }.getOrDefault(_state.value.installedSkills)
            _state.update {
                it.copy(
                    isInstalling = false,
                    installedSkills = refreshed,
                    statusMessage = res.fold(
                        onSuccess = { result ->
                            val base = "Updated '${result.installed.name}'"
                            if (result.integrityDrift) "$base (content changed since last install)" else base
                        },
                        onFailure = { it.message ?: "Failed to update '${skill.name}'" }
                    ),
                    isError = res.isFailure
                )
            }
            if (res.isSuccess) onChanged()
        }
    }

    fun removeInstalledSkill(slug: String, onChanged: () -> Unit = {}) {
        coroutineScope.launch(ioDispatcher) {
            val projectDir = projectDirProvider()
            val res = installer.removeSkill(scope, projectDir, slug)
            val refreshed = runCatching {
                discovery.listInstalledSkills(scope, projectDir)
            }.getOrDefault(_state.value.installedSkills)
            _state.update {
                it.copy(
                    installedSkills = refreshed,
                    statusMessage = res.fold(
                        onSuccess = { "Removed skill '$slug'" },
                        onFailure = { it.message ?: "Failed to remove '$slug'" }
                    ),
                    isError = res.isFailure
                )
            }
            if (res.isSuccess) onChanged()
        }
    }

    fun clearDiscovered() {
        _state.update {
            it.copy(
                resolvedSource = null,
                discoveredCandidates = emptyList(),
                selectedCandidateSlugs = emptySet()
            )
        }
    }
}
