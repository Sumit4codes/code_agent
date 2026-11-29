package com.koda.dev.core.terminal

import android.content.Context
import com.koda.dev.core.model.GitCredentialEntry
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitRepoStatus
import com.koda.dev.core.model.GitSshKeyInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import java.io.File
import java.net.URLEncoder
import java.security.KeyStore
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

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

    internal var systemCaCertDirs: List<File> = listOf(
        File("/apex/com.android.conscrypt/cacerts"),
        File("/system/etc/security/cacerts")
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
        val cachedCaBundle = lazy { collectSystemCaPemBundle() }

        // 1. Always sync host Git home (used by host shell fallback and tests)
        syncTargetHome(
            hostHomeDir = hostGitHomeDir,
            containerHomePath = hostGitHomeDir.absolutePath,
            rootfsDir = null,
            config = config,
            credentials = validCreds,
            sshKeyInfo = sshKeyInfo,
            sshPrivateKeyPem = sshPrivateKeyPem,
            hasSshKey = hasSshKey,
            caPemProvider = { cachedCaBundle.value }
        )

        // 2. Sync Ubuntu rootfs home if Ubuntu directory exists
        if (ubuntuDir.exists()) {
            val ubuntuRootHome = File(ubuntuDir, "root")
            syncTargetHome(
                hostHomeDir = ubuntuRootHome,
                containerHomePath = "/root",
                rootfsDir = ubuntuDir,
                config = config,
                credentials = validCreds,
                sshKeyInfo = sshKeyInfo,
                sshPrivateKeyPem = sshPrivateKeyPem,
                hasSshKey = hasSshKey,
                caPemProvider = { cachedCaBundle.value }
            )
        }

        // 3. Sync Alpine public home (/root inside PRoot) & /etc/gitconfig if Alpine exists
        if (alpineDir.exists()) {
            val alpineCaBundlePath = syncTargetHome(
                hostHomeDir = alpinePublicDir,
                containerHomePath = "/root",
                rootfsDir = alpineDir,
                config = config,
                credentials = validCreds,
                sshKeyInfo = sshKeyInfo,
                sshPrivateKeyPem = sshPrivateKeyPem,
                hasSshKey = hasSshKey,
                caPemProvider = { cachedCaBundle.value }
            )
            val alpineEtc = File(alpineDir, "etc")
            if (alpineEtc.exists() || alpineEtc.mkdirs()) {
                val sysCfg = File(alpineEtc, "gitconfig")
                sysCfg.writeText(
                    buildGitConfigText(
                        config = config,
                        containerHomePath = "/root",
                        includeCredentials = validCreds.isNotEmpty(),
                        includeSsh = hasSshKey,
                        caBundlePath = alpineCaBundlePath
                    )
                )
            }
        }
    }

    private fun syncTargetHome(
        hostHomeDir: File,
        containerHomePath: String,
        rootfsDir: File?,
        config: GitGlobalConfig,
        credentials: List<GitCredentialEntry>,
        sshKeyInfo: GitSshKeyInfo?,
        sshPrivateKeyPem: String?,
        hasSshKey: Boolean,
        caPemProvider: () -> String?
    ): String? {
        if (!hostHomeDir.exists()) hostHomeDir.mkdirs()

        val caBundlePath = syncCaBundleForTarget(
            hostHomeDir = hostHomeDir,
            containerHomePath = containerHomePath,
            rootfsDir = rootfsDir,
            caPemProvider = caPemProvider
        )

        val gitConfigFile = File(hostHomeDir, ".gitconfig")
        gitConfigFile.writeText(
            buildGitConfigText(
                config = config,
                containerHomePath = containerHomePath,
                includeCredentials = credentials.isNotEmpty(),
                includeSsh = hasSshKey,
                caBundlePath = caBundlePath
            )
        )

        val credsFile = File(hostHomeDir, ".git-credentials")
        if (credentials.isNotEmpty()) {
            val content = credentials.joinToString("\n") { entry ->
                val encUser = URLEncoder.encode(entry.username.ifBlank { "git" }, "UTF-8").replace("+", "%20")
                val encToken = URLEncoder.encode(entry.token, "UTF-8").replace("+", "%20")
                val cleanHost = sanitizeIniValue(entry.host)
                    .substringAfterLast('@')
                    .filterNot { it.isWhitespace() }
                "https://$encUser:$encToken@$cleanHost"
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
        return caBundlePath
    }

    internal fun buildGitConfigText(
        config: GitGlobalConfig,
        containerHomePath: String,
        includeCredentials: Boolean,
        includeSsh: Boolean,
        caBundlePath: String? = null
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

        if (!caBundlePath.isNullOrBlank()) {
            appendLine("[http]")
            appendLine("\tsslCAInfo = ${sanitizeIniValue(caBundlePath)}")
        }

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

    private fun isUbuntuInstalled(): Boolean = ubuntuDir.exists() && (
        File(ubuntuDir, "usr/bin/bash").exists() ||
            File(ubuntuDir, "bin/bash").exists() ||
            File(ubuntuDir, "bin/sh").exists()
        )

    private fun isAlpineInstalled(): Boolean =
        alpineDir.exists() && File(alpineDir, "bin/sh").exists()

    fun isSshClientAvailable(): Boolean {
        if (isUbuntuInstalled()) {
            return File(ubuntuDir, "usr/bin/ssh").exists() || File(ubuntuDir, "bin/ssh").exists()
        }
        if (isAlpineInstalled()) {
            return File(alpineDir, "usr/bin/ssh").exists() || File(alpineDir, "bin/ssh").exists()
        }
        return File("/system/bin/ssh").exists()
    }

    suspend fun installSshClient(onOutput: ((String) -> Unit)? = null): Result<String> {
        if (isSshClientAvailable()) {
            return Result.success("OpenSSH client is already installed")
        }
        val exec = terminalExecutor
            ?: return Result.failure(IllegalStateException("Terminal executor is unavailable"))

        val command = when {
            isUbuntuInstalled() ->
                "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y openssh-client"
            isAlpineInstalled() ->
                "apk update && apk add --no-cache openssh-client"
            else ->
                return Result.failure(
                    IllegalStateException("Install Ubuntu or Alpine in Terminal first before installing OpenSSH.")
                )
        }

        return try {
            when (val res = exec.execute(command, onOutput)) {
                is TerminalResult.Success -> {
                    if (res.exitCode == 0 && isSshClientAvailable()) {
                        Result.success("Installed OpenSSH client")
                    } else if (res.exitCode == 0) {
                        Result.failure(
                            IllegalStateException("OpenSSH installation completed, but ssh binary was not found.")
                        )
                    } else {
                        val detail = res.output.lineSequence()
                            .map { it.trim() }
                            .lastOrNull { it.isNotEmpty() }
                            ?: "exit code ${res.exitCode}"
                        Result.failure(IllegalStateException("Failed to install OpenSSH client: $detail"))
                    }
                }
                is TerminalResult.Error -> {
                    Result.failure(IllegalStateException(res.message.ifBlank { "Failed to install OpenSSH client" }))
                }
                TerminalResult.Disabled -> {
                    Result.failure(IllegalStateException("Terminal execution is disabled"))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun syncCaBundleForTarget(
        hostHomeDir: File,
        containerHomePath: String,
        rootfsDir: File?,
        caPemProvider: () -> String?
    ): String? {
        val caFile = File(hostHomeDir, CA_BUNDLE_FILENAME)
        if (rootfsDir != null && hasSystemCaBundle(rootfsDir)) {
            if (caFile.exists()) caFile.delete()
            return null
        }
        val bundle = caPemProvider()
        if (bundle.isNullOrBlank()) {
            return null
        }
        caFile.writeText(bundle)
        caFile.setReadable(true, false)
        return "$containerHomePath/$CA_BUNDLE_FILENAME"
    }

    private fun hasSystemCaBundle(rootfsDir: File): Boolean {
        val sysBundle = File(rootfsDir, "etc/ssl/certs/ca-certificates.crt")
        return sysBundle.exists() && sysBundle.length() > 0L
    }

    private fun collectSystemCaPemBundle(): String? {
        val certs = linkedSetOf<String>()
        for (dir in systemCaCertDirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            val files = dir.listFiles() ?: continue
            for (file in files) {
                if (!file.isFile) continue
                runCatching { extractPemCertificates(file.readText()) }
                    .getOrNull()
                    ?.forEach { certs.add(it) }
            }
            if (certs.isNotEmpty()) break
        }
        if (certs.isEmpty()) {
            collectTrustManagerPemCertificates().forEach { certs.add(it) }
        }
        if (certs.isEmpty()) return null
        return certs.joinToString("\n") + "\n"
    }

    private fun extractPemCertificates(text: String): List<String> {
        val result = mutableListOf<String>()
        var current: StringBuilder? = null
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line == "-----BEGIN CERTIFICATE-----") {
                current = StringBuilder().appendLine(line)
            } else if (current != null) {
                current.appendLine(line)
                if (line == "-----END CERTIFICATE-----") {
                    result.add(current.toString().trimEnd())
                    current = null
                }
            }
        }
        return result
    }

    private fun collectTrustManagerPemCertificates(): List<String> {
        return runCatching {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            val encoder = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte()))
            val out = mutableListOf<String>()
            for (tm in tmf.trustManagers) {
                if (tm is X509TrustManager) {
                    for (cert in tm.acceptedIssuers) {
                        val b64 = encoder.encodeToString(cert.encoded)
                        out.add("-----BEGIN CERTIFICATE-----\n$b64\n-----END CERTIFICATE-----")
                    }
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    companion object {
        const val SSH_KEY_FILENAME = "id_koda"
        const val CA_BUNDLE_FILENAME = ".koda-cacerts.crt"

        fun convertHttpsRemoteToSsh(remoteUrl: String): String? {
            val trimmed = remoteUrl.trim()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return null
            val withoutScheme = trimmed.substring("https://".length)
            val slashIdx = withoutScheme.indexOf('/')
            if (slashIdx <= 0) return null
            val hostPart = withoutScheme.substring(0, slashIdx)
                .substringAfterLast('@')
                .filterNot { it.isWhitespace() }
            val rawPath = withoutScheme.substring(slashIdx + 1)
                .trim()
                .trimEnd('/')
            if (hostPart.isBlank() || rawPath.isBlank()) return null
            val repoPath = if (rawPath.endsWith(".git")) rawPath else "$rawPath.git"
            return if (hostPart.contains(':')) {
                "ssh://git@$hostPart/$repoPath"
            } else {
                "git@$hostPart:$repoPath"
            }
        }
    }
}
