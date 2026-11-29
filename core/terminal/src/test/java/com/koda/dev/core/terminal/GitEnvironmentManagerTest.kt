package com.koda.dev.core.terminal

import android.net.Uri
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.model.GitCredentialEntry
import com.koda.dev.core.model.GitGlobalConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GitEnvironmentManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var ubuntuDir: File
    private lateinit var alpineDir: File
    private lateinit var alpinePublicDir: File
    private lateinit var manager: GitEnvironmentManager

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("files")
        ubuntuDir = tempFolder.newFolder("ubuntu")
        alpineDir = tempFolder.newFolder("alpine")
        alpinePublicDir = tempFolder.newFolder("alpine_public")
        manager = GitEnvironmentManager(
            filesRootDir = filesDir,
            ubuntuDir = ubuntuDir,
            alpineDir = alpineDir,
            alpinePublicDir = alpinePublicDir,
            terminalExecutor = null
        )
    }

    @Test
    fun syncGlobalEnvironment_writesHostAndRootfsConfigsPreservingFuseFlags() {
        File(ubuntuDir, "root").mkdirs()
        File(alpineDir, "etc").mkdirs()

        val sshPair = SshKeyGenerator.generateKeyPair("dev@example.com")
        manager.syncGlobalEnvironment(
            config = GitGlobalConfig(
                userName = "Jane Dev",
                userEmail = "jane@example.com",
                defaultBranch = "trunk",
                pullRebase = true
            ),
            credentials = listOf(
                GitCredentialEntry(
                    host = "github.com",
                    username = "jane@corp",
                    token = "ghp_secret+123="
                )
            ),
            sshKeyInfo = sshPair.info,
            sshPrivateKeyPem = sshPair.privateKeyPem
        )

        val hostConfig = File(manager.hostGitConfigFile.absolutePath)
        assertTrue(hostConfig.exists())
        val content = hostConfig.readText()
        assertTrue(content.contains("createObject = rename"))
        assertTrue(content.contains("filemode = false"))
        assertTrue(content.contains("symlinks = false"))
        assertTrue(content.contains("directory = *"))
        assertTrue(content.contains("name = Jane Dev"))
        assertTrue(content.contains("email = jane@example.com"))
        assertTrue(content.contains("defaultBranch = trunk"))
        assertTrue(content.contains("rebase = true"))
        assertTrue(content.contains("helper = store --file=${manager.hostGitHomeDir.absolutePath}/.git-credentials"))
        assertTrue(content.contains("sshCommand = ssh -i ${manager.hostGitHomeDir.absolutePath}/.ssh/id_koda"))

        val credsFile = File(manager.hostGitHomeDir, ".git-credentials")
        assertTrue(credsFile.exists())
        val credsText = credsFile.readText()
        assertTrue(credsText.contains("https://jane%40corp:ghp_secret%2B123%3D@github.com"))

        // Verify Ubuntu & Alpine also received adapted home paths
        val ubuntuConfig = File(ubuntuDir, "root/.gitconfig")
        assertTrue(ubuntuConfig.exists())
        assertTrue(ubuntuConfig.readText().contains("helper = store --file=/root/.git-credentials"))
        assertTrue(ubuntuConfig.readText().contains("sshCommand = ssh -i /root/.ssh/id_koda"))
        assertTrue(File(ubuntuDir, "root/.ssh/id_koda").exists())
        assertTrue(File(ubuntuDir, "root/.ssh/id_koda.pub").readText().contains(sshPair.info.publicKey))

        val alpineSystemConfig = File(alpineDir, "etc/gitconfig")
        assertTrue(alpineSystemConfig.exists())
        assertTrue(alpineSystemConfig.readText().contains("helper = store --file=/root/.git-credentials"))
        assertTrue(File(alpinePublicDir, ".ssh/id_koda").exists())
    }

    @Test
    fun syncGlobalEnvironment_removesStaleCredentialsAndSshKeysWhenCleared() {
        val sshPair = SshKeyGenerator.generateKeyPair("dev@example.com")
        manager.syncGlobalEnvironment(
            config = GitGlobalConfig(userName = "Jane", userEmail = "jane@example.com"),
            credentials = listOf(GitCredentialEntry("github.com", "jane", "tok")),
            sshKeyInfo = sshPair.info,
            sshPrivateKeyPem = sshPair.privateKeyPem
        )
        assertTrue(File(manager.hostGitHomeDir, ".git-credentials").exists())
        assertTrue(File(manager.hostGitHomeDir, ".ssh/id_koda").exists())

        manager.syncGlobalEnvironment(
            config = GitGlobalConfig(userName = "Jane", userEmail = "jane@example.com"),
            credentials = emptyList(),
            sshKeyInfo = null,
            sshPrivateKeyPem = null
        )
        assertFalse(File(manager.hostGitHomeDir, ".git-credentials").exists())
        assertFalse(File(manager.hostGitHomeDir, ".ssh/id_koda").exists())
        assertFalse(File(manager.hostGitHomeDir, ".ssh/id_koda.pub").exists())
        val updatedCfg = manager.hostGitConfigFile.readText()
        assertFalse(updatedCfg.contains("helper = store"))
        assertFalse(updatedCfg.contains("sshCommand = ssh"))
    }

    @Test
    fun inspectSetOriginAndLocalIdentity_workDirectlyOnGitConfigFiles() = runTest {
        val projectDir = tempFolder.newFolder("sample_repo")
        val initialStatus = manager.inspectRepository("p1", "Sample", projectDir)
        assertFalse(initialStatus.isGitRepo)

        // Create minimal .git structure (fallback works even without native git binary)
        val dotGit = File(projectDir, ".git").apply { mkdirs() }
        File(dotGit, "HEAD").writeText("ref: refs/heads/develop\n")
        File(dotGit, "config").writeText("[core]\n\trepositoryformatversion = 0\n")

        val originResult = manager.setOriginRemote(projectDir, "https://github.com/octo/repo.git")
        assertTrue(originResult.isSuccess)

        val identityResult = manager.setLocalIdentity(projectDir, "Local Author", "local@example.com")
        assertTrue(identityResult.isSuccess)

        val inspected = manager.inspectRepository("p1", "Sample", projectDir)
        assertTrue(inspected.isGitRepo)
        assertEquals("develop", inspected.currentBranch)
        assertEquals("https://github.com/octo/repo.git", inspected.originUrl)
        assertEquals("Local Author", inspected.localUserName)
        assertEquals("local@example.com", inspected.localUserEmail)

        // Clearing local overrides removes them cleanly
        val cleared = manager.setLocalIdentity(projectDir, "", "")
        assertTrue(cleared.isSuccess)
        val afterClear = manager.inspectRepository("p1", "Sample", projectDir)
        assertEquals("", afterClear.localUserName)
        assertEquals("", afterClear.localUserEmail)
    }

    @Test
    fun syncGlobalEnvironment_percentEncodesSpacesAndStripsHostUserInfo() {
        manager.syncGlobalEnvironment(
            config = GitGlobalConfig(),
            credentials = listOf(
                GitCredentialEntry(
                    host = "alice@git.example.com ",
                    username = "jane doe",
                    token = "tok 1+2"
                )
            ),
            sshKeyInfo = null,
            sshPrivateKeyPem = null
        )
        val credsText = File(manager.hostGitHomeDir, ".git-credentials").readText().trim()
        assertEquals("https://jane%20doe:tok%201%2B2@git.example.com", credsText)
    }

    @Test
    fun syncGlobalEnvironment_exportsFallbackCaBundleWhenMissingAndSkipsWhenSystemBundleExists() {
        val caDir = tempFolder.newFolder("android_cacerts")
        File(caDir, "1234abcd.0").writeText(
            """
            Certificate:
                Data: fake metadata
            -----BEGIN CERTIFICATE-----
            MIIBFAKECERTDATA==
            -----END CERTIFICATE-----
            """.trimIndent()
        )
        manager.systemCaCertDirs = listOf(caDir)
        File(ubuntuDir, "root").mkdirs()

        manager.syncGlobalEnvironment(
            config = GitGlobalConfig(userName = "Jane", userEmail = "jane@example.com"),
            credentials = emptyList(),
            sshKeyInfo = null,
            sshPrivateKeyPem = null
        )

        val ubuntuCa = File(ubuntuDir, "root/${GitEnvironmentManager.CA_BUNDLE_FILENAME}")
        assertTrue(ubuntuCa.exists())
        val caText = ubuntuCa.readText()
        assertTrue(caText.contains("-----BEGIN CERTIFICATE-----"))
        assertTrue(caText.contains("MIIBFAKECERTDATA=="))
        assertFalse(caText.contains("fake metadata"))

        val ubuntuCfg = File(ubuntuDir, "root/.gitconfig").readText()
        assertTrue(ubuntuCfg.contains("sslCAInfo = /root/${GitEnvironmentManager.CA_BUNDLE_FILENAME}"))

        // Once system ca-certificates.crt exists in Ubuntu, fallback bundle is removed
        val sysCa = File(ubuntuDir, "etc/ssl/certs/ca-certificates.crt").apply {
            parentFile?.mkdirs()
            writeText("-----BEGIN CERTIFICATE-----\nSYSTEM\n-----END CERTIFICATE-----\n")
        }
        assertTrue(sysCa.exists())

        manager.syncGlobalEnvironment(
            config = GitGlobalConfig(userName = "Jane", userEmail = "jane@example.com"),
            credentials = emptyList(),
            sshKeyInfo = null,
            sshPrivateKeyPem = null
        )
        assertFalse(ubuntuCa.exists())
        assertFalse(File(ubuntuDir, "root/.gitconfig").readText().contains("sslCAInfo"))
    }

    @Test
    fun convertHttpsRemoteToSsh_and_isSshClientAvailable() {
        assertEquals(
            "git@github.com:octo/repo.git",
            GitEnvironmentManager.convertHttpsRemoteToSsh("https://github.com/octo/repo")
        )
        assertEquals(
            "git@github.com:octo/repo.git",
            GitEnvironmentManager.convertHttpsRemoteToSsh("https://user@github.com/octo/repo.git/")
        )
        assertEquals(
            "ssh://git@git.corp.local:8443/team/app.git",
            GitEnvironmentManager.convertHttpsRemoteToSsh("https://git.corp.local:8443/team/app")
        )
        assertEquals(
            null,
            GitEnvironmentManager.convertHttpsRemoteToSsh("git@github.com:octo/repo.git")
        )

        File(ubuntuDir, "bin").mkdirs()
        File(ubuntuDir, "bin/bash").writeText("#!/bin/sh\n")
        assertFalse(manager.isSshClientAvailable())

        File(ubuntuDir, "usr/bin").mkdirs()
        File(ubuntuDir, "usr/bin/ssh").writeText("#!/bin/sh\n")
        assertTrue(manager.isSshClientAvailable())
    }

    @Test
    fun installSshClient_runsPackageManagerForUbuntuAndAlpineAndHandlesFailures() = runTest {
        // 1. Neither Ubuntu nor Alpine installed -> fails before executing
        var invoked = false
        val noLinuxMgr = GitEnvironmentManager(
            filesRootDir = filesDir,
            ubuntuDir = ubuntuDir,
            alpineDir = alpineDir,
            alpinePublicDir = alpinePublicDir,
            terminalExecutor = FakeTerminalExecutor { _, _ ->
                invoked = true
                TerminalResult.Success("", 0)
            }
        )
        val noLinuxResult = noLinuxMgr.installSshClient()
        assertTrue(noLinuxResult.isFailure)
        assertFalse(invoked)

        // 2. Ubuntu installed -> runs apt-get install -y openssh-client
        File(ubuntuDir, "bin").mkdirs()
        File(ubuntuDir, "bin/bash").writeText("#!/bin/sh\n")
        val ubuntuCommands = mutableListOf<String>()
        val ubuntuMgr = GitEnvironmentManager(
            filesRootDir = filesDir,
            ubuntuDir = ubuntuDir,
            alpineDir = alpineDir,
            alpinePublicDir = alpinePublicDir,
            terminalExecutor = FakeTerminalExecutor { cmd, onOutput ->
                ubuntuCommands.add(cmd)
                onOutput?.invoke("Setting up openssh-client...")
                File(ubuntuDir, "usr/bin").mkdirs()
                File(ubuntuDir, "usr/bin/ssh").writeText("#!/bin/sh\n")
                TerminalResult.Success("Setting up openssh-client...", 0)
            }
        )
        val ubuntuRes = ubuntuMgr.installSshClient()
        assertTrue(ubuntuRes.isSuccess)
        assertEquals(
            "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y openssh-client",
            ubuntuCommands.single()
        )
        assertTrue(ubuntuMgr.isSshClientAvailable())

        // 3. Alpine installed -> runs apk add --no-cache openssh-client, propagates non-zero exit
        val alpine2 = tempFolder.newFolder("alpine2").apply {
            File(this, "bin").mkdirs()
            File(this, "bin/sh").writeText("#!/bin/sh\n")
        }
        val ubuntuEmpty = tempFolder.newFolder("ubuntu_empty")
        val alpineCommands = mutableListOf<String>()
        val alpineFailMgr = GitEnvironmentManager(
            filesRootDir = filesDir,
            ubuntuDir = ubuntuEmpty,
            alpineDir = alpine2,
            alpinePublicDir = alpinePublicDir,
            terminalExecutor = FakeTerminalExecutor { cmd, _ ->
                alpineCommands.add(cmd)
                TerminalResult.Success("ERROR: unable to select packages", 1)
            }
        )
        val alpineFailRes = alpineFailMgr.installSshClient()
        assertTrue(alpineFailRes.isFailure)
        assertEquals("apk update && apk add --no-cache openssh-client", alpineCommands.single())
        assertTrue(alpineFailRes.exceptionOrNull()?.message?.contains("unable to select packages") == true)
    }
}

private class FakeTerminalExecutor(
    private val handler: suspend (String, ((String) -> Unit)?) -> TerminalResult
) : TerminalExecutor {
    override var isEnabled: Boolean = true
    override fun bind(fileSystem: ProjectFileSystem, rootUri: Uri?, localWorkDir: File?) = Unit
    override fun unbind() = Unit
    override suspend fun execute(command: String, onOutput: ((String) -> Unit)?): TerminalResult =
        handler(command, onOutput)
}
