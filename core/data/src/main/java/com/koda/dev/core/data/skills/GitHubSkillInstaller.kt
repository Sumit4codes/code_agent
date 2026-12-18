package com.koda.dev.core.data.skills

import android.content.Context
import android.util.Log
import com.koda.dev.core.data.GitConfigPreferencesRepository
import com.koda.dev.core.model.GitHubRepoSearchResult
import com.koda.dev.core.model.GitHubSkillSource
import com.koda.dev.core.model.InstalledSkill
import com.koda.dev.core.model.RemoteSkillCandidate
import com.koda.dev.core.model.SkillScope
import com.koda.dev.core.model.SkillsLockEntry
import com.koda.dev.core.model.SkillsLockFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class DiscoveredSkillPack(
    val resolvedSource: GitHubSkillSource,
    val candidates: List<RemoteSkillCandidate>
)

// Result of GitHubSkillInstaller.updateSkill. integrityDrift is true when the freshly
// fetched SKILL.md hash no longer matches the hash recorded in the skills lock file,
// i.e. the upstream content changed since the previous install (supply-chain signal).
data class SkillUpdateResult(
    val installed: InstalledSkill,
    val integrityDrift: Boolean = false
)

@Singleton
class GitHubSkillInstaller(
    private val discovery: WorkspaceSkillDiscovery,
    private val gitConfigRepository: GitConfigPreferencesRepository? = null,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val rawBaseUrl: String = DEFAULT_RAW_BASE_URL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    // Sink for skill integrity drift warnings detected during updates; overridable in tests.
    private val driftLogger: (String) -> Unit = { msg -> Log.w(TAG, msg) }
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        discovery: WorkspaceSkillDiscovery,
        gitConfigRepository: GitConfigPreferencesRepository
    ) : this(
        discovery = discovery,
        gitConfigRepository = gitConfigRepository
    )

    constructor(
        discovery: WorkspaceSkillDiscovery,
        apiBaseUrl: String,
        rawBaseUrl: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        discovery = discovery,
        gitConfigRepository = null,
        httpClient = defaultHttpClient(),
        apiBaseUrl = apiBaseUrl,
        rawBaseUrl = rawBaseUrl,
        ioDispatcher = ioDispatcher
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val apiHost: String?
        get() = runCatching { URI(apiBaseUrl).host?.lowercase() }.getOrNull()

    suspend fun searchGitHubRepositories(query: String): Result<List<GitHubRepoSearchResult>> =
        withContext(ioDispatcher) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Enter keywords to search GitHub skill repositories"))
            }
            val effectiveQuery = if (!trimmed.contains("skill", ignoreCase = true) && !trimmed.contains('/')) {
                "$trimmed skills"
            } else {
                trimmed
            }
            val encoded = URLEncoder.encode(effectiveQuery, "UTF-8")
            val url = "${apiBaseUrl.trimEnd('/')}/search/repositories?q=$encoded&sort=stars&order=desc&per_page=15"

            fetchText(url, attachApiAuth = true).mapCatching { body ->
                val root = json.parseToJsonElement(body).jsonObject
                val items = root["items"]?.jsonArray ?: return@mapCatching emptyList()
                items.mapNotNull { el ->
                    val obj = el.jsonObject
                    val fullName = obj["full_name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val ownerObj = obj["owner"]?.jsonObject
                    val owner = ownerObj?.get("login")?.jsonPrimitive?.content ?: fullName.substringBefore('/')
                    val name = obj["name"]?.jsonPrimitive?.content ?: fullName.substringAfter('/')
                    val desc = obj["description"]?.jsonPrimitive?.content?.takeIf { it != "null" }.orEmpty()
                    val stars = obj["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0
                    val branch = obj["default_branch"]?.jsonPrimitive?.content ?: "main"
                    val htmlUrl = obj["html_url"]?.jsonPrimitive?.content ?: "https://github.com/$fullName"
                    GitHubRepoSearchResult(
                        fullName = fullName,
                        owner = owner,
                        repo = name,
                        description = desc,
                        stars = stars,
                        defaultBranch = branch,
                        htmlUrl = htmlUrl
                    )
                }
            }
        }

    suspend fun discoverSkills(source: GitHubSkillSource): Result<DiscoveredSkillPack> =
        withContext(ioDispatcher) {
            // Reject explicitly provided refs to prevent supply-chain attacks where an
        // attacker could force installation from a different branch with malicious code.
        // Skills must use the default branch.
        val resolvedRef = source.ref?.takeIf { it.isNotBlank() }?.let { ref ->
            return@withContext Result.failure(
                IllegalArgumentException(
                    "Explicit ref not allowed for skill discovery. " +
                        "Skills must use the default branch."
                )
            )
        } ?: fetchDefaultBranch(source.owner, source.repo).getOrElse {
            return@withContext Result.failure(it)
        }
            val treeUrl = "${apiBaseUrl.trimEnd('/')}/repos/${source.owner}/${source.repo}/git/trees/$resolvedRef?recursive=1"
            val treeJson = fetchText(treeUrl, attachApiAuth = true).getOrElse {
                return@withContext Result.failure(it)
            }

            val rootObj = runCatching { json.parseToJsonElement(treeJson).jsonObject }.getOrElse {
                return@withContext Result.failure(IOException("Invalid repository tree response from GitHub"))
            }
            val treeEntries = rootObj["tree"]?.jsonArray ?: return@withContext Result.failure(
                IOException("No file tree returned for ${source.owner}/${source.repo}")
            )

            val allBlobs = treeEntries.mapNotNull { el ->
                val obj = el.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content
                val path = obj["path"]?.jsonPrimitive?.content
                val size = obj["size"]?.jsonPrimitive?.intOrNull ?: 0
                if (type == "blob" && !path.isNullOrBlank()) path to size else null
            }

            val skillMdBlobs = allBlobs
                .filter { (path, size) ->
                    (path == WorkspaceSkillDiscovery.SKILL_MD_FILENAME || path.endsWith("/${WorkspaceSkillDiscovery.SKILL_MD_FILENAME}")) &&
                        !path.startsWith(".git/") &&
                        !path.contains("/node_modules/") &&
                        size <= MAX_FILE_BYTES
                }
                .filter { (path, _) -> matchesSubPathFilter(path, source.subPath) }
                .take(MAX_DISCOVERED_SKILLS)

            if (skillMdBlobs.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("No SKILL.md files found in ${source.owner}/${source.repo}" +
                        (source.subPath?.let { " matching '$it'" } ?: ""))
                )
            }

            val candidates = mutableListOf<RemoteSkillCandidate>()
            for ((skillMdPath, _) in skillMdBlobs) {
                val dirPath = skillMdPath.substringBeforeLast('/', "")
                val rawSlug = if (dirPath.isEmpty()) {
                    source.repo
                } else {
                    dirPath.substringAfterLast('/')
                }
                val slug = GitHubSkillSourceParser.sanitizeSlug(rawSlug)
                val rawSkillUrl = buildRawUrl(source.owner, source.repo, resolvedRef, skillMdPath)
                val mdContent = fetchText(rawSkillUrl, attachApiAuth = false).getOrNull() ?: continue
                val parsed = SkillFrontmatterParser.parse(mdContent, slug)

                val siblingFiles = allBlobs
                    .mapNotNull { (blobPath, size) ->
                        if (size > MAX_FILE_BYTES) return@mapNotNull null
                        if (dirPath.isEmpty()) {
                            if (!blobPath.contains('/') && blobPath != WorkspaceSkillDiscovery.SKILL_MD_FILENAME) {
                                null // Root-level single skill: avoid pulling entire repo unrelated files
                            } else {
                                null
                            }
                        } else if (blobPath.startsWith("$dirPath/")) {
                            val rel = blobPath.removePrefix("$dirPath/")
                            if (rel.isNotBlank() && isSafeRelativeSkillFile(rel)) rel else null
                        } else {
                            null
                        }
                    }
                    .ifEmpty { listOf(WorkspaceSkillDiscovery.SKILL_MD_FILENAME) }
                    .distinct()
                    .take(MAX_FILES_PER_SKILL)

                val hasScripts = siblingFiles.any { file ->
                    file.startsWith("scripts/") ||
                        file.endsWith(".sh", ignoreCase = true) ||
                        file.endsWith(".py", ignoreCase = true) ||
                        file.endsWith(".js", ignoreCase = true)
                }

                candidates.add(
                    RemoteSkillCandidate(
                        slug = slug,
                        name = parsed.name,
                        description = parsed.description,
                        skillMdPath = skillMdPath,
                        directoryPath = dirPath,
                        files = siblingFiles,
                        hasScripts = hasScripts,
                        rawSkillMdPreview = mdContent
                    )
                )
            }

            if (candidates.isEmpty()) {
                return@withContext Result.failure(IOException("Failed to fetch SKILL.md metadata from ${source.owner}/${source.repo}"))
            }

            Result.success(
                DiscoveredSkillPack(
                    resolvedSource = source.copy(ref = resolvedRef),
                    candidates = candidates.sortedBy { it.name.lowercase() }
                )
            )
        }

    suspend fun installSkill(
        scope: SkillScope,
        projectDir: File?,
        source: GitHubSkillSource,
        candidate: RemoteSkillCandidate
    ): Result<InstalledSkill> = withContext(ioDispatcher) {
        val (skillsRoot, lockFile) = resolveStorageRoots(scope, projectDir)
            ?: return@withContext Result.failure(IllegalStateException("Open a project before installing workspace skills"))

        val slug = candidate.slug.trim()
        if (!GitHubSkillSourceParser.isValidSkillSlug(slug)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid skill slug: $slug"))
        }

        // Always install from the repository's default branch. Discovery hands back
        // its resolved default-branch ref, so re-resolve the default branch here and
        // accept a provided ref only while it still matches; anything else is rejected
        // to prevent supply-chain attacks where an attacker could force installation
        // from a different branch/tag/commit with malicious code. A resolution failure
        // surfaces its real cause (rate limit, 404, …) instead of the rejection message.
        val defaultRef = fetchDefaultBranch(source.owner, source.repo).getOrElse {
            return@withContext Result.failure(it)
        }
        val requestedRef = source.ref?.takeIf { it.isNotBlank() }
        if (requestedRef != null && requestedRef != defaultRef) {
            return@withContext Result.failure(
                IllegalArgumentException(
                    "Explicit ref not allowed for skill installation. " +
                        "Skills must use the default branch."
                )
            )
        }
        val effectiveRef = requestedRef ?: defaultRef

        // Android shared storage has no symlink support, so a repository's
        // `.agents/skills -> ../skills` link is checked out by git as a regular file.
        // Move such a non-directory entry aside (keeping a backup) and create a real
        // directory so installation can proceed.
        if (skillsRoot.exists() && !skillsRoot.isDirectory) {
            val backup = File(skillsRoot.parentFile, "${skillsRoot.name}.bak-${System.currentTimeMillis()}")
            if (!skillsRoot.renameTo(backup)) {
                return@withContext Result.failure(
                    IOException(
                        "Skills path is not a directory and could not be moved aside: " +
                            "${skillsRoot.absolutePath}"
                    )
                )
            }
        }
        if (!skillsRoot.exists() && !skillsRoot.mkdirs()) {
            return@withContext Result.failure(IOException("Could not create skills directory: ${skillsRoot.absolutePath}"))
        }
        if (!skillsRoot.isDirectory) {
            return@withContext Result.failure(
                IOException("Skills path is not a directory: ${skillsRoot.absolutePath}")
            )
        }

        val canonicalRoot = runCatching { skillsRoot.canonicalFile }.getOrElse {
            return@withContext Result.failure(it)
        }
        val targetDir = File(canonicalRoot, slug)
        val tempDir = runCatching {
            java.nio.file.Files.createTempDirectory(canonicalRoot.toPath(), ".tmp_${slug}_").toFile()
        }.getOrElse { err ->
            return@withContext Result.failure(
                IOException(
                    "Could not create temporary staging directory in ${canonicalRoot.absolutePath} " +
                        "(exists=${canonicalRoot.exists()}, isDirectory=${canonicalRoot.isDirectory}, " +
                        "writable=${canonicalRoot.canWrite()}): ${err.message}",
                    err
                )
            )
        }
        var totalBytes = 0L

        try {
            val canonicalTemp = tempDir.canonicalFile

            val filesToDownload = candidate.files
                .ifEmpty { listOf(WorkspaceSkillDiscovery.SKILL_MD_FILENAME) }
                .take(MAX_FILES_PER_SKILL)

            var skillMdBytes: ByteArray? = null
            for (relFile in filesToDownload) {
                if (!isSafeRelativeSkillFile(relFile)) {
                    return@withContext Result.failure(SecurityException("Unsafe skill file path blocked: $relFile"))
                }
                val destFile = File(canonicalTemp, relFile)
                val destCanon = destFile.canonicalFile
                if (destCanon.path != canonicalTemp.path && !destCanon.path.startsWith(canonicalTemp.path + File.separator)) {
                    return@withContext Result.failure(SecurityException("Path traversal blocked in skill file: $relFile"))
                }

                val repoPath = if (candidate.directoryPath.isEmpty()) {
                    relFile
                } else {
                    "${candidate.directoryPath}/$relFile"
                }

                val bytes = if (relFile == WorkspaceSkillDiscovery.SKILL_MD_FILENAME && candidate.rawSkillMdPreview.isNotBlank()) {
                    candidate.rawSkillMdPreview.toByteArray(Charsets.UTF_8)
                } else {
                    val rawUrl = buildRawUrl(source.owner, source.repo, effectiveRef, repoPath)
                    fetchBytes(rawUrl).getOrElse { err ->
                        return@withContext Result.failure(err)
                    }
                }

                // Content validation for all downloaded files including SKILL.md.
                // Ignore a leading shebang line (e.g. "#!/bin/sh"): it is metadata,
                // not an executed command, and appears in legitimate scripts.
                val textContent = String(bytes, Charsets.UTF_8)
                val scanContent = if (textContent.startsWith("#!")) {
                    textContent.substringAfter('\n', "")
                } else {
                    textContent
                }
                val lowerContent = scanContent.lowercase()
                val suspiciousPatterns = listOf(
                    "eval(",
                    "exec(",
                    "system(",
                    "os.system",
                    "subprocess",
                    "import os",
                    "rm -rf",
                    "chmod 777",
                    "> /dev/tcp",
                    "nc ",
                    "curl |",
                    "wget -O",
                    "base64 -d",
                    "bash -i",
                    "/bin/sh",
                    "/bin/bash"
                )
                if (suspiciousPatterns.any { lowerContent.contains(it) }) {
                    return@withContext Result.failure(IllegalStateException(
                        "Skill file '$relFile' contains suspicious content patterns that are blocked for security"
                    ))
                }

                if (bytes.size > MAX_FILE_BYTES) {
                    return@withContext Result.failure(IllegalStateException("Skill file '$relFile' exceeds ${MAX_FILE_BYTES / 1024} KB limit"))
                }

                totalBytes += bytes.size
                if (totalBytes > MAX_SKILL_TOTAL_BYTES) {
                    return@withContext Result.failure(IllegalStateException("Skill exceeds ${MAX_SKILL_TOTAL_BYTES / (1024 * 1024)} MB total size limit"))
                }

                destCanon.parentFile?.mkdirs()
                destCanon.writeBytes(bytes)
                if (relFile == WorkspaceSkillDiscovery.SKILL_MD_FILENAME) {
                    skillMdBytes = bytes
                }
            }

            if (skillMdBytes == null) {
                return@withContext Result.failure(IllegalStateException("Skill archive missing SKILL.md"))
            }

            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            if (!tempDir.renameTo(targetDir)) {
                tempDir.copyRecursively(targetDir, overwrite = true)
            }

            val computedHash = sha256Hex(skillMdBytes)
            updateLockFile(
                lockFile = lockFile,
                slug = slug,
                entry = SkillsLockEntry(
                    source = "${source.owner}/${source.repo}",
                    sourceType = "github",
                    skillPath = candidate.skillMdPath,
                    computedHash = computedHash
                )
            )
            discovery.setSkillEnabled(scope, projectDir, slug, true)

            val installed = discovery.listInstalledSkills(scope, projectDir)
                .firstOrNull { it.slug == slug }
                ?: return@withContext Result.failure(IOException("Skill installed but could not be reloaded"))

            Result.success(installed)
        } finally {
            if (tempDir.exists()) {
                runCatching { tempDir.deleteRecursively() }
            }
        }
    }

    suspend fun removeSkill(
        scope: SkillScope,
        projectDir: File?,
        slug: String
    ): Result<Unit> = withContext(ioDispatcher) {
        if (!GitHubSkillSourceParser.isValidSkillSlug(slug)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid skill slug: $slug"))
        }
        val (skillsRoot, lockFile) = resolveStorageRoots(scope, projectDir)
            ?: return@withContext Result.failure(IllegalStateException("No project directory available"))

        val canonicalRoot = runCatching { skillsRoot.canonicalFile }.getOrElse {
            return@withContext Result.failure(it)
        }
        val targetDir = runCatching { File(canonicalRoot, slug).canonicalFile }.getOrElse {
            return@withContext Result.failure(it)
        }
        if (!targetDir.path.startsWith(canonicalRoot.path + File.separator)) {
            return@withContext Result.failure(SecurityException("Blocked unsafe skill path"))
        }
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        removeFromLockFile(lockFile, slug)
        discovery.setSkillEnabled(scope, projectDir, slug, true)
        Result.success(Unit)
    }

    suspend fun updateSkill(
        scope: SkillScope,
        projectDir: File?,
        skill: InstalledSkill
    ): Result<SkillUpdateResult> {
        val rawSource = skill.source
            ?: return Result.failure(IllegalStateException("Skill '${skill.name}' has no recorded GitHub source"))
        val parsedSource = GitHubSkillSourceParser.parse(rawSource).getOrElse {
            return Result.failure(it)
        }
        val targetedSource = parsedSource.copy(
            subPath = skill.skillPath?.substringBeforeLast('/', "")?.takeIf { it.isNotBlank() } ?: skill.slug
        )
        val pack = discoverSkills(targetedSource).getOrElse {
            return Result.failure(it)
        }
        val candidate = pack.candidates.firstOrNull { it.slug == skill.slug }
            ?: pack.candidates.firstOrNull()
            ?: return Result.failure(IllegalStateException("Could not find '${skill.slug}' in $rawSource"))

        // Capture the previously locked hash before installSkill overwrites it, so a
        // silent replacement of upstream content is detected and reported as drift.
        val previousHash = resolveStorageRoots(scope, projectDir)
            ?.let { (_, lockFile) -> readLockEntryHash(lockFile, skill.slug) }

        return installSkill(scope, projectDir, pack.resolvedSource, candidate).map { installed ->
            // The lock hash covers the exact SKILL.md bytes installSkill writes (the
            // previewed content), so comparing against that preview is faithful.
            val driftedHash = previousHash?.let { old ->
                candidate.rawSkillMdPreview.takeIf { it.isNotBlank() }
                    ?.let { sha256Hex(it.toByteArray(Charsets.UTF_8)) }
                    ?.takeIf { it != old }
            }
            if (driftedHash != null && previousHash != null) {
                driftLogger(
                    "Skill integrity drift: '${skill.slug}' from $rawSource changed since the previous " +
                        "install (lockfile ${previousHash.take(12)}… → SKILL.md ${driftedHash.take(12)}…); " +
                        "the default-branch content was still installed."
                )
            }
            SkillUpdateResult(installed = installed, integrityDrift = driftedHash != null)
        }
    }

    private fun resolveStorageRoots(scope: SkillScope, projectDir: File?): Pair<File, File>? {
        return when (scope) {
            SkillScope.GLOBAL -> {
                val root = discovery.globalSkillsRootDir
                root to File(root, WorkspaceSkillDiscovery.LOCK_FILENAME)
            }
            SkillScope.PROJECT -> {
                if (projectDir == null || !projectDir.exists() || !projectDir.isDirectory) return null
                File(projectDir, WorkspaceSkillDiscovery.PROJECT_SKILLS_REL) to File(projectDir, WorkspaceSkillDiscovery.LOCK_FILENAME)
            }
        }
    }

    private fun matchesSubPathFilter(skillMdPath: String, subPath: String?): Boolean {
        if (subPath.isNullOrBlank()) return true
        val norm = subPath.trim().trim('/')
        val dirPath = skillMdPath.substringBeforeLast('/', "")
        val slug = if (dirPath.isEmpty()) "" else dirPath.substringAfterLast('/')
        return dirPath.equals(norm, ignoreCase = true) ||
            dirPath.startsWith("$norm/", ignoreCase = true) ||
            slug.equals(norm, ignoreCase = true)
    }

    private fun isSafeRelativeSkillFile(relPath: String): Boolean {
        if (relPath.isBlank() || relPath.startsWith("/") || relPath.contains("\\") || relPath.contains('\u0000')) {
            return false
        }
        // Decode URL-encoded characters that could bypass traversal checks
        val decoded = java.net.URLDecoder.decode(relPath, java.nio.charset.StandardCharsets.UTF_8)
        if (decoded != relPath) {
            // Recursively check the decoded version
            return isSafeRelativeSkillFile(decoded)
        }
        val segments = relPath.split('/')
        return segments.none { seg ->
            seg.isEmpty() || seg == "." || seg == ".." || seg == ".git"
        }
    }

    private fun fetchDefaultBranch(owner: String, repo: String): Result<String> {
        val url = "${apiBaseUrl.trimEnd('/')}/repos/$owner/$repo"
        return fetchText(url, attachApiAuth = true).mapCatching { body ->
            val obj = json.parseToJsonElement(body).jsonObject
            obj["default_branch"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "main"
        }
    }

    private fun buildRawUrl(owner: String, repo: String, ref: String, repoPath: String): String {
        val encodedPath = repoPath.split('/').joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
        return "${rawBaseUrl.trimEnd('/')}/$owner/$repo/$ref/$encodedPath"
    }

    private fun fetchText(url: String, attachApiAuth: Boolean): Result<String> {
        return fetchBytes(url, attachApiAuth).map { it.toString(Charsets.UTF_8) }
    }

    private fun fetchBytes(url: String, attachApiAuth: Boolean = false): Result<ByteArray> {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "KodaDev-Android/1.0")
            .header("Accept", "application/vnd.github+json")
            .get()

        if (attachApiAuth) {
            val targetHost = runCatching { URI(url).host?.lowercase() }.getOrNull()
            if (targetHost != null && targetHost == apiHost) {
                val token = gitConfigRepository?.getHostToken("github.com")?.takeIf { it.isNotBlank() }
                if (token != null) {
                    reqBuilder.header("Authorization", "Bearer $token")
                }
            }
        }

        return try {
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val msg = when (response.code) {
                        403, 429 -> "GitHub API rate limit or access denied (HTTP ${response.code}). Add a GitHub PAT in Settings → Git & Remotes for higher limits."
                        404 -> "GitHub repository or skill path not found (HTTP 404)"
                        else -> "GitHub request failed (HTTP ${response.code} ${response.message})"
                    }
                    return Result.failure(IOException(msg))
                }
                val body = response.body
                val contentLen = body.contentLength()
                if (contentLen > MAX_RESPONSE_BYTES) {
                    return Result.failure(IOException("Response exceeded size limit"))
                }
                val bytes = body.bytes()
                if (bytes.size > MAX_RESPONSE_BYTES) {
                    return Result.failure(IOException("Response exceeded size limit"))
                }
                Result.success(bytes)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun readLockEntryHash(lockFile: File, slug: String): String? {
        if (!lockFile.exists() || !lockFile.isFile) return null
        val existing = runCatching { json.decodeFromString(SkillsLockFile.serializer(), lockFile.readText()) }
            .getOrNull() ?: return null
        return existing.skills[slug]?.computedHash?.takeIf { it.isNotBlank() }
    }

    private fun updateLockFile(lockFile: File, slug: String, entry: SkillsLockEntry) {
        val existing = if (lockFile.exists() && lockFile.isFile) {
            runCatching { json.decodeFromString(SkillsLockFile.serializer(), lockFile.readText()) }
                .getOrDefault(SkillsLockFile())
        } else {
            SkillsLockFile()
        }
        val merged = existing.copy(
            skills = existing.skills.toMutableMap().apply { put(slug, entry) }
        )
        lockFile.parentFile?.mkdirs()
        lockFile.writeText(json.encodeToString(SkillsLockFile.serializer(), merged) + "\n")
    }

    private fun removeFromLockFile(lockFile: File, slug: String) {
        if (!lockFile.exists() || !lockFile.isFile) return
        val existing = runCatching { json.decodeFromString(SkillsLockFile.serializer(), lockFile.readText()) }
            .getOrNull() ?: return
        if (!existing.skills.containsKey(slug)) return
        val updated = existing.copy(
            skills = existing.skills.toMutableMap().apply { remove(slug) }
        )
        lockFile.writeText(json.encodeToString(SkillsLockFile.serializer(), updated) + "\n")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "GitHubSkillInstaller"
        const val DEFAULT_API_BASE_URL = "https://api.github.com"
        const val DEFAULT_RAW_BASE_URL = "https://raw.githubusercontent.com"
        const val MAX_FILE_BYTES = 256 * 1024
        const val MAX_SKILL_TOTAL_BYTES = 2 * 1024 * 1024
        const val MAX_FILES_PER_SKILL = 40
        private const val MAX_DISCOVERED_SKILLS = 40
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
