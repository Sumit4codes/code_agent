package com.koda.dev.feature.settings

import android.net.Uri
import com.koda.dev.core.ai.ModelFetcher
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.data.ApiKeyStorage
import com.koda.dev.core.data.GitConfigPreferencesRepository
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.ProjectEntity
import com.koda.dev.core.data.ProviderConfigDao
import com.koda.dev.core.data.ProviderConfigEntity
import com.koda.dev.core.data.SettingsRepository
import com.koda.dev.core.model.GitCredentialEntry
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitHostCredentialMeta
import com.koda.dev.core.model.GitSshKeyInfo
import com.koda.dev.core.model.PopularProviders
import com.koda.dev.core.model.ProviderConfig
import com.koda.dev.core.model.ProviderType
import com.koda.dev.core.terminal.GitEnvironmentManager
import com.koda.dev.core.terminal.TerminalExecutor
import com.koda.dev.core.terminal.TerminalResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private class TestProviderConfigDao : ProviderConfigDao {
    val configs = MutableStateFlow<List<ProviderConfigEntity>>(emptyList())

    override fun getAll(): Flow<List<ProviderConfigEntity>> = configs
    override suspend fun getAllList(): List<ProviderConfigEntity> = configs.value
    override suspend fun getDefault(): ProviderConfigEntity? = configs.value.firstOrNull { it.isDefault }
    override fun getDefaultFlow(): Flow<ProviderConfigEntity?> = configs.map { it.firstOrNull { it.isDefault } }
    override suspend fun getById(id: String): ProviderConfigEntity? = configs.value.firstOrNull { it.id == id }

    override suspend fun upsert(config: ProviderConfigEntity) {
        val current = configs.value.toMutableList()
        val index = current.indexOfFirst { it.id == config.id }
        if (index >= 0) current[index] = config else current.add(config)
        configs.value = current
    }

    override suspend fun delete(config: ProviderConfigEntity) {
        configs.value = configs.value.filter { it.id != config.id }
    }

    override suspend fun deleteById(id: String) {
        configs.value = configs.value.filter { it.id != id }
    }

    override suspend fun setDefault(providerId: String) {
        configs.value = configs.value.map { it.copy(isDefault = it.id == providerId) }
    }
}

private class TestApiKeyStorage : ApiKeyStorage {
    val keys = mutableMapOf<String, String>()
    override fun storeKey(providerId: String, apiKey: String) { keys[providerId] = apiKey }
    override fun getKey(providerId: String): String? = keys[providerId]
    override fun removeKey(providerId: String) { keys.remove(providerId) }
}

private class FakeModelFetcher : ModelFetcher {
    var responseToReturn: Result<List<String>> = Result.success(listOf("gpt-4o", "gpt-4o-mini", "o3-mini"))

    override suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
        providerType: ProviderType
    ): Result<List<String>> = responseToReturn
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var dao: TestProviderConfigDao
    private lateinit var keyStorage: TestApiKeyStorage
    private lateinit var repository: SettingsRepository
    private lateinit var modelFetcher: FakeModelFetcher

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        dao = TestProviderConfigDao()
        keyStorage = TestApiKeyStorage()
        repository = SettingsRepository(dao, keyStorage)
        modelFetcher = FakeModelFetcher()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state observes saved providers and sets active provider`() = runTest {
        repository.saveProvider(
            ProviderConfig(
                id = "openai",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                name = "OpenAI",
                model = "gpt-4o",
                baseUrl = "https://api.openai.com/v1",
                isDefault = true
            ),
            apiKey = "sk-test"
        )

        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(1, state.providers.size)
        assertEquals("openai", state.activeProvider?.id)
        assertEquals("gpt-4o", state.activeProvider?.model)
        assertTrue(state.activeProvider?.hasApiKey == true)
    }

    @Test
    fun `openAddProviderDialog pre-fills template values and allows custom`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        viewModel.openAddProviderDialog(PopularProviders.OPENROUTER)
        var editor = viewModel.state.value.editorState
        assertTrue(editor.isOpen)
        assertEquals("OpenRouter", editor.name)
        assertEquals("https://openrouter.ai/api/v1", editor.baseUrl)
        assertEquals("openrouter", editor.selectedTemplateId)

        // Select Custom template
        viewModel.selectPresetTemplate(PopularProviders.CUSTOM)
        editor = viewModel.state.value.editorState
        assertEquals("custom", editor.selectedTemplateId)
        assertTrue(editor.providerId.startsWith("custom"))
    }

    @Test
    fun `openAddProviderDialog defaults to KILO_FREE and keyless save works`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        viewModel.openAddProviderDialog()
        val editor = viewModel.state.value.editorState
        assertTrue(editor.isOpen)
        assertEquals("kilo_free", editor.selectedTemplateId)
        assertEquals("Kilo (Free)", editor.name)
        assertEquals("https://api.kilo.ai/api/gateway", editor.baseUrl)
        assertEquals("kilo-auto/free", editor.model)

        viewModel.saveProviderFromEditor()
        advanceUntilIdle()

        val saved = repository.getProvider("kilo_free")
        assertNotNull(saved)
        assertEquals("https://api.kilo.ai/api/gateway", saved?.baseUrl)
        assertEquals("kilo-auto/free", saved?.model)
    }

    @Test
    fun `fetchModelsForEditor populates availableModels dynamically`() = runTest {
        modelFetcher.responseToReturn = Result.success(listOf("deepseek-chat", "deepseek-reasoner"))

        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        viewModel.openAddProviderDialog(PopularProviders.DEEPSEEK)
        viewModel.updateEditorApiKey("sk-deepseek")
        viewModel.fetchModelsForEditor()
        advanceUntilIdle()

        val editor = viewModel.state.value.editorState
        assertFalse(editor.isFetchingModels)
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), editor.availableModels)
        assertEquals("deepseek-chat", editor.model)
        assertTrue(editor.connectionTestSuccess == true)
    }

    @Test
    fun `saveProviderFromEditor persists provider and sets active`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        viewModel.openAddProviderDialog(PopularProviders.GROQ)
        viewModel.updateEditorApiKey("gsk-test")
        viewModel.updateEditorModel("llama-3.3-70b-versatile")
        viewModel.saveProviderFromEditor()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.editorState.isOpen)
        assertEquals(1, viewModel.state.value.providers.size)
        assertEquals("groq", viewModel.state.value.activeProvider?.id)
        assertEquals("llama-3.3-70b-versatile", viewModel.state.value.activeProvider?.model)
        assertEquals("gsk-test", repository.getApiKey("groq"))
    }

    @Test
    fun `setActiveProvider updates default provider`() = runTest {
        repository.saveProvider(
            ProviderConfig(id = "p1", providerType = ProviderType.OPENAI_COMPATIBLE, name = "P1", model = "m1", baseUrl = "https://a.com", isDefault = true)
        )
        repository.saveProvider(
            ProviderConfig(id = "p2", providerType = ProviderType.OPENAI_COMPATIBLE, name = "P2", model = "m2", baseUrl = "https://b.com", isDefault = false)
        )

        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        assertEquals("p1", viewModel.state.value.activeProvider?.id)

        viewModel.setActiveProvider("p2")
        advanceUntilIdle()

        assertEquals("p2", viewModel.state.value.activeProvider?.id)
    }

    @Test
    fun `deleteProvider removes provider from repository`() = runTest {
        repository.saveProvider(
            ProviderConfig(id = "p1", providerType = ProviderType.OPENAI_COMPATIBLE, name = "P1", model = "m1", baseUrl = "https://a.com", isDefault = true)
        )

        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.providers.size)

        viewModel.deleteProvider("p1")
        advanceUntilIdle()

        assertTrue(viewModel.state.value.providers.isEmpty())
        assertNull(viewModel.state.value.activeProvider)
    }

    @Test
    fun `connectSync updates account on success`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.openConnectSyncDialog()
        assertTrue(viewModel.state.value.isConnectDialogOpen)

        viewModel.connectSync("ghp_test_token_12345", "my_secret_passphrase")
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isConnectDialogOpen)
        assertEquals("octocat", viewModel.state.value.syncAccount.username)
        assertTrue(viewModel.state.value.syncAccount.isConnected)
        assertEquals("ghp_test_token_12345", fakeSync.lastConnectedToken)
        assertEquals("my_secret_passphrase", fakeSync.lastPassphrase)
        assertTrue(viewModel.state.value.userMessage?.contains("@octocat") == true)
    }

    @Test
    fun `connectSync fails with short passphrase`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.connectSync("ghp_valid_token", "123")
        advanceUntilIdle()

        assertEquals("Encryption passphrase must be at least 6 characters", viewModel.state.value.syncError)
        assertNull(fakeSync.lastConnectedToken)
    }

    @Test
    fun `disconnectSync clears account and calls logout`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        fakeSync._account.value = com.koda.dev.core.data.sync.SyncAccountInfo(
            provider = com.koda.dev.core.data.sync.SyncAccountProvider.GITHUB,
            username = "octocat"
        )
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        assertEquals("octocat", viewModel.state.value.syncAccount.username)

        viewModel.disconnectSync()
        advanceUntilIdle()

        assertTrue(fakeSync.logoutCalled)
        assertFalse(viewModel.state.value.syncAccount.isConnected)
    }

    @Test
    fun `triggerCloudSync and restore use cached passphrase`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        // Connect sets cached passphrase
        viewModel.connectSync("token", "vault_pass_123")
        advanceUntilIdle()

        // Sync now
        viewModel.triggerCloudSync()
        advanceUntilIdle()
        assertEquals("vault_pass_123", fakeSync.lastPassphrase)
        assertTrue(viewModel.state.value.userMessage?.contains("synced") == true)

        // Restore now
        viewModel.triggerCloudRestore()
        advanceUntilIdle()
        assertEquals("vault_pass_123", fakeSync.lastPassphrase)
        assertTrue(viewModel.state.value.userMessage?.contains("Restored 3") == true)
    }

    @Test
    fun `export and import encrypted backup`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.openBackupDialog()
        assertTrue(viewModel.state.value.isBackupDialogOpen)

        viewModel.exportEncryptedBackup("backup_pass_123")
        advanceUntilIdle()

        assertEquals("{\"version\":1,\"ciphertextBase64\":\"abc\"}", viewModel.state.value.backupExportText)

        viewModel.importEncryptedBackup("{\"version\":1}", "backup_pass_123")
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isBackupDialogOpen)
        assertTrue(viewModel.state.value.userMessage?.contains("imported and decrypted 2", ignoreCase = true) == true)
    }

    @Test
    fun `startGitHubDeviceFlow initiates device auth and completes login`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.openConnectSyncDialog()
        assertTrue(viewModel.state.value.isConnectDialogOpen)

        viewModel.startGitHubDeviceFlow("vault_pass_123")
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isConnectDialogOpen)
        assertEquals("vault_pass_123", fakeSync.lastPassphrase)
        assertTrue(viewModel.state.value.userMessage?.contains("Connected to GitHub as @octocat") == true)
        assertFalse(viewModel.state.value.deviceAuthState.isPolling)
    }

    @Test
    fun `cancelGitHubDeviceFlow resets device authorization state`() = runTest {
        val fakeSync = FakeCloudSyncManager()
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.startGitHubDeviceFlow("vault_pass_123")
        viewModel.cancelGitHubDeviceFlow()

        assertFalse(viewModel.state.value.deviceAuthState.isPolling)
        assertFalse(viewModel.state.value.deviceAuthState.isAuthorizing)
    }

    @Test
    fun `checkGitHubDeviceAuthNow polls device flow and completes login on success`() = runTest {
        val fakeSync = FakeCloudSyncManager().apply { awaitLoginHangs = true }
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.openConnectSyncDialog()
        viewModel.startGitHubDeviceFlow("vault_pass_123")
        advanceUntilIdle()

        assertTrue(viewModel.state.value.deviceAuthState.isPolling)

        fakeSync.pollResult = com.koda.dev.core.data.sync.GitHubDevicePollResult.Success("fake_approved_token")
        viewModel.checkGitHubDeviceAuthNow()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isConnectDialogOpen)
        assertEquals("vault_pass_123", fakeSync.lastPassphrase)
        assertEquals("fake_approved_token", fakeSync.lastConnectedToken)
        assertTrue(viewModel.state.value.userMessage?.contains("Connected to GitHub as @octocat") == true)
    }

    @Test
    fun `checkGitHubDeviceAuthNow displays pending message when user has not approved yet`() = runTest {
        val fakeSync = FakeCloudSyncManager().apply { awaitLoginHangs = true }
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher, fakeSync)
        advanceUntilIdle()

        viewModel.openConnectSyncDialog()
        viewModel.startGitHubDeviceFlow("vault_pass_123")
        advanceUntilIdle()

        fakeSync.pollResult = com.koda.dev.core.data.sync.GitHubDevicePollResult.Pending
        viewModel.checkGitHubDeviceAuthNow()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.isConnectDialogOpen)
        assertTrue(viewModel.state.value.deviceAuthState.error?.contains("Authorization pending on GitHub") == true)
        assertTrue(viewModel.state.value.deviceAuthState.isPolling)
    }

    @Test
    fun `terminal font size defaults to 14 and updates when changed`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        assertEquals(14, viewModel.state.value.terminalFontSizeSp)

        viewModel.updateTerminalFontSize(18)
        advanceUntilIdle()

        assertEquals(18, viewModel.state.value.terminalFontSizeSp)
        assertEquals(18, repository.getTerminalFontSize())
    }

    @Test
    fun `onQrCodeScanned parses tunnel URL, configures Antiroute editor and fetches models`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        val qrUrl = "https://koda-test.pinggy.io"
        val success = viewModel.onQrCodeScanned(qrUrl)
        advanceUntilIdle()

        assertTrue(success)
        val editor = viewModel.state.value.editorState
        assertTrue(editor.isOpen)
        assertEquals("https://koda-test.pinggy.io/v1", editor.baseUrl)
        assertEquals("sk-antigravity-claude", editor.apiKey)
        assertEquals(ProviderType.ANTIROUTE, editor.providerType)
        assertEquals("gemini-3.8-flash-high", editor.model)
        assertEquals("antiroute", editor.selectedTemplateId)
        assertTrue(viewModel.state.value.userMessage?.contains("Antiroute tunnel connected") == true)
        assertFalse(viewModel.state.value.isErrorMessage)
    }

    @Test
    fun `onQrCodeScanned parses JSON payload and applies custom credentials`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        val qrJson = """{"baseUrl":"https://custom.tunnel.example.com/v1","apiKey":"custom-key-123","model":"claude-3-5-sonnet","name":"My Antiroute"}"""
        val success = viewModel.onQrCodeScanned(qrJson)
        advanceUntilIdle()

        assertTrue(success)
        val editor = viewModel.state.value.editorState
        assertTrue(editor.isOpen)
        assertEquals("https://custom.tunnel.example.com/v1", editor.baseUrl)
        assertEquals("custom-key-123", editor.apiKey)
        assertEquals(ProviderType.ANTIROUTE, editor.providerType)
        assertEquals("claude-3-5-sonnet", editor.model)
        assertEquals("My Antiroute", editor.name)
    }

    @Test
    fun `onQrCodeScanned with invalid payload reports error message`() = runTest {
        val viewModel = SettingsViewModel(repository, modelFetcher, testDispatcher)
        advanceUntilIdle()

        val invalidQr = ""
        val success = viewModel.onQrCodeScanned(invalidQr)
        advanceUntilIdle()

        assertFalse(success)
        assertFalse(viewModel.state.value.editorState.isOpen)
        assertTrue(viewModel.state.value.userMessage?.contains("Failed to parse QR code") == true)
        assertTrue(viewModel.state.value.isErrorMessage)
    }

    @Test
    fun `saveGitGlobalConfig and fillGitIdentityFromCloudSync sync host gitconfig`() = runTest {
        val syncManager = FakeCloudSyncManager()
        syncManager._account.value = com.koda.dev.core.data.sync.SyncAccountInfo(
            provider = com.koda.dev.core.data.sync.SyncAccountProvider.GITHUB,
            username = "octocat",
            email = "octo@github.com"
        )
        val gitRepo = FakeGitConfigPreferencesRepository()
        val gitEnv = GitEnvironmentManager(
            filesRootDir = tempFolder.newFolder("files"),
            ubuntuDir = tempFolder.newFolder("ubuntu"),
            alpineDir = tempFolder.newFolder("alpine"),
            alpinePublicDir = tempFolder.newFolder("alpine_pub")
        )
        val viewModel = SettingsViewModel(
            settingsRepository = repository,
            modelFetcher = modelFetcher,
            ioDispatcher = testDispatcher,
            cloudSyncManager = syncManager,
            gitConfigRepository = gitRepo,
            gitEnvironmentManager = gitEnv,
            projectDao = null
        )
        advanceUntilIdle()

        viewModel.fillGitIdentityFromCloudSync()
        advanceUntilIdle()

        assertEquals("octocat", viewModel.state.value.git.globalConfig.userName)
        assertEquals("octo@github.com", viewModel.state.value.git.globalConfig.userEmail)
        val cfgText = gitEnv.hostGitConfigFile.readText()
        assertTrue(cfgText.contains("name = octocat"))
        assertTrue(cfgText.contains("email = octo@github.com"))

        viewModel.saveGitGlobalConfig("Custom Name", "custom@koda.dev", "trunk", false)
        advanceUntilIdle()
        assertEquals("trunk", viewModel.state.value.git.globalConfig.defaultBranch)
        assertFalse(viewModel.state.value.git.globalConfig.pullRebase)
    }

    @Test
    fun `saveGitHostCredential and generateSshKeyPair update state and remove cleanly`() = runTest {
        val gitRepo = FakeGitConfigPreferencesRepository()
        val gitEnv = GitEnvironmentManager(
            filesRootDir = tempFolder.newFolder("files2"),
            ubuntuDir = tempFolder.newFolder("ubuntu2"),
            alpineDir = tempFolder.newFolder("alpine2"),
            alpinePublicDir = tempFolder.newFolder("alpine_pub2")
        )
        val viewModel = SettingsViewModel(
            settingsRepository = repository,
            modelFetcher = modelFetcher,
            ioDispatcher = testDispatcher,
            cloudSyncManager = FakeCloudSyncManager(),
            gitConfigRepository = gitRepo,
            gitEnvironmentManager = gitEnv,
            projectDao = null
        )
        advanceUntilIdle()

        viewModel.saveGitHostCredential("github.com", "alice", "ghp_token")
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.git.credentials.size)
        assertTrue(File(gitEnv.hostGitHomeDir, ".git-credentials").exists())

        viewModel.generateSshKeyPair()
        advanceUntilIdle()
        assertNotNull(viewModel.state.value.git.sshKeyInfo)
        assertTrue(File(gitEnv.hostGitHomeDir, ".ssh/id_koda").exists())

        viewModel.removeGitHostCredential("github.com")
        viewModel.removeSshKeyPair()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.git.credentials.isEmpty())
        assertNull(viewModel.state.value.git.sshKeyInfo)
        assertFalse(File(gitEnv.hostGitHomeDir, ".git-credentials").exists())
        assertFalse(File(gitEnv.hostGitHomeDir, ".ssh/id_koda").exists())
    }

    @Test
    fun `selectGitProject and configure origin and local identity update selectedRepoStatus`() = runTest {
        val projectDir = tempFolder.newFolder("my_app")
        val dotGit = File(projectDir, ".git").apply { mkdirs() }
        File(dotGit, "HEAD").writeText("ref: refs/heads/main\n")
        File(dotGit, "config").writeText("[core]\n\trepositoryformatversion = 0\n")

        val projectDao = TestProjectDao().apply {
            projects.value = listOf(
                ProjectEntity(
                    id = "proj-1",
                    name = "My App",
                    treeUri = projectDir.absolutePath,
                    lastOpened = 100L
                )
            )
        }
        val gitEnv = GitEnvironmentManager(
            filesRootDir = tempFolder.newFolder("files3"),
            ubuntuDir = tempFolder.newFolder("ubuntu3"),
            alpineDir = tempFolder.newFolder("alpine3"),
            alpinePublicDir = tempFolder.newFolder("alpine_pub3")
        )
        val viewModel = SettingsViewModel(
            settingsRepository = repository,
            modelFetcher = modelFetcher,
            ioDispatcher = testDispatcher,
            cloudSyncManager = FakeCloudSyncManager(),
            gitConfigRepository = FakeGitConfigPreferencesRepository(),
            gitEnvironmentManager = gitEnv,
            projectDao = projectDao
        )
        advanceUntilIdle()

        assertEquals("proj-1", viewModel.state.value.git.selectedProjectId)
        assertTrue(viewModel.state.value.git.selectedRepoStatus?.isGitRepo == true)

        viewModel.saveSelectedProjectOrigin("https://github.com/octocat/my_app.git")
        viewModel.saveSelectedProjectLocalIdentity("Repo User", "repo@example.com")
        advanceUntilIdle()

        val status = viewModel.state.value.git.selectedRepoStatus
        assertEquals("https://github.com/octocat/my_app.git", status?.originUrl)
        assertEquals("Repo User", status?.localUserName)
        assertEquals("repo@example.com", status?.localUserEmail)
    }

    @Test
    fun `git action error resets isBusy and host strips embedded userinfo`() = runTest {
        val gitRepo = FakeGitConfigPreferencesRepository()
        val gitEnv = GitEnvironmentManager(
            filesRootDir = tempFolder.newFolder("files4"),
            ubuntuDir = tempFolder.newFolder("ubuntu4"),
            alpineDir = tempFolder.newFolder("alpine4"),
            alpinePublicDir = tempFolder.newFolder("alpine_pub4")
        )
        val viewModel = SettingsViewModel(
            settingsRepository = repository,
            modelFetcher = modelFetcher,
            ioDispatcher = testDispatcher,
            cloudSyncManager = FakeCloudSyncManager(),
            gitConfigRepository = gitRepo,
            gitEnvironmentManager = gitEnv,
            projectDao = null
        )
        advanceUntilIdle()

        viewModel.saveGitHostCredential("https://bob@git.corp.local/org", "alice", "tok")
        advanceUntilIdle()
        assertEquals("git.corp.local", viewModel.state.value.git.credentials.single().host)

        gitRepo.saveCredentialError = IllegalStateException("Keystore locked")
        viewModel.saveGitHostCredential("github.com", "alice", "tok2")
        advanceUntilIdle()

        assertFalse(viewModel.state.value.git.isBusy)
        assertTrue(viewModel.state.value.isErrorMessage)
        assertEquals("Keystore locked", viewModel.state.value.userMessage)
    }

    @Test
    fun `git state detects missing openssh client in ubuntu rootfs`() = runTest {
        val gitRepo = FakeGitConfigPreferencesRepository()
        val ubuntuDir = tempFolder.newFolder("ubuntu5").apply {
            File(this, "bin").mkdirs()
            File(this, "bin/bash").writeText("#!/bin/sh\n")
        }
        val gitEnv = GitEnvironmentManager(
            filesRootDir = tempFolder.newFolder("files5"),
            ubuntuDir = ubuntuDir,
            alpineDir = tempFolder.newFolder("alpine5"),
            alpinePublicDir = tempFolder.newFolder("alpine_pub5")
        )
        val viewModel = SettingsViewModel(
            settingsRepository = repository,
            modelFetcher = modelFetcher,
            ioDispatcher = testDispatcher,
            cloudSyncManager = FakeCloudSyncManager(),
            gitConfigRepository = gitRepo,
            gitEnvironmentManager = gitEnv,
            projectDao = null
        )
        advanceUntilIdle()

        assertFalse(viewModel.state.value.git.isSshClientInstalled)
    }

    @Test
    fun `installSshClient updates state on success and resets busy on failure`() = runTest {
        val gitRepo = FakeGitConfigPreferencesRepository()
        val ubuntuDir = tempFolder.newFolder("ubuntu6").apply {
            File(this, "bin").mkdirs()
            File(this, "bin/bash").writeText("#!/bin/sh\n")
        }
        var shouldFail = true
        val fakeExec = object : TerminalExecutor {
            override var isEnabled: Boolean = true
            override fun bind(fileSystem: ProjectFileSystem, rootUri: Uri?, localWorkDir: File?) = Unit
            override fun unbind() = Unit
            override suspend fun execute(command: String, onOutput: ((String) -> Unit)?): TerminalResult {
                onOutput?.invoke("Fetching package list...")
                return if (shouldFail) {
                    TerminalResult.Error("Network unreachable", 1)
                } else {
                    File(ubuntuDir, "usr/bin").mkdirs()
                    File(ubuntuDir, "usr/bin/ssh").writeText("#!/bin/sh\n")
                    TerminalResult.Success("Installed openssh-client", 0)
                }
            }
        }
        val gitEnv = GitEnvironmentManager(
            filesRootDir = tempFolder.newFolder("files6"),
            ubuntuDir = ubuntuDir,
            alpineDir = tempFolder.newFolder("alpine6"),
            alpinePublicDir = tempFolder.newFolder("alpine_pub6"),
            terminalExecutor = fakeExec
        )
        val viewModel = SettingsViewModel(
            settingsRepository = repository,
            modelFetcher = modelFetcher,
            ioDispatcher = testDispatcher,
            cloudSyncManager = FakeCloudSyncManager(),
            gitConfigRepository = gitRepo,
            gitEnvironmentManager = gitEnv,
            projectDao = null
        )
        advanceUntilIdle()
        assertFalse(viewModel.state.value.git.isSshClientInstalled)

        // Failure case resets busy/progress flags and keeps isSshClientInstalled = false
        viewModel.installSshClient()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.git.isBusy)
        assertFalse(viewModel.state.value.git.isInstallingSshClient)
        assertEquals(null, viewModel.state.value.git.sshInstallStatus)
        assertFalse(viewModel.state.value.git.isSshClientInstalled)
        assertTrue(viewModel.state.value.isErrorMessage)
        assertEquals("Network unreachable", viewModel.state.value.userMessage)

        // Success case marks isSshClientInstalled = true
        shouldFail = false
        viewModel.installSshClient()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.git.isBusy)
        assertFalse(viewModel.state.value.git.isInstallingSshClient)
        assertEquals(null, viewModel.state.value.git.sshInstallStatus)
        assertTrue(viewModel.state.value.git.isSshClientInstalled)
        assertFalse(viewModel.state.value.isErrorMessage)
        assertEquals("Installed OpenSSH client", viewModel.state.value.userMessage)
    }

    @Test
    fun `global skills discover install and remove flow updates SettingsUiState`() = runTest {
        val appFiles = tempFolder.newFolder("settings_global_skills")
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val (code, body) = when (path) {
                    "/search/repositories" -> 200 to """
                        {"items":[{"full_name":"acme/global-skills","name":"global-skills","owner":{"login":"acme"},"description":"Global skill pack","stargazers_count":99,"default_branch":"main","html_url":"https://github.com/acme/global-skills"}]}
                    """.trimIndent()
                    "/repos/acme/global-skills" -> 200 to """{"default_branch":"main"}"""
                    "/repos/acme/global-skills/git/trees/main" -> 200 to """
                        {"truncated":false,"tree":[{"path":"skills/tdd/SKILL.md","type":"blob","size":80}]}
                    """.trimIndent()
                    "/acme/global-skills/main/skills/tdd/SKILL.md" -> 200 to """
                        ---
                        name: tdd
                        description: Test driven development guide
                        ---
                        Write failing test first.
                    """.trimIndent()
                    else -> 404 to ""
                }
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) {
                    exchange.responseBody.use { it.write(bytes) }
                } else {
                    exchange.close()
                }
            }
            server.start()
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val discovery = com.koda.dev.core.data.skills.WorkspaceSkillDiscovery(appFiles) { null }
            val installer = com.koda.dev.core.data.skills.GitHubSkillInstaller(
                discovery = discovery,
                apiBaseUrl = baseUrl,
                rawBaseUrl = baseUrl,
                ioDispatcher = testDispatcher
            )

            val viewModel = SettingsViewModel(
                settingsRepository = repository,
                modelFetcher = modelFetcher,
                cloudSyncManager = FakeCloudSyncManager(),
                skillInstaller = installer,
                skillDiscovery = discovery
            ).apply { ioDispatcher = testDispatcher }

            viewModel.updateGlobalSkillSearchQuery("tdd")
            viewModel.searchGlobalSkillRepos()
            advanceUntilIdle()
            assertEquals(1, viewModel.state.value.globalSkills.searchResults.size)

            viewModel.openGlobalSkillSearchRepo(viewModel.state.value.globalSkills.searchResults.first())
            advanceUntilIdle()
            assertEquals(1, viewModel.state.value.globalSkills.discoveredCandidates.size)

            viewModel.installSelectedGlobalSkills()
            advanceUntilIdle()
            assertEquals(1, viewModel.state.value.globalSkills.installedSkills.size)
            assertTrue(File(appFiles, "global_skills/tdd/SKILL.md").exists())
            assertTrue(viewModel.readGlobalSkillPreview(viewModel.state.value.globalSkills.installedSkills.first())?.contains("Write failing test first.") == true)

            viewModel.removeInstalledGlobalSkill("tdd")
            advanceUntilIdle()
            assertTrue(viewModel.state.value.globalSkills.installedSkills.isEmpty())
        } finally {
            server.stop(0)
        }
    }
}

private class FakeCloudSyncManager : com.koda.dev.core.data.sync.CloudSyncManager {
    val _account = MutableStateFlow(com.koda.dev.core.data.sync.SyncAccountInfo())
    override val accountInfo: StateFlow<com.koda.dev.core.data.sync.SyncAccountInfo> = _account

    var connectResult: Result<com.koda.dev.core.data.sync.SyncAccountInfo> = Result.success(
        com.koda.dev.core.data.sync.SyncAccountInfo(
            provider = com.koda.dev.core.data.sync.SyncAccountProvider.GITHUB,
            username = "octocat",
            avatarUrl = "https://github.com/octocat.png",
            syncTargetId = "gist_12345"
        )
    )
    var syncResult: Result<com.koda.dev.core.data.sync.SyncAccountInfo> = Result.success(
        com.koda.dev.core.data.sync.SyncAccountInfo(
            provider = com.koda.dev.core.data.sync.SyncAccountProvider.GITHUB,
            username = "octocat",
            lastSyncedAt = 123456789L,
            syncTargetId = "gist_12345"
        )
    )
    var restoreResult: Result<Int> = Result.success(3)
    var exportPayloadText: String = "{\"version\":1,\"ciphertextBase64\":\"abc\"}"
    var importResult: Result<Int> = Result.success(2)
    var deviceCodeResponse = com.koda.dev.core.data.sync.GitHubDeviceCodeResponse(
        deviceCode = "dev_1234",
        userCode = "ABCD-1234",
        verificationUri = "https://github.com/login/device",
        expiresInSeconds = 900,
        intervalSeconds = 5
    )
    var pollResult: com.koda.dev.core.data.sync.GitHubDevicePollResult =
        com.koda.dev.core.data.sync.GitHubDevicePollResult.Success("fake_token_123")
    var awaitLoginHangs: Boolean = false

    var lastConnectedToken: String? = null
    var lastPassphrase: String? = null
    var logoutCalled: Boolean = false

    override suspend fun createLocalVault(): com.koda.dev.core.data.sync.SyncVault = com.koda.dev.core.data.sync.SyncVault()
    override suspend fun restoreVault(vault: com.koda.dev.core.data.sync.SyncVault): Int = 0
    override suspend fun exportEncryptedPayloadJson(passphrase: String): String {
        lastPassphrase = passphrase
        return exportPayloadText
    }
    override suspend fun importEncryptedPayloadJson(payloadJson: String, passphrase: String): Result<Int> {
        lastPassphrase = passphrase
        return importResult
    }
    override suspend fun connectGitHub(token: String, passphrase: String): Result<com.koda.dev.core.data.sync.SyncAccountInfo> {
        lastConnectedToken = token
        lastPassphrase = passphrase
        if (connectResult.isSuccess) {
            _account.value = connectResult.getOrThrow()
        }
        return connectResult
    }
    override suspend fun requestGitHubDeviceCode(clientId: String?): Result<com.koda.dev.core.data.sync.GitHubDeviceCodeResponse> {
        return Result.success(deviceCodeResponse)
    }
    override suspend fun pollGitHubDeviceOnce(
        clientId: String?,
        deviceCode: String
    ): com.koda.dev.core.data.sync.GitHubDevicePollResult = pollResult

    override suspend fun awaitGitHubDeviceLogin(
        clientId: String?,
        deviceCodeResponse: com.koda.dev.core.data.sync.GitHubDeviceCodeResponse,
        passphrase: String
    ): Result<com.koda.dev.core.data.sync.SyncAccountInfo> {
        if (awaitLoginHangs) {
            kotlinx.coroutines.awaitCancellation()
        }
        lastPassphrase = passphrase
        if (connectResult.isSuccess) {
            _account.value = connectResult.getOrThrow()
        }
        return connectResult
    }
    override suspend fun syncToGitHub(passphrase: String): Result<com.koda.dev.core.data.sync.SyncAccountInfo> {
        lastPassphrase = passphrase
        if (syncResult.isSuccess) {
            _account.value = syncResult.getOrThrow()
        }
        return syncResult
    }
    override suspend fun restoreFromGitHub(passphrase: String): Result<Int> {
        lastPassphrase = passphrase
        return restoreResult
    }
    override fun logout() {
        logoutCalled = true
        _account.value = com.koda.dev.core.data.sync.SyncAccountInfo()
    }
}

private class TestProjectDao : ProjectDao {
    val projects = MutableStateFlow<List<ProjectEntity>>(emptyList())
    override fun getAll(): Flow<List<ProjectEntity>> = projects
    override suspend fun getById(id: String): ProjectEntity? = projects.value.firstOrNull { it.id == id }
    override suspend fun upsert(project: ProjectEntity) {
        val next = projects.value.toMutableList()
        val idx = next.indexOfFirst { it.id == project.id }
        if (idx >= 0) next[idx] = project else next.add(project)
        projects.value = next
    }
    override suspend fun delete(project: ProjectEntity) {
        projects.value = projects.value.filter { it.id != project.id }
    }
}

private class FakeGitConfigPreferencesRepository : GitConfigPreferencesRepository {
    private val _global = MutableStateFlow(GitGlobalConfig())
    private val _creds = MutableStateFlow<List<GitHostCredentialMeta>>(emptyList())
    private val _sshInfo = MutableStateFlow<GitSshKeyInfo?>(null)
    private val tokens = mutableMapOf<String, String>()
    private var privateKey: String? = null
    var saveCredentialError: Throwable? = null

    override val globalConfigFlow: StateFlow<GitGlobalConfig> = _global.asStateFlow()
    override val credentialsFlow: StateFlow<List<GitHostCredentialMeta>> = _creds.asStateFlow()
    override val sshKeyInfoFlow: StateFlow<GitSshKeyInfo?> = _sshInfo.asStateFlow()

    override fun getGlobalConfig(): GitGlobalConfig = _global.value
    override fun getCredentialsMeta(): List<GitHostCredentialMeta> = _creds.value
    override fun getAllCredentialEntries(): List<GitCredentialEntry> =
        _creds.value.mapNotNull { meta ->
            tokens[meta.host]?.let { GitCredentialEntry(meta.host, meta.username, it) }
        }
    override fun getHostToken(host: String): String? = tokens[host]
    override fun getSshKeyInfo(): GitSshKeyInfo? = _sshInfo.value
    override fun getSshPrivateKey(): String? = privateKey

    override suspend fun saveGlobalConfig(config: GitGlobalConfig) {
        _global.value = config
    }

    override suspend fun saveHostCredential(host: String, username: String, token: String) {
        saveCredentialError?.let { throw it }
        val normalized = host.trim().lowercase()
        tokens[normalized] = token
        _creds.value = _creds.value.filterNot { it.host == normalized } + GitHostCredentialMeta(normalized, username)
    }

    override suspend fun removeHostCredential(host: String) {
        val normalized = host.trim().lowercase()
        tokens.remove(normalized)
        _creds.value = _creds.value.filterNot { it.host == normalized }
    }

    override suspend fun saveSshKeyPair(info: GitSshKeyInfo, privateKeyPem: String) {
        privateKey = privateKeyPem
        _sshInfo.value = info
    }

    override suspend fun removeSshKeyPair() {
        privateKey = null
        _sshInfo.value = null
    }
}
