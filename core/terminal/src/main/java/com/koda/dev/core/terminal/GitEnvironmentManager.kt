package com.koda.dev.core.terminal

import android.content.Context
import com.koda.dev.core.model.GitCredentialEntry
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitRepoStatus
import com.koda.dev.core.model.GitSshKeyInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Synchronizes user-configured Git identity, HTTPS credentials, and SSH keys across
 * Koda Dev's Ubuntu PRoot, Alpine PRoot, and host fallback environments, while providing
 * safe per-project repository initialization and remote configuration helpers.
 */
@Singleton
class GitEnvironmentManager(
    private val filesRootDir: File,
    private val ubuntuDir: File,
    private val alpineDir: File,
    private val alpinePublicDir: File,
    private val terminalExecutor: TerminalExecutor? = null
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        ubuntuBootstrapManager: UbuntuBootstrapManager,
        alpineBootstrapManager: AlpineBootstrapManager,
        posixTerminalExecutor: PosixTerminalExecutor
    ) : this(
        filesRootDir = context.filesDir,
        ubuntuDir = ubuntuBootstrapManager.ubuntuDir,
        alpineDir = alpineBootstrapManager.alpineDir,
        alpinePublicDir = alpineBootstrapManager.publicDir,
        terminalExecutor = posixTerminalExecutor
    )

    val hostGitHomeDir: File
        get() = File(filesRootDir, "git_home")

    val hostGitConfigFile: File
        get() = File(hostGitHomeDir, ".gitconfig")

    fun syncGlobalEnvironment(
        config: GitGlobalConfig,
        credentials: List<GitCredentialEntry>,
        sshKeyInfo: GitSshKeyInfo?,
        sshPrivateKeyPem: String?
    ) {
        val validCreds = credentials.filter { it.host.isNotBlank() && it.token.isNotBlank() }
        val hasSshKey = sshKeyInfo != null && sshKeyInfo.publicKey.isNotBlank() && !sshPrivateKeyPem.isNullOrBlank()

        // 1. Always sync host Git home (used by host shell fallback and tests)
        syncTargetHome(
            hostHomeDir = hostGitHomeDir,
            containerHomePath = hostGitHomeDir.absolutePath,
            config = config,
            credentials = validCreds,
            sshKeyInfo = sshKeyInfo,
            sshPrivateKeyPem = sshPrivateKeyPem,
            hasSshKey = hasSshKey
        )

        // 2. Sync Ubuntu rootfs home if Ubuntu directory exists
        if (ubuntuDir.exists()) {
            val ubuntuRootHome = File(ubuntuDir, "root")
            syncTargetHome(
                hostHomeDir = ubuntuRootHome,
                containerHomePath = "/root",
                config = config,
                credentials = validCreds,
                sshKeyInfo = sshKeyInfo,
                sshPrivateKeyPem = sshPrivateKeyPem,
                hasSshKey = hasSshKey
            )
        }

        // 3. Sync Alpine public home (/root inside PRoot) & /etc/gitconfig if Alpine exists
        if (alpineDir.exists()) {
            syncTargetHome(
                hostHomeDir = alpinePublicDir,
                containerHomePath = "/root",
                config = config,
                credentials = validCreds,
                sshKeyInfo = sshKeyInfo,
                sshPrivateKeyPem = sshPrivateKeyPem,
                hasSshKey = hasSshKey
            )
            val alpineEtc = File(alpineDir, "etc")
            if (alpineEtc.exists() || alpineEtc.mkdirs()) {
                val sysCfg = File(alpineEtc, "gitconfig")
                sysCfg.writeText(
                    buildGitConfigText(
                        config = config,
                        containerHomePath = "/root",
                        includeCredentials = validCreds.isNotEmpty(),
                        includeSsh = hasSshKey
                    )
                )
            }
        }
    }

    private fun syncTargetHome(
        hostHomeDir: File,
        containerHomePath: String,
        config: GitGlobalConfig,
        credentials: List<GitCredentialEntry>,
        sshKeyInfo: GitSshKeyInfo?,
        sshPrivateKeyPem: String?,
        hasSshKey: Boolean
    ) {
        if (!hostHomeDir.exists()) hostHomeDir.mkdirs()

        val gitConfigFile = File(hostHomeDir, ".gitconfig")
        gitConfigFile.writeText(
            buildGitConfigText(
                config = config,
                containerHomePath = containerHomePath,
                includeCredentials = credentials.isNotEmpty(),
                includeSsh = hasSshKey
            )
        )

        val credsFile = File(hostHomeDir, ".git-credentials")
        if (credentials.isNotEmpty()) {
            val content = credentials.joinToString("\n") { entry ->
                val encUser = URLEncoder.encode(entry.username.ifBlank { "git" }, "UTF-8")
                val encToken = URLEncoder.encode(entry.token, "UTF-8")
                "https://$encUser:$encToken@${sanitizeIniValue(entry.host)}"
            } + "\n"
            credsFile.writeText(content)
            setOwnerOnlyPermissions(credsFile)
        } else if (credsFile.exists()) {
            credsFile.delete()
        }

        val sshDir = File(hostHomeDir, ".ssh")
        val privFile = File(sshDir, SSH_KEY_FILENAME)
        val pubFile = File(sshDir, "$SSH_KEY_FILENAME.pub")
        val sshConfigFile = File(sshDir, "config")
        if (hasSshKey && sshKeyInfo != null && !sshPrivateKeyPem.isNullOrBlank()) {
            if (!sshDir.exists()) sshDir.mkdirs()
            sshDir.setReadable(false, false)
            sshDir.setWritable(false, false)
            sshDir.setExecutable(false, false)
            sshDir.setReadable(true, true)
            sshDir.setWritable(true, true)
            sshDir.setExecutable(true, true)

            privFile.writeText(sshPrivateKeyPem.trimEnd() + "\n")
            setOwnerOnlyPermissions(privFile)

            pubFile.writeText(sshKeyInfo.publicKey.trim() + "\n")
            pubFile.setReadable(true, false)
            pubFile.setWritable(false, false)
            pubFile.setWritable(true, true)

            val knownHosts = File(sshDir, "known_hosts")
            if (!knownHosts.exists()) knownHosts.createNewFile()

            sshConfigFile.writeText(
                buildString {
                    appendLine("Host *")
                    appendLine("    IdentityFile $containerHomePath/.ssh/$SSH_KEY_FILENAME")
                    appendLine("    IdentitiesOnly yes")
                    appendLine("    StrictHostKeyChecking accept-new")
                    appendLine("    UserKnownHostsFile $containerHomePath/.ssh/known_hosts")
                }
            )
            setOwnerOnlyPermissions(sshConfigFile)
        } else {
            if (privFile.exists()) privFile.delete()
            if (pubFile.exists()) pubFile.delete()
            if (sshConfigFile.exists()) sshConfigFile.delete()
        }
    }

    internal fun buildGitConfigText(
        config: GitGlobalConfig,
        containerHomePath: String,
        includeCredentials: Boolean,
        includeSsh: Boolean
    ): String = buildString {
        appendLine("[core]")
        appendLine("\tcreateObject = rename")
        appendLine("\tfilemode = false")
        appendLine("\tsymlinks = false")
        if (includeSsh) {
            appendLine("\tsshCommand = ssh -i $containerHomePath/.ssh/$SSH_KEY_FILENAME -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o UserKnownHostsFile=$containerHomePath/.ssh/known_hosts")
        }
        appendLine("[safe]")
        appendLine("\tdirectory = *")

        val cleanName = sanitizeIniValue(config.userName)
        val cleanEmail = sanitizeIniValue(config.userEmail)
        if (cleanName.isNotBlank() || cleanEmail.isNotBlank()) {
            appendLine("[user]")
            if (cleanName.isNotBlank()) appendLine("\tname = $cleanName")
            if (cleanEmail.isNotBlank()) appendLine("\temail = $cleanEmail")
        }

        val cleanBranch = sanitizeIniValue(config.defaultBranch).ifBlank { "main" }
        appendLine("[init]")
        appendLine("\tdefaultBranch = $cleanBranch")
        appendLine("[pull]")
        appendLine("\trebase = ${config.pullRebase}")

        if (includeCredentials) {
            appendLine("[credential]")
            appendLine("\thelper = store --file=$containerHomePath/.git-credentials")
        }
    }

    fun inspectRepository(
        projectId: String,
        projectName: String,
        projectDir: File
    ): GitRepoStatus {
        val gitDir = File(projectDir, ".git")
        if (!projectDir.exists() || !gitDir.exists() || !gitDir.isDirectory) {
            return GitRepoStatus(
                projectId = projectId,
                projectName = projectName,
                projectPath = projectDir.absolutePath,
                isGitRepo = false
            )
        }

        val headFile = File(gitDir, "HEAD")
        val currentBranch = if (headFile.exists()) {
            val headText = runCatching { headFile.readText().trim() }.getOrDefault("")
            when {
                headText.startsWith("ref: refs/heads/") -> headText.removePrefix("ref: refs/heads/").trim()
                headText.startsWith("ref:") -> headText.removePrefix("ref:").trim()
                headText.length >= 7 -> "detached (${headText.take(7)})"
                else -> ""
            }
        } else ""

        val cfgFile = File(gitDir, "config")
        val sections = parseIniSections(if (cfgFile.exists()) runCatching { cfgFile.readLines() }.getOrDefault(emptyList()) else emptyList())
        val originUrl = sections["remote \"origin\""]?.get("url").orEmpty()
        val localUserName = sections["user"]?.get("name").orEmpty()
        val localUserEmail = sections["user"]?.get("email").orEmpty()

        return GitRepoStatus(
            projectId = projectId,
            projectName = projectName,
            projectPath = projectDir.absolutePath,
            isGitRepo = true,
            currentBranch = currentBranch,
            originUrl = originUrl,
            localUserName = localUserName,
            localUserEmail = localUserEmail
        )
    }

    suspend fun initRepository(projectDir: File, defaultBranch: String = "main"): Result<String> {
        if (!projectDir.exists() || !projectDir.isDirectory) {
            return Result.failure(IllegalArgumentException("Project directory does not exist"))
        }
        val cleanBranch = sanitizeIniValue(defaultBranch).ifBlank { "main" }
        val exec = terminalExecutor
        if (exec != null) {
            val qDir = shellQuote(projectDir.absolutePath)
            val qBranch = shellQuote(cleanBranch)
            val res = exec.execute(
                "cd $qDir && (git init -b $qBranch 2>/dev/null || (git init && git symbolic-ref HEAD refs/heads/$qBranch))"
            )
            if (res is TerminalResult.Success && res.exitCode == 0) {
                return Result.success("Initialized git repository on branch '$cleanBranch'")
            }
        }
        // Pure-Kotlin minimal .git fallback if git binary is not yet installed in PRoot
        val gitDir = File(projectDir, ".git")
        if (!gitDir.exists()) gitDir.mkdirs()
        File(gitDir, "objects").mkdirs()
        File(gitDir, "refs/heads").mkdirs()
        File(gitDir, "refs/tags").mkdirs()
        val headFile = File(gitDir, "HEAD")
        if (!headFile.exists()) headFile.writeText("ref: refs/heads/$cleanBranch\n")
        val cfgFile = File(gitDir, "config")
        if (!cfgFile.exists()) {
            cfgFile.writeText(
                "[core]\n\trepositoryformatversion = 0\n\tfilemode = false\n\tsymlinks = false\n\tbare = false\n"
            )
        }
        return Result.success("Initialized git repository on branch '$cleanBranch'")
    }

    fun setOriginRemote(projectDir: File, remoteUrl: String): Result<String> {
        val gitDir = File(projectDir, ".git")
        if (!gitDir.exists()) {
            return Result.failure(IllegalStateException("Initialize git in this project before setting origin"))
        }
        val cleaned = sanitizeIniValue(remoteUrl)
        if (cleaned.isNotBlank() &&
            !cleaned.startsWith("https://") &&
            !cleaned.startsWith("git@") &&
            !cleaned.startsWith("ssh://") &&
            !cleaned.startsWith("http://127.0.0.1") &&
            !cleaned.startsWith("http://localhost")
        ) {
            return Result.failure(IllegalArgumentException("Remote URL must start with https://, git@, or ssh://"))
        }
        val cfgFile = File(gitDir, "config")
        val existingLines = if (cfgFile.exists()) cfgFile.readLines() else emptyList()
        val updated = upsertIniSection(
            lines = existingLines,
            sectionHeader = "[remote \"origin\"]",
            entries = if (cleaned.isBlank()) {
                emptyMap()
            } else {
                linkedMapOf(
                    "url" to cleaned,
                    "fetch" to "+refs/heads/*:refs/remotes/origin/*"
                )
            }
        )
        cfgFile.writeText(updated.joinToString("\n").trimEnd() + "\n")
        return Result.success(if (cleaned.isBlank()) "Removed origin remote" else "Set origin remote to $cleaned")
    }

    fun setLocalIdentity(projectDir: File, name: String?, email: String?): Result<String> {
        val gitDir = File(projectDir, ".git")
        if (!gitDir.exists()) {
            return Result.failure(IllegalStateException("Initialize git in this project first"))
        }
        val cleanName = sanitizeIniValue(name.orEmpty())
        val cleanEmail = sanitizeIniValue(email.orEmpty())
        val entries = linkedMapOf<String, String>()
        if (cleanName.isNotBlank()) entries["name"] = cleanName
        if (cleanEmail.isNotBlank()) entries["email"] = cleanEmail

        val cfgFile = File(gitDir, "config")
        val existingLines = if (cfgFile.exists()) cfgFile.readLines() else emptyList()
        val updated = upsertIniSection(existingLines, "[user]", entries)
        cfgFile.writeText(updated.joinToString("\n").trimEnd() + "\n")
        return Result.success(
            if (entries.isEmpty()) "Cleared per-repo author override (using global identity)"
            else "Saved per-repo author override"
        )
    }

    private fun setOwnerOnlyPermissions(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }

    private fun sanitizeIniValue(raw: String): String =
        raw.replace("\n", "").replace("\r", "").trim()

    private fun shellQuote(value: String): String =
        "'${value.replace("'", "'\"'\"'")}'"

    private fun parseIniSections(lines: List<String>): Map<String, Map<String, String>> {
        val result = linkedMapOf<String, MutableMap<String, String>>()
        var currentSection: MutableMap<String, String>? = null
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                val sectionName = line.substring(1, line.length - 1).trim()
                currentSection = result.getOrPut(sectionName) { linkedMapOf() }
            } else if (currentSection != null && line.contains('=')) {
                val idx = line.indexOf('=')
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                currentSection[key] = value
            }
        }
        return result
    }

    private fun upsertIniSection(
        lines: List<String>,
        sectionHeader: String,
        entries: Map<String, String>
    ): List<String> {
        val output = mutableListOf<String>()
        var inTargetSection = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                inTargetSection = trimmed.equals(sectionHeader, ignoreCase = true)
                if (!inTargetSection) {
                    output.add(line)
                }
                continue
            }
            if (!inTargetSection) {
                output.add(line)
            }
        }
        if (entries.isNotEmpty()) {
            output.add(sectionHeader)
            for ((k, v) in entries) {
                output.add("\t$k = $v")
            }
        }
        return output
    }

    companion object {
        const val SSH_KEY_FILENAME = "id_koda"
    }
}
