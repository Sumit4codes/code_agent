package com.koda.dev.core.ui.skills

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.koda.dev.core.model.CuratedSkillEntry
import com.koda.dev.core.model.GitHubRepoSearchResult
import com.koda.dev.core.model.InstalledSkill
import com.koda.dev.core.model.RemoteSkillCandidate
import com.koda.dev.core.model.SkillManagerUiState
import com.koda.dev.core.model.SkillScope
import com.koda.dev.core.ui.glass.GlassDesign
import com.koda.dev.core.ui.glass.springPressClickable

@Composable
fun SkillManagerDialog(
    state: SkillManagerUiState,
    onDismiss: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchGitHubRepos: () -> Unit,
    onSelectSearchResultRepo: (GitHubRepoSearchResult) -> Unit,
    onSourceInputChange: (String) -> Unit,
    onDiscoverFromSource: () -> Unit,
    onSelectCuratedSkill: (CuratedSkillEntry) -> Unit,
    onToggleCandidateSelection: (String) -> Unit,
    onInstallSelected: () -> Unit,
    onClearDiscovered: () -> Unit,
    onToggleInstalledSkill: (String, Boolean) -> Unit,
    onUpdateInstalledSkill: (InstalledSkill) -> Unit,
    onRemoveInstalledSkill: (String) -> Unit,
    onReadSkillPreview: (InstalledSkill) -> String? = { null }
) {
    val isProject = state.scope == SkillScope.PROJECT
    val title = if (isProject) "Workspace Skills" else "Global Skills"
    val subtitle = if (isProject) {
        "Installed in .agents/skills/ for this project"
    } else {
        "Shared across all projects (overridden by project skills)"
    }

    var previewSkillTitle by remember { mutableStateOf<String?>(null) }
    var previewSkillBody by remember { mutableStateOf<String?>(null) }
    var previewFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var previewHasScripts by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .shadow(24.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .background(GlassDesign.liquidGlassBackground())
                .border(
                    1.dp,
                    GlassDesign.liquidGlassBorder(topSpecularAlpha = 0.65f, dispersionAlpha = 0.30f),
                    RoundedCornerShape(24.dp)
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1F6FEB).copy(alpha = 0.18f))
                                .border(0.75.dp, Color(0xFF388BFD).copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = Color(0xFF79C0FF),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFFF0F6FC),
                                maxLines = 1
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8B949E),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(GlassDesign.microGlassBackground(topAlpha = 0.16f, bottomAlpha = 0.06f))
                            .border(0.75.dp, GlassDesign.microGlassBorder(topAlpha = 0.30f, bottomAlpha = 0.08f), CircleShape)
                            .springPressClickable { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color(0xFFC9D1D9),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                SkillManagerContent(
                    state = state,
                    onSearchQueryChange = onSearchQueryChange,
                    onSearchGitHubRepos = onSearchGitHubRepos,
                    onSelectSearchResultRepo = onSelectSearchResultRepo,
                    onSourceInputChange = onSourceInputChange,
                    onDiscoverFromSource = onDiscoverFromSource,
                    onSelectCuratedSkill = onSelectCuratedSkill,
                    onToggleCandidateSelection = onToggleCandidateSelection,
                    onInstallSelected = onInstallSelected,
                    onClearDiscovered = onClearDiscovered,
                    onToggleInstalledSkill = onToggleInstalledSkill,
                    onUpdateInstalledSkill = onUpdateInstalledSkill,
                    onRemoveInstalledSkill = onRemoveInstalledSkill,
                    onPreviewCandidate = { cand ->
                        previewSkillTitle = cand.name
                        previewSkillBody = cand.rawSkillMdPreview
                        previewFiles = cand.files
                        previewHasScripts = cand.hasScripts
                    },
                    onPreviewInstalled = { skill ->
                        previewSkillTitle = skill.name
                        previewSkillBody = onReadSkillPreview(skill) ?: skill.description
                        previewFiles = listOf("SKILL.md") + skill.companionFiles
                        previewHasScripts = skill.hasScripts
                    }
                )
            }
        }
    }

    val pTitle = previewSkillTitle
    val pBody = previewSkillBody
    if (pTitle != null && pBody != null) {
        SkillMarkdownPreviewDialog(
            title = pTitle,
            files = previewFiles,
            hasScripts = previewHasScripts,
            markdown = pBody,
            onDismiss = {
                previewSkillTitle = null
                previewSkillBody = null
            }
        )
    }
}

@Composable
fun SkillManagerContent(
    state: SkillManagerUiState,
    onSearchQueryChange: (String) -> Unit,
    onSearchGitHubRepos: () -> Unit,
    onSelectSearchResultRepo: (GitHubRepoSearchResult) -> Unit,
    onSourceInputChange: (String) -> Unit,
    onDiscoverFromSource: () -> Unit,
    onSelectCuratedSkill: (CuratedSkillEntry) -> Unit,
    onToggleCandidateSelection: (String) -> Unit,
    onInstallSelected: () -> Unit,
    onClearDiscovered: () -> Unit,
    onToggleInstalledSkill: (String, Boolean) -> Unit,
    onUpdateInstalledSkill: (InstalledSkill) -> Unit,
    onRemoveInstalledSkill: (String) -> Unit,
    onPreviewCandidate: (RemoteSkillCandidate) -> Unit,
    onPreviewInstalled: (InstalledSkill) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(if (state.installedSkills.isEmpty()) 1 else 0) }
    val isBusy = state.isSearchingRepos || state.isDiscoveringSkills || state.isInstalling

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Segmented tabs: Installed | Discover & Install
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF0D1117).copy(alpha = 0.72f))
                .border(0.75.dp, Color(0xFF30363D), RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "Installed (${state.installedSkills.size})" to Icons.Default.CheckCircleOutline,
                "Discover & Install" to Icons.Default.Explore
            ).forEachIndexed { idx, (label, icon) ->
                val selected = selectedTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) Color(0xFF1F6FEB).copy(alpha = 0.25f) else Color.Transparent)
                        .border(
                            width = if (selected) 0.75.dp else 0.dp,
                            color = if (selected) Color(0xFF58A6FF).copy(alpha = 0.65f) else Color.Transparent,
                            shape = RoundedCornerShape(9.dp)
                        )
                        .springPressClickable { selectedTab = idx }
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (selected) Color(0xFF79C0FF) else Color(0xFF8B949E),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (selected) Color(0xFFF0F6FC) else Color(0xFF8B949E),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (isBusy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = Color(0xFF58A6FF),
                trackColor = Color(0xFF30363D)
            )
        }

        state.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (state.isError) Color(0xFFF85149).copy(alpha = 0.14f)
                        else Color(0xFF238636).copy(alpha = 0.16f)
                    )
                    .border(
                        0.75.dp,
                        if (state.isError) Color(0xFFF85149).copy(alpha = 0.45f)
                        else Color(0xFF3FB950).copy(alpha = 0.45f),
                        RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isError) Color(0xFFFF7B72) else Color(0xFF7EE787)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (selectedTab == 0) {
                InstalledSkillsTab(
                    skills = state.installedSkills,
                    isBusy = isBusy,
                    onToggle = onToggleInstalledSkill,
                    onPreview = onPreviewInstalled,
                    onUpdate = onUpdateInstalledSkill,
                    onRemove = onRemoveInstalledSkill,
                    onJumpToDiscover = { selectedTab = 1 }
                )
            } else {
                DiscoverSkillsTab(
                    state = state,
                    isBusy = isBusy,
                    onSearchQueryChange = onSearchQueryChange,
                    onSearchGitHubRepos = onSearchGitHubRepos,
                    onSelectSearchResultRepo = onSelectSearchResultRepo,
                    onSourceInputChange = onSourceInputChange,
                    onDiscoverFromSource = onDiscoverFromSource,
                    onSelectCuratedSkill = onSelectCuratedSkill,
                    onToggleCandidateSelection = onToggleCandidateSelection,
                    onInstallSelected = onInstallSelected,
                    onClearDiscovered = onClearDiscovered,
                    onPreviewCandidate = onPreviewCandidate
                )
            }
        }
    }
}

@Composable
private fun InstalledSkillsTab(
    skills: List<InstalledSkill>,
    isBusy: Boolean,
    onToggle: (String, Boolean) -> Unit,
    onPreview: (InstalledSkill) -> Unit,
    onUpdate: (InstalledSkill) -> Unit,
    onRemove: (String) -> Unit,
    onJumpToDiscover: () -> Unit
) {
    if (skills.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0D1117).copy(alpha = 0.55f),
            border = BorderStroke(0.75.dp, Color(0xFF30363D))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ExtensionOff,
                    contentDescription = null,
                    tint = Color(0xFF8B949E),
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "No Skills Installed Yet",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFFF0F6FC)
                )
                Text(
                    text = "Browse pre-listed skills or search GitHub repositories to equip your coding agent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF8B949E)
                )
                Button(
                    onClick = onJumpToDiscover,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1F6FEB),
                        contentColor = Color.White
                    )
                ) {
                    Text("Discover Skills")
                }
            }
        }
        return
    }

    skills.forEach { skill ->
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0D1117).copy(alpha = 0.62f),
            border = BorderStroke(0.75.dp, Color(0xFF30363D))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = skill.name,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xFFF0F6FC),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = skill.source ?: "local",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = Color(0xFF79C0FF),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (skill.hasScripts) {
                                Text(
                                    text = "· scripts",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFE3B341)
                                )
                            }
                        }
                    }

                    Switch(
                        checked = skill.isEnabled,
                        onCheckedChange = { checked -> onToggle(skill.slug, checked) },
                        enabled = !isBusy,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF238636),
                            uncheckedThumbColor = Color(0xFF8B949E),
                            uncheckedTrackColor = Color(0xFF21262D)
                        )
                    )
                }

                Text(
                    text = skill.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFC9D1D9),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onPreview(skill) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Inspect", style = MaterialTheme.typography.labelSmall)
                    }
                    if (!skill.source.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onUpdate(skill) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Update", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = { onRemove(skill.slug) },
                        enabled = !isBusy,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Remove ${skill.name}",
                            tint = Color(0xFFF85149),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverSkillsTab(
    state: SkillManagerUiState,
    isBusy: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onSearchGitHubRepos: () -> Unit,
    onSelectSearchResultRepo: (GitHubRepoSearchResult) -> Unit,
    onSourceInputChange: (String) -> Unit,
    onDiscoverFromSource: () -> Unit,
    onSelectCuratedSkill: (CuratedSkillEntry) -> Unit,
    onToggleCandidateSelection: (String) -> Unit,
    onInstallSelected: () -> Unit,
    onClearDiscovered: () -> Unit,
    onPreviewCandidate: (RemoteSkillCandidate) -> Unit
) {
    // 1. Direct GitHub URL / owner/repo paste
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0D1117).copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, Color(0xFF30363D))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Install from GitHub URL or Shorthand",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFFF0F6FC)
            )
            OutlinedTextField(
                value = state.activeSourceInput,
                onValueChange = onSourceInputChange,
                label = { Text("owner/repo, URL, or npx skills add ...") },
                placeholder = { Text("emilkowalski/skills or https://github.com/...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = darkSkillFieldColors()
            )
            Button(
                onClick = onDiscoverFromSource,
                enabled = !isBusy && state.activeSourceInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1F6FEB),
                    contentColor = Color.White
                )
            ) {
                Icon(Icons.Default.DownloadForOffline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Fetch Skills from Repo", maxLines = 1, softWrap = false)
            }
        }
    }

    // Discovered skill candidates picker (when a repo was inspected)
    val resolvedSource = state.resolvedSource
    if (state.discoveredCandidates.isNotEmpty() && resolvedSource != null) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0D1117).copy(alpha = 0.72f),
            border = BorderStroke(0.75.dp, Color(0xFF388BFD).copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${resolvedSource.owner}/${resolvedSource.repo} (${state.discoveredCandidates.size})",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFF79C0FF),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = onClearDiscovered) {
                        Text("Clear", color = Color(0xFF8B949E))
                    }
                }

                state.discoveredCandidates.forEach { cand ->
                    val checked = cand.slug in state.selectedCandidateSlugs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF161B22).copy(alpha = 0.8f))
                            .clickable { onToggleCandidateSelection(cand.slug) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggleCandidateSelection(cand.slug) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = cand.name,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFFF0F6FC),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (cand.hasScripts) {
                                    Text(
                                        text = "⚠ scripts",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFE3B341)
                                    )
                                }
                            }
                            Text(
                                text = cand.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8B949E),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${cand.files.size} file(s) · ${cand.skillMdPath}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = Color(0xFF6E7681),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { onPreviewCandidate(cand) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Visibility,
                                contentDescription = "Preview ${cand.name}",
                                tint = Color(0xFF79C0FF),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Button(
                    onClick = onInstallSelected,
                    enabled = !isBusy && state.selectedCandidateSlugs.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF238636),
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Install Selected (${state.selectedCandidateSlugs.size})", maxLines = 1, softWrap = false)
                }
            }
        }
    }

    // 2. Live GitHub Repository Search
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0D1117).copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, Color(0xFF30363D))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Search GitHub Skill Repositories",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFFF0F6FC)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text("e.g. compose, testing, security") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = darkSkillFieldColors()
                )
                Button(
                    onClick = onSearchGitHubRepos,
                    enabled = !isBusy && state.searchQuery.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1F6FEB),
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Search", modifier = Modifier.size(18.dp))
                }
            }

            state.searchResults.forEach { repo ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF161B22).copy(alpha = 0.85f),
                    border = BorderStroke(0.75.dp, Color(0xFF30363D)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isBusy) { onSelectSearchResultRepo(repo) }
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = repo.fullName,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = Color(0xFF79C0FF),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "★ ${repo.stars}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFE3B341)
                            )
                        }
                        if (repo.description.isNotBlank()) {
                            Text(
                                text = repo.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8B949E),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    // 3. Pre-listed Curated Skills
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember(state.curatedSkills) {
        listOf("All") + state.curatedSkills.map { it.category }.distinct()
    }
    val filteredCurated = remember(state.curatedSkills, selectedCategory) {
        if (selectedCategory == "All") state.curatedSkills
        else state.curatedSkills.filter { it.category == selectedCategory }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0D1117).copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, Color(0xFF30363D))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Pre-Listed Popular Skills",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFFF0F6FC)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat, maxLines = 1, softWrap = false) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF1F6FEB).copy(alpha = 0.28f),
                            selectedLabelColor = Color(0xFF79C0FF),
                            containerColor = Color(0xFF161B22),
                            labelColor = Color(0xFFC9D1D9)
                        )
                    )
                }
            }

            filteredCurated.forEach { entry ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF161B22).copy(alpha = 0.8f),
                    border = BorderStroke(0.75.dp, Color(0xFF30363D))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFFF0F6FC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8B949E),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${entry.source} · ${entry.category}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = Color(0xFF6E7681),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { onSelectCuratedSkill(entry) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Inspect", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillMarkdownPreviewDialog(
    title: String,
    files: List<String>,
    hasScripts: Boolean,
    markdown: String,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF0D1117))
                .border(1.dp, Color(0xFF30363D), RoundedCornerShape(20.dp))
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color(0xFFF0F6FC),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFFC9D1D9))
                    }
                }

                if (hasScripts) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFD29922).copy(alpha = 0.14f))
                            .border(0.75.dp, Color(0xFFD29922).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "This skill includes executable script files. Review SKILL.md and scripts before allowing the agent to run commands.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE3B341)
                        )
                    }
                }

                Text(
                    text = "Files (${files.size}): ${files.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = Color(0xFF8B949E),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF010409))
                        .border(0.75.dp, Color(0xFF21262D), RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Text(
                        text = markdown,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = Color(0xFFC9D1D9)
                    )
                }
            }
        }
    }
}

@Composable
private fun darkSkillFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Color(0xFF58A6FF),
    unfocusedBorderColor = Color(0xFF30363D),
    focusedContainerColor = Color(0xFF0D1117).copy(alpha = 0.90f),
    unfocusedContainerColor = Color(0xFF0D1117).copy(alpha = 0.75f),
    focusedTextColor = Color(0xFFF0F6FC),
    unfocusedTextColor = Color(0xFFF0F6FC),
    focusedLabelColor = Color(0xFF58A6FF),
    unfocusedLabelColor = Color(0xFF8B949E),
    focusedPlaceholderColor = Color(0xFF6E7681),
    unfocusedPlaceholderColor = Color(0xFF6E7681)
)
