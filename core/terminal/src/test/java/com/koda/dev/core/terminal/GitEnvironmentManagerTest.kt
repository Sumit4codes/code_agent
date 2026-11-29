package com.koda.dev.core.terminal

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
}
