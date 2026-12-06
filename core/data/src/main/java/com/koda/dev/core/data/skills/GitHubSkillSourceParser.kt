package com.koda.dev.core.data.skills

import com.koda.dev.core.model.GitHubSkillSource
import java.net.URI

object GitHubSkillSourceParser {

    private val VALID_SEGMENT_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val VALID_SLUG_REGEX = Regex("^[a-z0-9][a-z0-9-_]{0,63}$")

    fun isValidSkillSlug(slug: String): Boolean {
        return VALID_SLUG_REGEX.matches(slug)
    }

    fun sanitizeSlug(raw: String): String {
        val normalized = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9-_]+"), "-")
            .trim('-', '_')
            .take(64)
        return if (normalized.isNotEmpty() && (normalized[0].isLetterOrDigit())) {
            normalized
        } else {
            "skill-${normalized.ifBlank { "custom" }}".take(64)
        }
    }

    fun parse(rawInput: String): Result<GitHubSkillSource> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a GitHub repository (owner/repo) or URL"))
        }

        // Handle pasted CLI commands like `npx skills add owner/repo --skill animate`
        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.size >= 3 && tokens[0].equals("npx", ignoreCase = true) && tokens[1].equals("skills", ignoreCase = true)) {
            val addIdx = tokens.indexOfFirst { it.equals("add", ignoreCase = true) }
            if (addIdx >= 0 && addIdx + 1 < tokens.size) {
                val repoArg = tokens[addIdx + 1]
                val skillFlagIdx = tokens.indexOfFirst { it == "--skill" || it == "-s" }
                val skillFilter = if (skillFlagIdx >= 0 && skillFlagIdx + 1 < tokens.size) {
                    tokens[skillFlagIdx + 1].trim()
                } else null
                return parseCore(repoArg, explicitSubPath = skillFilter, rawOriginal = trimmed)
            }
        }

        return parseCore(trimmed, explicitSubPath = null, rawOriginal = trimmed)
    }

    private fun parseCore(
        candidate: String,
        explicitSubPath: String?,
        rawOriginal: String
    ): Result<GitHubSkillSource> {
        val trimmed = candidate.trim()

        // URL form: https://github.com/owner/repo[/tree|blob/<ref>/<subpath>]
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return Result.failure(IllegalArgumentException("Malformed GitHub URL: $trimmed"))
            }
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                return Result.failure(IllegalArgumentException("Only HTTPS GitHub URLs are supported"))
            }
            val host = uri.host?.lowercase() ?: ""
            if (host != "github.com" && host != "www.github.com") {
                return Result.failure(IllegalArgumentException("Only github.com repositories are supported"))
            }
            val pathSegments = uri.path.orEmpty()
                .trim('/')
                .split('/')
                .filter { it.isNotBlank() }
            if (pathSegments.size < 2) {
                return Result.failure(IllegalArgumentException("GitHub URL must include owner and repository"))
            }
            val owner = pathSegments[0]
            val repo = pathSegments[1].removeSuffix(".git")
            if (!isValidRepoSegment(owner) || !isValidRepoSegment(repo)) {
                return Result.failure(IllegalArgumentException("Invalid GitHub repository name: $owner/$repo"))
            }

            var ref: String? = null
            var subPath: String? = explicitSubPath
            if (pathSegments.size >= 4 && (pathSegments[2] == "tree" || pathSegments[2] == "blob")) {
                ref = pathSegments[3]
                if (pathSegments.size > 4) {
                    val rest = pathSegments.drop(4).joinToString("/")
                    val cleanedRest = if (pathSegments[2] == "blob" && rest.endsWith("/SKILL.md", ignoreCase = true)) {
                        rest.removeSuffix("/SKILL.md")
                    } else if (pathSegments[2] == "blob" && rest.equals("SKILL.md", ignoreCase = true)) {
                        ""
                    } else {
                        rest
                    }
                    if (cleanedRest.isNotBlank() && subPath == null) {
                        subPath = cleanedRest
                    }
                }
            }
            return Result.success(
                GitHubSkillSource(
                    owner = owner,
                    repo = repo,
                    ref = ref?.takeIf { it.isNotBlank() },
                    subPath = subPath?.takeIf { it.isNotBlank() },
                    rawInput = rawOriginal
                )
            )
        }

        // Shorthand form: owner/repo or owner/repo@skill-slug
        val cleanShorthand = trimmed.removeSuffix(".git").trim('/')
        val atIdx = cleanShorthand.indexOf('@')
        val repoPart = if (atIdx > 0) cleanShorthand.substring(0, atIdx) else cleanShorthand
        val atSkill = if (atIdx > 0 && atIdx + 1 < cleanShorthand.length) {
            cleanShorthand.substring(atIdx + 1).trim()
        } else null

        val parts = repoPart.split('/').filter { it.isNotBlank() }
        if (parts.size != 2) {
            return Result.failure(
                IllegalArgumentException("Use owner/repo (e.g. emilkowalski/skills) or a https://github.com/... URL")
            )
        }
        val (owner, repo) = parts
        if (!isValidRepoSegment(owner) || !isValidRepoSegment(repo)) {
            return Result.failure(IllegalArgumentException("Invalid GitHub repository: $repoPart"))
        }

        return Result.success(
            GitHubSkillSource(
                owner = owner,
                repo = repo,
                ref = null,
                subPath = explicitSubPath ?: atSkill,
                rawInput = rawOriginal
            )
        )
    }

    private fun isValidRepoSegment(segment: String): Boolean {
        return segment.isNotBlank() &&
            segment != "." &&
            segment != ".." &&
            VALID_SEGMENT_REGEX.matches(segment)
    }
}
