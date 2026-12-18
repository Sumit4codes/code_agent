package com.koda.dev.core.data.skills

import android.content.Context
import android.content.SharedPreferences
import com.koda.dev.core.model.InstalledSkill
import com.koda.dev.core.model.SkillScope
import com.koda.dev.core.model.SkillsLockFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedSkillContent(
    val skill: InstalledSkill,
    val fileName: String,
    val content: String
)

@Singleton
class WorkspaceSkillDiscovery(
    private val filesRootDir: File,
    private val prefsProvider: () -> SharedPreferences?
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        filesRootDir = context.filesDir,
        prefsProvider = {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    val globalSkillsRootDir: File
        get() = File(filesRootDir, GLOBAL_SKILLS_DIR)

    fun listInstalledSkills(scope: SkillScope, projectDir: File? = null): List<InstalledSkill> {
        return when (scope) {
            SkillScope.GLOBAL -> scanRoot(
                skillsDir = globalSkillsRootDir,
                lockFile = File(globalSkillsRootDir, LOCK_FILENAME),
                scope = SkillScope.GLOBAL,
                pathPrefix = GLOBAL_PATH_PREFIX,
                disabledSlugs = getDisabledSlugs(SkillScope.GLOBAL, null)
            )
            SkillScope.PROJECT -> {
                if (projectDir == null || !projectDir.exists() || !projectDir.isDirectory) {
                    return emptyList()
                }
                val lockFile = File(projectDir, LOCK_FILENAME)
                val disabled = getDisabledSlugs(SkillScope.PROJECT, projectDir.absolutePath)
                val primary = scanRoot(
                    skillsDir = File(projectDir, PROJECT_SKILLS_REL),
                    lockFile = lockFile,
                    scope = SkillScope.PROJECT,
                    pathPrefix = PROJECT_SKILLS_REL,
                    disabledSlugs = disabled
                )
                val claudeFallback = scanRoot(
                    skillsDir = File(projectDir, CLAUDE_SKILLS_REL),
                    lockFile = lockFile,
                    scope = SkillScope.PROJECT,
                    pathPrefix = CLAUDE_SKILLS_REL,
                    disabledSlugs = disabled
                )
                val seen = primary.map { it.slug }.toHashSet()
                (primary + claudeFallback.filterNot { it.slug in seen }).sortedBy { it.name.lowercase() }
            }
        }
    }

    fun getEffectiveEnabledSkills(projectDir: File?): List<InstalledSkill> {
        val projectSkills = listInstalledSkills(SkillScope.PROJECT, projectDir).filter { it.isEnabled }
        val globalSkills = listInstalledSkills(SkillScope.GLOBAL, null).filter { it.isEnabled }
        val projectSlugs = projectSkills.map { it.slug }.toHashSet()
        return (projectSkills + globalSkills.filterNot { it.slug in projectSlugs })
            .sortedBy { it.name.lowercase() }
    }

    fun setSkillEnabled(scope: SkillScope, projectDir: File?, slug: String, enabled: Boolean) {
        val prefs = prefsProvider() ?: return
        val key = disabledKey(scope, projectDir?.absolutePath)
        val current = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (enabled) {
            current.remove(slug)
        } else {
            current.add(slug)
        }
        prefs.edit().putStringSet(key, current).apply()
    }

    fun resolveSkillFile(
        projectDir: File?,
        nameOrSlug: String,
        companionFile: String? = null
    ): ResolvedSkillContent? {
        val query = nameOrSlug.trim()
        if (query.isEmpty()) return null

        val allEnabled = getEffectiveEnabledSkills(projectDir)
        val matched = allEnabled.firstOrNull { it.slug.equals(query, ignoreCase = true) }
            ?: allEnabled.firstOrNull { it.name.equals(query, ignoreCase = true) }
            ?: return null

        val baseDir = when (matched.scope) {
            SkillScope.GLOBAL -> File(globalSkillsRootDir, matched.slug)
            SkillScope.PROJECT -> {
                val proj = projectDir ?: return null
                val relDir = matched.relativePath.removeSuffix("/$SKILL_MD_FILENAME")
                File(proj, relDir)
            }
        }

        val relTarget = companionFile?.trim()?.takeIf { it.isNotEmpty() } ?: SKILL_MD_FILENAME
        if (relTarget.startsWith("/") || relTarget.contains("..") || relTarget.contains("\\") || relTarget.contains('\u0000')) {
            return null
        }

        val canonicalBase = runCatching { baseDir.canonicalFile }.getOrNull() ?: return null
        val targetFile = runCatching { File(canonicalBase, relTarget).canonicalFile }.getOrNull() ?: return null
        val basePath = canonicalBase.path
        if (targetFile.path != basePath && !targetFile.path.startsWith(basePath + File.separator)) {
            return null
        }
        if (!targetFile.exists() || !targetFile.isFile || !targetFile.canRead()) {
            return null
        }
        if (targetFile.length() > MAX_SKILL_READ_BYTES) {
            return null
        }

        val content = runCatching { targetFile.readText() }.getOrNull() ?: return null
        return ResolvedSkillContent(
            skill = matched,
            fileName = relTarget,
            content = content
        )
    }

    fun formatAvailableSkillsPrompt(skills: List<InstalledSkill>): String {
        if (skills.isEmpty()) return ""
        val sb = StringBuilder()
        sb.appendLine("AVAILABLE SKILLS (Project + Global):")
        sb.appendLine("If a skill matches the user's request, call `read_skill(name=\"<slug>\")` before implementing so you follow its exact instructions.")
        var included = 0
        for (skill in skills.take(MAX_PROMPT_SKILLS)) {
            val scopeTag = if (skill.scope == SkillScope.PROJECT) "project" else "global"
            // Workspace directory names can contain newlines and other control characters
            // on Linux, so the slug, relative path and description are sanitized before
            // they reach the model to keep the prompt structure intact. NOTE: only the
            // displayed text is sanitized — read_skill resolution still matches on the
            // raw directory name / frontmatter name. (Consent-flow hardening — requiring
            // an explicit enable for repo-discovered skills before they enter prompts —
            // is a pending product decision and is intentionally not implemented here.)
            val displaySlug = sanitizePromptText(skill.slug, MAX_PROMPT_SLUG_CHARS)
            val displayPath = sanitizePromptText(skill.relativePath, MAX_PROMPT_PATH_CHARS)
            val desc = sanitizePromptText(skill.description.replace('\n', ' '), MAX_PROMPT_DESC_CHARS)
            val line = "- $displaySlug [$scopeTag] ($displayPath): $desc\n"
            if (sb.length + line.length > MAX_PROMPT_CHARS) break
            sb.append(line)
            included++
        }
        if (skills.size > included) {
            sb.appendLine("(${skills.size - included} additional skills omitted for brevity; call `read_skill` by name if needed.)")
        }
        return sb.toString().trimEnd()
    }

    // Strips control characters (C0 < 0x20 and DEL 0x7F) and caps length so untrusted
    // workspace metadata cannot smuggle extra lines or inflate the system prompt.
    private fun sanitizePromptText(raw: String, maxLength: Int): String =
        raw.filter { it.code >= 0x20 && it.code != 0x7F }.trim().take(maxLength)

    private fun scanRoot(
        skillsDir: File,
        lockFile: File,
        scope: SkillScope,
        pathPrefix: String,
        disabledSlugs: Set<String>
    ): List<InstalledSkill> {
        if (!skillsDir.exists() || !skillsDir.isDirectory) return emptyList()
        val lock = readLockFile(lockFile)
        val entries = skillsDir.listFiles() ?: return emptyList()
        val result = mutableListOf<InstalledSkill>()

        for (dir in entries) {
            if (!dir.isDirectory || dir.name.startsWith(".")) continue
            val slug = dir.name
            val skillMd = File(dir, SKILL_MD_FILENAME)
            if (!skillMd.exists() || !skillMd.isFile) continue
            // A malicious repository can ship an enormous SKILL.md to OOM the app on
            // every effective-skills refresh; skip files over the read cap (the same
            // limit resolveSkillFile enforces) instead of reading them into memory.
            if (skillMd.length() > MAX_SKILL_READ_BYTES) continue

            val raw = runCatching { skillMd.readText() }.getOrNull() ?: continue
            val parsed = SkillFrontmatterParser.parse(raw, slug)
            val companions = collectCompanionFiles(dir)
            val hasScripts = companions.any { path ->
                path.startsWith("scripts/") ||
                    path.endsWith(".sh", ignoreCase = true) ||
                    path.endsWith(".py", ignoreCase = true) ||
                    path.endsWith(".js", ignoreCase = true)
            }
            val lockEntry = lock.skills[slug]
            result.add(
                InstalledSkill(
                    slug = slug,
                    name = parsed.name,
                    description = parsed.description,
                    scope = scope,
                    relativePath = "$pathPrefix/$slug/$SKILL_MD_FILENAME",
                    companionFiles = companions,
                    hasScripts = hasScripts,
                    source = lockEntry?.source,
                    skillPath = lockEntry?.skillPath,
                    computedHash = lockEntry?.computedHash,
                    isEnabled = slug !in disabledSlugs
                )
            )
        }
        return result.sortedBy { it.name.lowercase() }
    }

    private fun collectCompanionFiles(skillDir: File): List<String> {
        val rootCanon = runCatching { skillDir.canonicalPath }.getOrNull() ?: return emptyList()
        val files = mutableListOf<String>()
        fun walk(dir: File, prefix: String) {
            if (files.size >= MAX_LISTED_COMPANIONS) return
            val children = dir.listFiles()?.sortedBy { it.name } ?: return
            for (child in children) {
                if (files.size >= MAX_LISTED_COMPANIONS) break
                val canon = runCatching { child.canonicalPath }.getOrNull() ?: continue
                if (!canon.startsWith(rootCanon + File.separator)) continue
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.isDirectory) {
                    walk(child, rel)
                } else if (child.isFile && child.name != SKILL_MD_FILENAME) {
                    files.add(rel)
                }
            }
        }
        walk(skillDir, "")
        return files
    }

    private fun readLockFile(lockFile: File): SkillsLockFile {
        if (!lockFile.exists() || !lockFile.isFile) return SkillsLockFile()
        return runCatching {
            json.decodeFromString(SkillsLockFile.serializer(), lockFile.readText())
        }.getOrDefault(SkillsLockFile())
    }

    private fun getDisabledSlugs(scope: SkillScope, projectPath: String?): Set<String> {
        val prefs = prefsProvider() ?: return emptySet()
        return prefs.getStringSet(disabledKey(scope, projectPath), emptySet()) ?: emptySet()
    }

    private fun disabledKey(scope: SkillScope, projectPath: String?): String {
        return when (scope) {
            SkillScope.GLOBAL -> "disabled_global"
            SkillScope.PROJECT -> "disabled_project_${projectPath.orEmpty().hashCode()}"
        }
    }

    companion object {
        const val PREFS_NAME = "koda_skill_preferences"
        const val GLOBAL_SKILLS_DIR = "global_skills"
        const val GLOBAL_PATH_PREFIX = "global_skills"
        const val PROJECT_SKILLS_REL = ".agents/skills"
        const val CLAUDE_SKILLS_REL = ".claude/skills"
        const val LOCK_FILENAME = "skills-lock.json"
        const val SKILL_MD_FILENAME = "SKILL.md"
        private const val MAX_LISTED_COMPANIONS = 40
        private const val MAX_PROMPT_SKILLS = 30
        private const val MAX_PROMPT_CHARS = 4_000
        private const val MAX_PROMPT_SLUG_CHARS = 128
        private const val MAX_PROMPT_PATH_CHARS = 256
        private const val MAX_PROMPT_DESC_CHARS = 200
        private const val MAX_SKILL_READ_BYTES = 512 * 1024L
    }
}
